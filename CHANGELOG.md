# Changelog

All notable milestone versions for Nearo are documented here and tagged in Git.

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
