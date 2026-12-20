# ADR-0001: Identity Lifecycle and Authenticated Capability Negotiation

- **Status:** Proposed (awaiting owner review; do **not** implement until `v1.0.0` gate is accepted or owner explicitly authorizes Phase 2 coding)
- **Target milestone:** `v1.1.0` (Phase 2)
- **Current baseline:** `v0.9.0-alpha` (`PROTOCOL_VERSION = 0x01`, `versionCode = 9`)
- **Requires new Android permissions?** No (zero `INTERNET`, zero location, zero new dependencies)
- **Breaking wire change?** No for Option A/B compatibility mode; explicit decision required for `v1.0.0` peer interoperability policy (see §6)

---

## 1. Context & Problem Statement

In Nearo `v0.9.0-alpha` (`v1.0.0` candidate), every protocol, identity, and verification component assumes a single fixed protocol version (`0x01`), a single cipher suite (`Noise_XX_25519_ChaChaPoly_BLAKE2s`), and a single transport (BLE GATT). Specifically, inspection of the current codebase shows:

| Component | Current `0x01` behavior | Constraint for future phases |
|---|---|---|
| [ProtocolConstants.java](../../app/src/main/java/com/nearo/app/messaging/frame/ProtocolConstants.java) | Hardcodes `PROTOCOL_VERSION = 0x01`, `MAX_FRAME_BYTES = 4096`, `NOISE_PATTERN`, `"Nearo/1"` prologue prefix | No version range, feature flags, security profile, or transport negotiation constants |
| [FrameCodec.java](../../app/src/main/java/com/nearo/app/messaging/frame/FrameCodec.java) | Rejects any outer `version != 0x01` (`UNSUPPORTED_VERSION`) and any unknown `FrameType` (`UNKNOWN_FRAME_TYPE`) | Unknown post-split frames (e.g., `0x0A`) fail decoding on `v1.0.0` peers |
| [NoiseSession.java](../../app/src/main/java/com/nearo/app/messaging/session/NoiseSession.java) | Rejects non-empty handshake payloads (`non_empty_handshake_payload`), caps handshake buffer at `256` bytes, hardcodes prologue `"Nearo/1" \|\| SERVICE_UUID` | Cannot carry negotiation inside Noise `XX` without breaking `v1.0.0` peers |
| [IdentityManager.java](../../app/src/main/java/com/nearo/app/crypto/IdentityManager.java) | Stores one long-term X25519 private key Keystore-wrapped (`AES-256-GCM`) in app-private storage | No lifecycle metadata, no key rotation/migration format, no distinction between reinstall vs key change |
| [Fingerprint.java](../../app/src/main/java/com/nearo/app/crypto/Fingerprint.java) | `safetyNumber(byte[])` hashes `"Nearo/fingerprint/v1" \|\| pubKey` (single peer key); QR payload is `NEARO:1:<base64url(32B)>:<name>` (max 256 chars) | Single-key fingerprint; QR format rejects versions other than `1` |
| [ContactEntity.java](../../app/src/main/java/com/nearo/app/data/db/entity/ContactEntity.java) | Unique index on `public_key`; stores `fingerprint`, `display_name`, `avatar_id`, `bio`, `trust_state`, `is_blocked`, timestamps | No persisted negotiated capabilities, security profile, or key-change warning history |
| [LocalProfileRepository.java](../../app/src/main/java/com/nearo/app/data/repo/LocalProfileRepository.java) | Serialized `deleteAllLocalData()` closes Room DB, deletes DB/passphrase/prefs, and calls `identityManager.wipeAndRegenerate()` | No export/migration path (by design for `v1.0`) |

Before adding Double Ratchet (`v1.2.0`), hardware key assurance (`v1.3.0`), new local/IP transports (`v1.5.0+`), or hybrid post-quantum handshakes (`v1.17.0`), Nearo must:

