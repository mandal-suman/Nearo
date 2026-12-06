package com.nearo.app.util;

/**
 * Injectable time source so timeouts, TTLs, and retry backoff are deterministic in unit tests.
 */
public interface Clock {

    /**
     * Current wall-clock time in Unix epoch milliseconds.
     */
    long currentTimeMillis();

    /**
     * Monotonic time in milliseconds for measuring elapsed durations without wall-clock jumps.
     */
    long monotonicMillis();
}
