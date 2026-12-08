# Nearo Master Engineering & Workflow Instructions

> Single source of truth for day-to-day development, architecture invariants, security rules, and Git/release workflow on **Nearo**.
> Keep this file concise and aligned with [README.md](README.md), [CONTRIBUTING.md](CONTRIBUTING.md), [SECURITY.md](SECURITY.md), and [CHANGELOG.md](CHANGELOG.md).

---

## 1. Project Overview & Tech Stack

- **Product:** Offline, accountless, internet-free, E2E-encrypted 1:1 messaging over Bluetooth Low Energy (BLE).
- **v1.0 Scope:** Direct 1:1 Android-to-Android discovery, consent, QR/safety-number verification, and encrypted text chat. No mesh/relay, groups, media/files, cloud backup, accounts, servers, or analytics SDKs.
- **Stack (`gradle/libs.versions.toml`, `app/build.gradle.kts`):**
  - **Language & SDK:** Pure **Java 17** (`app/src/`), `minSdk 31`, `compileSdk 37`, `targetSdk 37`. No Kotlin, Jetpack Compose, Coroutines, RxJava, or Hilt/Dagger in app or test code.
  - **Build:** Gradle `9.6.0`, AGP `9.5.3`, Gradle daemon toolchain JDK `25` (locally `/snap/android-studio/current/jbr`).
  - **UI:** XML Views, Material Components (`1.12.0`), monochrome Material 3 tokens, ViewBinding, `NavHostFragment` (`navigation` `2.8.9`), `ViewModel` + `LiveData` (`lifecycle` `2.8.7`).
  - **Crypto & Storage:** `org.signal.forks:noise-java:0.1.1` (`Noise_XX_25519_ChaChaPoly_BLAKE2s`), Android Keystore (`AES-256-GCM`), Room `2.8.5` + `net.zetetic:sqlcipher-android:4.21.0`.
  - **QR & Camera:** `com.google.zxing:core:3.5.4` + CameraX `1.4.2` (do not upgrade CameraX blindly without checking `audit-manifest.sh`—newer versions pulled `media3-common` with `ACCESS_NETWORK_STATE`).
  - **DI:** Manual singleton wiring in `AppContainer` (owned by `NearoApp`).

---

## 2. Non-Negotiable Engineering & Security Invariants

1. **Zero `INTERNET` or location permissions:** Never add `INTERNET`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, or any dependency that merges network/telemetry permissions. Verified via `tools/audit-manifest.sh`.
2. **Strict package boundaries (enforced in CI):**
   - `android.bluetooth.*` imports are allowed **only** in `app/src/main/java/com/nearo/app/transport/ble/` (and debug-only `app/src/debug/java/com/nearo/app/spike/`).
   - `app/src/main/java/com/nearo/app/domain/` and `app/src/main/java/com/nearo/app/messaging/` must stay **pure Java** with zero Android UI imports (`android.view`, `android.widget`, `androidx.fragment`, `Activity`/`Fragment`/`Service`).
3. **Single-thread executor model (`AppContainer` / `util/Executors`):**
   - **Main thread:** UI rendering only. Never perform BLE, crypto, or DB I/O on main.
   - **`nearo-ble`:** Owns all Android BLE / GATT API calls and callbacks. One outstanding GATT op at a time (`GattOpQueue`); always call `gatt.close()` on teardown; catch `SecurityException` around every Bluetooth call.
   - **`nearo-msg`:** Owns discovery session state, Noise `XX` sessions, framing/reassembly, chat, and outbox decisions.
   - **`nearo-db`:** Owns Room + SQLCipher queries/writes. Coordinate DB wipes/reads through `LocalProfileRepository.runWithDatabase` (`ReentrantReadWriteLock`). Never enable `allowMainThreadQueries()`.
4. **Error handling & hostile input:**
   - Return `Outcome<T>` + `ErrorCode` for expected transport/messaging/crypto failures; never use exceptions for control flow or swallow errors silently.
   - Treat every inbound BLE frame and QR payload as attacker-controlled: validate version, lengths, and bounds before parsing; sanitize display text with `Sanitizer` before storage/UI.
5. **Logging hygiene (`tools/check-logging.sh`):**
   - Use `NLog` everywhere (guarded by `BuildConfig.DEBUG` and stripped in release DEX via `-assumenosideeffects` in `app/src/main/keepRules/rules.keep`).
   - Never use `android.util.Log`, `System.out`/`System.err`, or `printStackTrace()` directly in `app/src/main/java`.
   - Never log private keys, session keys, SQLCipher passphrases, plaintext messages, raw frames, or profile text in any build.