1. Formalize the separation and lifecycle of **permanent identity**, **discovery identifier**, and **session keys**.
2. Define **authenticated, downgrade-resistant capability negotiation** bound to the Noise session rather than unauthenticated BLE advertisements.
3. Define explicit **compatibility and failure behavior** for `v1.0.0` (`0x01`) peers, unknown versions, malformed capability payloads, and mismatched mandatory security profiles.

---

## 2. Decision Summary (Proposed)

1. **Three strictly separated identifier classes** (§3): permanent X25519 identity key, rotating 8-byte discovery ephemeral ID, and ephemeral per-link Noise session keys. Permanent identity is **never** placed in routine BLE advertisements.
2. **Post-split authenticated capability negotiation via `CAPABILITIES` frame (`0x0A`)** inside the established `Noise_XX` AEAD tunnel (§4), using Option A/B hybrid compatibility with `0x01` peers rather than altering the `0x01` handshake prologue or handshake payload.
   - Note: `0x01` peers remain **compatible in legacy baseline profile** only when the owner permits `LEGACY_V1` (§6). When a peer advertises or negotiates a stronger minimum security profile, downgrading back to `LEGACY_V1` MUST be rejected.
3. **Strict validation and downgrade protection** (§5): reject malformed frames, duplicate/unsorted IDs, unsupported mandatory features, out-of-range limits, and unsolicited mid-session capability downgrades.
4. **Explicit identity-change and reinstall policy** (§3.2): accountless device-bound identity remains the default in `v1.1.0` (no cloud backup, no automatic migration); peers presenting a different key are treated as a distinct identity until explicitly re-verified (with future optional key-change notices documented cleanly).

---

## 3. Identity Lifecycle Model

### 3.1 Identifier separation

| Role | Algorithm / format | Lifetime | Exposure | Persisted where |
|---|---|---|---|---|
| **Permanent identity** | Static X25519 key pair (32 B public, 32 B private) | App install until explicit wipe/uninstall | Shared **only** inside Noise `XX` handshake (`msg2`/`msg3`) and explicit QR code scan | Private key wrapped by Android Keystore `AES-256-GCM` in app-private file (`IdentityManager`); public key never cached in plaintext outside memory/QR export |
| **Discovery identifier** | Random 8-byte `ephemeralId` | `15 min` rotation interval (`EPHEMERAL_ID_ROTATION_MS`) and per discovery session | Broadcast in BLE Service Data (`0x01 \|\| ephemeralId`) only when discoverability is enabled | Memory only (`DiscoverySessionManager`); never written to Room or logs |
| **Session keys** | Noise `XX` ephemeral Curve25519 keys + split `ChaCha20-Poly1305` `CipherStatePair` | Single active link (`HANDSHAKING` → `ESTABLISHED` → `destroy()`) | Never leaves memory; zeroed on link close | Memory only (`NoiseSession`); never persisted |

### 3.2 Lifecycle states & transitions

