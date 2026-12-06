# Nearo

> **Connect with people around you.**

![Status](https://img.shields.io/badge/status-under%20development-171717?style=flat-square)
![Platform](https://img.shields.io/badge/Android-API%2031%2B-171717?style=flat-square&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Java-17-171717?style=flat-square)
![Transport](https://img.shields.io/badge/Transport-BLE%20Only-171717?style=flat-square&logo=bluetooth&logoColor=white)
![Privacy](https://img.shields.io/badge/Internet%20%26%20Location-None-171717?style=flat-square)

> [!NOTE]
> **Active development:** Nearo is in early development and not ready for production use yet. Core setup and tooling are in place; BLE transport, encryption, and UI are actively being built.

Nearo is an accountless, internet-free Android messaging app for discovering nearby people and chatting directly device-to-device over Bluetooth Low Energy (BLE) — with no phone numbers, emails, servers, or location tracking.

<details>
<summary><strong>How it works</strong></summary>

1. **Discover** nearby Nearo users over BLE using rotating ephemeral identifiers (discoverability off by default).
2. **Connect** with mutual consent before any profile details are shared, with optional in-person QR/safety-number verification.
3. **Communicate** directly over encrypted BLE GATT sessions with no internet or central servers.

</details>

<details>
<summary><strong>Stack &amp; privacy choices</strong></summary>

| Area | Choice |
|---|---|
| Language &amp; UI | Java 17, XML Views, Material Components (M3), ViewBinding |
| Android target | Min SDK 31 (Android 12+ BLE permissions without location) |
| Transport | Direct Bluetooth Low Energy (BLE) GATT |
| Security (planned) | Noise Protocol (`XX`), Keystore-wrapped local storage (SQLCipher) |
| Network | Zero `INTERNET` permission, zero analytics/cloud SDKs |

</details>

<details>
<summary><strong>Build &amp; local checks</strong></summary>

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew lint
./gradlew assembleRelease
./tools/audit-manifest.sh app/build/outputs/apk/release/app-release-unsigned.apk
./tools/check-logging.sh
```

</details>
