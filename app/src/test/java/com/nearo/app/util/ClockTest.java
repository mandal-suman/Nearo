package com.nearo.app.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ClockTest {

    @Test
    public void systemClock_returnsPositiveCurrentTimeAndNonDecreasingMonotonicTime() {
        Clock clock = new SystemClock();

        long beforeWall = System.currentTimeMillis();
        long wall = clock.currentTimeMillis();
        long afterWall = System.currentTimeMillis();

        assertTrue(wall >= beforeWall);
        assertTrue(wall <= afterWall);

        long t1 = clock.monotonicMillis();
        long t2 = clock.monotonicMillis();
        assertTrue(t2 >= t1);
    }

    @Test
    public void injectableFakeClock_controlsTimeDeterministically() {
        final long[] fakeWall = {1_700_000_000_000L};
        final long[] fakeMonotonic = {1_000L};

        Clock fakeClock = new Clock() {
            @Override
            public long currentTimeMillis() {
                return fakeWall[0];
            }

            @Override
            public long monotonicMillis() {
                return fakeMonotonic[0];
            }
        };

        assertEquals(1_700_000_000_000L, fakeClock.currentTimeMillis());
        assertEquals(1_000L, fakeClock.monotonicMillis());

        fakeWall[0] += 5_000L;
        fakeMonotonic[0] += 5_000L;

        assertEquals(1_700_000_005_000L, fakeClock.currentTimeMillis());
        assertEquals(6_000L, fakeClock.monotonicMillis());
    }
}
