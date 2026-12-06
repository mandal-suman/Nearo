package com.nearo.app.domain.connections;

import com.nearo.app.util.Clock;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RequestRateLimiterTest {

    private static final class FakeClock implements Clock {
        long monoMs = 1_000L;

        @Override
        public long currentTimeMillis() {
            return monoMs;
        }

        @Override
        public long monotonicMillis() {
            return monoMs;
        }
    }

    @Test
    public void rateLimitAndRejectionCooldown_enforceWindowAndRecover() {
        FakeClock clock = new FakeClock();
        RequestRateLimiter limiter = new RequestRateLimiter(clock, 3, 600_000L, 60_000L);

        assertTrue(limiter.tryAcquire("peer-1"));
        assertTrue(limiter.tryAcquire("peer-1"));
        assertTrue(limiter.tryAcquire("peer-1"));
        assertFalse(limiter.tryAcquire("peer-1"));

        clock.monoMs += 600_001L;
        assertTrue(limiter.tryAcquire("peer-1"));

        limiter.recordRejection("peer-1");
        assertFalse(limiter.tryAcquire("peer-1"));
        clock.monoMs += 60_001L;
        assertTrue(limiter.tryAcquire("peer-1"));
    }
}
