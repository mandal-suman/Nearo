package com.nearo.app.domain.rooms;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.domain.discovery.EphemeralIdGenerator;
import com.nearo.app.domain.discovery.ProximityBucket;
import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Hex;
import com.nearo.app.util.Outcome;
import com.nearo.app.util.Sanitizer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pure-Java in-memory lifecycle manager for Campus Mode and temporary proximity rooms (ADR-0007).
 *
 * <p>Enforces bounded capacities, sanitized titles, explicit creator approval before admission,
 * opaque ephemeral member labels (never permanent identity keys), and predictable monotonic TTL
 * expiration. Designed for single-thread execution on {@code nearo-msg}.
 */
public final class RoomManager {

    public static final int MAX_ACTIVE_ROOMS = 4;
    public static final int MAX_MEMBERS_PER_ROOM = 24;
    public static final int MAX_PENDING_PER_ROOM = 16;
    public static final int MAX_TITLE_CHARS = 32;
    public static final long MIN_ROOM_TTL_MS = 15L * 60_000L;
    public static final long DEFAULT_ROOM_TTL_MS = 60L * 60_000L;
    public static final long MAX_ROOM_TTL_MS = 240L * 60_000L;

    private static final class MutableRoom {
        final String roomIdHex;
        final String title;
        final String creatorEphemeralIdHex;
        final long createdAtMonoMs;
        final long expiresAtMonoMs;
        ProximityRoom.Status status = ProximityRoom.Status.ACTIVE;
        final Map<String, RoomMember> members = new LinkedHashMap<>();
        final Map<String, RoomMember> pending = new LinkedHashMap<>();
        int nextMemberNumber = 1;

        MutableRoom(
                String roomIdHex,
                String title,
                String creatorEphemeralIdHex,
                long createdAtMonoMs,
                long expiresAtMonoMs) {
            this.roomIdHex = roomIdHex;
            this.title = title;
            this.creatorEphemeralIdHex = creatorEphemeralIdHex;
            this.createdAtMonoMs = createdAtMonoMs;
            this.expiresAtMonoMs = expiresAtMonoMs;
            this.members.put(
                    creatorEphemeralIdHex,
                    new RoomMember(
                            creatorEphemeralIdHex,
                            "Host",
                            RoomMember.Role.CREATOR,
                            ProximityBucket.NEAR,
                            createdAtMonoMs));
        }

        ProximityRoom snapshot() {
            return new ProximityRoom(
                    roomIdHex,
                    title,
                    creatorEphemeralIdHex,
                    status,
                    new ArrayList<>(members.values()),
                    new ArrayList<>(pending.values()),
                    createdAtMonoMs,
                    expiresAtMonoMs);
        }
    }

    private final Clock clock;
    private final EphemeralIdGenerator idGenerator;
    private final Map<String, MutableRoom> rooms = new LinkedHashMap<>();
    @NonNull private CampusModeProfile campusMode = CampusModeProfile.inactive();

    public RoomManager(@NonNull Clock clock, @NonNull EphemeralIdGenerator idGenerator) {
        this.clock = Objects.requireNonNull(clock);
        this.idGenerator = Objects.requireNonNull(idGenerator);
    }

    @NonNull
    public CampusModeProfile startCampusMode(long requestedDurationMs, boolean allowTemporaryRequests) {
        campusMode = CampusModeProfile.start(
                clock.monotonicMillis(), requestedDurationMs, allowTemporaryRequests);
        return campusMode;
    }

    @NonNull
    public CampusModeProfile stopCampusMode() {
        campusMode = CampusModeProfile.inactive();
        return campusMode;
    }

    @NonNull
    public CampusModeProfile getCampusMode() {
        if (campusMode.isExpired(clock.monotonicMillis())) {
            campusMode = CampusModeProfile.inactive();
        }
        return campusMode;
    }

