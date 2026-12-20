# Contributing to Nearo

Thank you for helping improve **Nearo**. Nearo is a security-first, internet-free Android application written in **Java 17** with XML Views and Material 3. Please review these engineering invariants before opening a pull request.

## Engineering Rules

1. **Java only in app/test code:** All application, unit test, and instrumented test code is written in Java 17.
2. **Zero `INTERNET` or location permissions:** Never add `android.permission.INTERNET`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, or any dependency that pulls network/analytics/telemetry permissions into the merged release manifest.
3. **Strict package boundaries:**
   - No `android.bluetooth.*` imports outside `app/src/main/java/com/nearo/app/transport/ble/` (and debug-only `app/src/debug/java/com/nearo/app/spike/`).
   - `domain/` and `messaging/` must remain pure Java with zero Android UI imports so all protocol, session, and outbox logic runs deterministically on the JVM.
4. **Threading model (`AppContainer` / `Executors`):**
   - **Main thread:** UI rendering only. Never block it with BLE, crypto, or database I/O.
   - **`nearo-ble`:** Single-threaded executor owning all Android BLE / GATT calls and callbacks.
   - **`nearo-msg`:** Single-threaded executor owning discovery session state, Noise `XX` sessions, framing, chat, and outbox logic.
   - **`nearo-db`:** Single-threaded executor owning Room + SQLCipher queries and writes.
5. **Logging hygiene:** Never use `android.util.Log`, `System.out`/`System.err`, or `printStackTrace()` directly—use `NLog` (stripped completely by R8 in release builds). Never log private keys, session keys, passphrases, plaintext message bodies, raw frames, or profile text.
6. **Hostile input assumption:** Validate lengths, bounds, and protocol versions on every inbound BLE frame and QR payload; sanitize inbound display text with `Sanitizer` before storage or display.

## Local Verification Checklist

Run these checks before committing or opening a pull request:

```bash
# 1. JVM unit tests & AndroidTest compilation
./gradlew testDebugUnitTest compileDebugAndroidTestJavaWithJavac

# 2. Static lint & release R8 build
./gradlew lint assembleRelease

# 3. Manifest permission & logging hygiene audits
./tools/audit-manifest.sh app/build/outputs/apk/release/app-release-unsigned.apk
./tools/check-logging.sh
```

If you modify BLE, Room/SQLCipher, Keystore, foreground service, or UI flows, also run `./gradlew connectedDebugAndroidTest` on a physical Android device (Android 12+ / API 31+).

## Git Workflow

- **Two branches only:** Nearo maintains exactly two long-lived branches: `main` and `dev`. Do not create `feat/*`, `fix/*`, `chore/*`, `docs/*`, `hotfix/*`, `release/*`, or `spike/*` branches.
  - `main`: Protected, release-ready baseline. Receives accepted changes via pull request from `dev` only; never push directly or force-push.
  - `dev`: Active implementation and integration branch. Work on one feature or tightly related fix at a time and keep it buildable.
- **Commits:** Make small, atomic [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `security:`, `test:`, `refactor:`, `perf:`, `docs:`, `build:`, `ci:`, `chore:`).
- **Versioning & Releases:** Every accepted feature update increments both `versionName` and `versionCode` in `app/build.gradle.kts` and updates `CHANGELOG.md` and `README.md`. Open a pull request from `dev` to `main` (the only permitted PR direction), require CI to pass, merge, tag the release on `main` (`vMAJOR.MINOR.PATCH`), and fast-forward `dev` to `main`.
- **Pull requests:** Keep changes focused on one concern, add unit/instrumented tests for new behavior or bug fixes, and verify CI passes before merging to `main`.