6. **Storage, backup & screen security:**
   - Keep `android:allowBackup="false"`, `backup_rules.xml`, and `data_extraction_rules.xml` excluding all data.
   - Enforce `FLAG_SECURE` via `WindowSecurityHelper` on `ConversationFragment`, `QrShowFragment`, and `QrScanFragment`.
   - Never store raw identity keys or unencrypted secrets in `SharedPreferences`, Room, or logs.

---

## 3. UI & Design Rules

- **Monochrome Material 3 only:** Use tokens in `res/values/colors.xml`, `res/values-night/colors.xml`, `dimens.xml`, `styles.xml`, and `themes.xml`. No dynamic Material You wallpaper colors, no hardcoded colors/dimensions/text in layouts or Java code; all user-facing text belongs in `res/values/strings.xml`.
- **Lifecycle:** Observe `LiveData` with `getViewLifecycleOwner()`, clear ViewBinding in `onDestroyView()`, and keep long-lived BLE state in `NearoForegroundService` (`connectedDevice`) / ViewModels rather than Fragments.
- **Honest states:** Distinguish `Nearby` (unconnected ephemeral sighting) from `Connecting`, `Connected` (active Noise `XX` link), and message states (`QUEUED`/`SENDING` → `SENT` → `DELIVERED` | `FAILED`). Hide stranger names/bios until mutual `CONN_ACCEPT`.
- **Accessibility:** Minimum `48dp` touch targets, `contentDescription` on icon controls, never convey trust (`UNVERIFIED` / `VERIFIED`) or message status by color alone.

---

## 4. Wire & Cryptographic Quick Reference

Defined in `ProtocolConstants.java`, `FrameCodec.java`, `Fragmenter.java`, `NoiseSession.java`, and `ReplayWindow.java`:

- **Protocol Version:** `0x01`
- **BLE GATT UUIDs:** Service `42529c99-2c1a-4e4a-b8d9-894639ebf338`, RX `42529c9a-...` (write), TX `42529c9b-...` (notify + CCCD `0x2902`).
- **Advertising:** Discoverability **off by default**. Option A Service Data (`0x01 || 8-byte random ephemeralId`), rotated every `15 min` and per session via Doze-safe `scheduleWithFixedDelay` (`10 min` default session timeout).
- **Framing & Fragmentation:** `4-byte` frame header (`version | type | u16 length`), `4096 B` max frame; `3-byte` fragment header (`frameId | fragIndex | fragTotal`), max `255` fragments, `5 s` reassembly timeout, max `2` concurrent partial frames per direction; requested ATT MTU `517`.
- **Noise & Limits:** `Noise_XX_25519_ChaChaPoly_BLAKE2s` with prologue `"Nearo/1" || serviceUuid bytes`, `4-byte` header as AEAD associated data. Max `3` concurrent links, timeouts `10 s` connect / `5 s` MTU / `10 s` handshake / `60 s` idle.
- **Abuse & Replay Controls:** `64`-entry per-sender sliding `ReplayWindow`, duplicate `messageId` drop, max `3` connection requests per `10 min`, `60 s` rejection cooldown, silent link drop post-handshake for `BlockedKey` entries.

---

## 5. Git Workflow Management

### Branching
- `main`: Protected, always-green baseline matching verified milestones. Never force-push or rewrite `main` history.
- Create focused short-lived branches from `main` using descriptive scopes:
  - `feat/<scope>` (e.g., `feat/ble-reconnect`, `feat/qr-fallback`)
  - `fix/<scope>` (e.g., `fix/db-wipe-lock`, `fix/gatt-133-backoff`)
  - `chore/<scope>` (build, dependencies, CI, cleanup)
  - `docs/<scope>` (documentation updates)
  - `spike/<scope>` (throwaway hardware/API experiments)
- Avoid vague branch names like `phase-N/...` or `wip`.

### Commits & PRs
- Follow **Conventional Commits**: `feat:`, `fix:`, `test:`, `refactor:`, `docs:`, `chore:` (optional `(scope):` e.g., `fix(storage): ...`).
- Keep one logical concern per commit; explain **why** in the body when non-obvious.
- Every commit pushed to `main` or a PR must compile, pass unit tests, and pass `tools/check-logging.sh`.
- Add regression tests for every bug fix and deterministic JVM tests (`Clock`, `FakeTransport`) for new protocol/domain/messaging logic.

