<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="app/src/main/res/drawable-night-nodpi/nearo_logo.png" />
    <source media="(prefers-color-scheme: light)" srcset="app/src/main/res/drawable-nodpi/nearo_logo.png" />
    <img alt="Nearo" src="app/src/main/res/drawable-nodpi/nearo_logo.png" width="240" />
  </picture>
</p>

<p align="center">
  <strong>Connect with people around you.</strong>
</p>

<p align="center">
  <img alt="Version" src="https://img.shields.io/badge/version-v0.8.0--alpha-171717?style=flat-square" />
  <img alt="Status" src="https://img.shields.io/badge/status-active%20development-171717?style=flat-square" />
  <img alt="Android API" src="https://img.shields.io/badge/Android-API%2031%2B%20(target%2037)-171717?style=flat-square&logo=android&logoColor=white" />
  <img alt="Language" src="https://img.shields.io/badge/Java-17-171717?style=flat-square" />
  <img alt="Transport" src="https://img.shields.io/badge/Transport-BLE%20Only-171717?style=flat-square&logo=bluetooth&logoColor=white" />
  <img alt="Network and Location" src="https://img.shields.io/badge/Internet%20%26%20Location-None-171717?style=flat-square" />
  <img alt="License" src="https://img.shields.io/badge/License-Apache--2.0-171717?style=flat-square" />
    <a href="https://deepwiki.com/mandal-suman/Nearo"><img src="https://deepwiki.com/badge.svg" alt="Ask DeepWiki"></a>
</p>

> [!NOTE]
> **Active development (`v0.8.0-alpha`):** Nearo is under active development and not ready for production use. Identity, encrypted storage, framing, onboarding, BLE discovery, GATT transport, Noise `XX` handshakes, consent requests, blocklists, offline QR verification, encrypted 1:1 messaging with `ACK`s, persisted outbox with backoff/reconnect flush, privacy controls/settings, and full-app R8 release hardening (with debug spike isolated to `src/debug/`) are implemented; live multi-phone hardware verification, on-device `adb` backup/instrumented verification, external `v1.0.0` release signing, and campus field testing remain.

**Nearo** is an accountless, internet-free Android application written in Java for discovering nearby people and messaging directly device-to-device over **Bluetooth Low Energy (BLE)**—with no phone numbers, emails, servers, analytics, or location permissions.

---

## Core Design & Privacy Guarantees

- **Zero internet & zero accounts:** No `android.permission.INTERNET` in the merged release manifest, verified by [tools/audit-manifest.sh](tools/audit-manifest.sh).
- **Zero location permissions:** Targets Android 12+ (`minSdk 31`) using `BLUETOOTH_SCAN` with `neverForLocation` alongside `BLUETOOTH_ADVERTISE` and `BLUETOOTH_CONNECT`.
- **Private BLE discovery:** Advertisements carry only the Nearo service UUID, protocol version byte (`0x01`), and an 8-byte random ephemeral ID rotated every 15 minutes and per session. Discoverability is **off by default**, and strangers appear in-memory only with opaque session labels (`Nearby user #N`) and coarse proximity (`Near`, `Medium`, `Far`).
- **Protected local identity & storage:** Long-term X25519 keys and the random SQLCipher database passphrase are wrapped in Android Keystore (`AES-256-GCM`). Auto-backup and device-transfer extraction are disabled (`allowBackup="false"`).
- **Monochrome Material 3 UI:** Custom monochrome design system (`#FAFAFA` / `#171717` light, `#101010` / `#F4F4F4` dark) with adaptive light/dark branding and zero dynamic wallpaper overrides.

---

## Architecture

```text
UI (XML Views, Material 3, ViewBinding, Single-Activity Navigation, ViewModel + LiveData)
  │
Domain (LocalProfile, DiscoverySessionManager, SightingAggregator, RequestRateLimiter, ContactRepository, ChatRepository)
  │
Messaging / Chat, Session & Framing (ChatManager, ReplayWindow, ConnectionSessionManager, NoiseSession, FrameCodec, Fragmenter, Reassembler)
  │
Transport Interface (Transport.java)  ◀── FakeTransport (deterministic fault injection)
  │
BLE Stack (BleTransport, BleAdvertiser, BleScanner, GattServer, GattClient, GattOpQueue, NearoForegroundService)
  │
Crypto & Encrypted Storage (Noise XX / X25519, KeyStoreHelper, Fingerprint, Room + SQLCipher)
```

