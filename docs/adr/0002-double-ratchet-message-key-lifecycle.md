# ADR-0002: Double Ratchet Message-Key Lifecycle

- **Status:** Deferred (Option 4 selected — stay on per-link `Noise_XX` rekeying; preserves Apache-2.0 license, pure-Java build, and avoids homegrown crypto. Revisit `matrix-org/vodozemac` when Rust/JNI toolchain is approved.)
- **Target milestone:** `v1.2.0` (Phase 3)
- **Depends on:** `v1.0.0` baseline, [ADR-0001](0001-identity-lifecycle-and-capability-negotiation.md) (`CAPABILITIES` negotiation & downgrade pinning)
- **Requires new Android permissions?** No (zero `INTERNET`, zero location)
- **Requires Room DB migration?** Yes (`AppDatabase` version `1` → `2` with exported schema `2.json` and migration test)
- **License / build impact:** **High — explicit owner decision required** (§3)

---

## 1. Context & Current Baseline

In Nearo `v0.9.0-alpha` (`dev` with ADR-0001), message confidentiality and authenticity come solely from the active link's `Noise_XX_25519_ChaChaPoly_BLAKE2s` transport session:

- **What Noise `XX` already provides:** Fresh per-link ephemeral X25519 forward secrecy on every new BLE connection, static identity authentication, 4-byte frame header AEAD associated data, and a 64-entry per-sender sliding [ReplayWindow.java](../../app/src/main/java/com/nearo/app/messaging/chat/ReplayWindow.java).
- **What Noise `XX` alone does *not* provide:**
  1. Per-message forward secrecy and post-compromise recovery (self-healing) across a long-lived session without reconnecting.
  2. Message-level E2EE decoupled from a live point-to-point transport link (required later for Phase 10 / `v1.9.0` store-carry-forward relay).
  3. Persisted ratchet state resilient to process death, retries, and out-of-order delivery across reconnects.

Inspection of the current codebase identifies three critical integration constraints:

