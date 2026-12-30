package com.nearo.app.domain.rooms;

import com.nearo.app.domain.discovery.EphemeralIdGenerator;
import com.nearo.app.domain.discovery.ProximityBucket;
import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Hex;
import com.nearo.app.util.Outcome;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RoomManagerTest {

    private static final class FakeClock implements Clock {
        long monoMs = 1_000L;
        long wallMs = 1_700_000_000_000L;

        @Override
        public long currentTimeMillis() {
            return wallMs;
        }

        @Override
        public long monotonicMillis() {
            return monoMs;
        }

        void advanceMs(long delta) {
            monoMs += delta;
            wallMs += delta;
        }
    }

    private static final class SequentialIdGen implements EphemeralIdGenerator {
        private int next = 1;

        @Override
        public byte[] nextId() {
            byte[] out = new byte[ProtocolConstants.EPHEMERAL_ID_BYTES];
            int v = next++;
            out[4] = (byte) ((v >>> 24) & 0xFF);
            out[5] = (byte) ((v >>> 16) & 0xFF);
            out[6] = (byte) ((v >>> 8) & 0xFF);
            out[7] = (byte) (v & 0xFF);
            return out;
        }
    }

    private static byte[] eph(int id) {
        byte[] out = new byte[ProtocolConstants.EPHEMERAL_ID_BYTES];
        out[6] = (byte) ((id >>> 8) & 0xFF);
        out[7] = (byte) (id & 0xFF);
        return out;
    }

    @Test
    public void campusModeBoundsAndExpiresCleanly() {
        FakeClock clock = new FakeClock();
        RoomManager manager = new RoomManager(clock, new SequentialIdGen());

        assertFalse(manager.getCampusMode().isActive());

        // Below min clamps to MIN_DURATION_MS
        CampusModeProfile shortReq = manager.startCampusMode(1_000L, true);
        assertTrue(shortReq.isActiveAt(clock.monoMs));
        assertEquals(CampusModeProfile.MIN_DURATION_MS, shortReq.remainingMs(clock.monoMs));
        assertEquals(CampusModeProfile.Visibility.ANONYMOUS_ONLY, shortReq.getVisibility());

        // Above max clamps to MAX_DURATION_MS
        CampusModeProfile longReq = manager.startCampusMode(999L * 60_000L, false);
        assertEquals(CampusModeProfile.MAX_DURATION_MS, longReq.remainingMs(clock.monoMs));

        clock.advanceMs(CampusModeProfile.MAX_DURATION_MS);
        assertFalse(manager.getCampusMode().isActive());
        assertEquals(0L, manager.getCampusMode().remainingMs(clock.monoMs));
    }

    @Test
    public void roomLifecycleEnforcesConsentSanitizationAndPrivacy() {
        FakeClock clock = new FakeClock();
        RoomManager manager = new RoomManager(clock, new SequentialIdGen());
        byte[] host = eph(100);
        byte[] alice = eph(101);
        byte[] bob = eph(102);

        // Empty or control-only title rejected
        assertEquals(ErrorCode.INVALID_INPUT,
                manager.createRoom("\u202E\n\t   ", host, RoomManager.DEFAULT_ROOM_TTL_MS).getError());

        // Title sanitized and capped
        Outcome<ProximityRoom> created = manager.createRoom(
                "Study\u202E Group " + "X".repeat(40), host, RoomManager.DEFAULT_ROOM_TTL_MS);
        assertTrue(created.isSuccess());
        ProximityRoom room = created.requireValue();
        assertNotNull(room);
        assertFalse(room.getTitle().contains("\u202E"));
        assertTrue(room.getTitle().length() <= RoomManager.MAX_TITLE_CHARS);
        assertEquals(1, room.getMembers().size());
        assertEquals(RoomMember.Role.CREATOR, room.getMembers().get(0).getRole());

        // Join requires explicit creator approval
        String roomId = room.getRoomIdHex();
        String hostHex = Hex.encode(host);
        String aliceHex = Hex.encode(alice);
        String bobHex = Hex.encode(bob);

        assertTrue(manager.requestJoin(roomId, alice, ProximityBucket.MEDIUM).isSuccess());
        assertTrue(manager.requestJoin(roomId, bob, ProximityBucket.FAR).isSuccess());

        ProximityRoom pendingSnap = manager.getRoom(roomId);
        assertEquals(1, pendingSnap.getMembers().size());
        assertEquals(2, pendingSnap.getPendingRequests().size());
        assertTrue(pendingSnap.getPendingRequests().get(0).getOpaqueLabel().startsWith("Nearby user #"));

        // Non-creator cannot approve, reject, remove, or close
        assertEquals(ErrorCode.PERMISSION_DENIED,
                manager.approveJoin(roomId, aliceHex, bobHex).getError());
        assertEquals(ErrorCode.PERMISSION_DENIED,
                manager.rejectJoin(roomId, aliceHex, bobHex).getError());
        assertEquals(ErrorCode.PERMISSION_DENIED,
                manager.closeRoom(roomId, aliceHex).getError());

        // Creator approves Alice and rejects Bob
        assertTrue(manager.approveJoin(roomId, hostHex, aliceHex).isSuccess());
        assertTrue(manager.rejectJoin(roomId, hostHex, bobHex).isSuccess());
        assertEquals(2, manager.getRoom(roomId).getMembers().size());
        assertTrue(manager.getRoom(roomId).getPendingRequests().isEmpty());

        // Coarse proximity updates cleanly
        assertTrue(manager.updateProximity(roomId, aliceHex, ProximityBucket.NEAR));
        assertEquals(ProximityBucket.NEAR, manager.getRoom(roomId).getMembers().get(1).getProximity());

        // Member leaving removes only that member
        assertTrue(manager.leaveRoom(roomId, aliceHex).isSuccess());
        assertEquals(1, manager.getRoom(roomId).getMembers().size());

        // Creator leaving closes and clears room
        Outcome<ProximityRoom> closed = manager.leaveRoom(roomId, hostHex);
        assertTrue(closed.isSuccess());
        assertEquals(ProximityRoom.Status.CLOSED, closed.requireValue().getStatus());
        assertTrue(closed.requireValue().getMembers().isEmpty());
        assertNull(manager.getRoom(roomId));
    }

    @Test
    public void capacitiesAndTtlExpirationPreventHighDensityFloods() {
        FakeClock clock = new FakeClock();
        RoomManager manager = new RoomManager(clock, new SequentialIdGen());
        byte[] host = eph(1);

        for (int i = 0; i < RoomManager.MAX_ACTIVE_ROOMS; i++) {
            assertTrue(manager.createRoom("Room " + i, host, RoomManager.MIN_ROOM_TTL_MS).isSuccess());
        }
        assertEquals(ErrorCode.RATE_LIMITED,
                manager.createRoom("Overflow", host, RoomManager.MIN_ROOM_TTL_MS).getError());

        String roomId = manager.listActiveRooms().get(0).getRoomIdHex();
        String hostHex = Hex.encode(host);

        // Fill pending queue to cap
        for (int i = 1; i <= RoomManager.MAX_PENDING_PER_ROOM; i++) {
            assertTrue(manager.requestJoin(roomId, eph(1000 + i), ProximityBucket.MEDIUM).isSuccess());
        }
        assertEquals(ErrorCode.RATE_LIMITED,
                manager.requestJoin(roomId, eph(9999), ProximityBucket.NEAR).getError());

        // Approve all pending and fill room to MAX_MEMBERS_PER_ROOM
        for (int i = 1; i <= RoomManager.MAX_PENDING_PER_ROOM; i++) {
            assertTrue(manager.approveJoin(roomId, hostHex, Hex.encode(eph(1000 + i))).isSuccess());
        }
        int remaining = RoomManager.MAX_MEMBERS_PER_ROOM - manager.getRoom(roomId).getMembers().size();
        for (int i = 0; i < remaining; i++) {
            byte[] p = eph(2000 + i);
            assertTrue(manager.requestJoin(roomId, p, ProximityBucket.NEAR).isSuccess());
            assertTrue(manager.approveJoin(roomId, hostHex, Hex.encode(p)).isSuccess());
        }
        assertEquals(ErrorCode.RATE_LIMITED,
                manager.requestJoin(roomId, eph(8888), ProximityBucket.NEAR).getError());

        // Advancing past TTL expires and clears all active rooms
        clock.advanceMs(RoomManager.MIN_ROOM_TTL_MS);
        assertEquals(RoomManager.MAX_ACTIVE_ROOMS, manager.pruneExpired());
        assertTrue(manager.listActiveRooms().isEmpty());
    }

    @Test
    public void invalidInputsAndFuzzSequenceNeverViolateInvariants() {
        FakeClock clock = new FakeClock();
        RoomManager manager = new RoomManager(clock, new SequentialIdGen());
        byte[] host = eph(7);

        // Reject malformed ephemeral IDs
        assertEquals(ErrorCode.INVALID_INPUT,
                manager.createRoom("Bad host", new byte[3], RoomManager.DEFAULT_ROOM_TTL_MS).getError());

        ProximityRoom room = manager.createRoom(
                "Lab", host, RoomManager.DEFAULT_ROOM_TTL_MS).requireValue();
        assertEquals(ErrorCode.INVALID_INPUT,
                manager.requestJoin(room.getRoomIdHex(), new byte[4], ProximityBucket.NEAR).getError());

        Random rng = new Random(0xC0FFEE12L);
        String hostHex = Hex.encode(host);
        ProximityBucket[] buckets = ProximityBucket.values();
        for (int i = 0; i < 500; i++) {
            int op = rng.nextInt(5);
            byte[] peer = eph(10 + rng.nextInt(40));
            String peerHex = Hex.encode(peer);
            if (op == 0) {
                manager.requestJoin(room.getRoomIdHex(), peer, buckets[rng.nextInt(buckets.length)]);
            } else if (op == 1) {
                manager.approveJoin(room.getRoomIdHex(), hostHex, peerHex);
            } else if (op == 2) {
                manager.rejectJoin(room.getRoomIdHex(), hostHex, peerHex);
            } else if (op == 3) {
                manager.leaveRoom(room.getRoomIdHex(), peerHex);
            } else {
                manager.updateProximity(room.getRoomIdHex(), peerHex, buckets[rng.nextInt(buckets.length)]);
            }
            ProximityRoom snap = manager.getRoom(room.getRoomIdHex());
            assertTrue(snap.getMembers().size() <= RoomManager.MAX_MEMBERS_PER_ROOM);
            assertTrue(snap.getPendingRequests().size() <= RoomManager.MAX_PENDING_PER_ROOM);
        }

        manager.clearAll();
        assertTrue(manager.listActiveRooms().isEmpty());
        assertFalse(manager.getCampusMode().isActive());
    }
}
