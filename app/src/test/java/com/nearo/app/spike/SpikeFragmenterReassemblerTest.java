package com.nearo.app.spike;

import com.nearo.app.util.Clock;

import org.junit.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class SpikeFragmenterReassemblerTest {

    private static final class FakeClock implements Clock {
        long monoMs = 1_000L;

        @Override
        public long currentTimeMillis() {
            return 1_700_000_000_000L + monoMs;
        }

        @Override
        public long monotonicMillis() {
            return monoMs;
        }
    }

    @Test
    public void roundTrip_defaultMtu23_1KbPayload() {
        FakeClock clock = new FakeClock();
        byte[] payload = SpikeProtocol.buildTestPayload(1, 1024);

        List<byte[]> frags = SpikeFragmenter.fragment(1, payload, SpikeProtocol.DEFAULT_ATT_MTU);
        // MTU 23 -> 23 - 3 - 3 = 17 bytes per fragment -> ceil(1024 / 17) = 61 fragments
        assertEquals(61, frags.size());

        SpikeReassembler reassembler = new SpikeReassembler(clock);
        byte[] assembled = null;
        for (byte[] f : frags) {
            assembled = reassembler.onFragment(f);
        }
        assertNotNull(assembled);
        assertArrayEquals(payload, assembled);
        assertEquals(0, reassembler.partialCount());
    }

    @Test
    public void roundTrip_maxMtu517_outOfOrderAndDuplicateFragments() {
        FakeClock clock = new FakeClock();
        byte[] payload = SpikeProtocol.buildTestPayload(9, SpikeProtocol.MAX_FRAME_BYTES);

        List<byte[]> frags = SpikeFragmenter.fragment(2, payload, SpikeProtocol.REQUESTED_ATT_MTU);
        // MTU 517 -> 511 bytes/frag -> ceil(4096 / 511) = 9 fragments
        assertEquals(9, frags.size());

        SpikeReassembler reassembler = new SpikeReassembler(clock);
        Collections.reverse(frags);
        // Send duplicate of first reversed fragment
        assertNull(reassembler.onFragment(frags.get(0)));
        byte[] assembled = null;
        for (byte[] f : frags) {
            assembled = reassembler.onFragment(f);
        }
        assertArrayEquals(payload, assembled);
    }

    @Test
    public void fragmenter_rejectsOversizedOrTooManyFragments() {
        assertThrows(IllegalArgumentException.class, () ->
                SpikeFragmenter.fragment(1, new byte[SpikeProtocol.MAX_FRAME_BYTES + 1], 517));

        // 4096 bytes at MTU=22 -> usable 16 -> 256 fragments (> 255 max)
        assertThrows(IllegalArgumentException.class, () ->
                SpikeFragmenter.fragment(1, new byte[SpikeProtocol.MAX_FRAME_BYTES], 22));
    }

    @Test
    public void reassembler_dropsExpiredAndMalformedAndEnforcesMaxPartials() {
        FakeClock clock = new FakeClock();
        SpikeReassembler reassembler = new SpikeReassembler(clock, 5_000L);

        // Malformed inputs never crash
        assertNull(reassembler.onFragment(null));
        assertNull(reassembler.onFragment(new byte[]{1, 0, 1})); // 0 data bytes
        assertNull(reassembler.onFragment(new byte[]{1, 2, 2, 99})); // index >= total
        assertNull(reassembler.onFragment(new byte[]{1, 0, 0, 99})); // total == 0

        // Start 3 distinct partial frames -> capped at MAX_PARTIAL_FRAMES (2)
        assertNull(reassembler.onFragment(new byte[]{10, 0, 2, 1}));
        assertNull(reassembler.onFragment(new byte[]{11, 0, 2, 2}));
        assertNull(reassembler.onFragment(new byte[]{12, 0, 2, 3}));
        assertEquals(SpikeReassembler.MAX_PARTIAL_FRAMES, reassembler.partialCount());

        // Advance clock past timeout -> expired partials pruned
        clock.monoMs += 5_001L;
        assertEquals(0, reassembler.partialCount());
        assertTrue(reassembler.onFragment(new byte[]{13, 0, 1, 42}) != null);
    }
}
