# ADR-0011: `bleOnly` / `connected` Flavor Split & Stage A LAN Implementation Plan

- **Status:** Accepted with amendment (per owner decision record `2026-12-30`) — `bleOnly` / `connected` flavor split implemented on `dev`; Stage A LAN remains gated behind the amended permission policy below
- **Date:** 2026-12-30
- **Builds on:** [ADR-0005](0005-local-transport-contract-and-network-boundary.md), [ADR-0009](0009-network-boundary-two-edition.md) (owner `ADR-001-NETWORK-BOUNDARY.md`)
- **Implementation status:** Flavor split implemented in Gradle with separate application IDs, display names, and independent optional signing configs; **Stage A LAN permissions and network code are NOT added yet** until the corresponding LAN code path ships.

---

## 1. Approved Build Variants & Package Identity

| Property | `bleOnly` (canonical baseline) | `connected` (optional network-capable edition) |
|---|---|---|
| **Gradle flavor name** | `bleOnly` (`dimension = "edition"`) | `connected` (`dimension = "edition"`) |
| **Application ID** | `com.nearo.app` (unchanged) | `com.nearo.app.connect` (approved) |
| **App display name** | `Nearo` | `Nearo Connect` (approved) |
| **Manifest overlay** | `app/src/main/AndroidManifest.xml` (no network/location permissions) | `app/src/connected/AndroidManifest.xml` (Stage A overlay added only when LAN code lands) |
| **Dependencies** | Zero network/socket/WebRTC/analytics SDKs | Individually reviewed local-only transport code first (zero analytics/cloud SDKs) |
| **Offline BLE operation** | Always | Always (must remain usable when Wi-Fi/LAN is unavailable) |
| **Signing config** | `keystore.properties` / `NEARO_KEYSTORE_*` (existing lineage) | Separate `keystore.connected.properties` / `NEARO_CONNECTED_KEYSTORE_*` (approved) |
| **Minimum SDK** | `minSdk 31` | `minSdk 31` (Stage B Wi-Fi Direct/Aware gated to API 33+) |

> **Sandbox note:** Distinct `applicationId` values create separate Android app sandboxes and Keystore/SQLCipher namespaces. Editions remain **isolated** — no automatic identity, contact, or session migration between `bleOnly` and `connected`.

---

## 2. Amended Permission Allowlists (`2026-12-30`)

### `bleOnly` (unchanged, enforced via `tools/audit-manifest.sh --profile bleOnly`)
- `BLUETOOTH_SCAN` (`neverForLocation`)
- `BLUETOOTH_ADVERTISE`
- `BLUETOOTH_CONNECT`
- `FOREGROUND_SERVICE`
- `FOREGROUND_SERVICE_CONNECTED_DEVICE`
- `POST_NOTIFICATIONS`
- `CAMERA`
- App-private `com.nearo.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
- **Explicitly forbidden:** `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_NETWORK_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `NEARBY_WIFI_DEVICES`, `ACCESS_LOCAL_NETWORK`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`.

### `connected` — Stage A (LAN / mDNS only, amended for Android 17 / API 37)
Add permissions **only** when the corresponding code path is implemented and tested:
- `android.permission.INTERNET` — **Allow** (required by Android for ordinary local TCP/UDP sockets; `connected` only).
- `android.permission.ACCESS_WIFI_STATE` — **Allow** (where required by the LAN implementation).
- `android.permission.CHANGE_WIFI_MULTICAST_STATE` — **Conditional** (only if legacy `WifiManager.MulticastLock` must be acquired on API 31–32 / Android 13 without T Extensions 7).
- `android.permission.ACCESS_LOCAL_NETWORK` — **API 37+ conditional** (prototype `NsdManager` `DiscoveryRequest.FLAG_SHOW_PICKER` for explicit peer selection first; request the broad permission only if automatic LAN discovery cannot use the picker).
- `android.permission.NEARBY_WIFI_DEVICES` — **Deferred to Stage B** (Wi-Fi Direct / Wi-Fi Aware, gated to API 33+ with `neverForLocation`).
- **Explicitly forbidden in Stage A:** `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `ACCESS_NETWORK_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_NETWORK_STATE`, `RECORD_AUDIO`, STUN/TURN/WebRTC endpoints, and third-party analytics/telemetry SDKs.

Until Stage A LAN code lands, `tools/audit-manifest.sh --profile connected` enforces the same zero-network baseline allowlist (with expected package ID `com.nearo.app.connect`).

---

## 3. Shared Transport Interface Audit (`Transport.java`)

Before writing `LanTransport` inside `connected`:

1. **Transport ID:** Reserve `TRANSPORT_LAN_TCP = 0x02` in `ProtocolConstants` and advertise through `Capabilities` (`ADR-0001`).
2. **Untrusted discovery hints:** mDNS/DNS-SD TXT records carry only protocol version and rotating opaque ephemeral ID — **never** permanent X25519 keys, display names, or trust claims.
3. **Mandatory framing & auth:** Run the exact same `Noise_XX` handshake, `CAPABILITIES` negotiation, mutual consent (`CONN_REQUEST`/`CONN_ACCEPT`), `4,096 B` default frame limit, `ReplayWindow`, and `messageId` deduplication over TCP length-prefixed frames.
4. **Package isolation:** Isolate all `java.net.*` / `android.net.*` code strictly under `app/src/connected/java/com/nearo/app/transport/lan/` so nothing leaks into `bleOnly`, `domain/`, or `messaging/`.
5. **No duplicate conversations:** Route LAN and BLE links through the same `ConnectionSessionManager` / `ChatManager` / `OutboxManager` keyed by authenticated peer public key.
6. **Abuse & resource bounds:** Connect timeout (`10 s`), idle timeout (`60 s`), max concurrent LAN links (`3`), max frame size enforced before allocation, rate limits on inbound TCP accepts, and clean teardown on background/network loss.

---

## 4. Stage A Verification & CI Gate Checklist

- [x] Gradle `bleOnly` / `connected` flavor split with independent optional signing configs and display names.
- [x] Independent CI & packaging audits build and verify both `bleOnly` and `connected` release APKs/AABs (`tools/audit-manifest.sh --profile bleOnly|connected`).
- [ ] Stage A LAN transport (`mDNS` + API 37 `NsdManager` picker check + multicast-lock compatibility + authenticated TCP framing + BLE fallback).
- [ ] Transport conformance suite over `FakeTransport` and loopback TCP.
- [ ] Physical router/AP test covering normal LAN, client-isolated campus/guest Wi-Fi fallback to BLE, and BLE-only operation with Wi-Fi disabled.
- [ ] UI explicitly indicates `LAN` vs `BLE`, disclosing that LAN peers can observe local presence and IP metadata.

---

## 5. Owner Decisions Recorded (`2026-12-30`)

1. **Flavor names:** `bleOnly` and `connected` (`flavorDimensions += "edition"`).
2. **Application IDs & display names:** `com.nearo.app` / `Nearo` (`bleOnly`) and `com.nearo.app.connect` / `Nearo Connect` (`connected`).
3. **Signing keys:** Separate external release keystores (`keystore.properties` / `NEARO_KEYSTORE_*` vs. `keystore.connected.properties` / `NEARO_CONNECTED_KEYSTORE_*`).
4. **Stage A permissions:** Amended (`NEARBY_WIFI_DEVICES` deferred to Stage B; API 37 `ACCESS_LOCAL_NETWORK` prefers `NsdManager` picker; `CHANGE_WIFI_MULTICAST_STATE` conditional; zero location permissions).
5. **Edition isolation:** No automatic identity/contact/session migration between `bleOnly` and `connected`.
