# ADR-0004: Signed Update Metadata and Offline Verification

- **Status:** Accepted — offline verifier + SAF UI (`Settings → About Nearo`) implemented on `dev`; production publisher P-256 public key pending owner key creation
- **Target milestone:** `v1.4.0` (Phase 5)
- **Requires new Android permissions?** No (zero `INTERNET`; no silent install)
- **New dependencies?** None (uses standard JDK/Android `java.security` `SHA256withECDSA` P-256 + `SHA-256`)
- **App version impact:** Remains `0.9.0-alpha` (`versionCode = 9`) until `v1.0.0` ships

---

## 1. Context & Problem Statement

Users who sideload Nearo APKs (or verify a release downloaded from GitHub Releases or shared peer-to-peer offline) need a way to verify that an offered update is genuinely published by the Nearo owner and has not been tampered with, truncated, or rolled back to a vulnerable version.

Nearo has **zero `INTERNET` permission**, so update verification must work **completely offline** against a user-supplied signed manifest and APK file without making any network requests or trusting the distribution host (e.g., GitHub) as a root of trust.

---

## 2. Cryptographic & Format Design

### 2.1 Why `SHA256withECDSA` (P-256) instead of Ed25519
- Nearo targets `minSdk 31` (Android 12). Android's platform `Ed25519` JCA provider (`Conscrypt`) is only guaranteed on API 33+.
- `SHA256withECDSA` (secp256r1 / P-256) is built into Java 17 and every Android API 31–37 device with **zero extra dependencies**.

### 2.2 Signed manifest envelope (canonical length-prefixed binary)
Instead of trusting ambiguous JSON canonicalization (whitespace/key ordering/Unicode escaping bugs), Nearo signs a **canonical deterministic binary envelope**:

```text
Offset  Size     Field                     Constraints
------  -------  ------------------------  -------------------------------------------
0       8 B      magic                     ASCII "NEARUPD1"
8       1 B      schemaVersion             Must equal 0x01
9       4 B u32  keyId                     Identifier of trusted manifest-signing key
13      4 B u32  versionCode               Must be > 0 (Android versionCode)
17      4 B u32  minSupportedVersionCode   >= 0, <= versionCode
21      2 B u16  versionNameLen            1..64 bytes (UTF-8 SemVer string)
...     N B      versionName               Sanitized ASCII/UTF-8 SemVer (no control chars)
...     1 B      minProtocolVersion        >= 1
...     1 B      maxProtocolVersion        >= minProtocolVersion
...     8 B i64  publishedAtMs             Epoch millis (> 0)
...     8 B i64  expiresAtMs               Must be > publishedAtMs
...     32 B     artifactSha256            Raw SHA-256 digest of APK file
...     32 B     apkSignerCertSha256       Raw SHA-256 digest of APK signing certificate
...     2 B u16  notesUrlLen               0..256 bytes (informational only; never auto-fetched)
...     U B      notesUrl                  UTF-8 text
...     2 B u16  signatureLen              1..128 bytes (DER-encoded ECDSA P-256 signature)
...     S B      signature                 Covers exact bytes [0 .. offsetOf(signatureLen))
```

---

## 3. Trust Root, Key Rotation & Security Checks

Verification MUST execute in this strict order — **no field is trusted before the signature verifies**:

1. **Structural bounds:** reject `null`, truncated, oversized (`> 2048` bytes), wrong magic, or unsupported `schemaVersion`.
2. **Trust root lookup:** look up `keyId` in a pinned `Map<Integer, PublicKey>` (never load keys from the manifest itself!). Unknown `keyId` → reject.
   - **Never embed any private signing key in the app or repository.**
   - Supports key rotation cleanly by shipping both old and new public keys in the pinned map during transition, then retiring compromised/old `keyId`s in a subsequent release.
3. **Signature verification:** verify DER `SHA256withECDSA` over the exact signed byte prefix `[0 .. signedPrefixEnd)`. Invalid signature → reject immediately.
4. **Freshness & expiry:**
   - Reject if `nowMs > expiresAtMs` (stale/expired manifest).
   - Reject if `publishedAtMs > nowMs + MAX_FUTURE_SKEW_MS` (5 min default; detects bogus timestamps).
5. **Rollback / downgrade protection:**
   - Reject if `manifest.versionCode < installedVersionCode` (downgrade).
   - Reject if `manifest.versionCode < highestSeenVersionCode` (anti-rollback against previously verified newer manifests).
6. **Artifact digest verification:**
   - Stream the APK file through `SHA-256` in fixed buffers (constant memory) and compare with `MessageDigest.isEqual(...)` (constant-time) against `manifest.artifactSha256`.
7. **Android package signing continuity:**
   - Before handing off to Android's package installer, compare the APK's signing certificate SHA-256 against both `manifest.apkSignerCertSha256` and the currently installed app's signing certificate (via `PackageManager.GET_SIGNING_CERTIFICATES`).
   - Always invoke Android's standard user-confirmed installer (`ACTION_VIEW` / `PackageInstaller`); **never claim silent installation**.
8. **Offline independence:**
   - Failure to obtain or verify an update manifest must **never** disable or degrade the already-installed Nearo app.

---

## 4. Owner Decisions Required Before Wiring Production UI / Trust Root

1. **Offline manifest-signing key creation:** Generate an offline P-256 key pair (separate from or paired with the Android release keystore) and store the private key securely outside Git.
2. **UI entry point:** Confirm exposing "Verify update file" under `Settings → About Nearo` using Android's Storage Access Framework (`ACTION_OPEN_DOCUMENT`, zero storage permissions required).
3. **Revocation / rotation cadence:** Confirm default manifest validity window (e.g., `90 days`) and whether future signed update metadata should also carry Phase 4 offline attestation CRL snapshots (`ADR-0003`).
