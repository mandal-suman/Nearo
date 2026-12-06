package com.nearo.app.domain.discovery;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.util.ErrorCode;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable snapshot of the active discovery session state for UI rendering.
 */
public final class DiscoverySessionState {

    public enum Status {
        INITIAL,
        DISCOVERING,
        PAUSED,
        BLUETOOTH_DISABLED,
        PERMISSION_DENIED,
        BLE_UNSUPPORTED,
        FAILED
    }

    @NonNull private final Status status;
    private final boolean discoverable;
    private final boolean advertisingSupported;
    private final long sessionRemainingMs;
    private final boolean refreshing;
    @NonNull private final List<NearbyPeer> peers;
    @Nullable private final ErrorCode error;

    public DiscoverySessionState(
            @NonNull Status status,
            boolean discoverable,
            boolean advertisingSupported,
            long sessionRemainingMs,
            boolean refreshing,
            @NonNull List<NearbyPeer> peers,
            @Nullable ErrorCode error) {
        this.status = Objects.requireNonNull(status);
        this.discoverable = discoverable;
        this.advertisingSupported = advertisingSupported;
        this.sessionRemainingMs = Math.max(0L, sessionRemainingMs);
        this.refreshing = refreshing;
        this.peers = Collections.unmodifiableList(peers);
        this.error = error;
    }

    @NonNull
    public static DiscoverySessionState initial(boolean discoverable, boolean advertisingSupported) {
        return new DiscoverySessionState(
                Status.INITIAL,
                discoverable,
                advertisingSupported,
                0L,
                false,
                Collections.emptyList(),
                null);
    }

    @NonNull
    public Status getStatus() {
        return status;
    }

    public boolean isDiscoverable() {
        return discoverable;
    }

    public boolean isAdvertisingSupported() {
        return advertisingSupported;
    }

    public long getSessionRemainingMs() {
        return sessionRemainingMs;
    }

    public boolean isRefreshing() {
        return refreshing;
    }

    @NonNull
    public List<NearbyPeer> getPeers() {
        return peers;
    }

    @Nullable
    public ErrorCode getError() {
        return error;
    }
}