| Event | Local behavior | Remote peer impact |
|---|---|---|
| **First install / onboarding** | `IdentityManager.getOrCreatePublicKey()` generates X25519 key pair and writes atomically wrapped by Keystore key. `PassphraseManager` creates 32 B SQLCipher passphrase. | None until discovery + mutual `CONN_ACCEPT`. |
| **Contact discovery** | Peer sees only opaque `Nearby user #N` and coarse proximity (`NEAR`/`MEDIUM`/`FAR`). No permanent identity, name, or bio is exposed. | Zero identity correlation across 15-min rotations. |
| **Initial contact establishment** | Mutual `CONN_REQUEST` / `CONN_ACCEPT` after Noise `XX` split. Contact stored as `TrustState.UNVERIFIED` (TOFU) keyed by `public_key` (`ContactEntity`). | `PROFILE` frame exchanged only post-accept. |
| **Out-of-band verification** | Users compare 40-digit safety number (`Fingerprint.safetyNumber`) or scan QR (`NEARO:1:...`). On match, `trust_state` transitions to `VERIFIED`. | Note: `v1.0` safety number covers the peer's public key only; symmetric two-party safety numbers are evaluated separately as a future `Fingerprint` `v2` update so `v1.0` verification strings do not silently change. |
| **App restart / process death** | Same Keystore-wrapped identity key and SQLCipher DB reload. Interrupted `SENDING` outbox rows reconcile to `QUEUED`. | Existing contacts continue to authenticate with the same static X25519 key. |
| **Delete all local data** | `LocalProfileRepository.deleteAllLocalData()` acquires `dbLock.writeLock()`, closes Room DB, deletes DB files + passphrase + prefs, deletes Keystore key + wrapped key file, and generates a fresh X25519 identity. | Old identity is permanently abandoned. Remote peers see any reconnect as a **new, unknown `UNVERIFIED` identity** (never silently mapped onto the old contact). |
| **Uninstall / reinstall** | App-private files and Android Keystore keys are deleted by the OS; `allowBackup="false"` and `data_extraction_rules.xml` prevent restore. Fresh identity generated on reinstall. | Same as wipe: old identity cannot be recovered; remote peers must add and re-verify the new key. |
| **Device migration** | **Not supported in `v1.1.0`.** Users start with a fresh identity on the new device and re-verify contacts in person. | Prevents silent cloud-backed key extraction or cloning. |
| **Key change / impersonation** | Because `ContactEntity` is keyed by `public_key` (unique), a peer presenting a different X25519 key cannot impersonate an existing `VERIFIED` or `UNVERIFIED` contact, nor inherit its chat history or block-bypass exemption. | If a user reports a contact reinstalled/replaced their device, they explicitly add and re-verify the new contact. Optional UI helper ("Mark old contact as replaced") is deferred until identity-change UX is designed. |
| **Blocking** | `BlockedKeyEntity` stores the blocked peer's static public key. Post-handshake links from a blocked key drop silently (`ConnectionSessionManager`). | Accountless limitation remains documented in `SECURITY.md`: a fresh install yields a new key. |

---

## 4. Authenticated Capability Negotiation Design

### 4.1 Evaluated options

| Option | Mechanism | Pros | Cons | Verdict |
|---|---|---|---|---|
| **Option A: Post-split `CAPABILITIES` frame (`0x0A`)** | Exchange a typed `CAPABILITIES` frame immediately after Noise `XX` `split()`, encrypted with the session AEAD and bound to header AD | Zero change to `Noise_XX` handshake or prologue; authenticated against MITM/spoofing; no unauthenticated BLE advert leakage; easy deterministic JVM testing | On `v1.0.0` peers, `FrameCodec.decode()` drops `0x0A` **before** `decryptWithAd()`, which desynchronizes the Noise AEAD nonce on that link (see §6) | **Recommended** (with fresh-link fallback or strict mode) |
| **Option B: Non-empty Noise `XX` `msg2`/`msg3` payload** | Put capabilities inside Noise handshake payload | Completes before split | **Hard break with `v1.0.0`:** `NoiseSession.java` explicitly rejects `payloadLen != 0` with `HANDSHAKE_FAILED` | Rejected for `v1.1.0` (reserve for major/PQ handshake `0x02`) |
| **Option C: BLE advertising capability bits** | Add feature bytes to Service Data | Visible before connecting | Unauthenticated (spoofable), increases fingerprintability of passive observers, violates roadmap rule against trusting discovery adverts | **Rejected** |

### 4.2 Wire format for `FrameType.CAPABILITIES` (`0x0A`)

Carried inside the standard outer frame (`version = 0x01`, `type = 0x0A`, `u16 length`), encrypted with the established Noise `XX` `CipherState` using the 4-byte outer header as AEAD associated data:

