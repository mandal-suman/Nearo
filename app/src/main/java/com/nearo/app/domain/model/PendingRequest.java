package com.nearo.app.domain.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.domain.discovery.ProximityBucket;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerHandle;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable in-memory pending connection request (incoming or outgoing).
 * Holds no profile data (name, avatar, bio) until accepted ({@code project.md} §8.3).
 */
public final class PendingRequest {

    public enum Direction {
        INCOMING,
        OUTGOING
    }

    @NonNull private final String requestIdHex;
    @NonNull private final Direction direction;
    @NonNull private final PeerHandle peerHandle;
    @Nullable private final LinkId linkId;
    @Nullable private final byte[] peerPublicKey;
    @Nullable private final String safetyNumber;
    @NonNull private final String opaqueLabel;
    @NonNull private final ProximityBucket proximity;
    private final long createdAtMs;

    public PendingRequest(
            @NonNull String requestIdHex,
            @NonNull Direction direction,
            @NonNull PeerHandle peerHandle,
            @Nullable LinkId linkId,
            @Nullable byte[] peerPublicKey,
            @Nullable String safetyNumber,
            @NonNull String opaqueLabel,
            @NonNull ProximityBucket proximity,
            long createdAtMs) {
        this.requestIdHex = Objects.requireNonNull(requestIdHex);
        this.direction = Objects.requireNonNull(direction);
        this.peerHandle = Objects.requireNonNull(peerHandle);
        this.linkId = linkId;
        this.peerPublicKey = peerPublicKey == null
                ? null
                : Arrays.copyOf(peerPublicKey, peerPublicKey.length);
        this.safetyNumber = safetyNumber;
        this.opaqueLabel = Objects.requireNonNull(opaqueLabel);
        this.proximity = Objects.requireNonNull(proximity);
        this.createdAtMs = createdAtMs;
    }

    @NonNull
    public String getRequestIdHex() {
        return requestIdHex;
    }

    @NonNull
    public Direction getDirection() {
        return direction;
    }

    @NonNull
    public PeerHandle getPeerHandle() {
        return peerHandle;
    }

    @Nullable
    public LinkId getLinkId() {
        return linkId;
    }

    @Nullable
    public byte[] getPeerPublicKey() {
        return peerPublicKey == null
                ? null
                : Arrays.copyOf(peerPublicKey, peerPublicKey.length);
    }

    @Nullable
    public String getSafetyNumber() {
        return safetyNumber;
    }

    @NonNull
    public String getOpaqueLabel() {
        return opaqueLabel;
    }

    @NonNull
    public ProximityBucket getProximity() {
        return proximity;
    }

    public long getCreatedAtMs() {
        return createdAtMs;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PendingRequest)) return false;
        PendingRequest that = (PendingRequest) o;
        return createdAtMs == that.createdAtMs
                && requestIdHex.equals(that.requestIdHex)
                && direction == that.direction
                && peerHandle.equals(that.peerHandle)
                && Objects.equals(linkId, that.linkId)
                && Arrays.equals(peerPublicKey, that.peerPublicKey)
                && Objects.equals(safetyNumber, that.safetyNumber)
                && opaqueLabel.equals(that.opaqueLabel)
                && proximity == that.proximity;
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(
                requestIdHex, direction, peerHandle, linkId, safetyNumber, opaqueLabel, proximity, createdAtMs);
        result = 31 * result + Arrays.hashCode(peerPublicKey);
        return result;
    }
}
