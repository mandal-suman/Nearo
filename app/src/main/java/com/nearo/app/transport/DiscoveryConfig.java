package com.nearo.app.transport;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable configuration for a transport discovery session.
 */
public final class DiscoveryConfig {

    private final boolean scanEnabled;
    private final boolean advertiseEnabled;
    @NonNull private final byte[] ephemeralId;
    private final long sessionTimeoutMs;

    public DiscoveryConfig(
            boolean scanEnabled,
            boolean advertiseEnabled,
            @NonNull byte[] ephemeralId,
            long sessionTimeoutMs) {
        this.scanEnabled = scanEnabled;
        this.advertiseEnabled = advertiseEnabled;
        Objects.requireNonNull(ephemeralId, "ephemeralId must not be null");
        this.ephemeralId = Arrays.copyOf(ephemeralId, ephemeralId.length);
        this.sessionTimeoutMs = sessionTimeoutMs;
    }

    public boolean isScanEnabled() {
        return scanEnabled;
    }

    public boolean isAdvertiseEnabled() {
        return advertiseEnabled;
    }

    @NonNull
    public byte[] getEphemeralId() {
        return Arrays.copyOf(ephemeralId, ephemeralId.length);
    }

    public long getSessionTimeoutMs() {
        return sessionTimeoutMs;
    }
}