| Component | Current behavior | Double Ratchet constraint |
|---|---|---|
| [gradle/libs.versions.toml](../../gradle/libs.versions.toml) | Pure-Java crypto: `org.signal.forks:noise-java:0.1.1` (MIT) + Android Keystore; Apache-2.0 app license ([LICENSE](../../LICENSE)) | No vetted Apache-2.0/MIT pure-Java Double Ratchet library is currently included |
| [ChatManager.java](../../app/src/main/java/com/nearo/app/messaging/chat/ChatManager.java#L252-L263) | `transmitEncodedMessage()` re-encodes plaintext from `MessageEntity` on every retry | **Critical:** retrying an un-ACKed message MUST re-send the previously sealed ratchet ciphertext envelope — never advance the ratchet twice for the same `messageId` |
| [AppDatabase.java](../../app/src/main/java/com/nearo/app/data/db/AppDatabase.java) & [MessageEntity.java](../../app/src/main/java/com/nearo/app/data/db/entity/MessageEntity.java) | Room v1 stores `body` plaintext inside SQLCipher; no `ratchet_sessions`, `skipped_keys`, or cached outbound ciphertext columns | Ratchet state advancement and message/outbox persistence MUST commit atomically in a single SQLCipher transaction to prevent key reuse after crash |

---

## 2. Goals & Non-Goals

### Goals
- Add per-message forward secrecy and post-compromise recovery (DH + symmetric KDF ratchets) using a **vetted specification/implementation**.
- Keep Noise `XX` link authentication, mutual consent, and `Fingerprint` safety-number verification intact.
- Negotiate and downgrade-pin Double Ratchet cleanly via ADR-0001 `CAPABILITIES` (`SECURITY_PROFILE_DOUBLE_RATCHET = 0x02`).
- Prevent key reuse, irrecoverable state divergence, and retry-induced double-ratcheting across process death and reconnects.
- Bound skipped-message-key storage against memory/disk exhaustion DoS.

### Non-Goals
- No custom cryptographic primitives, bespoke KDFs, or unreviewed homegrown ratchet protocols.
- No server-side prekey directory (Nearo remains offline-first; initial ratchet setup runs over the live authenticated Noise `XX` link).
- No post-quantum ratchet in `v1.2.0` (deferred to Phase 18 / research gate).
- No breaking change to `v1.0.0` / `v1.1.0` contacts before both peers negotiate profile `0x02`.

---

## 3. Library & License Evaluation (Owner Decision Gate)

Nearo is licensed under **Apache-2.0** ([LICENSE](../../LICENSE)) and currently maintains a **pure-Java 17** build (aside from SQLCipher's prebuilt native library).

| Option | Library / approach | License | Build / runtime impact | Risk & assessment |
|---|---|---|---|---|
| **Option 1: `matrix-org/vodozemac` (Olm)** | Official Matrix Rust Double Ratchet (audited replacement for `libolm`) | **Apache-2.0** (compatible with Nearo) | Adds Rust/NDK native `.so` build (or audited prebuilt AAR / maintained JNI wrapper) | **Recommended technically & legally** if the owner accepts a Rust/JNI native dependency and reviews the Java binding maintenance |
| **Option 2: `libsignal` (`libsignal-client`)** | Signal's official Rust/Java Double Ratchet implementation | **AGPLv3** | Adds native `.so` + Gradle dependency | **License conflict:** linking AGPLv3 requires relicensing Nearo under AGPLv3. Only viable if the owner chooses to change Nearo's license |
| **Option 3: Clean-room pure Java from Signal Double Ratchet spec** | Implement spec directly using vetted primitives (e.g., Bouncy Castle `bcprov`, MIT-style) | Permissive (MIT/Apache-2.0) | Keeps pure-Java Gradle build | **High security risk:** explicitly discouraged by project rules unless accompanied by formal spec verification, exhaustive official test vectors, and independent third-party crypto audit |
| **Option 4: Defer Double Ratchet** | Stay on per-link `Noise_XX` rekeying (`v1.0.0` / `v1.1.0`) | Apache-2.0 / MIT | Zero change | Safe interim baseline until Option 1, 2, or 3 is approved and funded with review |

**Decision requested from owner before any `v1.2.0` code:** choose Option 1 (`vodozemac` + Rust/JNI), Option 2 (relicense to AGPLv3 for `libsignal`), Option 3 (audited pure-Java build with formal review gate), or Option 4 (defer).

---

## 4. Session Initialization & Capability Negotiation

### 4.1 Negotiated profile (`ADR-0001` integration)
- Reserve in `ProtocolConstants`:
  - `SECURITY_PROFILE_DOUBLE_RATCHET = 0x02`
  - `FEATURE_DOUBLE_RATCHET_V1 = 0x0002`
- Only advertise `0x02` / `0x0002` once implemented, audited, and test-vector verified.
- Once a known contact completes a session at `0x02`, persist `min_expected_security_profile = 0x02` on `ContactEntity` (monotonically non-decreasing). Any later attempt by that contact to negotiate `0x01` or fall back to `BASELINE_NOISE_XX` MUST fail closed with `ErrorCode.CAPABILITY_MISMATCH` and a user-visible security warning.

### 4.2 Bootstrapping the ratchet from Noise `XX`
Because Nearo `v1.2.0` establishes contact directly over an authenticated `Noise_XX` link (no server prekey bundle):

1. Both peers authenticate static X25519 keys via `Noise_XX` and negotiate `SECURITY_PROFILE_DOUBLE_RATCHET (0x02)` via `CAPABILITIES`.
2. **Domain-separated secret & AD derivation:**
   - Do **not** reuse Noise transport `CipherState` keys directly as ratchet keys.
   - Derive the initial root secret `SK` from the Noise handshake hash / channel binding (or run the library's native 3DH/session-creation exchange **inside** the authenticated Noise `XX` tunnel, binding the Noise static keys as associated data `AD`).
   - Using the selected library's native bootstrap protocol (e.g., Olm account/session creation inside Noise `XX`, or Signal X3DH-equivalent over the live link) is preferred over custom key injection.
3. **Deterministic role assignment:** When bootstrapping simultaneously, the Noise `XX` initiator acts as ratchet initiator (`Alice`), and the responder acts as ratchet responder (`Bob`).
4. **Protocol separation:** Ratchet-sealed messages use a dedicated frame type (e.g., `FrameType.RATCHET_MESSAGE = 0x0B` carrying ratchet header + ciphertext) so `0x06` (`MESSAGE`) remains unambiguous during mixed-version coexistence.
5. **Dual-layer encryption:** On live BLE links, ratchet envelopes travel inside the Noise `XX` AEAD link tunnel (defense in depth, hides ratchet header metadata from passive BLE observers). On future relay transports (`v1.9.0`), the ratchet envelope itself carries full end-to-end confidentiality and authenticity.

---

## 5. Atomic State Persistence & Outbox Safety

### 5.1 Proposed Room schema changes (`AppDatabase` v1 → v2)
- `contacts` table:
  - Add `min_expected_security_profile` (`INTEGER NOT NULL DEFAULT 1`).
- New `ratchet_sessions` table:
  - `contact_id` (`INTEGER PRIMARY KEY`, FK → `contacts(id) ON DELETE CASCADE`)
  - `session_version` (`INTEGER NOT NULL`)
  - `serialized_state` (`BLOB NOT NULL` — serialized opaque state from vetted library, protected at rest by SQLCipher)
  - `updated_at` (`INTEGER NOT NULL`)
- New `skipped_message_keys` table (only if not already managed internally by the library's serialized state):
  - `(contact_id, dh_pub, msg_num)` PK, `message_key` (`BLOB`), `created_at` (`INTEGER`), indexed for expiry pruning.
- `messages` table (or separate `outbox_envelopes` table):
  - Add nullable `sealed_envelope` (`BLOB`) for un-ACKed outgoing ratchet messages so retries resend the **exact ciphertext** instead of advancing the ratchet again. Clear `sealed_envelope` immediately upon `ACK` / `DELIVERED` or `FAILED` discard.

### 5.2 Transactional state-advancement invariant
All ratchet steps MUST execute under `LocalProfileRepository.runWithDatabase(...)` inside a **single Room/SQLCipher transaction** (`db.runInTransaction(...)`) serialized on `nearo-msg` / `nearo-db`:

- **Sending a new message (`QUEUED`):**
  1. Load `ratchet_sessions` state for `contact_id`.
  2. Advance sending ratchet **once** in memory → `(newState, sealedEnvelope)`.
  3. In one DB transaction: save `newState` + insert `MessageEntity` (`state = SENDING`, `sealed_envelope = sealedEnvelope`).
  4. Zero ephemeral plaintext/key buffers in memory.
  5. Only *after* the DB transaction commits, pass `sealedEnvelope` to `ConnectionSessionManager.sendEncryptedFrame(...)`.
  6. **On retry / reconnect / process restart:** resend the persisted `sealed_envelope` verbatim — **never** step the ratchet again for the same `messageId`.
- **Receiving a message:**
  1. Validate outer frame bounds and `contact_id` (not blocked, accepted).
  2. Load `ratchet_sessions` state; run decrypt + verify (handling skipped/out-of-order within `MAX_SKIP`).
  3. If decrypt fails, **do not persist state mutations** (reject invalid/tampered ciphertext cleanly without poisoning the ratchet).
  4. In one DB transaction: save `newState` + insert deduplicated inbound `MessageEntity` (checked by `messageId` uniqueness) + clear expired skipped keys.
  5. Send `ACK` only *after* the transaction commits.

### 5.3 Crash & failure recovery matrix
| Failure point | Resulting state | Security / reliability guarantee |
|---|---|---|
| Crash before send DB transaction commits | Message not sent; ratchet unchanged | Zero key reuse, zero lost state |
| Crash after send DB commit, before transport send | `SENDING` reconciles to `QUEUED` with `sealed_envelope` intact | Retries resend exact same ciphertext; ratchet never advances twice |
| Crash after receive decrypt, before DB commit | Old state preserved; `ACK` not sent | Sender retries same ciphertext; receiver decrypts and commits cleanly |
| `deleteAllLocalData()` during active send | Serialized by `LocalProfileRepository.dbLock.writeLock()` | DB closed & wiped atomically; no partial ratchet state survives |
| DB corruption / lost ratchet state | Emit explicit session-reset warning; require re-handshake & user notice | Never silently fall back to plaintext or `0x01` if contact is pinned to `0x02` |

---

## 6. Bounded Skipped-Key & DoS Controls

- **`MAX_SKIP` per single DH chain jump:** e.g., `100` (tunable after field latency review; Signal's default `1000` is excessive for memory-constrained offline BLE chats).
- **Maximum stored skipped keys per contact:** e.g., `256` total (evict oldest by `created_at` when exceeded).
- **Skipped-key TTL:** e.g., `7 days` (matching eventual outbox expiry); pruned on every receive transaction and periodic startup sweep.
- **Malformed header defense:** Reject oversized ratchet headers, invalid curve points, zero/negative chain lengths, and duplicate `(dh_pub, msg_num)` pairs before allocating storage.
- **Logging rule:** Never log `serialized_state`, chain keys, root keys, message keys, skipped keys, or `sealed_envelope` bytes in any build.

---

## 7. Mixed-Version Compatibility & Migration

- **Existing `v1.0.0` / `v1.1.0` contacts:** Remain on `BASELINE_NOISE_XX (0x01)` with `min_expected_security_profile = 1` until both peers upgrade and complete a negotiated `0x02` session.
- **Upgrading a contact to `0x02`:** First post-upgrade connection runs Noise `XX` → `CAPABILITIES` (both report `0x02`) → initializes ratchet session → atomically updates `min_expected_security_profile = 2` → flushes any pre-existing `v1.0` queued messages cleanly before switching or seals new messages under `0x02`.
- **Contact reinstall / new identity key:** Because `ContactEntity` is keyed by `public_key` (`UNIQUE`), a fresh key starts as a brand-new `UNVERIFIED` contact with its own fresh ratchet session (zero state confusion with the old key).
- **Database downgrade:** Not supported; `AppDatabase` exports `2.json` and includes a tested `Migration(1, 2)` preserving all existing contacts, conversations, messages, and blocked keys.

---

## 8. Planned Verification Matrix (once library option is approved)

1. **Official known-answer test vectors** for the selected library/specification (never self-generated-only vectors).
2. **Per-message key evolution tests:** verify consecutive messages produce distinct ciphertexts/keys and compromise of a later key cannot decrypt earlier ciphertexts.
3. **Out-of-order, duplicate, skipped-key, and `MAX_SKIP` boundary tests** (including rejection above `MAX_SKIP` and TTL expiry pruning).
4. **Crash/retry idempotency tests:** simulate process death between DB commit and transport send; verify exact `sealed_envelope` resend without double-ratcheting.
5. **Adversarial input / fuzz tests:** 5,000+ randomized ratchet headers/ciphertexts; confirm zero state corruption on failed decrypt.
6. **Room `Migration(1, 2)` instrumented test** using exported `1.json` and `2.json` schemas under SQLCipher on a physical Android device.
7. **Downgrade-pinning tests:** peer pinned to `0x02` attempting to negotiate `0x01` or trigger Option A fallback MUST fail closed with `CAPABILITY_MISMATCH`.
8. **Dependency, license, and manifest audit:** verify zero added permissions (`tools/audit-manifest.sh`), license compatibility with `LICENSE`, and release APK size / R8 stripping impact.

---

## 9. Open Owner Decisions

1. **Library & license choice (§3):** Option 1 (`matrix-org/vodozemac`, Apache-2.0, adds Rust/JNI), Option 2 (`libsignal`, requires AGPLv3 relicensing), Option 3 (pure-Java spec implementation with external crypto audit), or Option 4 (defer).
2. **Skipped-key bounds (§6):** Confirm `MAX_SKIP = 100`, max `256` keys per contact, `7-day` TTL.
3. **Session reset UX (§5.3):** Confirm showing an explicit warning banner if a pinned `0x02` contact loses state and requires re-verification.