### Key Packages (`app/src/main/java/com/nearo/app/`)

| Package | Responsibility |
|---|---|
| `NearoApp`, `AppContainer`, `MainActivity` | Application singleton DI container and single-Activity 3-tab navigation host (`Nearby`, `Chats`, `Connections`) |
| `crypto/` | `KeyStoreHelper`, `IdentityManager` (X25519), `PassphraseManager`, `Fingerprint` (40-digit safety numbers & QR payload codec) |
| `data/` | Room entities/DAOs, `AppDatabase` (SQLCipher-backed, exported schema `1.json`), `LocalSettingsStore`, `LocalProfileRepository`, `RoomContactRepository`, `RoomChatRepository` |
| `domain/` | Immutable models (`Contact`, `Conversation`, `ConversationPreview`, `Message`, `LocalProfile`, `NearbyPeer`, `PendingRequest`), `DiscoverySessionManager`, `SightingAggregator`, `ScanThrottleGuard`, `RequestRateLimiter`, `ContactRepository`, `ChatRepository` |
| `messaging/` | `frame/` (`ProtocolConstants`, `FrameCodec`, `FramePayloads`, `Fragmenter`, bounded `Reassembler`), `session/` (`NoiseSession`, `ConnectionSessionManager`, `ContactStore`), `chat/` (`ChatManager`, `ReplayWindow`, `MessageStore`), and `outbox/` (`OutboxManager`, `RetryPolicy`) |
| `transport/` | `Transport` interface, `FakeTransport` (loss/duplication/reorder/disconnect simulation), and `ble/` (`BleAdvertiser`, `BleScanner`, `GattServer`, `GattClient`, `GattOpQueue`, `BleApiAdapter`, `BleTransport`, `AdvertPayloadCodec`, `BleCapabilityChecker`) |
| `service/` | `NearoForegroundService` (`connectedDevice` foreground service, Android 14+ permission guard, Bluetooth power-state handling) |
| `ui/` | Monochrome M3 onboarding, `DiscoveryFragment`, `ChatsFragment`, `ConversationFragment`, `ConnectionsFragment`, `PersonPreviewFragment`, `QrShowFragment` / `QrScanFragment`, `SettingsFragment`, `TrustBadgeHelper`, `WindowSecurityHelper` |
| `util/` | Named single-thread executors (`nearo-ble`, `nearo-msg`, `nearo-db`), `Outcome`/`ErrorCode`, debug-only `NLog`, `Clock`, `Sanitizer`, `Hex` |
| `spike/` (`src/debug/`) | Debug-only BLE feasibility test harness (`SpikeActivity`, `SpikeBleService`, `GattOpQueue`, `BleApiAdapter`), excluded from release builds |

---

## Technology Stack

| Area | Choice | Notes |
|---|---|---|
| Language & Build | Java 17, Gradle 9.6, AGP 9.5.3 | Version catalog in `gradle/libs.versions.toml` |
| Android SDK | `minSdk 31`, `compileSdk 37`, `targetSdk 37` | Java-only app & test code |
| UI & Navigation | XML Views, Material Components `1.12.0`, ViewBinding, Navigation `2.8.9`, Lifecycle `2.8.7` | Single-Activity + `NavHostFragment` |
| Crypto | `org.signal.forks:noise-java:0.1.1` (MIT) + Android Keystore | `Noise_XX_25519_ChaChaPoly_BLAKE2s`, X25519 static keys |
| Persistence | AndroidX Room `2.8.5` (Apache-2.0) + `net.zetetic:sqlcipher-android:4.21.0` (BSD-3-Clause) | Off-main-thread queries; Keystore-wrapped random passphrase |
| QR & Camera | `com.google.zxing:core:3.5.4` (Apache-2.0) + CameraX `1.4.2` (Apache-2.0) | Offline QR generation & scanning with `FLAG_SECURE` and lazy `CAMERA` permission |
| Testing | JUnit `4.13.2`, AndroidX Test, Espresso `3.7.0` | Deterministic `Clock` + `FakeTransport` + randomized codec/reassembler fuzzing |

