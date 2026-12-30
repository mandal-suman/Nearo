# ADR-0010: Hybrid Post-Quantum Key Establishment Research Report (X25519 + ML-KEM-768)

- **Status:** Proposed — **research & design deliverables only** (corresponds to owner `ADR-018-HYBRID-PQ-X25519-MLKEM768.md`)
- **Date:** 2026-12-30
- **Target roadmap phase:** Phase 18 (research gate — not assigned an app version)
- **Implementation status:** Not implemented. **Zero** source, test, resource, Gradle, dependency, manifest, permission, or protocol-constant changes made.

> **Honesty boundary:** This report analyzes **hybrid post-quantum session-key establishment** against harvest-now-decrypt-later attacks on recorded handshakes. It does **not** claim Nearo is "quantum-safe" or post-quantum authenticated — static X25519 identity authentication and safety-number/QR verification remain classical.

---

## 1. Verified Current Codebase Baseline

Direct read-only inspection of the repository confirms:

| Item | Verified value | Source |
|---|---|---|
| Protocol version | `0x01` | [ProtocolConstants.java](../../app/src/main/java/com/nearo/app/messaging/frame/ProtocolConstants.java#L12) |
| Noise suite & prologue | `Noise_XX_25519_ChaChaPoly_BLAKE2s`, `"Nearo/1" \|\| SERVICE_UUID (16 B)` | [ProtocolConstants.java](../../app/src/main/java/com/nearo/app/messaging/frame/ProtocolConstants.java#L81-L83), [NoiseSession.java](../../app/src/main/java/com/nearo/app/messaging/session/NoiseSession.java#L99-L106) |
| Frame header / max frame | `4 B` header / `4,096 B` max (`4,092 B` max payload) | [ProtocolConstants.java](../../app/src/main/java/com/nearo/app/messaging/frame/ProtocolConstants.java#L24-L28) |
| Fragmentation & ATT MTU | `3 B` ATT header, `3 B` frag header, `DEFAULT_ATT_MTU = 23`, `REQUESTED_ATT_MTU = 517`, `MAX_FRAGMENTS = 255` | [ProtocolConstants.java](../../app/src/main/java/com/nearo/app/messaging/frame/ProtocolConstants.java#L31-L39) |
| Noise handshake buffer | **`MAX_HANDSHAKE_BUF_BYTES = 256`** | [NoiseSession.java](../../app/src/main/java/com/nearo/app/messaging/session/NoiseSession.java#L58) |
| Handshake timeout | `10,000 ms` (`HANDSHAKE_TIMEOUT_MS`) | [ProtocolConstants.java](../../app/src/main/java/com/nearo/app/messaging/frame/ProtocolConstants.java#L62) |
| Current Noise library | `org.signal.forks:noise-java:0.1.1` (classical Noise only) | [libs.versions.toml](../../gradle/libs.versions.toml#L15) |
| Network permissions | Zero `INTERNET`, zero location | [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml) |

**Key codebase finding:** `NoiseSession.MAX_HANDSHAKE_BUF_BYTES` (`256 B`) cannot hold ML-KEM-768 keys/ciphertexts (`1,184 B` / `1,088 B`). Any hybrid handshake requires a separately versioned `v2` protocol path (e.g., working label `Nearo/2-HYBRID`) rather than modifying `v1` in place.

---

## 2. Candidate Protocol State Machine (`Noise_XXhfs` Prior Art)

Using the Noise Hybrid Forward Secrecy extension (`noiseprotocol/noise_hfs_spec`) with an **ephemeral per-handshake ML-KEM-768** key pair preserves the exact **3-message (`1.5 RTT`)** flow of `XX` with no extra round trip:

```mermaid
sequenceDiagram
    participant I as Initiator (Alice)
    participant R as Responder (Bob)
    Note over I: Generate classical e_i (X25519)<br/>Generate ephemeral KEM (ek_i, dk_i) (ML-KEM-768)
    I->>R: msg1: -> e, e1  (e_i || ek_i, ~1,216 B payload)
    Note over R: MixHash(e_i); MixHash(ek_i)<br/>Generate e_r (X25519); compute ee, es<br/>Encapsulate (ss_kem, ct) = MLKEM.Encaps(ek_i)<br/>MixKey(ss_kem) via reviewed HFS schedule
    R->>I: msg2: <- e, ee, s, es, ekem1  (e_r || enc(s_r) || enc(ct) || tag, ~1,200 B payload)
    Note over I: Decapsulate ss_kem = MLKEM.Decaps(dk_i, ct)<br/>MixKey(ss_kem) at identical point<br/>Zeroize dk_i & ss_kem after Split()
    I->>R: msg3: -> s, se  (enc(s_i) || tag, ~64 B payload)
    Note over I,R: Split() derives traffic keys bound to<br/>prologue("Nearo/2-HYBRID" || SERVICE_UUID),<br/>both static X25519 keys, and KEM transcript
```

**Design rules (non-negotiable):**
- Do **not** concatenate `X25519_secret || ML-KEM_secret` into a custom hash. Follow the reviewed `Noise_XXhfs` key schedule (`MixHash` on `e1` and `ekem1`, `MixKey` at the exact HFS token boundary) **or** a standardized hybrid KEM combiner such as **X-Wing** (`draft-connolly-cfrg-xwing-kem`, combining X25519 + ML-KEM-768 via SHA3-256).
- Binding `e1` and `ekem1` into `h` (transcript hash) ensures any substitution, reordering, truncation, or replay causes AEAD verification failure in `msg2`/`msg3`.
- Ephemeral `dk_i` (`2,400 B`) and `ss_kem` (`32 B`) live strictly in memory for the single handshake and are **never** persisted to SQLCipher.

---

## 3. Message-by-Message Size & BLE Fragmentation Analysis

Assuming empty handshake payloads (`0 B`), 16-byte Poly1305 AEAD tags, and Nearo's current `4 B` frame header + `3 B` fragment header:

| Message | Payload composition | Classical `v1` (framed) | Hybrid `XXhfs` est. (framed) | Fragments @ MTU 23 (`17 B`/frag) | Fragments @ MTU 517 (`511 B`/frag) |
|---|---|---:|---:|---:|---:|
| `msg1` | `e (32)` + `ek (1,184)` | `36 B` | **`1,220 B`** | `72` | `3` |
| `msg2` | `e (32)` + `enc(s) (48)` + `enc(ct) (1,104)` + `tag (16)` | `100 B` | **`1,204 B`** | `71` | `3` |
| `msg3` | `enc(s) (48)` + `tag (16)` | `68 B` | **`68 B`** | `4` | `1` |
| **Total** | **3 frames** | **`204 B`** | **`2,492 B`** | **`147` frags** | **`7` frags** |

*Check vs. Nearo limits:*
- `1,220 B` and `1,204 B` are **well under `MAX_FRAME_BYTES = 4,096 B`** — no framing format change is strictly required for `XXhfs` alone.
- **Critical BLE operational risk:** At unnegotiated `DEFAULT_ATT_MTU = 23`, `147` fragments take significantly longer and dramatically raise packet-drop and `10 s` handshake-timeout risk compared to `7` fragments at `MTU = 517`. A future implementation ADR should evaluate **requiring `MTU >= 185` (or `>= 247`)** before starting a hybrid handshake, or increasing `HANDSHAKE_TIMEOUT_MS` for low-MTU links, with honest UI fallback/failure behavior.
- Note: With `MAX_CONCURRENT_PARTIAL_FRAMES = 2` per link direction and `MAX_LINKS = 3`, worst-case reassembly RAM for hybrid handshakes remains small (`~12–24 KiB`), though repeated `msg1` floods can spike CPU (`ML-KEM.Encaps`). Rate-limit `msg1` processing per peer/link before invoking KEM operations.

---

## 4. Current NIST FIPS 203 Errata Check

- Checked NIST CSRC status for **FIPS 203** (*Module-Lattice-Based Key-Encapsulation Mechanism Standard*) on 2026-12-30:
  - NIST carries a **planning note dated 2025-11-17** indicating an identified issue scheduled for correction in a future update/revision.
  - Details are maintained in the "Errata (potential updates)" spreadsheet on the official NIST FIPS 203 CSRC publication page (`https://csrc.nist.gov/pubs/fips/203/final`).
- **Gate requirement:** Before locking any implementation ADR or dependency version, re-verify the specific errata spreadsheet entries against the chosen provider's conformance release notes and NIST ACVP/KAT vectors.

---

## 5. Candidate Library / Provider Evaluation Matrix (No Dependency Added)

| Candidate | FIPS 203 ML-KEM-768 | Pure Java vs. Native/JNI | License | Android API 31–37 fit | Concerns / Notes |
|---|---|---|---|---|---|
| **`org.signal.forks:noise-java:0.1.1`** (current) | No | Pure Java | MIT | Excellent | Classical Noise only; cannot run `XXhfs` without extension or wrapper |
| **Bouncy Castle (`bcprov-jdk18on`)** | Tracked in recent releases | Pure Java | MIT-like (Bouncy Castle) | Good (check APK size & R8) | Large JAR footprint; verify exact version's FIPS 203 final-spec alignment, KAT vectors, and constant-time claims |
| **LibOQS / PQClean** | Yes | C / JNI | MIT / CC0-PD | Complex (multi-ABI `.so`, NDK toolchain) | Larger binary + native memory-safety attack surface; requires reproducible NDK builds |
| **Rust (`ml-kem` / `x-wing` + `snow`/custom)** | Yes | Rust / JNI | Apache-2.0 / MIT | Complex (requires Rust/NDK pipeline) | Strong memory safety; same toolchain blocker noted in [ADR-0002](0002-double-ratchet-message-key-lifecycle.md) |
| **Android Keystore (platform)** | No | Platform | Android OS | Not available for ML-KEM | Existing Keystore hardware protection covers X25519 wrapping key only — **never** claim ML-KEM keys are hardware-backed |

*Note:* Implementing a FIPS standard does **not** equate to FIPS 140-3 module validation.

---

## 6. Authentication Limitations & Downgrade Threat Model

- **Authentication stays classical:** Static X25519 keys authenticate peers and derive safety numbers. A future quantum adversary capable of breaking X25519 could still impersonate peers during active handshakes until post-quantum identity signatures (e.g., ML-DSA, deferred to research gate) are separately designed and deployed.
- **Downgrade & stripping resistance:**
  - Capability negotiation (`ADR-0001`) must advertise hybrid profile IDs inside an authenticated transcript and **pin** the highest mutually supported profile per contact.
  - Once hybrid negotiation begins or a contact is pinned to hybrid, **any failure MUST abort** — never silently retry classical `0x01`.
  - Any classical-only compatibility session MUST be clearly labeled classical-only, never hybrid.
- **DoS & replay:** Validate exact field lengths (`ek == 1,184 B`, `ct == 1,088 B`), frame caps, and rate limits **before** allocating or invoking `Encaps`/`Decaps`.

---

## 7. Key Lifecycle, Zeroization & JVM Caveat

- Generate fresh `(ek_i, dk_i)` per handshake using `SecureRandom`; never reuse across sessions or store `dk_i` in Room/SQLCipher.
- Explicitly `Arrays.fill(..., (byte) 0)` on `dk_i`, `ss_kem`, and intermediate buffers inside `finally` blocks after `Split()` or failure.
- **Honest JVM limitation:** Garbage collectors may relocate/copy byte arrays prior to zeroization; native memory wiping is only guaranteed if a vetted native library manages key buffers directly.

---

## 8. Negative-Test Matrix & Benchmark Plan (For Future Implementation ADR)

**Required negative tests:**
1. Truncated/oversized `ek` (`1,183 B`, `1,185 B`) and `ct` (`1,087 B`, `1,089 B`).
2. Single-bit flip in `ek`, `ct`, `e`, or 4-byte frame header AD (must fail closed).
3. Replay of captured `msg1` / `msg2` across sessions.
4. Protocol-version downgrade (`hybrid` pinned contact offered `0x01` classical-only → abort).
5. Decapsulation implicit-rejection mismatch (must fail AEAD tag in `msg3`, never accept).
6. RNG failure / provider exception (fail closed, zero classical fallback).
7. Fragment loss/reorder/timeout under `MTU 23` and `MTU 517`.
8. Flood of repeated malformed `msg1` frames (verify bounded CPU/RAM and rate limiting).

**Benchmark plan (≥ 3 OEM devices, low/mid/high tier, Android 12–17):**
- Measure `KeyGen`, `Encaps`, `Decaps` wall time (p50/p95/p99) and peak heap allocation.
- Measure end-to-end BLE handshake latency across `MTU 23`, `MTU 247`, and `MTU 517` (50 cycles each, clean & noisy RF).
- Measure battery delta and R8 APK/AAB size delta per candidate library.

---

## 9. Research Exit Checklist (`ADR-018` §12) & Recommendation

- [x] Initiator/responder state-machine diagram (`XXhfs`)
- [x] Message-by-message field & byte-length specification (grounded in Nearo `ProtocolConstants` & `NoiseSession`)
- [x] Transcript-binding, key-schedule & combiner rationale (`Noise_XXhfs` / X-Wing — no custom concat)
- [x] Authentication limitations & downgrade threat model
- [x] Current NIST FIPS 203 errata status check (2025-11-17 planning note noted)
- [x] Library/provider comparison matrix (zero dependency added)
- [x] BLE frame/fragment size model (`MTU 23` vs `MTU 517`)
- [x] Performance benchmark plan & negative-test matrix
- [x] Key lifecycle & JVM zeroization analysis
- [ ] **Open external blocker:** Independent cryptographic design review of the finalized `Noise_XXhfs` / X-Wing transcript + re-check of NIST FIPS 203 errata spreadsheet prior to code.

**Recommendation:** **Defer implementation; revise into a dedicated implementation ADR** after:
1. `v1.0.0` BLE baseline ships and multi-OEM BLE MTU reliability data is collected;
2. NIST's FIPS 203 2025-11-17 errata revision is reviewed;
3. **Owner decision (`2026-12-30`):** Bouncy Castle `1.87` pure-Java is selected as the **research/benchmark candidate only** (not production-approved), and **no automatic classical fallback** is permitted for pinned hybrid contacts (unpinned classical peers require explicit per-contact user override with warning); and
4. An independent cryptographic reviewer signs off on the exact `XXhfs` / X-Wing transcript & test vectors.