```text
Offset  Size      Field                     Constraints
------  --------  ------------------------  -------------------------------------------
0       1 B       capVersion                Must equal 0x01
1       1 B       minProtocolVersion        >= 0x01; <= maxProtocolVersion
2       1 B       maxProtocolVersion        >= minProtocolVersion
3       1 B       minSecurityProfile        Enum code (e.g. 0x01 = LEGACY_V1, 0x02 = HARDENED_V1_1)
4       2 B u16   maxFrameBytes             Big-endian; >= 512 and <= 65535
6       1 B       mandatoryFeatureCount     0..16
7       2*M B     mandatoryFeatures[]       Strictly ascending unique u16 feature IDs
...     1 B       optionalFeatureCount      0..32
...     2*O B     optionalFeatures[]        Strictly ascending unique u16 feature IDs; disjoint from mandatory
...     1 B       transportCount            0..8
...     1*T B     supportedTransports[]     Strictly ascending unique u8 transport IDs (0x01 = BLE_GATT)
```

Total payload MUST fit within `ProtocolConstants.MAX_PAYLOAD_BYTES` (4092 B); in practice ~16–64 bytes.

#### Initial feature & transport registries (reserved IDs)

- **Security profiles:**
  - `0x01` — `BASELINE_NOISE_XX` (`Noise_XX_25519_ChaChaPoly_BLAKE2s`, 4-byte AD, 64-entry replay window; matches `v1.0.0`).
  - Future profiles (e.g., Double Ratchet, hybrid PQ) MUST be assigned higher codes only when implemented and reviewed.
- **Feature IDs (`u16`):**
  - `0x0001` — `CAPABILITY_NEGOTIATION_V1`
  - Reserved for future approved phases (not advertised until implemented): Double Ratchet, hardware attestation, LAN, Wi-Fi Direct, Wi-Fi Aware, relay, voice, hybrid PQ.
- **Transport IDs (`u8`):**
  - `0x01` — `BLE_GATT` (default for `v1.1.0`)

### 4.3 Negotiation state machine (per `LinkRuntime`)

1. **Both peers complete `Noise_XX` handshake** (`HANDSHAKING` → `NEGOTIATING`).
   - Application frames (`CONN_REQUEST`, `CONN_ACCEPT`, `PROFILE`, `MESSAGE`, `ACK`) are **not** sent or accepted until negotiation completes (except under the explicit `v1.0.0` compatibility rule in §6).
   - Bounded by a dedicated negotiation timeout (e.g., `5_000 ms`, reusing link teardown on expiry).
2. **Each peer sends exactly one `CAPABILITIES` frame** over the encrypted channel.
   - Receiving a second `CAPABILITIES` frame on the same link is a protocol error (`FRAME_INVALID`) → close link (prevents mid-session downgrade injection).
3. **Both peers independently compute the negotiated `SessionCapabilities`** (must be deterministic and identical on both sides):
   - `negotiatedProtocol = min(local.maxProtocolVersion, remote.maxProtocolVersion)`
     - Fail with `UNSUPPORTED_VERSION` if `negotiatedProtocol < max(local.minProtocolVersion, remote.minProtocolVersion)`.
   - `negotiatedMaxFrameBytes = min(local.maxFrameBytes, remote.maxFrameBytes)`
     - Fail with `FRAME_INVALID` if `< 512`.
   - Every ID in `remote.mandatoryFeatures` MUST be supported locally (in local mandatory or optional set); otherwise fail with `UNSUPPORTED_VERSION` / `CAPABILITY_MISMATCH`.
   - Symmetrically, every ID in `local.mandatoryFeatures` MUST be present in `remote` mandatory or optional sets.
   - `activeOptionalFeatures = intersection(local.supported, remote.supported)`.
   - `activeSecurityProfile`: highest profile supported by both peers; fail if `< max(local.minSecurityProfile, remote.minSecurityProfile)`.
4. **Transition `NEGOTIATING` → `ESTABLISHED`** and cache `SessionCapabilities` in memory on `LinkRuntime` (bound to that link and remote static X25519 key).
   - For blocked keys (`ContactStore.isBlocked`), drop silently immediately after Noise `split()` — **do not** send `CAPABILITIES` to blocked peers.

