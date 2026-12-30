package com.nearo.app.messaging.relay;

import androidx.annotation.NonNull;

import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure-Java bounded store-carry-forward relay queue (ADR-0008).
 *
 * <p>Enforces opt-in forwarding (off by default), TTL and hop-count bounds, bounded seen-ID
 * deduplication/replay defense, per-recipient-tag quotas, total byte/entry caps, and deterministic
 * eviction. Designed for single-thread execution on {@code nearo-msg}.
 */
public final class RelayQueue {

    public enum AcceptResult {
        ACCEPTED,
        DUPLICATE_IGNORED
    }

    public static final int DEFAULT_MAX_ENTRIES = 64;
    public static final int DEFAULT_MAX_TOTAL_BYTES = 128 * 1024;
    public static final int DEFAULT_MAX_PER_TAG = 8;
    public static final int DEFAULT_MAX_SEEN_IDS = 512;

    private static final class Entry {
        final RelayEnvelope envelope;
        final long insertSeq;

        Entry(RelayEnvelope envelope, long insertSeq) {
            this.envelope = envelope;
            this.insertSeq = insertSeq;
        }
    }

    private final Clock clock;
    private final int maxEntries;
    private final int maxTotalBytes;
    private final int maxPerRecipientTag;
    private final int maxSeenIds;

    private boolean enabled = false;
    private long nextSeq = 1L;
    private int totalCiphertextBytes = 0;

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String, Boolean> seenIds;

    public RelayQueue(@NonNull Clock clock) {
        this(
                clock,
                DEFAULT_MAX_ENTRIES,
                DEFAULT_MAX_TOTAL_BYTES,
                DEFAULT_MAX_PER_TAG,
                DEFAULT_MAX_SEEN_IDS);
    }

