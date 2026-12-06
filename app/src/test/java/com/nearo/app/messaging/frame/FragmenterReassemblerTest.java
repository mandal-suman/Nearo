package com.nearo.app.messaging.frame;

import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import org.junit.Test;

import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class FragmenterReassemblerTest {

    private static final class FakeClock implements Clock {
        long nowMs = 1_000L;

        @Override
        public long currentTimeMillis() {
            return nowMs;
        }

        @Override
        public long monotonicMillis() {
            return nowMs;
        }
    }

    @Test
    public void roundTrip_minimumHeaderAndExactMtuBoundariesAndMaxFrame() {
        int[] mtus = {23, 24, 185, 517};
        int[] sizes = {4, 17, 18, 34, 1024, ProtocolConstants.MAX_FRAME_BYTES};

        for (int mtu : mtus) {
            int maxData = Fragmenter.maxDataBytesPerFragment(mtu);
            for (int size : sizes) {
                if ((size + maxData - 1) / maxData > ProtocolConstants.MAX_FRAGMENTS) {
                    continue;
                }
                byte[] frameBytes = new byte[size];
                new Random(mtu * 31L + size).nextBytes(frameBytes);

                List<byte[]> frags = Fragmenter.fragment(1, frameBytes, mtu).requireValue();
                Reassembler reassembler = new Reassembler(new FakeClock());
                byte[] assembled = null;
                for (byte[] frag : frags) {
                    assembled = reassembler.onFragment(frag).requireValue();
                }
                assertArrayEquals(frameBytes, assembled);
                assertEquals(0, reassembler.partialCount());
            }
        }
    }

    @Test
    public void fragment_rejectsMtuTooSmallAndTooManyFragments() {
        byte[] minFrame = new byte[4];
        assertEquals(ErrorCode.FRAME_INVALID,
                Fragmenter.fragment(1, minFrame, 6).getError());

        // 4096 bytes at MTU=23 (17B per fragment) = 241 fragments (allowed).
        assertTrue(Fragmenter.fragment(1, new byte[ProtocolConstants.MAX_FRAME_BYTES], 23).isSuccess());

        // 4096 bytes at MTU=20 (14B per fragment) = 293 fragments (>255, rejected).
        assertEquals(ErrorCode.FRAME_INVALID,
                Fragmenter.fragment(1, new byte[ProtocolConstants.MAX_FRAME_BYTES], 20).getError());
    }

    @Test
    public void reassembler_handlesOutOfOrderDuplicatesAndTimeout() {
        FakeClock clock = new FakeClock();
        Reassembler reassembler = new Reassembler(clock);
        byte[] frame = new byte[60];
        new Random(9).nextBytes(frame);

        List<byte[]> frags = Fragmenter.fragment(42, frame, 23).requireValue();
        Collections.reverse(frags);

        // Duplicate first fragment shouldn't complete early or corrupt byte count.
        assertNull(reassembler.onFragment(frags.get(0)).requireValue());
        assertNull(reassembler.onFragment(frags.get(0)).requireValue());

        byte[] out = null;
        for (int i = 1; i < frags.size(); i++) {
            out = reassembler.onFragment(frags.get(i)).requireValue();
        }
        assertArrayEquals(frame, out);

        // Start a partial frame and expire it.
        assertNull(reassembler.onFragment(frags.get(0)).requireValue());
        assertEquals(1, reassembler.partialCount());
        clock.nowMs += ProtocolConstants.REASSEMBLY_TIMEOUT_MS + 1;
        assertEquals(0, reassembler.partialCount());
    }

    @Test
    public void reassembler_boundsConcurrentPartialsAndFuzzNeverCrashes() {
        FakeClock clock = new FakeClock();
        Reassembler reassembler = new Reassembler(clock);
        Random rng = new Random(999L);

        for (int i = 0; i < 5_000; i++) {
            int len = rng.nextInt(600);
            byte[] raw = new byte[len];
            rng.nextBytes(raw);
            Outcome<byte[]> result = reassembler.onFragment(raw);
            assertTrue(result.isSuccess() || result.isFailure());
            assertTrue(reassembler.partialCount() <= ProtocolConstants.MAX_CONCURRENT_PARTIAL_FRAMES);
            if (i % 100 == 0) {
                clock.nowMs += 1_000L;
            }
        }
    }
}
