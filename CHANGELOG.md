# Changelog

All notable milestone versions for Nearo are documented here and tagged in Git.

## [v0.8.0-alpha] - 2026-12-08

### Changed
- **Release & Field-Test Readiness:**
  - Synced `NearoForegroundService` lifecycle with `DiscoverySessionManager` multi-observer state updates (`addObserver`/`removeObserver`) so the persistent notification automatically updates when discoverability changes and demotes/stops cleanly when a discovery session auto-pauses at timeout.
  - Guarded `QrScanFragment` UI-thread frame callback against detached-fragment `IllegalStateException` during rapid back navigation.
  - Isolated the Phase 1 BLE spike (`SpikeActivity`, `SpikeBleService`, `activity_spike.xml`, spike strings) into `app/src/debug/` with a release no-op `DebugToolsEntry` stub so release APKs contain zero spike/test activities, services, or strings.
  - Enabled full-app R8 optimization (`optimization { enable = true }`) with documented keep rules in `rules.keep` and `-assumenosideeffects` on `NLog`, verified via `mapping.txt` (`NLog` stripped from release DEX, zero spike entries in release manifest, `74/74` JVM tests, `lint` `0` errors, `tools/audit-manifest.sh` PASS, `tools/check-logging.sh` PASS).

## [v0.7.0-alpha] - 2026-12-08

### Added
- Privacy controls, settings, and hardening (`SettingsFragment`, `SettingsViewModel`, `ProfileSetupFragment` edit mode, `LocalSettingsStore` theme mode + `AppCompatDelegate` integration):
  - Grouped Settings sections per `uiux.md` §§10.9–10.10: Profile + Edit profile (broadcasting updated `PROFILE` frames over active accepted links), Discovery & visibility (discoverable switch, configurable 5/10/15/30-min session timeout synced with `DiscoverySessionManager`, battery optimization guidance), Privacy & blocking (blocked key count + honest accountless limitation note, Delete-all-data confirmation wiping DB/keys/prefs/sessions and regenerating identity), Appearance (System/Light/Dark), and About Nearo.
  - Expanded parser fuzzing (`NoiseSessionTest` 3,000-iteration handshake/AEAD fuzz, `AdvertPayloadCodecTest` 5,000-iteration service data fuzz, `FingerprintTest` 3,000-iteration QR payload fuzz) and Espresso `SettingsFlowTest`.
  - Updated `docs/threat-model.md` and audited release APK (`73/73` JVM unit tests, `lint` `0` errors, R8 `assembleRelease`, `tools/audit-manifest.sh` PASS with 8 allowed entries, `tools/check-logging.sh` PASS, `allowBackup=false` and `debuggable=false` verified via `aapt2`, `:app:dependencies` verified free of network/analytics SDKs).

## [v0.6.0-alpha] - 2026-12-08

### Added
- Persisted outbox, retry policy, and ordered reconnect flush (`RetryPolicy`, `OutboxManager`, `MessageStore`, `RoomChatRepository`, `RoomContactRepository`, `ConnectionSessionManager`, `ChatManager`):
  - Capped exponential backoff (`RetryPolicy`: 5 retries, 2 s base, 60 s max, 15 s ACK timeout) transitioning exhausted retries to `FAILED` with manual retry reset.
  - Interrupted `SENDING` reconciliation on cold start, deadlock-free background DB preload (`RoomContactRepository` / `RoomChatRepository`), sequential ascending-`seq` outbox flush on `onAcceptedLinkReady`, and `ConnectionSessionManager.reconnectPeer` for known active session handles.
  - Verified with `RetryPolicyTest`, `OutboxManagerTest` (`FakeTransport` + virtual `Clock`), and `OutboxPersistenceInstrumentedTest` (simulated process death + SQLCipher restart).

## [v0.5.0-alpha] - 2026-12-06