---

## 5. Validation, Malformed Input & Downgrade Defense

All inbound `CAPABILITIES` payloads are treated as hostile input:

| Invalid case | Required action |
|---|---|
| `capVersion != 0x01` | Close link, return `ErrorCode.UNSUPPORTED_VERSION` |
| Truncated payload or trailing unread bytes | Close link, return `ErrorCode.FRAME_INVALID` |
| `minProtocolVersion > maxProtocolVersion` or `min == 0` | Close link, return `ErrorCode.FRAME_INVALID` |
| `maxFrameBytes < 512` | Close link, return `ErrorCode.FRAME_INVALID` |
| `mandatoryFeatureCount > 16`, `optionalFeatureCount > 32`, or `transportCount > 8` | Close link, return `ErrorCode.FRAME_INVALID` |
| Duplicate or unsorted feature/transport IDs | Close link, return `ErrorCode.FRAME_INVALID` |
| Feature ID appears in both mandatory and optional lists | Close link, return `ErrorCode.FRAME_INVALID` |
| Unsupported remote mandatory feature | Close link, surface clear incompatibility error |
| Negotiated protocol or security profile below local minimum | Close link (**no silent downgrade**) |
| Duplicate `CAPABILITIES` frame post-negotiation | Close link (anti-renegotiation downgrade) |
| `CAPABILITIES` frame received unencrypted / pre-split | Rejected by `NoiseSession` / state machine |
| Application frame received while in `NEGOTIATING` (except `LEGACY_V1` rule) | Close link (`FRAME_INVALID`) |

### Future downgrade-pinning note (for `v1.2.0+`)

Once Nearo introduces a strictly stronger security profile (e.g., Double Ratchet), `ContactEntity` should store `min_expected_security_profile` (monotonically non-decreasing per contact, updated only after a verified stronger session). If a known contact later attempts to negotiate a **lower** profile, Nearo MUST reject the connection and display an explicit security warning rather than silently downgrading.

---

## 6. Compatibility Plan with `v1.0.0` (`0x01`) Peers

### Critical Noise nonce-desynchronization constraint

