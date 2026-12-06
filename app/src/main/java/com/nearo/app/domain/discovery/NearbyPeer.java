package com.nearo.app.domain.discovery;

import androidx.annotation.NonNull;

import com.nearo.app.transport.PeerHandle;

import java.util.Objects;

/**
 * Immutable in-memory discovery entry exposed to UI.
 * Never persisted and never carries profile data, device names, or MAC addresses.
 */
public final class NearbyPeer {

    @NonNull private final PeerHandle handle;
    @NonNull private final String ephemeralIdHex;
    @NonNull private final String opaqueLabel;
    @NonNull private final ProximityBucket proximity;
    private final long firstSeenAtMs;
    private final long lastSeenAtMs;

    public NearbyPeer(
            @NonNull PeerHandle handle,
            @NonNull String ephemeralIdHex,
            @NonNull String opaqueLabel,
            @NonNull ProximityBucket proximity,
            long firstSeenAtMs,
            long lastSeenAtMs) {
        this.handle = Objects.requireNonNull(handle);
        this.ephemeralIdHex = Objects.requireNonNull(ephemeralIdHex);
        this.opaqueLabel = Objects.requireNonNull(opaqueLabel);
        this.proximity = Objects.requireNonNull(proximity);
        this.firstSeenAtMs = firstSeenAtMs;
        this.lastSeenAtMs = lastSeenAtMs;
    }

    @NonNull
    public PeerHandle getHandle() {
        return handle;
    }

    @NonNull
    public String getEphemeralIdHex() {
        return ephemeralIdHex;
    }

    @NonNull
    public String getOpaqueLabel() {
        return opaqueLabel;
    }

    @NonNull
    public ProximityBucket getProximity() {
        return proximity;
    }

    public long getFirstSeenAtMs() {
        return firstSeenAtMs;
    }

    public long getLastSeenAtMs() {
        return lastSeenAtMs;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof NearbyPeer)) return false;
        NearbyPeer that = (NearbyPeer) o;
        return firstSeenAtMs == that.firstSeenAtMs
                && lastSeenAtMs == that.lastSeenAtMs
                && handle.equals(that.handle)
                && ephemeralIdHex.equals(that.ephemeralIdHex)
                && opaqueLabel.equals(that.opaqueLabel)
                && proximity == that.proximity;
    }

    @Override
    public int hashCode() {
        return Objects.hash(handle, ephemeralIdHex, opaqueLabel, proximity, firstSeenAtMs, lastSeenAtMs);
    }
}
