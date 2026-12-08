# Changelog

All notable milestone versions for **Nearo** are documented here following [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and tagged in Git using semantic versioning.

## [Unreleased]

## [v0.9.0-alpha] - 2026-12-08

### Added & Changed
- **Phase 8 Release Distribution & Field-Test Prep:**
  - Wired optional external release signing (`keystore.properties` or `NEARO_KEYSTORE_*` environment variables) into `app/build.gradle.kts` alongside [keystore.properties.example](keystore.properties.example) without committing secrets or breaking unsigned CI builds.
  - Added [tools/package-release.sh](tools/package-release.sh) to build and verify both the sideload `.apk` (`assembleRelease`) and Play Store `.aab` (`bundleRelease`), checking `tools/audit-manifest.sh`, `tools/check-logging.sh`, `debuggable=false`, and `allowBackup=false`.
  - Updated `DiscoverySessionManager` periodic timers (`rotateEphemeralId`, `onTick`) from `scheduleAtFixedRate` to `scheduleWithFixedDelay` so waking from screen-off / Doze sleep never triggers burst catch-up ID rotations.

### Fixed & Verified
- **Encrypted DB Wipe Serialization & Device Verification (`SM-A376E`, Android 17):**
  - Added `LocalProfileRepository.runWithDatabase` backed by a `ReentrantReadWriteLock` so `deleteAllLocalData()` cannot close the SQLCipher connection pool mid-query, and removed a stale `!db.isOpen()` pre-query guard that returned `false` on freshly opened Room instances before their first query.
  - Verified `9/9` instrumented tests passing on Samsung `SM-A376E` (Android 17, API 37), including `OutboxPersistenceInstrumentedTest` and `SettingsFlowTest`, and confirmed backup exclusion on device (`adb shell bmgr backupnow com.nearo.app` → `Backup is not allowed`).
- **Repository & CI Documentation:**
  - Added [LICENSE](LICENSE) (Apache-2.0), [CONTRIBUTING.md](CONTRIBUTING.md), [SECURITY.md](SECURITY.md), GitHub Actions CI workflow ([.github/workflows/ci.yml](.github/workflows/ci.yml)), fixed the Ask DeepWiki badge in [README.md](README.md), and reorganized documentation.

## [v0.8.0-alpha] - 2026-12-08

### Changed
- **Release & Field-Test Readiness:**
  - Synced `NearoForegroundService` lifecycle with `DiscoverySessionManager` multi-observer state updates (`addObserver`/`removeObserver`) so the persistent notification updates on discoverability changes and demotes/stops automatically when a discovery session auto-pauses at timeout.
  - Guarded `QrScanFragment` UI-thread frame callback against detached-fragment `IllegalStateException` during rapid back navigation.
  - Isolated the Phase 1 BLE spike (`SpikeActivity`, `SpikeBleService`, `activity_spike.xml`, spike strings) into `app/src/debug/` with a release no-op `DebugToolsEntry` stub so release APKs contain zero spike/test activities, services, or strings.
  - Enabled full-app R8 optimization (`optimization { enable = true }`) with documented keep rules in `rules.keep` and `-assumenosideeffects` on `NLog`, verified via `mapping.txt` (`NLog` stripped from release DEX, zero spike entries in release manifest, `74/74` JVM tests, `lint` `0` errors, `tools/audit-manifest.sh` PASS, `tools/check-logging.sh` PASS).

## [v0.7.0-alpha] - 2026-12-08

### Added
- **Privacy Controls, Settings & Hardening** (`SettingsFragment`, `SettingsViewModel`, `ProfileSetupFragment` edit mode, `LocalSettingsStore` theme mode + `AppCompatDelegate`):
  - Grouped Settings sections: Profile + Edit profile (broadcasting updated `PROFILE` frames over active accepted links), Discovery & visibility (discoverable switch, configurable 5/10/15/30-min session timeout synced with `DiscoverySessionManager`, battery optimization guidance), Privacy & blocking (blocked key count + accountless limitation notice, Delete-all-data confirmation wiping DB/keys/prefs/sessions and regenerating identity), Appearance (System/Light/Dark), and About Nearo.
  - Expanded parser fuzzing (`NoiseSessionTest` 3,000-iteration handshake/AEAD fuzz, `AdvertPayloadCodecTest` 5,000-iteration service data fuzz, `FingerprintTest` 3,000-iteration QR payload fuzz) and Espresso `SettingsFlowTest`.
  - Audited release APK (`73/73` JVM unit tests, `lint` `0` errors, R8 `assembleRelease`, `tools/audit-manifest.sh` PASS with 8 allowed entries, `tools/check-logging.sh` PASS, `allowBackup=false` and `debuggable=false` verified via `aapt2`, `:app:dependencies` free of network/analytics SDKs).

## [v0.6.0-alpha] - 2026-12-08

### Added
- **Persisted Outbox, Retry Policy & Ordered Reconnect Flush** (`RetryPolicy`, `OutboxManager`, `MessageStore`, `RoomChatRepository`, `RoomContactRepository`, `ConnectionSessionManager`, `ChatManager`):
  - Capped exponential backoff (`RetryPolicy`: 5 retries, 2 s base, 60 s max, 15 s ACK timeout) transitioning exhausted retries to `FAILED` with manual retry reset.
  - Interrupted `SENDING` reconciliation on cold start, deadlock-free background DB preload (`RoomContactRepository` / `RoomChatRepository`), sequential ascending-`seq` outbox flush on `onAcceptedLinkReady`, and `ConnectionSessionManager.reconnectPeer` for known active session handles.
  - Verified with `RetryPolicyTest`, `OutboxManagerTest` (`FakeTransport` + virtual `Clock`), and `OutboxPersistenceInstrumentedTest` (simulated process death + SQLCipher restart).

## [v0.5.0-alpha] - 2026-12-06

### Added
- **Encrypted 1:1 Messaging** (`ChatManager`, `ReplayWindow`, `MessageStore`, `ChatRepository`, `RoomChatRepository`, `ConversationPreview`): Noise-sealed `MESSAGE` and `ACK` frames over accepted links, 64-entry per-sender sliding sequence replay window, duplicate ID rejection, inbound text sanitization, monotonic `QUEUED → SENDING → SENT → DELIVERED | FAILED` state machine, manual retry, and chronological stream-preserving message sorting.
- `ConnectionSessionManager` multi-listener API (`addListener`/`removeListener`), `sendEncryptedFrame`, `isAcceptedLinkActive`, and pre-transmit Noise split readiness ordering.
- Monochrome Material 3 Chats & Conversation UI (`ChatsFragment`, `ConversationListAdapter`, `ConversationFragment`, `MessageAdapter`, `ChatViewModel`, `WindowSecurityHelper`, `PersonPreviewFragment` `"Message"` entry point) with `FLAG_SECURE`, restrained live/offline status banner, 1000-char composer, and permanent conversation deletion.
- Verified with `62/62` JVM unit tests (`ReplayWindowTest`, `ChatManagerFakeTransportTest`), `7/7` instrumented tests on Samsung `SM-A376E` (Android 17), `lint` (`0` errors, `69` warnings), `assembleDebug`, `assembleRelease`, `tools/audit-manifest.sh` (`PASS`), and `tools/check-logging.sh` (`PASS`).

## [v0.4.0-alpha] - 2026-12-06

### Added
- **BLE GATT Transport & Serialization** (`GattServer`, `GattClient`, `GattOpQueue`, `BleApiAdapter`, `BleTransport`): bidirectional Noise `XX` handshake and framed control traffic with single-in-flight GATT operation queuing, `TRANSPORT_LE`, MTU negotiation (`517`), API 33+ compat, and `closeAllGatt()` lifecycle cleanup.
- **Noise `XX` Session & Consent Manager** (`NoiseSession`, `ConnectionSessionManager`, `RequestRateLimiter`, `ContactStore`, `PendingRequest`, `ContactRepository`, `RoomContactRepository`): `Noise_XX_25519_ChaChaPoly_BLAKE2s` with prologue `"Nearo/1" || SERVICE_UUID`, 4-byte header AEAD associated data, 3-link connection cap, 10 s handshake timeout, 60 s idle timeout, simultaneous-connect tie-break, post-split silent drop for blocked keys, per-peer rate limiting (3 requests / 10 min, 60 s rejection cooldown), and `CONN_REQUEST`/`CONN_ACCEPT`/`CONN_REJECT`/`PROFILE` state transitions.
- **Connections & Offline QR Verification UI** (`ConnectionsFragment`, `ConnectionsViewModel`, `PersonPreviewFragment`, `QrShowFragment`, `QrScanFragment`, `QrBitmapCodec`, `TrustBadgeHelper`) backed by `com.google.zxing:core:3.5.4` and CameraX `1.4.2`, with `FLAG_SECURE` enforced on QR screens and lazy runtime `CAMERA` permission gating.
- Verified with `54/54` JVM unit tests, `6/6` instrumented tests on Samsung `SM-A376E` (Android 17), `lint` (`0` errors), `tools/audit-manifest.sh` (`PASS`, 8 allowed entries), and `tools/check-logging.sh` (`PASS`).

## [v0.3.0-alpha] - 2026-12-06

### Added
- **BLE Discovery Layer** (`AdvertPayloadCodec`, `BleAdvertiser`, `BleScanner`, `BleTransport`, `BleCapabilityChecker`) using low-power filtered scanning, Option A Service Data (`0x01 || 8B ephemeralId`), and `SecurityException` guards.
- **Pure-Java Discovery Domain** (`DiscoverySessionManager`, `SightingAggregator`, `ScanThrottleGuard`, `EphemeralIdGenerator`) with discoverability off by default, 15-minute ephemeral ID rotation, 10-minute session timeout, 30-second entry TTL, RSSI moving average (`NEAR`/`MEDIUM`/`FAR`), 50-peer cap, and 500 ms per-ID rate limiting.
- `NearoForegroundService` (`connectedDevice`) with Android 14+ runtime-permission gating and Bluetooth adapter state handling.
- 3-tab Material 3 navigation (`Nearby`, `Chats`, `Connections`) + top-bar `SettingsFragment`, full `DiscoveryFragment` state coverage, and unit/Espresso tests (`48/48` JVM tests, `5/5` instrumented tests on Samsung `SM-A376E` Android 17).

## [v0.2.0] - 2026-12-06

### Added
- Pure-Java application framing (`ProtocolConstants`, `FrameType`, `Frame`, `FrameCodec`, `FramePayloads`, `Fragmenter`, bounded `Reassembler`) with 5,000-iteration fuzz tests.
- `Transport` interface and deterministic fault-injecting `FakeTransport`.
- Cryptographic identity and local storage: `KeyStoreHelper` (`AES-256-GCM`), `IdentityManager` (X25519 via `noise-java:0.1.1`), `PassphraseManager`, `Fingerprint` (40-digit safety numbers & QR payload codec), Room `2.8.5` + `sqlcipher-android:4.21.0`, exported schema `1.json`, and `allowBackup="false"` with full data-extraction exclusions.
- Monochrome Material 3 tokens, adaptive light/dark launcher icon & wordmark branding, and 4-screen onboarding flow verified on Samsung `SM-A376E` (`StorageSecurityInstrumentedTest`, `OnboardingFlowTest`, `espresso-core:3.7.0`).

## [v0.1.1-spike] - 2026-12-06

### Added
- Phase 1 BLE feasibility spike (`SpikeActivity`, `SpikeBleService`, `GattOpQueue`, `BleApiAdapter`, `SpikeFragmenter`, `SpikeReassembler`, `SpikeStats`) testing Option A/B advertisement layouts, MTU negotiation, 1 KB / 4 KB fragmented transfers, and 100-cycle GATT reliability.

## [v0.1.0] - 2026-12-06

### Added
- Initial Android Java project setup (`minSdk 31`, `compileSdk 37`, Java 17, ViewBinding, version catalog), `NearoApp`, `AppContainer`, named executors (`nearo-ble`, `nearo-msg`, `nearo-db`), `Outcome`/`ErrorCode`, `NLog`, `Clock`, `tools/audit-manifest.sh`, and `tools/check-logging.sh`.

[Unreleased]: https://github.com/mandal-suman/Nearo/compare/v0.9.0-alpha...HEAD
[v0.9.0-alpha]: https://github.com/mandal-suman/Nearo/compare/v0.8.0-alpha...v0.9.0-alpha
[v0.8.0-alpha]: https://github.com/mandal-suman/Nearo/compare/v0.7.0-alpha...v0.8.0-alpha
[v0.7.0-alpha]: https://github.com/mandal-suman/Nearo/compare/v0.6.0-alpha...v0.7.0-alpha
[v0.6.0-alpha]: https://github.com/mandal-suman/Nearo/compare/v0.5.0-alpha...v0.6.0-alpha
[v0.5.0-alpha]: https://github.com/mandal-suman/Nearo/compare/v0.4.0-alpha...v0.5.0-alpha
[v0.4.0-alpha]: https://github.com/mandal-suman/Nearo/compare/v0.3.0-alpha...v0.4.0-alpha
[v0.3.0-alpha]: https://github.com/mandal-suman/Nearo/compare/v0.2.0...v0.3.0-alpha
[v0.2.0]: https://github.com/mandal-suman/Nearo/compare/v0.1.1-spike...v0.2.0
[v0.1.1-spike]: https://github.com/mandal-suman/Nearo/compare/v0.1.0...v0.1.1-spike
[v0.1.0]: https://github.com/mandal-suman/Nearo/releases/tag/v0.1.0
