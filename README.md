<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="app/src/main/res/drawable-night-nodpi/nearo_logo.png" />
    <source media="(prefers-color-scheme: light)" srcset="app/src/main/res/drawable-nodpi/nearo_logo.png" />
    <img alt="Nearo" src="app/src/main/res/drawable-nodpi/nearo_logo.png" width="240" />
  </picture>
</p>

<h3 align="center">Connect with people around you — offline, encrypted, and accountless.</h3>

<p align="center">
  Nearby peer discovery and end-to-end encrypted 1:1 messaging over Bluetooth Low Energy with zero internet, zero location permissions, and monochrome Material 3 design.
</p>

<p align="center">
  <a href="https://github.com/mandal-suman/Nearo/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/mandal-suman/Nearo/actions/workflows/ci.yml/badge.svg" /></a>
  <img alt="Version" src="https://img.shields.io/badge/version-v0.9.0--alpha-171717?style=flat-square" />
  <img alt="Android API" src="https://img.shields.io/badge/Android-API%2031%2B%20(target%2037)-171717?style=flat-square&logo=android&logoColor=white" />
  <img alt="Java" src="https://img.shields.io/badge/Java-17-171717?style=flat-square" />
  <img alt="Transport" src="https://img.shields.io/badge/Transport-BLE%20Only-171717?style=flat-square&logo=bluetooth&logoColor=white" />
  <img alt="Internet and Location" src="https://img.shields.io/badge/Internet%20%26%20Location-None-171717?style=flat-square" />
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/License-Apache--2.0-171717?style=flat-square" /></a>
  <a href="https://deepwiki.com/mandal-suman/Nearo"><img alt="Ask DeepWiki" src="https://img.shields.io/badge/DeepWiki-Ask%20AI-171717?style=flat-square&logo=bookstack&logoColor=white" /></a>
</p>

<p align="center">
  <a href="#privacy--security-guarantees">Security Guarantees</a> ·
  <a href="#how-it-works">How It Works</a> ·
  <a href="#architecture">Architecture</a> ·
  <a href="#wire--cryptographic-profile">Protocol</a> ·
  <a href="#build-test--audit">Build &amp; Audits</a> ·
  <a href="#milestone--verification-status">Status</a> ·
  <a href="CONTRIBUTING.md">Contributing</a> ·
  <a href="SECURITY.md">Security Policy</a>
</p>

---

## Overview

**Nearo** is a local-first Android messaging application built for high-density physical spaces (such as campuses and events) where you want to discover and message nearby people without phone numbers, cloud servers, Wi-Fi, or cellular service.

Every architectural decision enforces two non-negotiable rules: **no network stack** and **no silent identity broadcast**.

---

## Privacy & Security Guarantees

| Property | Enforcement Mechanism |
|---|---|
| **Zero internet & zero accounts** | No `android.permission.INTERNET` and no analytics/network SDKs in the release dependency graph, enforced in CI by [tools/audit-manifest.sh](tools/audit-manifest.sh). |
| **Zero location permissions** | Targets Android 12+ (`minSdk 31`) using `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_ADVERTISE`, and `BLUETOOTH_CONNECT`. |
| **Private BLE discovery** | Discoverability is **off by default**. Advertisements broadcast only the Nearo service UUID, version byte (`0x01`), and an 8-byte random ephemeral ID rotated every 15 minutes and per session. |
| **Anonymous stranger view** | Unconnected peers appear in memory only with opaque labels (`Nearby user #N`) and coarse proximity (`Near`, `Medium`, `Far`) until mutual consent is established. |
| **End-to-end encryption** | Direct GATT links run `Noise_XX_25519_ChaChaPoly_BLAKE2s` with static X25519 keys, authenticated 4-byte frame headers, and a 64-entry per-sender sliding replay window. |
| **Hardware-backed local storage** | Long-term X25519 private keys and the random SQLCipher database passphrase are wrapped in Android Keystore (`AES-256-GCM`). Cloud backup and device transfer are disabled (`allowBackup="false"`). |
| **UI & release hardening** | Conversation and QR verification screens enforce `FLAG_SECURE`; R8 strips debug logging (`NLog`) and debug BLE spike code (`app/src/debug/`) from release APKs. |

