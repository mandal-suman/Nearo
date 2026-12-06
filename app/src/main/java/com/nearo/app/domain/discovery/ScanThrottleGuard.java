package com.nearo.app.domain.discovery;

import androidx.annotation.NonNull;

import com.nearo.app.util.Clock;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

/**
 * Enforces Android's BLE scan-start throttle budget (typically max 5 scan starts per 30 s) so
 * user refresh actions never trigger silent OS scan throttling.
 */
public final class ScanThrottleGuard {

    public static final int DEFAULT_MAX_STARTS = 4;
    public static final long DEFAULT_WINDOW_MS = 30_000L;

    private final Clock clock;
    private final int maxStarts;
    private final long windowMs;
    private final Deque<Long> startTimestampsMs = new ArrayDeque<>();

    public ScanThrottleGuard(@NonNull Clock clock) {
        this(clock, DEFAULT_MAX_STARTS, DEFAULT_WINDOW_MS);
    }

    public ScanThrottleGuard(@NonNull Clock clock, int maxStarts, long windowMs) {
        this.clock = Objects.requireNonNull(clock);
        if (maxStarts < 1 || windowMs <= 0) {
            throw new IllegalArgumentException("Invalid throttle parameters");
        }
        this.maxStarts = maxStarts;
        this.windowMs = windowMs;
    }

    public synchronized boolean tryAcquire() {
        long now = clock.monotonicMillis();
        prune(now);
        if (startTimestampsMs.size() >= maxStarts) {
            return false;
        }
        startTimestampsMs.addLast(now);
        return true;
    }

    public synchronized int recentCount() {
        prune(clock.monotonicMillis());
        return startTimestampsMs.size();
    }

    public synchronized void reset() {
        startTimestampsMs.clear();
    }

    private void prune(long now) {
        while (!startTimestampsMs.isEmpty()) {
            Long oldest = startTimestampsMs.peekFirst();
            if (oldest != null && now - oldest >= windowMs) {
                startTimestampsMs.pollFirst();
            } else {
                break;
            }
        }
    }
}
