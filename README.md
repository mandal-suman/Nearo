# Nearo

**Connect with people around you.**

Nearo is a native Android application (Java) for accountless, internet-free, end-to-end encrypted messaging between nearby devices over Bluetooth Low Energy (BLE).

## Status

**Early development (Phase 0 complete):**
- Android Gradle build, version catalog, ViewBinding, and Material 3 base setup (`minSdk 31`, Java 17, package `com.nearo.app`).
- Core application infrastructure (`NearoApp`, `AppContainer`, named single-thread executors, debug-only `NLog`, `Outcome`/`ErrorCode`, injectable `Clock`) and JVM unit tests.
- Manifest permission audit and logging hygiene checks (`tools/audit-manifest.sh`, `tools/check-logging.sh`).
- BLE transport, Noise handshake, encrypted storage, and app screens are not implemented yet.

## Principles & Architecture

- **Offline & internet-free:** No `INTERNET` permission, no accounts, and no network-capable SDKs.
- **No location permissions:** Targets Android 12+ (`minSdk 31`) using Bluetooth permissions without location access.
- **Java & XML Views:** Pure Java app/test code, Android Views + Material Components (Material 3), ViewBinding, AndroidX Navigation & Lifecycle, and manual DI via `AppContainer`.
- **Planned security model:** Ephemeral rotating BLE discovery identifiers, Noise `XX` end-to-end encryption, consent-gated profile exchange, QR/safety-number verification, and Keystore-wrapped local database encryption.

## Repository Structure

```text
app/
  src/main/java/com/nearo/app/
    NearoApp.java        # Application entry point
    AppContainer.java    # Manual DI container
    MainActivity.java    # Single-Activity host
    util/                # Executors, NLog, Outcome, ErrorCode, Clock
  src/test/              # JVM unit tests
  src/androidTest/       # Instrumented tests
gradle/libs.versions.toml
tools/
  audit-manifest.sh      # Verifies release APK has no unexpected permissions
  check-logging.sh       # Enforces logging only through NLog
```

## Build & Checks

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew lint
./gradlew assembleRelease
./tools/audit-manifest.sh app/build/outputs/apk/release/app-release-unsigned.apk
./tools/check-logging.sh
```
