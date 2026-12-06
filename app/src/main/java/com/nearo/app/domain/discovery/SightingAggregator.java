package com.nearo.app.domain.discovery;

import androidx.annotation.NonNull;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.transport.PeerSighting;
import com.nearo.app.util.Clock;
import com.nearo.app.util.Hex;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * In-memory discovery aggregator keyed strictly by ephemeral ID.
 *
 * <p>Applies RSSI moving-average smoothing, proximity bucketing, 30 s entry TTL expiry, list size
 * cap, per-ID rate limiting, and opaque session-local labeling ("Nearby user #N").
 */
public final class SightingAggregator {

    public static final long DEFAULT_TTL_MS = 30_000L;
    public static final int DEFAULT_MAX_PEERS = 50;
    public static final long DEFAULT_MIN_UPDATE_INTERVAL_MS = 500L;
    public static final int DEFAULT_RSSI_WINDOW_SIZE = 5;

    private static final int MIN_VALID_RSSI = -127;
    private static final int MAX_VALID_RSSI = 20;

    private static final class PeerEntry {
        PeerHandle handle;
        final String ephemeralIdHex;
        final String opaqueLabel;
        final int labelNumber;
        final long firstSeenAtMs;
        long lastSeenAtMs;
        long lastAcceptedMonoMs;
        final Deque<Integer> rssiWindow = new ArrayDeque<>();
        int rssiSum = 0;

        PeerEntry(
                PeerHandle handle,
                String ephemeralIdHex,
                String opaqueLabel,
                int labelNumber,
                long nowWallMs,
                long nowMonoMs) {
            this.handle = handle;
            this.ephemeralIdHex = ephemeralIdHex;
            this.opaqueLabel = opaqueLabel;
            this.labelNumber = labelNumber;
            this.firstSeenAtMs = nowWallMs;
            this.lastSeenAtMs = nowWallMs;
            this.lastAcceptedMonoMs = nowMonoMs;
        }

        void addRssi(int rssi, int windowSize) {
            rssiWindow.addLast(rssi);
            rssiSum += rssi;
            while (rssiWindow.size() > windowSize) {
                Integer removed = rssiWindow.pollFirst();
                if (removed != null) {
                    rssiSum -= removed;
                }
            }
        }

        double averageRssi() {
            return rssiWindow.isEmpty() ? -100.0 : (double) rssiSum / rssiWindow.size();
        }

        NearbyPeer toNearbyPeer() {
            return new NearbyPeer(
                    handle,
                    ephemeralIdHex,
                    opaqueLabel,
                    ProximityBucket.fromSmoothedRssi(averageRssi()),
                    firstSeenAtMs,
                    lastSeenAtMs);
        }
    }

    private final Clock clock;
    private final long ttlMs;
    private final int maxPeers;
    private final long minUpdateIntervalMs;
    private final int rssiWindowSize;
    private final Map<String, PeerEntry> entries = new LinkedHashMap<>();
    private int nextLabelNumber = 1;

    public SightingAggregator(@NonNull Clock clock) {
        this(
                clock,
                DEFAULT_TTL_MS,
                DEFAULT_MAX_PEERS,
                DEFAULT_MIN_UPDATE_INTERVAL_MS,
                DEFAULT_RSSI_WINDOW_SIZE);
    }

    public SightingAggregator(
            @NonNull Clock clock,
            long ttlMs,
            int maxPeers,
            long minUpdateIntervalMs,
            int rssiWindowSize) {
        this.clock = Objects.requireNonNull(clock);
        if (ttlMs <= 0 || maxPeers < 1 || minUpdateIntervalMs < 0 || rssiWindowSize < 1) {
            throw new IllegalArgumentException("Invalid aggregator config");
        }
        this.ttlMs = ttlMs;
        this.maxPeers = maxPeers;
        this.minUpdateIntervalMs = minUpdateIntervalMs;
        this.rssiWindowSize = rssiWindowSize;
    }

    /**
     * Ingests a {@link PeerSighting}. Returns {@code true} if the visible peer list changed.
     */
    public boolean onSighting(@NonNull PeerSighting sighting) {
        Objects.requireNonNull(sighting);
        byte[] eph = sighting.getEphemeralId();
        if (eph.length != ProtocolConstants.EPHEMERAL_ID_BYTES) {
            return false;
        }
        int rssi = sighting.getRssi();
        if (rssi < MIN_VALID_RSSI || rssi > MAX_VALID_RSSI) {
            return false;
        }

        long nowMono = clock.monotonicMillis();
        long nowWall = clock.currentTimeMillis();
        boolean changed = pruneExpiredAt(nowMono);

        String key = Hex.encode(eph);
        PeerEntry existing = entries.get(key);
        if (existing == null) {
            if (entries.size() >= maxPeers) {
                return changed;
            }
            int labelNum = nextLabelNumber++;
            PeerEntry created = new PeerEntry(
                    sighting.getHandle(),
                    key,
                    "Nearby user #" + labelNum,
                    labelNum,
                    nowWall,
                    nowMono);
            created.addRssi(rssi, rssiWindowSize);
            entries.put(key, created);
            return true;
        }

        if (nowMono - existing.lastAcceptedMonoMs < minUpdateIntervalMs) {
            return changed;
        }

        ProximityBucket before = ProximityBucket.fromSmoothedRssi(existing.averageRssi());
        existing.handle = sighting.getHandle();
        existing.lastSeenAtMs = nowWall;
        existing.lastAcceptedMonoMs = nowMono;
        existing.addRssi(rssi, rssiWindowSize);
        ProximityBucket after = ProximityBucket.fromSmoothedRssi(existing.averageRssi());
        return changed || before != after;
    }

    public boolean pruneExpired() {
        return pruneExpiredAt(clock.monotonicMillis());
    }

    private boolean pruneExpiredAt(long nowMono) {
        boolean removedAny = false;
        var it = entries.entrySet().iterator();
        while (it.hasNext()) {
            PeerEntry entry = it.next().getValue();
            if (nowMono - entry.lastAcceptedMonoMs > ttlMs) {
                it.remove();
                removedAny = true;
            }
        }
        return removedAny;
    }

    @NonNull
    public List<NearbyPeer> snapshot() {
        pruneExpired();
        List<PeerEntry> sorted = new ArrayList<>(entries.values());
        sorted.sort(Comparator
                .comparingInt((PeerEntry e) -> ProximityBucket.fromSmoothedRssi(e.averageRssi()).ordinal())
                .thenComparingInt(e -> e.labelNumber));
        List<NearbyPeer> out = new ArrayList<>(sorted.size());
        for (PeerEntry e : sorted) {
            out.add(e.toNearbyPeer());
        }
        return Collections.unmodifiableList(out);
    }

    public void clear() {
        entries.clear();
        nextLabelNumber = 1;
    }
}