### Added
- Encrypted 1:1 messaging layer (`ChatManager`, `ReplayWindow`, `MessageStore`, `ChatRepository`, `RoomChatRepository`, `ConversationPreview`) supporting Noise-sealed `MESSAGE` and `ACK` frames over accepted links, 64-entry per-sender sliding sequence replay window, duplicate ID rejection, inbound text sanitization, monotonic `QUEUED → SENDING → SENT → DELIVERED | FAILED` state machine, manual retry, and chronological stream-preserving message sorting.
- `ConnectionSessionManager` multi-listener API (`addListener`/`removeListener`), `sendEncryptedFrame`, `isAcceptedLinkActive`, and pre-transmit Noise split readiness ordering.
- Monochrome Material 3 Chats & Conversation UI (`ChatsFragment`, `ConversationListAdapter`, `ConversationFragment`, `MessageAdapter`, `ChatViewModel`, `WindowSecurityHelper`, `PersonPreviewFragment` `"Message"` entry point) with `FLAG_SECURE` on conversations, restrained live/offline status banner, 1000-char composer, and permanent conversation deletion.
- Verified with `62/62` JVM unit tests (`ReplayWindowTest`, `ChatManagerFakeTransportTest` covering round-trip ACK, offline queue, wire duplicate, ACK loss + retry, mid-send disconnect, out-of-order sequences, and replay rejection), `7/7` instrumented tests on Samsung `SM-A376E` (Android 17, `ChatFlowTest` + full suite), `lint` (`0` errors, `69` warnings), `assembleDebug`, `assembleRelease`, `tools/audit-manifest.sh` (`PASS`, 8 allowed entries), and `tools/check-logging.sh` (`PASS`).

## [v0.4.0-alpha] - 2026-12-06

### Added
- BLE GATT transport & serialization (`GattServer`, `GattClient`, `GattOpQueue`, `BleApiAdapter`, `BleTransport`) supporting bidirectional Noise XX handshake and framed control traffic with single-in-flight GATT operation queuing, `TRANSPORT_LE`, MTU negotiation (`517`), API 33+ compat, and `closeAllGatt()` lifecycle cleanup.
- Pure-Java Noise `XX` session & consent manager (`NoiseSession`, `ConnectionSessionManager`, `RequestRateLimiter`, `ContactStore`, `PendingRequest`, `ContactRepository`, `RoomContactRepository`) implementing `Noise_XX_25519_ChaChaPoly_BLAKE2s` with prologue `"Nearo/1" || SERVICE_UUID`, 4-byte frame header AEAD associated data, 3-link connection cap, 10 s handshake timeout, 60 s idle timeout, simultaneous-connect tie-break, post-split silent drop for blocked keys, per-peer rate limiting (3 requests / 10 min, 60 s rejection cooldown), and `CONN_REQUEST`/`CONN_ACCEPT`/`CONN_REJECT`/`PROFILE` state transitions.
- Connections, person preview, blocklist, and offline QR verification UI (`ConnectionsFragment`, `ConnectionsViewModel`, `PersonPreviewFragment`, `QrShowFragment`, `QrScanFragment`, `QrBitmapCodec`, `TrustBadgeHelper`, `PendingRequestAdapter`, `ContactAdapter`, `BlockedKeyAdapter`) backed by `com.google.zxing:core:3.5.4` and CameraX `1.4.2`, with `FLAG_SECURE` enforced on QR screens and lazy runtime `CAMERA` permission gating.
- Verified with `54/54` JVM unit tests (`NoiseSessionTest`, `ConnectionSessionManagerTest`, `RequestRateLimiterTest`, `QrBitmapCodecTest`, plus all existing suites), `6/6` instrumented tests on Samsung `SM-A376E` (Android 17), `lint` (`0` errors), `tools/audit-manifest.sh` (`PASS`, 8 allowed entries, zero `INTERNET` or `ACCESS_NETWORK_STATE`), and `tools/check-logging.sh` (`PASS`).

## [v0.3.0-alpha] - 2026-12-06

### Added
- BLE discovery layer (`AdvertPayloadCodec`, `BleAdvertiser`, `BleScanner`, `BleTransport`, `BleCapabilityChecker`) using low-power filtered scanning, Option A Service Data (`0x01 || 8B ephemeralId`), and `SecurityException` guards.
- Pure-Java discovery domain (`DiscoverySessionManager`, `SightingAggregator`, `ScanThrottleGuard`, `EphemeralIdGenerator`) with discoverability off by default, 15-minute ephemeral ID rotation, 10-minute session timeout, 30-second entry TTL, RSSI moving average (`NEAR`/`MEDIUM`/`FAR`), 50-peer cap, and 500 ms per-ID rate limiting.
- `NearoForegroundService` (`connectedDevice`) with Android 14+ runtime-permission gating and Bluetooth adapter state handling.
- 3-tab Material 3 navigation (`Nearby`, `Chats`, `Connections`) + top-bar `SettingsFragment`, full `DiscoveryFragment` state coverage, and unit/Espresso tests (`48/48` JVM tests, `5/5` instrumented tests on Samsung `SM-A376E` Android 17).
- Updated root `README.md` with adaptive light/dark Nearo logos, badges, architecture, tech stack, and git workflow.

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