---

## How It Works

1. **Opt-In Discovery:** Toggling discoverability starts `NearoForegroundService` (`connectedDevice`) and advertises a rotating 8-byte ephemeral ID while scanning under hardware-filtered BLE profiles.
2. **Mutual Consent & Noise Handshake:** Selecting a nearby peer opens a single-in-flight BLE GATT link (`GattClient` / `GattServer`), completes a `Noise_XX` handshake bound to `"Nearo/1" || SERVICE_UUID`, and exchanges consent frames (`CONN_REQUEST` / `CONN_ACCEPT` / `CONN_REJECT`) under per-peer rate limits.
3. **Encrypted Chat & Ordered Outbox:** Accepted contacts exchange encrypted `MESSAGE` and `ACK` frames. Messages flow through a deterministic SQLCipher-backed outbox (`QUEUED → SENDING → SENT → DELIVERED | FAILED`) with capped exponential backoff and ascending-sequence reconnect flush.
4. **Offline Trust Verification:** Contacts default to `UNVERIFIED` (Trust on First Use) until both users compare 40-digit safety numbers or scan each other's offline QR code in person.

---

## Architecture

Nearo separates Android BLE callbacks, pure-Java protocol/session logic, encrypted persistence, and XML Views behind strict package and single-thread executor boundaries:

```text
UI Layer (XML Views, Material 3 Monochrome, ViewBinding, NavHostFragment, ViewModel + LiveData)
  │
  ▼  nearo-msg (single-thread executor)
Domain & Messaging (DiscoverySessionManager, ConnectionSessionManager, NoiseSession, ChatManager, OutboxManager)
  │
  ├──▶ Transport Interface (Transport.java)  ◀── FakeTransport (deterministic fault injection)
  │       │
  │       ▼  nearo-ble (single-thread executor)
  │    Android BLE Stack (BleTransport, BleAdvertiser, BleScanner, GattServer, GattClient, GattOpQueue)
  │
  └──▶  nearo-db (single-thread executor)
     Crypto & Storage (IdentityManager, KeyStoreHelper, Fingerprint, Room + SQLCipher + PassphraseManager)
```

### Key Packages (`app/src/main/java/com/nearo/app/`)

| Package | Key Components & Responsibility |
|---|---|
| *Root* | `NearoApp`, `AppContainer` (singleton manual DI container), `MainActivity` (3-tab navigation: `Nearby`, `Chats`, `Connections`) |
| `crypto/` | `KeyStoreHelper`, `IdentityManager` (X25519), `PassphraseManager`, `Fingerprint` (40-digit safety numbers & QR payload codec) |
| `data/` | Room entities/DAOs, `AppDatabase` (SQLCipher-backed, exported schema `1.json`), `LocalSettingsStore`, `LocalProfileRepository`, `RoomContactRepository`, `RoomChatRepository` |
| `domain/` | Immutable models (`Contact`, `Conversation`, `ConversationPreview`, `Message`, `LocalProfile`, `NearbyPeer`, `PendingRequest`), `DiscoverySessionManager`, `SightingAggregator`, `ScanThrottleGuard`, `RequestRateLimiter` |
| `messaging/` | `frame/` (`ProtocolConstants`, `FrameCodec`, `FramePayloads`, `Fragmenter`, `Reassembler`), `session/` (`NoiseSession`, `ConnectionSessionManager`), `chat/` (`ChatManager`, `ReplayWindow`), `outbox/` (`OutboxManager`, `RetryPolicy`) |
| `transport/` | `Transport` abstraction, `FakeTransport` (loss/duplication/reorder/disconnect simulation), `ble/` (`BleAdvertiser`, `BleScanner`, `GattServer`, `GattClient`, `GattOpQueue`, `BleApiAdapter`, `BleTransport`, `AdvertPayloadCodec`, `BleCapabilityChecker`) |
| `service/` | `NearoForegroundService` (`connectedDevice` foreground service, Android 14+ permission guard, timeout auto-demote, Bluetooth state listener) |
| `ui/` | Monochrome M3 onboarding (`#FAFAFA`/`#171717` light, `#101010`/`#F4F4F4` dark), `DiscoveryFragment`, `ChatsFragment`, `ConversationFragment`, `ConnectionsFragment`, `PersonPreviewFragment`, `QrShowFragment`, `QrScanFragment`, `SettingsFragment`, `TrustBadgeHelper`, `WindowSecurityHelper` |
| `util/` | Named executors (`nearo-ble`, `nearo-msg`, `nearo-db`), `Outcome`/`ErrorCode`, debug-stripped `NLog`, `Clock`, `Sanitizer`, `Hex` |
| `spike/` (`src/debug/`) | Debug-only Phase 1 BLE feasibility harness (`SpikeActivity`, `SpikeBleService`), excluded from release builds via no-op `DebugToolsEntry` stub |