Inspection of [ConnectionSessionManager.java](../../app/src/main/java/com/nearo/app/messaging/session/ConnectionSessionManager.java#L614-L621) and [NoiseSession.java](../../app/src/main/java/com/nearo/app/messaging/session/NoiseSession.java#L244-L270) shows that on `v1.0.0` peers:

1. `openFrame()` calls `FrameCodec.decode()` **before** `receiver.decryptWithAd(...)`.
2. When a `v1.0.0` peer receives an encrypted `CAPABILITIES` frame (`0x0A`), `FrameCodec.decode()` returns `ErrorCode.UNKNOWN_FRAME_TYPE` and `ConnectionSessionManager` increments `unknownTypeCount` and **drops the frame without calling `decryptWithAd()` and without closing the link**.
3. Consequently, the `v1.1.0` sender's Noise `CipherState` nonce advances (`n → n + 1`), while the `v1.0.0` receiver's nonce stays at `n`. **Every subsequent encrypted frame on that same link will fail AEAD authentication (`aead_auth_failed`).**

Therefore, a `v1.1.0` peer **cannot** fall back to `BASELINE_NOISE_XX` in-place on a link where it already transmitted an encrypted `0x0A` frame.

### Owner decision options before coding `v1.1.0`

- **Option (A — recommended, minor `v1.1.0`):** *Fresh-link `BASELINE_NOISE_XX` fallback.*
  - `v1.1.0` sends encrypted `CAPABILITIES` (`0x0A`) after Noise `XX` split and waits up to `NEGOTIATION_TIMEOUT_MS` (5 s).
  - If no valid `CAPABILITIES` frame arrives (or a valid `v1.0.0` `CONN_REQUEST`/`CONN_ACCEPT`/`PROFILE` arrives first while `local.minSecurityProfile == 0x01` and no peer downgrade pin exists), `v1.1.0` **closes the desynchronized link**, marks that peer handle/key as `legacy_v1_pending` in memory for a short TTL, and **opens a fresh Noise `XX` link** skipping `0x0A` — keeping both peers' Noise `CipherState` nonces strictly synchronized.
  - Trade-off: adds one extra BLE reconnect on the first encounter with a `v1.0.0` peer, but requires zero unauthenticated advert flags and avoids AEAD nonce desync.
- **Option (B — strict, major `v2.0.0`):** *Require `CAPABILITIES` strictly and reject `v1.0.0` peers.*
  - Simplest state machine; no reconnect fallback.
  - Because existing `v1.0.0` peers cannot communicate with `v2.0.0`, this is a backward-incompatible change requiring a `MAJOR` version bump under the semantic versioning policy.

> **Important:** In Option (A), any peer that later successfully negotiates a stronger security profile (e.g., in `v1.2.0+`) must be downgrade-pinned so it can never fall back to `BASELINE_NOISE_XX`.

---

## 7. Planned Verification Matrix (when coding starts)

### Deterministic JVM unit & fuzz tests
- Encode/decode round-trips for valid `CAPABILITIES` frames (empty optional lists, multiple features/transports, boundary counts).
- Rejection of every malformed condition in §5 (truncated, trailing bytes, unsorted/duplicate IDs, overlapping mandatory/optional sets, `min > max`, `maxFrameBytes < 512`, `capVersion != 1`).
- Randomized 5,000-iteration fuzz test for `decodeCapabilities`.
- Mixed-version negotiation tests (`FakeTransport` + virtual `Clock`):
  - `v1.1` ↔ `v1.1` matching profiles & feature intersection.
  - `v1.1` ↔ peer with unsupported mandatory feature → clean close + error.
  - `v1.1` ↔ peer with lower `maxProtocolVersion` than local `minProtocolVersion` → downgrade rejected.
  - `v1.1` ↔ peer sending second `CAPABILITIES` frame mid-session → link closed.
  - `v1.1` ↔ simulated `v1.0` peer (drops `0x0A` before `decryptWithAd()`, confirming nonce desync avoidance via fresh-link reconnect under Option A, or strict rejection under Option B).
  - Blocked peer drops silently after Noise split without sending `CAPABILITIES`.
  - Negotiation timeout closes stalled links deterministically.

### Physical-device checks
- Re-verify `v1.0` ↔ `v1.1` connection, consent, messaging, and reconnect behavior across distinct OEM devices once hardware testing is available.

---

## 8. Consequences & Follow-up Decisions

### Positive
- Clean separation of permanent identity, discovery ID, and session keys.
- Authenticated, tamper-evident capability negotiation with zero unauthenticated BLE advertisement leakage.
- Zero new Android permissions, zero new dependencies, and zero change to `Noise_XX` handshake bytes.
- Unblocks future Phase 3 (`v1.2.0` Double Ratchet), transport adapters (`v1.5.0+`), and hybrid PQ (`v1.17.0`).

### Trade-offs & Open Questions for Owner
1. **`v1.0.0` compatibility policy (§6):** Approve Option (A) fresh-link `BASELINE_NOISE_XX` fallback (minor `v1.1.0`) vs Option (B) strict rejection (major `v2.0.0`).
2. **ErrorCode addition:** Decide whether to add `ErrorCode.CAPABILITY_MISMATCH` or reuse `ErrorCode.UNSUPPORTED_VERSION`.
3. **Symmetric safety numbers:** Confirm keeping `Fingerprint.safetyNumber` (`v1`) unchanged in `v1.1.0` to avoid invalidating existing comparisons.
4. **Contact key-change UX:** Confirm keeping key-change handling as "distinct `UNVERIFIED` contact" in `v1.1.0`, deferring any "Mark old contact as replaced" UI to a dedicated UX update.
