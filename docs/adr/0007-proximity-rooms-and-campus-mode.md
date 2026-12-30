# ADR-0007: Proximity Rooms and Campus Mode (Local BLE-Only Foundation)

- **Status:** Accepted — pure-Java domain foundation & state machine implemented on `dev` (no UI wiring, BLE wire changes, or Room DB schema changes yet)
- **Target milestone:** `v1.8.0` (Phase 9)
- **Depends on:** `v1.0.0` BLE baseline, [ADR-0001](0001-identity-lifecycle-and-capability-negotiation.md), [ADR-0005](0005-local-transport-contract-and-network-boundary.md) (Option A — BLE-only)
- **Requires new Android permissions?** No (zero `INTERNET`, zero location, zero new dependencies)
- **Requires Room DB migration?** No (ephemeral rooms and temporary state remain strictly in memory)

---

## 1. Context & Product Boundary

High-density environments (campuses, conferences, labs) benefit from time-bound local discovery profiles (**Campus Mode**) and temporary local **Proximity Rooms** without creating a centralized identity directory, exposing permanent identity keys, or relaxing Nearo's zero-`INTERNET`, zero-location guarantee.

Under [ADR-0005](0005-local-transport-contract-and-network-boundary.md), this milestone operates strictly over BLE-only local assumptions. Future local transports (LAN, Wi-Fi Direct, Wi-Fi Aware) may carry the same room lifecycle only after a separate transport-boundary ADR.

---

## 2. Privacy & Security Invariants

1. **No permanent identity broadcast:** Room metadata, join advertisements, and `RoomMember` entries carry only rotating/ephemeral identifiers and opaque session-local labels (`Nearby user #N`). Permanent X25519 identity keys and contact lists are never broadcast.
2. **Explicit consent & admission:** Creating or seeing a room never auto-adds a stranger as a contact. Joining requires an explicit join request and creator approval (`PENDING → MEMBER`) plus rate/capacity limits.
3. **Predictable expiration:** Both Campus Mode sessions and proximity rooms are strictly time-bound (`min 15 min`, `default 60 min`, `max 240 min`) using monotonic time (`Clock.monotonicMillis()`). Expiration or manual stop clears transient member state.
4. **Honest proximity signals:** Any associated `ProximityBucket` (`NEAR`, `MEDIUM`, `FAR`) derives strictly from smoothed RSSI estimates — never advertised as reliable distance in meters or proof of physical presence.
5. **High-density abuse bounds:**
   - Max concurrent active rooms per device: `4`
   - Max members per room (including creator): `24`
   - Max pending join requests per room: `16`
   - Room titles sanitized and capped at `32` characters
6. **Zero plaintext logging & zero new storage risk:** Room titles, join codes, and member handles are never logged. Ephemeral state stays in memory and disappears cleanly on process death or wipe.

---

## 3. Scope of This Foundation

**In scope on `dev`:**
- `CampusModeProfile`: immutable opt-in discoverability profile with validated duration, visibility mode, temporary-request flag, and expiry check.
- `RoomMember`: immutable opaque member entry (`ephemeralIdHex`, `opaqueLabel`, `Role`, `ProximityBucket`, timestamps).
- `ProximityRoom`: immutable room snapshot (`roomIdHex`, sanitized title, creator ephemeral ID, `Status`, active members, pending join requests, `createdAtMonoMs`, `expiresAtMonoMs`).
- `RoomManager`: pure-Java deterministic lifecycle manager (create, request join, approve/reject join, leave, close, remove member, update proximity, prune expired, clear all) returning explicit `Outcome<T>` / `ErrorCode`.
- Deterministic JVM unit & fuzz tests verifying caps, sanitization, consent transitions, expiration, and privacy guarantees.

**Deferred for follow-up commits (after `v1.0.0` gate):**
- Authenticated BLE wire frames / capability bit for room discovery & invitations (`Capabilities` + `FrameType`).
- UI screens for Campus Mode toggle and Proximity Room creation/management (monochrome Material 3).
- Optional Wi-Fi RTT / UWB coarse ranging hints on supported hardware (never required).