---

## Wire & Cryptographic Profile

| Parameter | Value |
|---|---|
| **Protocol Version** | `0x01` |
| **GATT Service UUID** | `42529c99-2c1a-4e4a-b8d9-894639ebf338` (RX `42529c9a-...`, TX `42529c9b-...`) |
| **BLE Advertising** | Option A Service Data (`0x01 \|\| 8-byte ephemeralId`), rotated every 15 min & per session |
| **Frame & Fragment Limits** | `4-byte` frame header (`version \| type \| u16 length`), `4096 B` max frame, `3-byte` fragment header |
| **Noise Pattern & Prologue** | `Noise_XX_25519_ChaChaPoly_BLAKE2s` with prologue `"Nearo/1" \|\| serviceUuid bytes` |
| **Replay & Rate Limits** | `64`-entry per-sender sliding replay window; max `3` connection requests / `10 min`, `60 s` rejection cooldown |
| **Link Timeouts** | Connect `10 s`, MTU `5 s`, Noise handshake `10 s`, Idle link `60 s`, max `3` concurrent links |

---

## Technology Stack

| Area | Choice | Notes |
|---|---|---|
| **Language & Build** | Java 17, Gradle 9.6, AGP 9.5.3 | Version catalog in [gradle/libs.versions.toml](gradle/libs.versions.toml); JDK 25 Gradle daemon toolchain |
| **Android SDK** | `minSdk 31`, `compileSdk 37`, `targetSdk 37` | Java-only application & test suites |
| **UI & Navigation** | XML Views, Material Components `1.12.0`, ViewBinding, Navigation `2.8.9`, Lifecycle `2.8.7` | Single-Activity + `NavHostFragment` |
| **Cryptography** | `org.signal.forks:noise-java:0.1.1` (MIT) + Android Keystore | `Noise_XX_25519_ChaChaPoly_BLAKE2s`, X25519 static keys |
| **Persistence** | AndroidX Room `2.8.5` (Apache-2.0) + `net.zetetic:sqlcipher-android:4.21.0` (BSD-3-Clause) | Keystore-wrapped random passphrase; off-main-thread queries |
| **QR & Camera** | `com.google.zxing:core:3.5.4` (Apache-2.0) + CameraX `1.4.2` (Apache-2.0) | Offline QR generation & scanning with lazy `CAMERA` permission |
| **Testing** | JUnit `4.13.2`, AndroidX Test, Espresso `3.7.0` | Deterministic `Clock`, `FakeTransport`, and randomized parser fuzzing |

---

## Milestone & Verification Status

Current baseline: **`v0.9.0-alpha`** on `main` (see [CHANGELOG.md](CHANGELOG.md) for detailed release notes).

| Verification Check | Latest Observed Result |
|---|---|
| **JVM unit & fuzz tests** (`./gradlew testDebugUnitTest`) | `108/108` passed (`0` failures, `0` skipped) |
| **On-device instrumented tests** (`./gradlew connectedDebugAndroidTest` on `SM-A376E`, Android 17 / API 37) | `9/9` passed (`StorageSecurity`, `Onboarding`, `Discovery`, `OutboxPersistence`, `SettingsFlow`) |
| **Backup exclusion** (`adb shell bmgr backupnow com.nearo.app`) | `Backup is not allowed` |
| **Static lint** (`./gradlew lint`) | `0` errors (`69` warnings) |
| **Release manifest & log hygiene** (`tools/audit-manifest.sh`, `tools/check-logging.sh`) | `PASS` (8 allowed manifest permissions; `NLog` stripped in release R8 APK) |

