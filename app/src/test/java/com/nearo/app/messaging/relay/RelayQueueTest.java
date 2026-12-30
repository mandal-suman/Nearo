package com.nearo.app.messaging.relay;

import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RelayQueueTest {

    private static final class FakeClock implements Clock {
        long wallMs = 1_700_000_000_000L;

        @Override
        public long currentTimeMillis() {
            return wallMs;
        }

        @Override
        public long monotonicMillis() {
            return wallMs;
        }

        void advanceMs(long delta) {
            wallMs += delta;
        }
    }

    private static RelayEnvelope envelope(
            int idByte,
            int tagByte,
            int hopCount,
            int maxHops,
            long expiresAtMs,
            int ctLen) {
        byte[] id = new byte[RelayEnvelope.ENVELOPE_ID_BYTES];
        id[0] = (byte) ((idByte >>> 8) & 0xFF);
        id[1] = (byte) (idByte & 0xFF);
        byte[] tag = new byte[RelayEnvelope.RECIPIENT_TAG_BYTES];
        tag[0] = (byte) (tagByte & 0xFF);
        byte[] ct = new byte[ctLen];
        Arrays.fill(ct, (byte) 0x5A);
        return new RelayEnvelope(
                RelayEnvelope.VERSION_1, id, tag, hopCount, maxHops, expiresAtMs, ct);
    }

    @Test
    public void codecRoundTripsAndRejectsMalformedOrFuzzedInputs() {
        RelayEnvelope env = envelope(42, 7, 1, 5, 1_700_000_060_000L, 128);
        byte[] encoded = RelayEnvelopeCodec.encode(env);

        Outcome<RelayEnvelope> decoded = RelayEnvelopeCodec.decode(encoded);
        assertTrue(decoded.isSuccess());
        assertEquals(env, decoded.requireValue());

        // Unsupported version
        byte[] badVer = Arrays.copyOf(encoded, encoded.length);
        badVer[0] = 0x02;
        assertEquals(ErrorCode.UNSUPPORTED_VERSION, RelayEnvelopeCodec.decode(badVer).getError());

        // Truncated
        assertEquals(ErrorCode.FRAME_INVALID,
                RelayEnvelopeCodec.decode(Arrays.copyOf(encoded, 10)).getError());

        // Trailing garbage
        byte[] trailing = Arrays.copyOf(encoded, encoded.length + 1);
        assertEquals(ErrorCode.FRAME_INVALID, RelayEnvelopeCodec.decode(trailing).getError());

        // hopCount > maxHops
        byte[] badHop = Arrays.copyOf(encoded, encoded.length);
        badHop[25] = 6; // hopCount
        badHop[26] = 5; // maxHops
        assertEquals(ErrorCode.FRAME_INVALID, RelayEnvelopeCodec.decode(badHop).getError());

        // Fuzz random payloads
        Random rng = new Random(0xBEEF10L);
        for (int i = 0; i < 5_000; i++) {
            int len = rng.nextInt(RelayEnvelopeCodec.HEADER_BYTES + 64);
            byte[] noise = new byte[len];
            rng.nextBytes(noise);
            Outcome<RelayEnvelope> out = RelayEnvelopeCodec.decode(noise);
            assertTrue(out.isSuccess() || out.getError() != null);
        }
    }

    @Test
    public void disabledByDefaultAndDeduplicatesReplays() {
        FakeClock clock = new FakeClock();
        RelayQueue queue = new RelayQueue(clock);
        assertFalse(queue.isEnabled());

        RelayEnvelope env = envelope(1, 1, 0, 3, clock.wallMs + 60_000L, 64);
        assertEquals(ErrorCode.PERMISSION_DENIED, queue.accept(env).getError());

        queue.setEnabled(true);
        assertEquals(RelayQueue.AcceptResult.ACCEPTED, queue.accept(env).requireValue());
        assertEquals(RelayQueue.AcceptResult.DUPLICATE_IGNORED, queue.accept(env).requireValue());

        // Even after removal, bounded seen-ID cache blocks replay across relay paths.
        assertTrue(queue.remove(env.getEnvelopeIdHex()));
        assertEquals(0, queue.size());
        assertEquals(RelayQueue.AcceptResult.DUPLICATE_IGNORED, queue.accept(env).requireValue());

        queue.clearAll();
        assertEquals(RelayQueue.AcceptResult.ACCEPTED, queue.accept(env).requireValue());
    }

    @Test
    public void enforcesTtlHopLimitsTagQuotaAndDeterministicEviction() {
        FakeClock clock = new FakeClock();
        RelayQueue queue = new RelayQueue(clock, 3, 200, 2, 32);
        queue.setEnabled(true);

        // Expired and excessive TTL rejected
        assertEquals(ErrorCode.FRAME_INVALID,
                queue.accept(envelope(1, 1, 0, 3, clock.wallMs - 1, 32)).getError());
        assertEquals(ErrorCode.FRAME_INVALID,
                queue.accept(envelope(2, 1, 0, 3, clock.wallMs + RelayEnvelope.MAX_TTL_MS + 1, 32))
                        .getError());

        // Hop limit reached cannot be forwarded
        assertEquals(ErrorCode.FRAME_INVALID,
                queue.accept(envelope(3, 1, 3, 3, clock.wallMs + 60_000L, 32)).getError());

        // Per-tag quota (max 2 for tag 1)
        RelayEnvelope e1 = envelope(10, 1, 2, 5, clock.wallMs + 100_000L, 60); // highest hop -> evict first
        RelayEnvelope e2 = envelope(11, 1, 0, 5, clock.wallMs + 100_000L, 60);
        RelayEnvelope e3 = envelope(12, 1, 0, 5, clock.wallMs + 100_000L, 60);
        assertEquals(RelayQueue.AcceptResult.ACCEPTED, queue.accept(e1).requireValue());
        assertEquals(RelayQueue.AcceptResult.ACCEPTED, queue.accept(e2).requireValue());
        assertEquals(ErrorCode.RATE_LIMITED, queue.accept(e3).getError());

        // Third envelope for tag 2 fills maxEntries = 3
        RelayEnvelope e4 = envelope(13, 2, 1, 5, clock.wallMs + 100_000L, 60);
        assertEquals(RelayQueue.AcceptResult.ACCEPTED, queue.accept(e4).requireValue());
        assertEquals(3, queue.size());

        // Fourth envelope triggers eviction of e1 (highest hopCount = 2)
        RelayEnvelope e5 = envelope(14, 3, 0, 5, clock.wallMs + 100_000L, 60);
        assertEquals(RelayQueue.AcceptResult.ACCEPTED, queue.accept(e5).requireValue());
        assertEquals(3, queue.size());
        assertEquals(180, queue.getTotalCiphertextBytes());

        List<RelayEnvelope> batch = queue.nextForwardBatch(Collections.emptySet(), 10);
        assertEquals(3, batch.size());
        for (RelayEnvelope forwarded : batch) {
            assertFalse(forwarded.getEnvelopeIdHex().equals(e1.getEnvelopeIdHex()));
        }
        // Verify excluded IDs are skipped and hopCount incremented in forwarded copy
        List<RelayEnvelope> filtered = queue.nextForwardBatch(
                Set.of(e2.getEnvelopeIdHex()), 1);
        assertEquals(1, filtered.size());
        assertEquals(e4.getHopCount() + 1, filtered.get(0).getHopCount());

        // Advancing past expiry clears queue
        clock.advanceMs(100_001L);
        assertEquals(0, queue.size());
        assertEquals(0, queue.getTotalCiphertextBytes());
    }
}