### Secret & Repo Hygiene
- **Never commit:** `keystore.properties`, `key.properties`, `*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `local.properties`, `*.apk`, `*.aab`, or real user/device data.
- Keep volatile IDE files (`.idea/workspace.xml`, `.idea/deploymentTargetSelector.xml`, `.idea/deviceManager.xml`, `.idea/caches/`) untracked and ignored.

### Release & Tagging Flow
1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Update [CHANGELOG.md](CHANGELOG.md) (move `[Unreleased]` entries under the new version heading with compare link) and [README.md](README.md) version/status badges.
3. Configure external signing via `keystore.properties` (copy [keystore.properties.example](keystore.properties.example)) or `NEARO_KEYSTORE_PATH`, `NEARO_KEYSTORE_PASSWORD`, `NEARO_KEY_ALIAS`, `NEARO_KEY_PASSWORD`.
4. Run `./tools/package-release.sh` and confirm `PASS` for signed APK + Play Store AAB.
5. Merge to `main`, wait for GitHub Actions CI ([.github/workflows/ci.yml](.github/workflows/ci.yml)) to pass, then create an annotated semantic tag:
   ```bash
   git tag -a vX.Y.Z -m "Release vX.Y.Z"
   git push origin main --tags
   ```

---

## 6. Build, Test & Audit Commands

If `java` is not on your shell `PATH`, export Android Studio's JBR:
```bash
export JAVA_HOME=/snap/android-studio/current/jbr
```

Run before every commit / PR (mirrors CI in [.github/workflows/ci.yml](.github/workflows/ci.yml)):
```bash
# 1. JVM unit/fuzz tests & AndroidTest compilation
./gradlew testDebugUnitTest compileDebugAndroidTestJavaWithJavac

# 2. Android Lint & release R8 build (APK + AAB)
./gradlew lint assembleRelease bundleRelease

# 3. Manifest permission & logging hygiene audits
./tools/audit-manifest.sh app/build/outputs/apk/release/app-release-unsigned.apk
./tools/check-logging.sh

# 4. Package boundary checks (must print no violations)
grep -rn "android\.bluetooth" app/src/main/java | grep -v "app/src/main/java/com/nearo/app/transport/ble/" || true
grep -rnE "import (android\.view|android\.widget|androidx\.fragment|android\.app\.(Activity|Fragment|Service))" \
  app/src/main/java/com/nearo/app/domain app/src/main/java/com/nearo/app/messaging || true
```

Full release verification (signed/unsigned APK + AAB + `debuggable=false` + `allowBackup=false` + audits):
```bash
./tools/package-release.sh
```

Physical-device verification (required whenever touching BLE, Room/SQLCipher, Keystore, foreground service, or UI flows):
```bash
./gradlew connectedDebugAndroidTest
adb shell bmgr backupnow com.nearo.app   # must report: Backup is not allowed
```

---

## 7. Change Guardrails & Remaining `v1.0.0` Gate

### Stop and Review Carefully Before:
- Adding any dependency in `gradle/libs.versions.toml` (pin exact versions—no `+`; verify license, maintenance, and zero added permissions via `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` and `tools/audit-manifest.sh`).
- Modifying the `Transport` interface, wire frame/fragment formats (`ProtocolConstants`), or Room DB schema (bump DB version, export schema JSON to `app/schemas/`, and add migration tests).
- Overriding AGP-internal buildscript dependencies (recall that GitHub Dependabot alerts on AGP/Room build tooling do not affect `releaseRuntimeClasspath`).

### Remaining Before `v1.0.0` General Release
1. **Multi-OEM physical BLE hardware matrix:** Verify discovery, 100-cycle GATT + Noise `XX` handshake, QR camera scan, encrypted `MESSAGE`/`ACK` + outbox reconnect, and 2-rotation advert privacy across >= 3 distinct OEM devices (Android 12–17).
2. **Release signing & threat-model sign-off:** Create owner `.jks` + `keystore.properties` externally and complete final security review against [SECURITY.md](SECURITY.md).
3. **Campus field test:** Execute 5–10 user live session (`>= 30 min`, out-of-range reconnect, screen-off Doze check) and triage findings before tagging `v1.0.0`.
