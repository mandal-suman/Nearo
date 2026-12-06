package com.nearo.app.transport;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable discovery sighting emitted by a {@link Transport}.
 */
public final class PeerSighting {

    @NonNull private final PeerHandle handle;
    @NonNull private final byte[] ephemeralId;
    private final int rssi;
    private final long seenAtMs;

    public PeerSighting(
            @NonNull PeerHandle handle,
            @NonNull byte[] ephemeralId,
            int rssi,
            long seenAtMs) {
        this.handle = Objects.requireNonNull(handle, "handle must not be null");
        Objects.requireNonNull(ephemeralId, "ephemeralId must not be null");
        this.ephemeralId = Arrays.copyOf(ephemeralId, ephemeralId.length);
        this.rssi = rssi;
        this.seenAtMs = seenAtMs;
    }

    @NonNull
    public PeerHandle getHandle() {
        return handle;
    }

    @NonNull
    public byte[] getEphemeralId() {
        return Arrays.copyOf(ephemeralId, ephemeralId.length);
    }

    public int getRssi() {
        return rssi;
    }

    public long getSeenAtMs() {
        return seenAtMs;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PeerSighting)) return false;
        PeerSighting that = (PeerSighting) o;
        return rssi == that.rssi
                && seenAtMs == that.seenAtMs
                && handle.equals(that.handle)
                && Arrays.equals(ephemeralId, that.ephemeralId);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(handle, rssi, seenAtMs);
        result = 31 * result + Arrays.hashCode(ephemeralId);
        return result;
    }
}
