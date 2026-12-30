package com.nearo.app.domain.rooms;

import androidx.annotation.NonNull;

import com.nearo.app.domain.discovery.ProximityBucket;

import java.util.Objects;

/**
 * Immutable opaque member entry inside a temporary {@link ProximityRoom} (ADR-0007).
 * Carries only an ephemeral ID and session-local label — never a permanent public key or profile.
 */
public final class RoomMember {

    public enum Role {
        CREATOR,
        MEMBER
    }

    @NonNull private final String ephemeralIdHex;
    @NonNull private final String opaqueLabel;
    @NonNull private final Role role;
    @NonNull private final ProximityBucket proximity;
    private final long joinedAtMonoMs;

    public RoomMember(
            @NonNull String ephemeralIdHex,
            @NonNull String opaqueLabel,
            @NonNull Role role,
            @NonNull ProximityBucket proximity,
            long joinedAtMonoMs) {
        this.ephemeralIdHex = Objects.requireNonNull(ephemeralIdHex);
        this.opaqueLabel = Objects.requireNonNull(opaqueLabel);
        this.role = Objects.requireNonNull(role);
        this.proximity = Objects.requireNonNull(proximity);
        this.joinedAtMonoMs = joinedAtMonoMs;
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
    public Role getRole() {
        return role;
    }

    @NonNull
    public ProximityBucket getProximity() {
        return proximity;
    }

    public long getJoinedAtMonoMs() {
        return joinedAtMonoMs;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RoomMember)) return false;
        RoomMember that = (RoomMember) o;
        return joinedAtMonoMs == that.joinedAtMonoMs
                && ephemeralIdHex.equals(that.ephemeralIdHex)
                && opaqueLabel.equals(that.opaqueLabel)
                && role == that.role
                && proximity == that.proximity;
    }

    @Override
    public int hashCode() {
        return Objects.hash(ephemeralIdHex, opaqueLabel, role, proximity, joinedAtMonoMs);
    }
}
