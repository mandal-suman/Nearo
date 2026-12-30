package com.nearo.app.domain.rooms;

import androidx.annotation.NonNull;

import java.util.List;
import java.util.Objects;

/**
 * Immutable snapshot of a temporary local proximity room (ADR-0007).
 *
 * <p>Rooms are strictly ephemeral, in-memory, capacity-bounded, and time-limited. Proximity
 * buckets attached to members are coarse RSSI estimates only — never distance measurements.
 */
public final class ProximityRoom {

    public enum Status {
        ACTIVE,
        LEFT,
        CLOSED,
        EXPIRED
    }

    @NonNull private final String roomIdHex;
    @NonNull private final String title;
    @NonNull private final String creatorEphemeralIdHex;
    @NonNull private final Status status;
    @NonNull private final List<RoomMember> members;
    @NonNull private final List<RoomMember> pendingRequests;
    private final long createdAtMonoMs;
    private final long expiresAtMonoMs;

    public ProximityRoom(
            @NonNull String roomIdHex,
            @NonNull String title,
            @NonNull String creatorEphemeralIdHex,
            @NonNull Status status,
            @NonNull List<RoomMember> members,
            @NonNull List<RoomMember> pendingRequests,
            long createdAtMonoMs,
            long expiresAtMonoMs) {
        this.roomIdHex = Objects.requireNonNull(roomIdHex);
        this.title = Objects.requireNonNull(title);
        this.creatorEphemeralIdHex = Objects.requireNonNull(creatorEphemeralIdHex);
        this.status = Objects.requireNonNull(status);
        this.members = List.copyOf(Objects.requireNonNull(members));
        this.pendingRequests = List.copyOf(Objects.requireNonNull(pendingRequests));
        this.createdAtMonoMs = createdAtMonoMs;
        this.expiresAtMonoMs = expiresAtMonoMs;
    }

    @NonNull
    public String getRoomIdHex() {
        return roomIdHex;
    }

    @NonNull
    public String getTitle() {
        return title;
    }

    @NonNull
    public String getCreatorEphemeralIdHex() {
        return creatorEphemeralIdHex;
    }

    @NonNull
    public Status getStatus() {
        return status;
    }

    @NonNull
    public List<RoomMember> getMembers() {
        return members;
    }

    @NonNull
    public List<RoomMember> getPendingRequests() {
        return pendingRequests;
    }

    public long getCreatedAtMonoMs() {
        return createdAtMonoMs;
    }

    public long getExpiresAtMonoMs() {
        return expiresAtMonoMs;
    }

    public long remainingMs(long nowMonoMs) {
        if (status != Status.ACTIVE) {
            return 0L;
        }
        return Math.max(0L, expiresAtMonoMs - nowMonoMs);
    }
}
