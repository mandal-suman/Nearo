# ADR-0011: `bleOnly` / `connected` Flavor Split & Stage A LAN Implementation Plan

- **Status:** Proposed — awaiting explicit owner approval of application ID, signing strategy, and Stage A permission allowlist before any Gradle, manifest, or transport code change
- **Date:** 2026-12-30
- **Builds on:** [ADR-0005](0005-local-transport-contract-and-network-boundary.md), [ADR-0009](0009-network-boundary-two-edition.md) (owner `ADR-001-NETWORK-BOUNDARY.md`)
- **Implementation status:** Not implemented. Zero Gradle, manifest, dependency, or Java changes made by this document.

---

## 1. Proposed Build Variants & Package Identity

| Property | `bleOnly` (canonical baseline) | `connected` (optional network-capable edition) |
|---|---|---|
| **Gradle flavor name** | `bleOnly` | `connected` |
| **Application ID** | `com.nearo.app` (unchanged) | `com.nearo.app.connect` *(candidate — owner to confirm)* |
| **App display name** | `Nearo` | `Nearo Connect` *(candidate — owner to confirm)* |
| **Manifest overlay** | `app/src/bleOnly/AndroidManifest.xml` (no network/location permissions) | `app/src/connected/AndroidManifest.xml` (explicit Stage A allowlist only) |
| **Dependencies** | Zero network/socket/WebRTC/analytics SDKs | Individually reviewed local-only transport code first (zero analytics/cloud SDKs) |
| **Offline BLE operation** | Always | Always (must remain usable when Wi-Fi/LAN is unavailable) |
| **Signing config** | External `keystore.properties` (same owner policy) | Dedicated release keystore or shared key *(owner to confirm)* |

> **Sandbox note:** Distinct `applicationId` values create separate Android app sandboxes and SQLCipher databases. Identity/contact export-import between editions is **out of scope** for Stage A and requires a dedicated encrypted transfer ADR.

---

## 2. Explicit Permission Allowlists

### `bleOnly` (unchanged, enforced in CI via `tools/audit-manifest.sh`)
- `BLUETOOTH_SCAN` (`neverForLocation`)
- `BLUETOOTH_ADVERTISE`
- `BLUETOOTH_CONNECT`
- `FOREGROUND_SERVICE`
- `FOREGROUND_SERVICE_CONNECTED_DEVICE`
- `POST_NOTIFICATIONS`
- `CAMERA`
- App-private `com.nearo.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
- **Explicitly forbidden:** `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_NETWORK_STATE`, `NEARBY_WIFI_DEVICES`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`.

### `connected` — Stage A (LAN / mDNS only, `API 33+` for `NEARBY_WIFI_DEVICES`)
- Everything allowed in `bleOnly`, plus **only** the minimal Stage A set:
  - `android.permission.INTERNET` (required by Android to open local TCP sockets — **breaks zero-`INTERNET` guarantee for `connected` only**, never for `bleOnly`)
  - `android.permission.ACCESS_WIFI_STATE`
  - `android.permission.CHANGE_WIFI_MULTICAST_STATE` *(only if required for mDNS/DNS-SD discovery; verify on physical devices before adding)*
  - `android.permission.NEARBY_WIFI_DEVICES` (`neverForLocation`, `minSdk`/API-gated to avoid `ACCESS_FINE_LOCATION`)
- **Explicitly excluded from Stage A:** `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `RECORD_AUDIO`, any STUN/TURN/WebRTC endpoints, and any third-party networking/telemetry SDK.

A dedicated `tools/audit-manifest-connected.sh` script (or `--profile connected` flag on `audit-manifest.sh`) must audit the merged `connected` APK independently in CI.

---

## 3. Shared Transport Interface Audit (`Transport.java`)

Before writing `LanTransport`, audit and document:

1. **Transport ID:** Reserve `TRANSPORT_LAN_TCP = 0x02` in `ProtocolConstants` and advertise through `Capabilities` (`ADR-0001`).
2. **Untrusted discovery hints:** mDNS/DNS-SD TXT records carry only protocol version and rotating opaque ephemeral ID — **never** permanent X25519 keys, display names, or trust claims.
3. **Mandatory framing & auth:** Run the exact same `Noise_XX` handshake, `CAPABILITIES` negotiation, mutual consent (`CONN_REQUEST`/`CONN_ACCEPT`), `4,096 B` default frame limit (negotiable upward only after explicit capability match), `ReplayWindow`, and `messageId` deduplication over TCP length-prefixed frames.
4. **Package isolation:** Isolate all `java.net.*` / `android.net.*` code strictly under `app/src/connected/java/com/nearo/app/transport/lan/` so nothing leaks into `bleOnly`, `domain/`, or `messaging/`.
5. **No duplicate conversations:** Route LAN and BLE links through the same `ConnectionSessionManager` / `ChatManager` / `OutboxManager` keyed by authenticated peer public key.
6. **Abuse & resource bounds:** Connect timeout (`10 s`), idle timeout (`60 s`), max concurrent LAN links (`3`), max frame size enforced before allocation, rate limits on inbound TCP accepts, and clean teardown on background/network loss.

---

## 4. Stage A Verification & CI Gate Checklist

- [ ] CI builds and tests **both** `assembleBleOnlyRelease` and `assembleConnectedRelease` independently.
- [ ] `bleOnly` merged manifest audit proves **zero** `INTERNET` or location permissions.
- [ ] `bleOnly` `releaseRuntimeClasspath` contains zero network/socket/telemetry dependencies.
- [ ] `connected` merged manifest matches the exact Stage A allowlist (zero location/audio permissions).
- [ ] Transport conformance suite runs over `FakeTransport` and loopback TCP (loss, duplication, reorder, disconnect, cancellation, malformed frames, oversized payloads, reconnect).
- [ ] Physical router/AP test covering normal LAN, client-isolated campus/guest Wi-Fi fallback to BLE, and BLE-only operation with Wi-Fi turned off.
- [ ] UI explicitly indicates when a session uses `LAN` vs `BLE`, disclosing that LAN peers can observe local presence and IP metadata.

---

## 5. Exact Owner Approvals Needed to Begin Implementation

Reply approving (or editing) these 4 choices:

1. **Flavor names:** Confirm `bleOnly` and `connected` (replacing default single variant).
2. **Application ID & display name for `connected`:** Confirm `com.nearo.app.connect` / `Nearo Connect`.
3. **Stage A signing key:** Confirm whether `connected` uses the same external release keystore or a separate `.jks`.
4. **Stage A permission allowlist:** Confirm adding `INTERNET`, `ACCESS_WIFI_STATE`, `NEARBY_WIFI_DEVICES` (`neverForLocation`), and (only if needed) `CHANGE_WIFI_MULTICAST_STATE` to `connected` **only** (never `bleOnly`).