---

## Development Status

- **Implemented & tested (`v0.8.0-alpha`):**
  - Core DI, threading model, `Outcome`/`ErrorCode`, `Sanitizer`, and manifest/logging audit scripts
  - Application framing, MTU-aware fragmentation, bounded reassembly, and `FakeTransport`
  - Keystore-wrapped X25519 identity, 40-digit safety numbers, `NoiseSession` (`Noise_XX_25519_ChaChaPoly_BLAKE2s`), and Room + SQLCipher storage
  - Adaptive launcher icons, light/dark wordmark branding, monochrome Material 3 onboarding, 3-tab navigation, and BLE discovery with rotating ephemeral IDs
  - Bidirectional BLE GATT transport (`GattServer`, `GattClient`, `GattOpQueue`), `ConnectionSessionManager`, `RequestRateLimiter`, `ConnectionsFragment`, `PersonPreviewFragment`, blocklists, and offline QR verification
  - Encrypted 1:1 messaging (`ChatManager`, `ReplayWindow`, `RoomChatRepository`, `ChatsFragment`, `ConversationFragment` with `FLAG_SECURE`, `MESSAGE`/`ACK` frames, delivery state tracking, and permanent conversation deletion)
  - Persisted outbox & ordered reconnect flush (`OutboxManager`, `RetryPolicy`, cold-start `SENDING` reconciliation, `ConnectionSessionManager.reconnectPeer`, exponential backoff to `FAILED` with manual retry)
  - Privacy controls, Settings & Hardening (`SettingsFragment` with edit profile, discoverability, session timeout, battery guidance, blocked keys disclosure, full data wipe/reset, theme switcher, expanded parser fuzzing, foreground-service auto-demote on session timeout, debug-spike isolation to `src/debug/`, and full-app R8 stripping of `NLog` — `74/74` JVM tests, `lint` `0` errors, `audit-manifest.sh` & `check-logging.sh` PASS)
- **Remaining:**
  - On-device instrumented verification (`OutboxPersistenceInstrumentedTest`, `SettingsFlowTest`, `adb` backup check) and live multi-device BLE hardware matrix (Phases 1, 3–6)
  - Owner threat-model review, external release signing config for `v1.0.0`, and Phase 8 campus field testing (APK sideload + Play Store)

---

## Build & Verification

```bash
# Unit tests (JVM: framing, fuzzing, FakeTransport, crypto/Noise XX, discovery aggregation)
./gradlew testDebugUnitTest

# Instrumented tests (Keystore, SQLCipher, Onboarding, Discovery UI; requires device/emulator)
./gradlew connectedDebugAndroidTest

# Static checks & builds
./gradlew lint
./gradlew assembleDebug
./gradlew assembleRelease

# Security & hygiene audits
./tools/audit-manifest.sh app/build/outputs/apk/release/app-release-unsigned.apk
./tools/check-logging.sh
```

---

## Git Workflow

- **Branches:** `main` (latest verified milestone), `feat/<scope>`, `spike/<scope>`, `fix/<scope>`
- **Commits:** Conventional Commits (`feat:`, `fix:`, `test:`, `refactor:`, `docs:`, `chore:`)
- **Releases & Tags:** Semantic version tags (`v0.1.0`, `v0.1.1-spike`, `v0.2.0`, `v0.3.0-alpha`, `v0.4.0-alpha`, `v0.5.0-alpha`, `v0.7.0-alpha`, `v0.8.0-alpha`) tracked in [CHANGELOG.md](CHANGELOG.md)

---

## License

Licensed under the [Apache License, Version 2.0](LICENSE). Copyright 2026 Suman Mandal.
