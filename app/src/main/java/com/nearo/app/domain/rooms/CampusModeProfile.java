package com.nearo.app.domain.rooms;

import androidx.annotation.NonNull;

import java.util.Objects;

/**
 * Immutable opt-in Campus Mode discoverability profile with explicit duration and expiry
 * (ADR-0007). Off by default; never broadcasts permanent identity keys or contact lists.
 */
public final class CampusModeProfile {

    public enum Visibility {
        /** Standard Nearo privacy: opaque rotating ephemeral ID only. */
        ANONYMOUS_ONLY
    }

    public static final long MIN_DURATION_MS = 15L * 60_000L;
    public static final long DEFAULT_DURATION_MS = 60L * 60_000L;
    public static final long MAX_DURATION_MS = 240L * 60_000L;

    private final boolean active;
    @NonNull private final Visibility visibility;
    private final boolean allowTemporaryRequests;
    private final long startedAtMonoMs;
    private final long expiresAtMonoMs;

    private CampusModeProfile(
            boolean active,
            @NonNull Visibility visibility,
            boolean allowTemporaryRequests,
            long startedAtMonoMs,
            long expiresAtMonoMs) {
        this.active = active;
        this.visibility = Objects.requireNonNull(visibility);
        this.allowTemporaryRequests = allowTemporaryRequests;
        this.startedAtMonoMs = startedAtMonoMs;
        this.expiresAtMonoMs = expiresAtMonoMs;
    }

    @NonNull
    public static CampusModeProfile inactive() {
        return new CampusModeProfile(false, Visibility.ANONYMOUS_ONLY, false, 0L, 0L);
    }

    /**
     * Creates an active Campus Mode profile bounded to {@link #MIN_DURATION_MS}..{@link #MAX_DURATION_MS}.
     */
    @NonNull
    public static CampusModeProfile start(
            long nowMonoMs,
            long requestedDurationMs,
            boolean allowTemporaryRequests) {
        long clamped = Math.max(MIN_DURATION_MS, Math.min(MAX_DURATION_MS, requestedDurationMs));
        return new CampusModeProfile(
                true,
                Visibility.ANONYMOUS_ONLY,
                allowTemporaryRequests,
                nowMonoMs,
                nowMonoMs + clamped);
    }

    public boolean isActive() {
        return active;
    }

    public boolean isActiveAt(long nowMonoMs) {
        return active && nowMonoMs < expiresAtMonoMs;
    }

    public boolean isExpired(long nowMonoMs) {
        return active && nowMonoMs >= expiresAtMonoMs;
    }

    public long remainingMs(long nowMonoMs) {
        if (!active) {
            return 0L;
        }
        return Math.max(0L, expiresAtMonoMs - nowMonoMs);
    }

    @NonNull
    public Visibility getVisibility() {
        return visibility;
    }

    public boolean isAllowTemporaryRequests() {
        return allowTemporaryRequests;
    }

    public long getStartedAtMonoMs() {
        return startedAtMonoMs;
    }

    public long getExpiresAtMonoMs() {
        return expiresAtMonoMs;
    }
}
