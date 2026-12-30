# ADR-0005: Local Transport Contract and Network-Permission Boundary

- **Status:** Accepted — Option A (preserve strict zero-`INTERNET`, zero-location BLE-only boundary for `v1.x`; future LAN/Internet P2P direction recorded in [ADR-0009](0009-network-boundary-two-edition.md) via a separate `connected` edition)
- **Target milestones:** Phase 6 (`v1.5.0` LAN), Phase 7 (`v1.6.0` Wi-Fi Direct), Phase 8 (`v1.7.0` Wi-Fi Aware), and boundary contrast for Phase 11 (`v1.10.0` Internet P2P)
- **Current manifest state:** Zero `INTERNET`, zero location, zero Wi-Fi permissions ([AndroidManifest.xml](../../app/src/main/AndroidManifest.xml), enforced by [tools/audit-manifest.sh](../../tools/audit-manifest.sh))

---

## 1. Critical Platform Finding

On Android, **LAN sockets (`NsdManager`), Wi-Fi Direct (`WifiP2pManager`), and Wi-Fi Aware (`WifiAwareManager`) are NOT permission-neutral**:

| Transport | Android API | Required manifest permissions (API 33+) | API 31–32 (`minSdk 31`) caveat | External service needed? |
|---|---|---|---|---|
| **BLE GATT** (current `v1.0.0`) | `BluetoothLeScanner` / `BluetoothGatt` | `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT` | Same (`neverForLocation` introduced in API 31) | None |
| **Local LAN / mDNS** (`v1.5.0`) | `NsdManager` + TCP/IP sockets | **`INTERNET`**, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_NETWORK_STATE`, `NEARBY_WIFI_DEVICES` (`neverForLocation`) | API 31–32 works for LAN sockets with `INTERNET`; some discovery APIs vary by OEM | None (local AP/router only) |
| **Wi-Fi Direct** (`v1.6.0`) | `WifiP2pManager` + TCP/IP sockets | **`INTERNET`**, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `NEARBY_WIFI_DEVICES` (`neverForLocation`) | **Requires `ACCESS_FINE_LOCATION` on API 31–32** (cannot use `neverForLocation` before API 33) | None (device-to-device) |
| **Wi-Fi Aware** (`v1.7.0`) | `WifiAwareManager` + TCP/IP sockets | **`INTERNET`**, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_NETWORK_STATE`, `NEARBY_WIFI_DEVICES` (`neverForLocation`) | **Requires `ACCESS_FINE_LOCATION` on API 31–32** + hardware `FEATURE_WIFI_AWARE` check | None (device-to-device) |
| **Internet P2P / WebRTC** (`v1.10.0`) | WebRTC / ICE / STUN / TURN | **`INTERNET`**, `ACCESS_NETWORK_STATE` (+ `RECORD_AUDIO` for voice) | Same | **Yes** (signaling/rendezvous, STUN, optional TURN) |

**Key consequence:** Because Android requires `android.permission.INTERNET` to open **any** TCP/IP socket — even strictly local loopback/LAN/Wi-Fi-Direct links — shipping Phases 6, 7, or 8 **breaks Nearo's current headline guarantee of "zero `INTERNET` permission"** in Play Store / APK permission inspectors!