    /**
     * Creates a new temporary proximity room owned by {@code creatorEphemeralId}.
     */
    @NonNull
    public Outcome<ProximityRoom> createRoom(
            @Nullable String rawTitle,
            @NonNull byte[] creatorEphemeralId,
            long requestedTtlMs) {
        pruneExpired();
        if (creatorEphemeralId.length != ProtocolConstants.EPHEMERAL_ID_BYTES) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "invalid_ephemeral_id");
        }
        String title = Sanitizer.sanitize(rawTitle, MAX_TITLE_CHARS, false);
        if (title.isEmpty()) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "empty_room_title");
        }
        if (countActiveRooms() >= MAX_ACTIVE_ROOMS) {
            return Outcome.failure(ErrorCode.RATE_LIMITED, "max_active_rooms_reached");
        }

        byte[] roomIdBytes = idGenerator.nextId();
        if (roomIdBytes.length != ProtocolConstants.EPHEMERAL_ID_BYTES) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "invalid_room_id");
        }
        String roomIdHex = Hex.encode(roomIdBytes);
        if (rooms.containsKey(roomIdHex)) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "room_id_collision");
        }

        long now = clock.monotonicMillis();
        long clampedTtl = Math.max(MIN_ROOM_TTL_MS, Math.min(MAX_ROOM_TTL_MS, requestedTtlMs));
        MutableRoom room = new MutableRoom(
                roomIdHex, title, Hex.encode(creatorEphemeralId), now, now + clampedTtl);
        rooms.put(roomIdHex, room);
        return Outcome.success(room.snapshot());
    }

    /**
     * Records a pending join request from an anonymous nearby peer identified only by ephemeral ID.
     */
    @NonNull
    public Outcome<ProximityRoom> requestJoin(
            @NonNull String roomIdHex,
            @NonNull byte[] requesterEphemeralId,
            @NonNull ProximityBucket proximity) {
        pruneExpired();
        MutableRoom room = activeRoomOrNull(roomIdHex);
        if (room == null) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "room_not_active");
        }
        if (requesterEphemeralId.length != ProtocolConstants.EPHEMERAL_ID_BYTES) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "invalid_ephemeral_id");
        }
        String key = Hex.encode(requesterEphemeralId);
        if (room.members.containsKey(key) || room.pending.containsKey(key)) {
            return Outcome.success(room.snapshot());
        }
        if (room.members.size() >= MAX_MEMBERS_PER_ROOM) {
            return Outcome.failure(ErrorCode.RATE_LIMITED, "room_full");
        }
        if (room.pending.size() >= MAX_PENDING_PER_ROOM) {
            return Outcome.failure(ErrorCode.RATE_LIMITED, "room_pending_queue_full");
        }

        int num = room.nextMemberNumber++;
        room.pending.put(
                key,
                new RoomMember(
                        key,
                        "Nearby user #" + num,
                        RoomMember.Role.MEMBER,
                        Objects.requireNonNull(proximity),
                        clock.monotonicMillis()));
        return Outcome.success(room.snapshot());
    }

    /**
     * Approves a pending join request, moving the peer into active room membership.
     */
    @NonNull
    public Outcome<ProximityRoom> approveJoin(
            @NonNull String roomIdHex,
            @NonNull String actorEphemeralIdHex,
            @NonNull String requesterEphemeralIdHex) {
        pruneExpired();
        MutableRoom room = activeRoomOrNull(roomIdHex);
        if (room == null) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "room_not_active");
        }
        if (!room.creatorEphemeralIdHex.equals(actorEphemeralIdHex)) {
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "only_creator_can_approve");
        }
        RoomMember pending = room.pending.get(requesterEphemeralIdHex);
        if (pending == null) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "request_not_found");
        }
        if (room.members.size() >= MAX_MEMBERS_PER_ROOM) {
            return Outcome.failure(ErrorCode.RATE_LIMITED, "room_full");
        }
        room.pending.remove(requesterEphemeralIdHex);
        room.members.put(
                requesterEphemeralIdHex,
                new RoomMember(
                        pending.getEphemeralIdHex(),
                        pending.getOpaqueLabel(),
                        RoomMember.Role.MEMBER,
                        pending.getProximity(),
                        clock.monotonicMillis()));
        return Outcome.success(room.snapshot());
    }

    @NonNull
    public Outcome<ProximityRoom> rejectJoin(
            @NonNull String roomIdHex,
            @NonNull String actorEphemeralIdHex,
            @NonNull String requesterEphemeralIdHex) {
        pruneExpired();
        MutableRoom room = activeRoomOrNull(roomIdHex);
        if (room == null) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "room_not_active");
        }
        if (!room.creatorEphemeralIdHex.equals(actorEphemeralIdHex)) {
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "only_creator_can_reject");
        }
        if (room.pending.remove(requesterEphemeralIdHex) == null) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "request_not_found");
        }
        return Outcome.success(room.snapshot());
    }

    /**
     * Removes a member from an active room. Only the creator may remove another member;
     * the creator leaving closes the room.
     */
    @NonNull
    public Outcome<ProximityRoom> leaveRoom(
            @NonNull String roomIdHex,
            @NonNull String memberEphemeralIdHex) {
        pruneExpired();
        MutableRoom room = activeRoomOrNull(roomIdHex);
        if (room == null) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "room_not_active");
        }
        if (room.creatorEphemeralIdHex.equals(memberEphemeralIdHex)) {
            return closeRoom(roomIdHex, memberEphemeralIdHex);
        }
        room.pending.remove(memberEphemeralIdHex);
        if (room.members.remove(memberEphemeralIdHex) == null) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "member_not_found");
        }
        return Outcome.success(room.snapshot());
    }

    @NonNull
    public Outcome<ProximityRoom> removeMember(
            @NonNull String roomIdHex,
            @NonNull String actorEphemeralIdHex,
            @NonNull String targetEphemeralIdHex) {
        pruneExpired();
        MutableRoom room = activeRoomOrNull(roomIdHex);
        if (room == null) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "room_not_active");
        }
        if (!room.creatorEphemeralIdHex.equals(actorEphemeralIdHex)) {
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "only_creator_can_remove");
        }
        if (room.creatorEphemeralIdHex.equals(targetEphemeralIdHex)) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "cannot_remove_creator");
        }
        if (room.members.remove(targetEphemeralIdHex) == null) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "member_not_found");
        }
        return Outcome.success(room.snapshot());
    }

    @NonNull
    public Outcome<ProximityRoom> closeRoom(
            @NonNull String roomIdHex,
            @NonNull String actorEphemeralIdHex) {
        pruneExpired();
        MutableRoom room = activeRoomOrNull(roomIdHex);
        if (room == null) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "room_not_active");
        }
        if (!room.creatorEphemeralIdHex.equals(actorEphemeralIdHex)) {
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "only_creator_can_close");
        }
        room.status = ProximityRoom.Status.CLOSED;
        room.members.clear();
        room.pending.clear();
        ProximityRoom snap = room.snapshot();
        rooms.remove(roomIdHex);
        return Outcome.success(snap);
    }

    /**
     * Updates coarse RSSI-derived proximity estimate for an existing member or pending requester.
     */
    public boolean updateProximity(
            @NonNull String roomIdHex,
            @NonNull String ephemeralIdHex,
            @NonNull ProximityBucket proximity) {
        pruneExpired();
        MutableRoom room = activeRoomOrNull(roomIdHex);
        if (room == null) {
            return false;
        }
        Objects.requireNonNull(proximity);
        RoomMember member = room.members.get(ephemeralIdHex);
        if (member != null && member.getProximity() != proximity) {
            room.members.put(
                    ephemeralIdHex,
                    new RoomMember(
                            member.getEphemeralIdHex(),
                            member.getOpaqueLabel(),
                            member.getRole(),
                            proximity,
                            member.getJoinedAtMonoMs()));
            return true;
        }
        RoomMember pending = room.pending.get(ephemeralIdHex);
        if (pending != null && pending.getProximity() != proximity) {
            room.pending.put(
                    ephemeralIdHex,
                    new RoomMember(
                            pending.getEphemeralIdHex(),
                            pending.getOpaqueLabel(),
                            pending.getRole(),
                            proximity,
                            pending.getJoinedAtMonoMs()));
            return true;
        }
        return false;
    }

    /**
     * Removes any rooms past their monotonic expiry deadline and clears Campus Mode if expired.
     */
    public int pruneExpired() {
        long now = clock.monotonicMillis();
        if (campusMode.isExpired(now)) {
            campusMode = CampusModeProfile.inactive();
        }
        int removed = 0;
        var it = rooms.entrySet().iterator();
        while (it.hasNext()) {
            MutableRoom room = it.next().getValue();
            if (room.status != ProximityRoom.Status.ACTIVE || now >= room.expiresAtMonoMs) {
                room.status = ProximityRoom.Status.EXPIRED;
                room.members.clear();
                room.pending.clear();
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    @NonNull
    public List<ProximityRoom> listActiveRooms() {
        pruneExpired();
        List<ProximityRoom> out = new ArrayList<>(rooms.size());
        for (MutableRoom room : rooms.values()) {
            out.add(room.snapshot());
        }
        return Collections.unmodifiableList(out);
    }

    @Nullable
    public ProximityRoom getRoom(@NonNull String roomIdHex) {
        pruneExpired();
        MutableRoom room = rooms.get(roomIdHex);
        return room != null ? room.snapshot() : null;
    }

    public void clearAll() {
        for (MutableRoom room : rooms.values()) {
            room.members.clear();
            room.pending.clear();
        }
        rooms.clear();
        campusMode = CampusModeProfile.inactive();
    }

    private int countActiveRooms() {
        int count = 0;
        for (MutableRoom room : rooms.values()) {
            if (room.status == ProximityRoom.Status.ACTIVE) {
                count++;
            }
        }
        return count;
    }

    @Nullable
    private MutableRoom activeRoomOrNull(@NonNull String roomIdHex) {
        MutableRoom room = rooms.get(roomIdHex);
        if (room == null || room.status != ProximityRoom.Status.ACTIVE) {
            return null;
        }
        return room;
    }
}
