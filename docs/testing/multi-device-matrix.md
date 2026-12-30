# Multi-Device Hardware Compatibility Matrix (`v1.0.0` & Stage A LAN)

Tracks reproducible physical-device verification results across distinct OEMs and Android API levels (`minSdk 31`, `targetSdk 37`).

---

## Device Inventory

| # | OEM / Model | Android / API | Build ID | Features | Status |
|---:|---|---:|---|---|---|
| 1 | Samsung `SM-A376E` | Android `17` / API `37` | `CP2A.260605.016.A376EXXS7BZK2` | `bluetooth_le`, `camera.any` (no StrongBox) | **Verified (single-device)** |
| 2 | *Pending OEM #2* | *Target: API 31–32 or 33–35* | — | — | Pending |
| 3 | *Pending OEM #3* | *Target: distinct OEM* | — | — | Pending |

---

## Single-Device Automated Results (Samsung `SM-A376E`, Android 17 / API 37)

| Check | `bleOnly` (`com.nearo.app`) | `connected` (`com.nearo.app.connect`) |
|---|---|---|
| JVM unit & fuzz tests | `108/108` passed | `114/114` passed |
| On-device instrumented tests | `11/11` passed *(updating w/ Shield chat test)* | `11/11` passed *(updating w/ LAN + Shield chat tests)* |
| Backup exclusion (`bmgr backupnow`) | `Backup is not allowed` | `Backup is not allowed` |
| Static Lint (`lint*Debug`) | `0` errors | `0` errors |
| Merged manifest permissions | `8` allowed (zero `INTERNET`, zero location) | `10` allowed (`+INTERNET`, `+ACCESS_WIFI_STATE`; zero location / `NEARBY_WIFI_DEVICES`) |
| `bleOnlyReleaseRuntimeClasspath` | Clean (zero network SDKs) | N/A |

---

## Two-Device & Field-Test Checklist (Run Once Devices #2 & #3 Are Attached)

### `bleOnly` (`v1.0.0` Release Gate)
- [ ] BLE discovery opt-in/off-by-default verified across all 3 OEMs.
- [ ] Ephemeral ID rotates after 15 minutes and per discovery session (2 rotations observed).
- [ ] Repeated GATT + `Noise_XX` handshakes (100 cycles across distinct OEM pairs, incl. API 31–32).
- [ ] Mutual consent (`CONN_REQUEST` / `CONN_ACCEPT` / `CONN_REJECT`), rate limit (`3 / 10 min`), and `60 s` cooldown.
- [ ] QR camera scan & 40-digit safety-number verification (`UNVERIFIED → VERIFIED`).
- [ ] Encrypted `MESSAGE` / `ACK` delivery, replay drop, outbox persistence across process death, and ordered reconnect flush.
- [ ] `FLAG_SECURE` verified on Conversation, QR Show, and QR Scan screens.
- [ ] 5–10 user campus field test (`≥ 30 min`, screen-off Doze behavior, out-of-range reconnect, issue triage).

### `connected` (Stage A LAN Gate — `ADR-0011`)
- [ ] Normal home/office Wi-Fi router: mDNS discovery (`_nearo._tcp.`), `Noise_XX` handshake, encrypted chat, `LAN` status badge shown.
- [ ] Android 17 / API 37 `NsdManager` `DiscoveryRequest.FLAG_SHOW_PICKER` UX verified without broad `ACCESS_LOCAL_NETWORK`.
- [ ] Legacy mDNS multicast check on API 31–32 / pre-T Ext 7 (decide whether conditional `CHANGE_WIFI_MULTICAST_STATE` is needed).
- [ ] Client-isolated campus/guest Wi-Fi: clean fallback to BLE without errors or duplicate conversations.
- [ ] Wi-Fi disabled: BLE discovery and messaging continue unaffected.

---

## Quick Dual-Device Commands

```bash
# List connected devices
adb devices -l

# Run bleOnly or connected instrumented suites across all attached phones
export JAVA_HOME=/snap/android-studio/current/jbr
./gradlew connectedBleOnlyDebugAndroidTest
./gradlew connectedConnectedDebugAndroidTest

# Install both editions side-by-side on a specific device serial
adb -s <SERIAL> install -r app/build/outputs/apk/bleOnly/debug/app-bleOnly-debug.apk
adb -s <SERIAL> install -r app/build/outputs/apk/connected/debug/app-connected-debug.apk
```
