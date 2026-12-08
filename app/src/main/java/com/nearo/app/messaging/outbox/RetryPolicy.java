package com.nearo.app.messaging.outbox;

/**
 * Pure-Java exponential backoff and retry cap policy for persisted outbox delivery.
 */
public final class RetryPolicy {

    public static final int DEFAULT_MAX_RETRIES = 5;
    public static final long DEFAULT_BASE_DELAY_MS = 2_000L;
    public static final long DEFAULT_MAX_DELAY_MS = 60_000L;
    public static final long DEFAULT_ACK_TIMEOUT_MS = 15_000L;

    private final int maxRetries;
    private final long baseDelayMs;
    private final long maxDelayMs;
    private final long ackTimeoutMs;

    public RetryPolicy(
            int maxRetries,
            long baseDelayMs,
            long maxDelayMs,
            long ackTimeoutMs) {
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must be >= 0");
        }
        if (baseDelayMs < 0 || maxDelayMs < 0 || ackTimeoutMs < 0) {
            throw new IllegalArgumentException("delays must be >= 0");
        }
        this.maxRetries = maxRetries;
        this.baseDelayMs = baseDelayMs;
        this.maxDelayMs = Math.max(baseDelayMs, maxDelayMs);
        this.ackTimeoutMs = ackTimeoutMs;
    }

    public static RetryPolicy standard() {
        return new RetryPolicy(
                DEFAULT_MAX_RETRIES,
                DEFAULT_BASE_DELAY_MS,
                DEFAULT_MAX_DELAY_MS,
                DEFAULT_ACK_TIMEOUT_MS);
    }

    public static RetryPolicy noAutoRetry() {
        return new RetryPolicy(0, 0L, 0L, 0L);
    }

    public boolean isAutoRetryEnabled() {
        return maxRetries > 0;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public long getBaseDelayMs() {
        return baseDelayMs;
    }

    public long getMaxDelayMs() {
        return maxDelayMs;
    }

    public long getAckTimeoutMs() {
        return ackTimeoutMs;
    }

    public boolean canRetry(int currentRetryCount) {
        return currentRetryCount < maxRetries;
    }

    /**
     * Computes capped exponential backoff delay in milliseconds for zero-based {@code attemptIndex}.
     */
    public long delayForAttempt(int attemptIndex) {
        if (baseDelayMs == 0L) {
            return 0L;
        }
        int clampedShift = Math.max(0, Math.min(attemptIndex, 20));
        long factor = 1L << clampedShift;
        if (baseDelayMs > maxDelayMs / factor) {
            return maxDelayMs;
        }
        return Math.min(maxDelayMs, baseDelayMs * factor);
    }

    public long nextRetryAt(int currentRetryCount, long nowMs) {
        return nowMs + delayForAttempt(currentRetryCount);
    }

    public long ackDeadline(long nowMs) {
        return ackTimeoutMs > 0L ? nowMs + ackTimeoutMs : 0L;
    }
}
