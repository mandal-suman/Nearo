package com.nearo.app.domain.connections;

import androidx.annotation.NonNull;

import com.nearo.app.util.Clock;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Enforces per-peer connection-request rate limits and post-rejection cooldowns ({@code project.md}
 * §5A.C, §8.6).
 */
public final class RequestRateLimiter {

    public static final int DEFAULT_MAX_REQUESTS = 3;
    public static final long DEFAULT_WINDOW_MS = 10 * 60_000L;
    public static final long DEFAULT_REJECT_COOLDOWN_MS = 60_000L;

    private final Clock clock;
    private final int maxRequests;
    private final long windowMs;
    private final long rejectCooldownMs;

    private final Map<String, Deque<Long>> requestHistory = new HashMap<>();
    private final Map<String, Long> cooldownUntilMonoMs = new HashMap<>();

    public RequestRateLimiter(@NonNull Clock clock) {
        this(clock, DEFAULT_MAX_REQUESTS, DEFAULT_WINDOW_MS, DEFAULT_REJECT_COOLDOWN_MS);
    }

    public RequestRateLimiter(
            @NonNull Clock clock,
            int maxRequests,
            long windowMs,
            long rejectCooldownMs) {
        this.clock = Objects.requireNonNull(clock);
        if (maxRequests < 1 || windowMs <= 0 || rejectCooldownMs < 0) {
            throw new IllegalArgumentException("Invalid rate-limiter configuration");
        }
        this.maxRequests = maxRequests;
        this.windowMs = windowMs;
        this.rejectCooldownMs = rejectCooldownMs;
    }

    /**
     * Checks and records a connection request attempt for {@code peerKey}.
     *
     * @return {@code true} if allowed, {@code false} if rate-limited or in cooldown.
     */
    public synchronized boolean tryAcquire(@NonNull String peerKey) {
        Objects.requireNonNull(peerKey);
        long now = clock.monotonicMillis();
        Long blockedUntil = cooldownUntilMonoMs.get(peerKey);
        if (blockedUntil != null && now < blockedUntil) {
            return false;
        }
        cooldownUntilMonoMs.remove(peerKey);

        Deque<Long> history = requestHistory.computeIfAbsent(peerKey, k -> new ArrayDeque<>());
        while (!history.isEmpty()) {
            Long oldest = history.peekFirst();
            if (oldest != null && now - oldest >= windowMs) {
                history.pollFirst();
            } else {
                break;
            }
        }
        if (history.size() >= maxRequests) {
            return false;
        }
        history.addLast(now);
        return true;
    }

    /**
     * Applies a cooldown window after a peer rejects a request.
     */
    public synchronized void recordRejection(@NonNull String peerKey) {
        Objects.requireNonNull(peerKey);
        if (rejectCooldownMs > 0) {
            cooldownUntilMonoMs.put(peerKey, clock.monotonicMillis() + rejectCooldownMs);
        }
    }

    public synchronized void clear() {
        requestHistory.clear();
        cooldownUntilMonoMs.clear();
    }
}
