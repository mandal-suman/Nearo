# Security Policy

Nearo is built around enforceable privacy and cryptographic guarantees. If you discover a security vulnerability, please report it responsibly before public disclosure.

## Security & Privacy Architecture

- **Zero network & zero location permissions:** The merged release manifest forbids `INTERNET` and `ACCESS_*_LOCATION`, enforced automatically by [tools/audit-manifest.sh](tools/audit-manifest.sh).
- **Ephemeral BLE discovery:** Advertisements contain only the Nearo service UUID, protocol version (`0x01`), and an 8-byte random ephemeral ID rotated every 15 minutes and per discovery session. Discoverability is **off by default**.
- **Authenticated E2E encryption:** Direct links run `Noise_XX_25519_ChaChaPoly_BLAKE2s` via `org.signal.forks:noise-java` with X25519 static keys, prologue `"Nearo/1" || SERVICE_UUID`, 4-byte header AEAD associated data, and a 64-entry per-sender sliding replay window.
- **Protected local storage:** Long-term X25519 private keys and the random 32-byte SQLCipher database passphrase are wrapped in Android Keystore (`AES-256-GCM`). Cloud backup and device-transfer extraction are disabled (`allowBackup="false"`, verified on Android 17 via `bmgr backupnow`).
- **Screen capture protection & release stripping:** `FLAG_SECURE` is enforced on conversation and QR verification screens (`WindowSecurityHelper`). Debug logging (`NLog`) and the debug BLE spike are stripped from release APKs by R8 and `src/debug/` isolation.

## Known Accepted Limitations (v1.0)

- **Trust on first use (TOFU):** Without out-of-band verification, a first-time BLE link could be relayed by an active nearby attacker. Nearo displays an `UNVERIFIED` badge until contacts verify safety numbers or QR codes in person.
- **No identity recovery:** Identity keys live only on the device; uninstalling or wiping app data permanently erases the identity.
- **Accountless block evasion:** Blocking permanently drops future links from a contact's cryptographic key, but an accountless device can generate a new key on a fresh install (mitigated with per-peer request rate limits and rejection cooldowns).
- **Presence visibility:** While discoverable, nearby observers can detect that *a* Nearo device is in range, though advertisements carry no persistent identifier.

## Supported Versions

| Version | Status |
|---|---|
| `v0.8.0-alpha` (`main`) | Active pre-release development (not yet audited for production use) |
| `< v0.8.0-alpha` | Unsupported |

## Reporting a Vulnerability

Please email security reports privately to **connect.sumanmandal@gmail.com** or open a private GitHub Security Advisory on `mandal-suman/Nearo`. Include reproduction steps, affected version/commit, and impact assessment.
