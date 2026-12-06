package com.nearo.app.messaging.frame;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded fragment reassembler for one inbound link direction.
 *
 * <p>Treats every inbound byte as hostile: enforces fragment index/total bounds, rejects
 * conflicting totals, caps concurrent partial frames, caps assembled frame size to
 * {@link ProtocolConstants#MAX_FRAME_BYTES}, and expires incomplete frames using {@link Clock}.
 */
public final class Reassembler {

    private final Clock clock;
    private final long timeoutMs;
    private final int maxPartialFrames;
    private final Map<Integer, PartialFrame> partials = new LinkedHashMap<>();

    public Reassembler(@NonNull Clock clock) {
        this(clock, ProtocolConstants.REASSEMBLY_TIMEOUT_MS,
                ProtocolConstants.MAX_CONCURRENT_PARTIAL_FRAMES);
    }

    public Reassembler(@NonNull Clock clock, long timeoutMs, int maxPartialFrames) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException("timeoutMs must be positive");
        }
        if (maxPartialFrames < 1) {
            throw new IllegalArgumentException("maxPartialFrames must be positive");
        }
        this.timeoutMs = timeoutMs;
        this.maxPartialFrames = maxPartialFrames;
    }

    /**
     * Processes one inbound fragment.
     *
     * @return {@code Outcome.success(assembledBytes)} when a frame completes,
     *         {@code Outcome.success(null)} when valid but more fragments are needed, or
     *         {@code Outcome.failure(FRAME_INVALID)} when malformed or oversized.
     */
    @NonNull
    public Outcome<byte[]> onFragment(@Nullable byte[] rawFragment) {
        pruneExpired();

        if (rawFragment == null || rawFragment.length <= ProtocolConstants.FRAG_HEADER_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "fragment_too_short");
        }
        int frameId = rawFragment[0] & 0xFF;
        int fragIndex = rawFragment[1] & 0xFF;
        int fragTotal = rawFragment[2] & 0xFF;

        if (fragTotal < 1 || fragTotal > ProtocolConstants.MAX_FRAGMENTS || fragIndex >= fragTotal) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_fragment_header");
        }

        int dataLen = rawFragment.length - ProtocolConstants.FRAG_HEADER_BYTES;
        if (dataLen > ProtocolConstants.MAX_FRAME_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "fragment_exceeds_max_frame");
        }

        PartialFrame partial = partials.get(frameId);
        if (partial == null) {
            if (partials.size() >= maxPartialFrames) {
                Iterator<Integer> oldest = partials.keySet().iterator();
                if (oldest.hasNext()) {
                    oldest.next();
                    oldest.remove();
                }
            }
            partial = new PartialFrame(fragTotal, clock.monotonicMillis());
            partials.put(frameId, partial);
        } else if (partial.fragTotal != fragTotal) {
            partials.remove(frameId);
            return Outcome.failure(ErrorCode.FRAME_INVALID, "inconsistent_frag_total");
        }

        byte[] chunk = new byte[dataLen];
        System.arraycopy(rawFragment, ProtocolConstants.FRAG_HEADER_BYTES, chunk, 0, dataLen);

        if (!partial.addChunk(fragIndex, chunk)) {
            partials.remove(frameId);
            return Outcome.failure(ErrorCode.FRAME_INVALID, "assembled_frame_too_large");
        }

        if (!partial.isComplete()) {
            return Outcome.success(null);
        }

        partials.remove(frameId);
        return Outcome.success(partial.assemble());
    }

    public int partialCount() {
        pruneExpired();
        return partials.size();
    }

    public void clear() {
        partials.clear();
    }

    private void pruneExpired() {
        long now = clock.monotonicMillis();
        Iterator<Map.Entry<Integer, PartialFrame>> it = partials.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, PartialFrame> entry = it.next();
            if (now - entry.getValue().startedAtMs > timeoutMs) {
                it.remove();
            }
        }
    }

    private static final class PartialFrame {
        final int fragTotal;
        final long startedAtMs;
        final byte[][] chunks;
        int receivedCount = 0;
        int totalBytes = 0;

        PartialFrame(int fragTotal, long startedAtMs) {
            this.fragTotal = fragTotal;
            this.startedAtMs = startedAtMs;
            this.chunks = new byte[fragTotal][];
        }

        boolean addChunk(int index, byte[] chunk) {
            if (chunks[index] != null) {
                return true;
            }
            if (totalBytes + chunk.length > ProtocolConstants.MAX_FRAME_BYTES) {
                return false;
            }
            chunks[index] = chunk;
            receivedCount++;
            totalBytes += chunk.length;
            return true;
        }

        boolean isComplete() {
            return receivedCount == fragTotal;
        }

        byte[] assemble() {
            byte[] out = new byte[totalBytes];
            int offset = 0;
            for (byte[] chunk : chunks) {
                System.arraycopy(chunk, 0, out, offset, chunk.length);
                offset += chunk.length;
            }
            return out;
        }
    }
}