<details>
<summary><strong>Milestone Roadmap (Phases 0–8)</strong></summary>

- **Phases 0–7 (`v0.1.0` – `v0.8.0-alpha`, Complete):** Project setup & CI hygiene scripts, Phase 1 BLE spike (`src/debug/`), framing/reassembly + `FakeTransport`, Keystore + X25519 + SQLCipher storage, monochrome M3 onboarding & rotating BLE discovery, bidirectional GATT + Noise `XX` + consent/QR verification, encrypted 1:1 chat + replay protection, persisted outbox & ordered reconnect flush, privacy settings, full-app R8 optimization, and serialized DB wipe fix.
- **Phase 8 Release Prep (Ready for Field Execution):** External release signing pipeline (`keystore.properties` / `NEARO_KEYSTORE_*` + [keystore.properties.example](keystore.properties.example)), Play Store AAB (`bundleRelease`) + sideload APK verification script ([tools/package-release.sh](tools/package-release.sh)), and fixed-delay discovery scheduling for screen-off Doze wakeups.
- **Remaining before `v1.0.0`:**
  - Multi-phone physical BLE hardware compatibility matrix across distinct OEM chipsets (Phases 1, 3–6)
  - Owner release keystore creation (`keystore.properties`), threat-model sign-off, and 5–10 user campus field test execution

</details>

---

## Build, Test & Audit

```bash
# Run deterministic JVM unit & fuzz tests and compile instrumented tests
./gradlew testDebugUnitTest compileDebugAndroidTestJavaWithJavac

# Run on-device instrumented suite (Keystore, SQLCipher, Espresso flows; Android 12+ device)
./gradlew connectedDebugAndroidTest

# Run Android Lint and build debug / R8-optimized release APK & Play Store AAB
./gradlew lint
./gradlew assembleDebug
./gradlew assembleRelease bundleRelease

# Build + audit full release artifacts (APK + AAB, manifest permissions, logging, flags)
./tools/package-release.sh

# Or run individual security & hygiene checks directly
./tools/audit-manifest.sh app/build/outputs/apk/release/app-release-unsigned.apk
./tools/check-logging.sh
```

To produce signed release builds for sideload or Play Store upload without committing secrets, copy [keystore.properties.example](keystore.properties.example) to `keystore.properties` (gitignored) and point `storeFile` at your local `.jks` keystore (or export `NEARO_KEYSTORE_PATH`, `NEARO_KEYSTORE_PASSWORD`, `NEARO_KEY_ALIAS`, and `NEARO_KEY_PASSWORD`).

CI runs automatically on pushes to `main` and `dev`, and on pull requests targeting `main`, via [.github/workflows/ci.yml](.github/workflows/ci.yml).

---

## Git Workflow & Community

- **Branches:** Exactly two branches — `main` (protected, release-ready baseline) and `dev` (active development). Changes flow `dev` → `main` via pull request.
- **Commits:** Small, atomic [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `security:`, `test:`, `refactor:`, `perf:`, `docs:`, `build:`, `ci:`, `chore:`)
- **Releases & Tags:** Every accepted feature update increments `versionName` and `versionCode` with an annotated semantic version tag on `main` (`v0.1.0` through `v0.9.0-alpha`) tracked in [CHANGELOG.md](CHANGELOG.md)
- **Contributing:** Read [CONTRIBUTING.md](CONTRIBUTING.md) for package boundaries, threading rules, and pre-PR verification
- **Security:** Read [SECURITY.md](SECURITY.md) for cryptographic guarantees, accepted v1.0 limitations, and responsible disclosure

---

## License

Licensed under the [Apache License, Version 2.0](LICENSE). Copyright 2026 Suman Mandal.