    public RelayQueue(
            @NonNull Clock clock,
            int maxEntries,
            int maxTotalBytes,
            int maxPerRecipientTag,
            int maxSeenIds) {
        this.clock = Objects.requireNonNull(clock);
        if (maxEntries < 1 || maxTotalBytes < 1 || maxPerRecipientTag < 1 || maxSeenIds < 1) {
            throw new IllegalArgumentException("invalid relay queue limits");
        }
        this.maxEntries = maxEntries;
        this.maxTotalBytes = maxTotalBytes;
        this.maxPerRecipientTag = maxPerRecipientTag;
        this.maxSeenIds = maxSeenIds;
        this.seenIds = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > RelayQueue.this.maxSeenIds;
            }
        };
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            entries.clear();
            totalCiphertextBytes = 0;
        }
    }

    /**
     * Validates and stores an inbound opaque relay envelope if forwarding is enabled.
     */
    @NonNull
    public Outcome<AcceptResult> accept(@NonNull RelayEnvelope envelope) {
        Objects.requireNonNull(envelope);
        if (!enabled) {
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "relay_disabled");
        }
        long now = clock.currentTimeMillis();
        pruneExpiredAt(now);

        if (envelope.isExpired(now)) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "relay_expired");
        }
        if (envelope.getExpiresAtMs() > now + RelayEnvelope.MAX_TTL_MS) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "relay_ttl_too_long");
        }
        if (!envelope.canForward()) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "relay_hop_limit_reached");
        }
        if (envelope.getCiphertextLength() > maxTotalBytes) {
            return Outcome.failure(ErrorCode.RATE_LIMITED, "relay_envelope_exceeds_queue_bytes");
        }

        String idHex = envelope.getEnvelopeIdHex();
        if (entries.containsKey(idHex) || seenIds.containsKey(idHex)) {
            return Outcome.success(AcceptResult.DUPLICATE_IGNORED);
        }

        if (countForTag(envelope.getRecipientTagHex()) >= maxPerRecipientTag) {
            return Outcome.failure(ErrorCode.RATE_LIMITED, "relay_tag_quota_exceeded");
        }

        while (!entries.isEmpty()
                && (entries.size() >= maxEntries
                || totalCiphertextBytes + envelope.getCiphertextLength() > maxTotalBytes)) {
            evictLowestPriority();
        }

        entries.put(idHex, new Entry(envelope, nextSeq++));
        totalCiphertextBytes += envelope.getCiphertextLength();
        seenIds.put(idHex, Boolean.TRUE);
        return Outcome.success(AcceptResult.ACCEPTED);
    }

    /**
     * Returns up to {@code maxCount} forwardable envelopes (with {@code hopCount + 1}) not in
     * {@code alreadySentIds}. Does not mutate stored hop counts.
     */
    @NonNull
    public List<RelayEnvelope> nextForwardBatch(
            @NonNull Set<String> alreadySentIds,
            int maxCount) {
        if (!enabled || maxCount <= 0) {
            return Collections.emptyList();
        }
        pruneExpiredAt(clock.currentTimeMillis());
        List<RelayEnvelope> batch = new ArrayList<>(Math.min(maxCount, entries.size()));
        for (Entry entry : entries.values()) {
            if (batch.size() >= maxCount) {
                break;
            }
            if (alreadySentIds.contains(entry.envelope.getEnvelopeIdHex())) {
                continue;
            }
            if (entry.envelope.canForward()) {
                batch.add(entry.envelope.withIncrementedHop());
            }
        }
        return Collections.unmodifiableList(batch);
    }

    public boolean remove(@NonNull String envelopeIdHex) {
        Entry removed = entries.remove(envelopeIdHex);
        if (removed != null) {
            totalCiphertextBytes -= removed.envelope.getCiphertextLength();
            return true;
        }
        return false;
    }

    public int pruneExpired() {
        return pruneExpiredAt(clock.currentTimeMillis());
    }

    public int size() {
        pruneExpiredAt(clock.currentTimeMillis());
        return entries.size();
    }

    public int getTotalCiphertextBytes() {
        pruneExpiredAt(clock.currentTimeMillis());
        return totalCiphertextBytes;
    }

    public void clearAll() {
        entries.clear();
        seenIds.clear();
        totalCiphertextBytes = 0;
    }

    private int pruneExpiredAt(long nowWallMs) {
        int removed = 0;
        var it = entries.entrySet().iterator();
        while (it.hasNext()) {
            Entry e = it.next().getValue();
            if (e.envelope.isExpired(nowWallMs)) {
                totalCiphertextBytes -= e.envelope.getCiphertextLength();
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    private int countForTag(@NonNull String tagHex) {
        int count = 0;
        for (Entry e : entries.values()) {
            if (e.envelope.getRecipientTagHex().equals(tagHex)) {
                count++;
            }
        }
        return count;
    }

    /**
     * Deterministic eviction: highest {@code hopCount}, then earliest {@code expiresAtMs}, then
     * oldest insertion sequence.
     */
    private void evictLowestPriority() {
        String victimKey = null;
        Entry victim = null;
        for (Map.Entry<String, Entry> me : entries.entrySet()) {
            Entry candidate = me.getValue();
            if (victim == null || isLowerPriority(candidate, victim)) {
                victim = candidate;
                victimKey = me.getKey();
            }
        }
        if (victimKey != null && victim != null) {
            entries.remove(victimKey);
            totalCiphertextBytes -= victim.envelope.getCiphertextLength();
        }
    }

    private static boolean isLowerPriority(@NonNull Entry a, @NonNull Entry b) {
        int hopDiff = Integer.compare(a.envelope.getHopCount(), b.envelope.getHopCount());
        if (hopDiff != 0) {
            return hopDiff > 0;
        }
        int expDiff = Long.compare(a.envelope.getExpiresAtMs(), b.envelope.getExpiresAtMs());
        if (expDiff != 0) {
            return expDiff < 0;
        }
        return a.insertSeq < b.insertSeq;
    }
}
