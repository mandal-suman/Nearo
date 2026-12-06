package com.nearo.app.domain.discovery;

import com.nearo.app.transport.PeerHandle;
import com.nearo.app.transport.PeerSighting;
import com.nearo.app.util.Clock;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SightingAggregatorTest {

    private static final class FakeClock implements Clock {
        long wallMs = 1_000_000L;
        long monoMs = 10_000L;

        @Override
        public long currentTimeMillis() {
            return wallMs;
        }

        @Override
        public long monotonicMillis() {
            return monoMs;
        }

        void advance(long ms) {
            wallMs += ms;
            monoMs += ms;
        }
    }

    private static byte[] id(int seed) {
        return new byte[]{(byte) seed, 2, 3, 4, 5, 6, 7, 8};
    }

    @Test
    public void rssiSmoothingAndProximityBuckets_behaveDeterministically() {
        FakeClock clock = new FakeClock();
        SightingAggregator aggregator = new SightingAggregator(clock);

        byte[] peerId = id(1);
        // Initial sighting in FAR (-85 dBm)
        assertTrue(aggregator.onSighting(new PeerSighting(new PeerHandle("p1"), peerId, -85, clock.wallMs)));
        assertEquals(ProximityBucket.FAR, aggregator.snapshot().get(0).getProximity());

        // Single strong spike (-50) averages with -85 -> -67.5 (MEDIUM)
        clock.advance(600);
        assertTrue(aggregator.onSighting(new PeerSighting(new PeerHandle("p1"), peerId, -50, clock.wallMs)));
        assertEquals(ProximityBucket.MEDIUM, aggregator.snapshot().get(0).getProximity());

        // Subsequent strong readings push average >= -60 (NEAR)
        for (int i = 0; i < 4; i++) {
            clock.advance(600);
            aggregator.onSighting(new PeerSighting(new PeerHandle("p1"), peerId, -50, clock.wallMs));
        }
        assertEquals(ProximityBucket.NEAR, aggregator.snapshot().get(0).getProximity());
        assertEquals("Nearby user #1", aggregator.snapshot().get(0).getOpaqueLabel());
    }

    @Test
    public void ttlExpiryListCapRateLimitAndMalformed_areEnforced() {
        FakeClock clock = new FakeClock();
        SightingAggregator aggregator = new SightingAggregator(clock, 30_000L, 3, 500L, 5);

        // Malformed ID length & invalid RSSI dropped
        assertFalse(aggregator.onSighting(new PeerSighting(new PeerHandle("bad1"), new byte[]{1, 2}, -50, clock.wallMs)));
        assertFalse(aggregator.onSighting(new PeerSighting(new PeerHandle("bad2"), id(9), 40, clock.wallMs)));

        // Add 3 peers (cap = 3)
        assertTrue(aggregator.onSighting(new PeerSighting(new PeerHandle("p1"), id(1), -55, clock.wallMs)));
        assertTrue(aggregator.onSighting(new PeerSighting(new PeerHandle("p2"), id(2), -70, clock.wallMs)));
        assertTrue(aggregator.onSighting(new PeerSighting(new PeerHandle("p3"), id(3), -85, clock.wallMs)));
        // 4th peer beyond cap dropped
        assertFalse(aggregator.onSighting(new PeerSighting(new PeerHandle("p4"), id(4), -50, clock.wallMs)));
        assertEquals(3, aggregator.snapshot().size());

        // Per-ID rate limit (<500ms) drops rapid updates
        clock.advance(100);
        assertFalse(aggregator.onSighting(new PeerSighting(new PeerHandle("p1"), id(1), -90, clock.wallMs)));

        // Advance past 30s TTL -> all expire
        clock.advance(30_001L);
        assertTrue(aggregator.pruneExpired());
        List<NearbyPeer> afterExpiry = aggregator.snapshot();
        assertTrue(afterExpiry.isEmpty());
    }
}
