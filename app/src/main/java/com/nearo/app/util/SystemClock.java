package com.nearo.app.util;

/**
 * Production {@link Clock} backed by standard JVM wall-clock and monotonic time sources.
 */
public final class SystemClock implements Clock {

    private static final long NANOS_PER_MILLI = 1_000_000L;

    @Override
    public long currentTimeMillis() {
        return System.currentTimeMillis();
    }

    @Override
    public long monotonicMillis() {
        return System.nanoTime() / NANOS_PER_MILLI;
    }
}