*(Note: Android's Wi-Fi Direct / Wi-Fi Aware socket permission requirements must be re-verified on target SDK 35–37 physical devices before implementation.)*

---

## 2. Three Product-Boundary Options for Owner Decision

| Option | Manifest / product guarantee | Supported transports | Trade-off |
|---|---|---|---|
| **Option A: Strict zero-`INTERNET` product** | Preserve zero `INTERNET` and zero location permissions indefinitely; keep [tools/audit-manifest.sh](../../tools/audit-manifest.sh) unchanged | BLE GATT only (incl. future BLE-only relay after ADR) | Strongest auditable privacy guarantee; **defers Phases 6–8 and 11+** (no Wi-Fi Direct/LAN/voice) |
| **Option B: Offline-first, local-socket-capable build (split or single flavor)** | Add `INTERNET` + `NEARBY_WIFI_DEVICES` (`neverForLocation`) + Wi-Fi state permissions **with explicit local-only policy** (no remote endpoints, no STUN/TURN, CI audit forbids non-local HTTP/DNS SDKs); restrict Wi-Fi Direct/Aware to **API 33+** so `ACCESS_FINE_LOCATION` is never added | BLE GATT + LAN + Wi-Fi Direct (API 33+) + Wi-Fi Aware (API 33+) | Loses the auditable "no `INTERNET` permission" badge; requires updating `README.md`, `SECURITY.md`, and `tools/audit-manifest.sh` honestly. Note: consider a **build flavor split** (`bleOnly` vs `fullLocal`) if preserving a strict zero-`INTERNET` APK is important! |
| **Option C: Offline-first + optional Internet P2P** | Full network permissions + explicit opt-in Internet mode + disclosed signaling/STUN/TURN metadata | All of Option B + Internet P2P + WebRTC voice | Largest privacy/trust-boundary shift; requires dedicated signaling/TURN infrastructure & privacy policy ADR |

---

## 3. Shared Transport Contract (Required for Any Approved Transport)

Regardless of Option B or C, every new transport adapter MUST implement the shared [Transport.java](../../app/src/main/java/com/nearo/app/transport/Transport.java) boundary (extending only via an approved interface revision) — **never** duplicating `ConnectionSessionManager`, Noise `XX`, Double Ratchet, `ChatManager`, `OutboxManager`, contacts, trust state, or consent logic:

1. **Discovery records are untrusted hints only:** mDNS TXT records, Wi-Fi Direct device names, and Wi-Fi Aware match filters MUST NOT carry permanent identity keys or establish trust.
2. **Same authentication & framing stack:** Every local/IP link runs the same `Noise_XX` handshake, `CAPABILITIES` negotiation (`ADR-0001`), mutual consent (`CONN_REQUEST`/`CONN_ACCEPT`), and framing bounds (`4096 B` default, negotiated up only when explicitly supported).
3. **Explicit transport IDs:** Reserve in `ProtocolConstants` only when implemented (`TRANSPORT_BLE_GATT = 0x01`; future: `0x02` LAN, `0x03` Wi-Fi Direct, `0x04` Wi-Fi Aware, `0x05` Internet P2P).
4. **Bounded resources & timeouts:** Connection timeout, max concurrent links, frame/fragment size limits, teardown on background/suspension, and `SecurityException` handling on every platform call.
5. **No duplicate messages during handover:** Transport switching between BLE and Wi-Fi/LAN routes through the same `messageId` deduplication and `ReplayWindow` / ratchet state machine.
6. **Clean fallback:** When Wi-Fi is off or hardware lacks Wi-Fi Aware (`!isAvailable()`), fall back cleanly to BLE without degrading security.
7. **Package boundaries:** Keep `android.net.*` / `android.net.wifi.*` isolated under `transport/lan/`, `transport/wifidirect/`, `transport/wifiaware/` — never inside `domain/` or `messaging/`.

---

## 4. Metadata & Threat-Model Impact

- **Local LAN / Wi-Fi Direct / Wi-Fi Aware:**
  - Hostile LAN peers can send spoofed mDNS records, unsolicited TCP connections, and oversized payloads (mitigated by strict parsing, timeouts, rate limits, and Noise `XX` authentication).
  - Guest/captive/campus Wi-Fi may isolate clients (AP isolation) or block multicast mDNS.
  - Wi-Fi Direct MAC/group-owner announcements can expose local radio presence to nearby observers (similar to BLE presence visibility, disclosed in `SECURITY.md`).
- **Internet P2P (Phase 11+):**
  - Signaling, STUN, and TURN servers observe IP addresses, connection timing, and peer reachability metadata.
  - **Requires its own dedicated ADR** covering self-hosted vs third-party infrastructure, retention policy (default: zero message storage), NAT traversal, and opt-in disclosure.

---

## 5. Open Decisions Required From Owner

1. **Choose product boundary:** Option **(A)** strict zero-`INTERNET` (BLE only), Option **(B)** local-socket-capable (with **API 33+ gate** to avoid `ACCESS_FINE_LOCATION` and optional `bleOnly` vs `fullLocal` build flavors), or Option **(C)** full offline-first + opt-in Internet P2P.
2. **If Option B or C:** confirm whether to preserve a **separate zero-`INTERNET` `bleOnly` flavor** so high-sensitivity users can still audit a permission-free APK.
3. **API 31–32 location policy:** confirm restricting Wi-Fi Direct / Wi-Fi Aware to **API 33+** (`NEARBY_WIFI_DEVICES` with `neverForLocation`) rather than ever adding `ACCESS_FINE_LOCATION`.
