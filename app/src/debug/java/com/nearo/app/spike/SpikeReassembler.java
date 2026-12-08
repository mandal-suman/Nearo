package com.nearo.app.spike;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.util.Clock;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bounded fragment reassembler for the Phase 1 spike.
 * Treats all inbound bytes as untrusted: checks header bounds, fragment counts, total frame size,
 * concurrent partial frames, and expiry timeout.
 */
public final class SpikeReassembler {

    public static final int MAX_PARTIAL_FRAMES = 2;
    public static final long DEFAULT_TIMEOUT_MS = 5_000L;

    private final Clock clock;
    private final long timeoutMs;
    private final Map<Integer, PartialFrame> partials = new LinkedHashMap<>();

    public SpikeReassembler(@NonNull Clock clock) {
        this(clock, DEFAULT_TIMEOUT_MS);
    }

    public SpikeReassembler(@NonNull Clock clock, long timeoutMs) {
        this.clock = clock;
        this.timeoutMs = timeoutMs;
    }

    /**
     * Accepts one inbound GATT fragment. Returns the reassembled payload when the frame completes,
     * or {@code null} if more fragments are needed or the fragment was invalid/dropped.
     */
    @Nullable
    public byte[] onFragment(@Nullable byte[] rawFragment) {
        pruneExpired();

        if (rawFragment == null || rawFragment.length <= SpikeProtocol.FRAG_HEADER_BYTES) {
            return null;
        }
        int frameId = rawFragment[0] & 0xFF;
        int fragIndex = rawFragment[1] & 0xFF;
        int fragTotal = rawFragment[2] & 0xFF;

        if (fragTotal < 1 || fragTotal > SpikeProtocol.MAX_FRAGMENTS || fragIndex >= fragTotal) {
            return null;
        }

        int dataLen = rawFragment.length - SpikeProtocol.FRAG_HEADER_BYTES;
        if (dataLen > SpikeProtocol.MAX_FRAME_BYTES) {
            return null;
        }

        PartialFrame partial = partials.get(frameId);
        if (partial == null) {
            if (partials.size() >= MAX_PARTIAL_FRAMES) {
                // Evict oldest incomplete frame to keep memory strictly bounded.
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
            return null;
        }

        byte[] chunk = new byte[dataLen];
        System.arraycopy(rawFragment, SpikeProtocol.FRAG_HEADER_BYTES, chunk, 0, dataLen);

        if (!partial.addChunk(fragIndex, chunk)) {
            // Frame exceeded MAX_FRAME_BYTES; drop it.
            partials.remove(frameId);
            return null;
        }

        if (!partial.isComplete()) {
            return null;
        }

        partials.remove(frameId);
        return partial.assemble();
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
                // Ignore duplicate fragment without altering totalBytes.
                return true;
            }
            if (totalBytes + chunk.length > SpikeProtocol.MAX_FRAME_BYTES) {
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
