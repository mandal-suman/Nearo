# ADR-0008: BLE Opportunistic Store-Carry-Forward Relay

- **Status:** Accepted — pure-Java bounded envelope, codec, deduplication, and queue foundation implemented on `dev` (off by default; live BLE transport wiring and sealed recipient encryption deferred to follow-up steps)
- **Target milestone:** `v1.9.0` (Phase 10)
- **Depends on:** `v1.0.0` BLE baseline, [ADR-0001](0001-identity-lifecycle-and-capability-negotiation.md), [ADR-0005](0005-local-transport-contract-and-network-boundary.md) (Option A — BLE-only)
- **Requires new Android permissions?** No (zero `INTERNET`, zero location, zero new dependencies)
- **Requires Room DB migration?** No (foundation queue is in-memory; encrypted persistence requires a separate v1 → v2 schema migration ADR)

---

## 1. Context & Architectural Constraints

When sender and recipient are not simultaneously in BLE range, opportunistic store-carry-forward allows a temporarily connected intermediate peer to carry an **opaque, bounded, encrypted envelope** across hops until it reaches the recipient or expires.

Non-negotiable constraints:
- **No Bluetooth SIG Mesh and no unrestricted flooding.** Relay is application-level, hop-limited, quota-bounded, and opt-in (**off by default**).
- **No live audio over relay.** Voice/PTT/broadcasting are strictly excluded from BLE relay.
- **No custom cryptography.** This ADR defines the relay envelope framing, bounds, deduplication, replay cache, and eviction policy. End-to-end sealed recipient encryption (wrapping the payload inside `ciphertext` so relays never read message content) must use a vetted specification/library in a dedicated follow-up step before live BLE relay forwarding is enabled.

---

## 2. Wire Envelope Layout (`RelayEnvelope` v0x01)

Big-endian binary layout (max total size `<= 2088` bytes):

| Field | Size | Constraint |
|---|---|---|
| `version` | `1 B` | Must equal `0x01` |
| `envelopeId` | `16 B` | Random opaque ID used for deduplication and replay defense |
| `recipientTag` | `8 B` | Opaque rotating/truncated routing tag (never raw 32-byte X25519 pubkey) |
| `hopCount` | `1 B` | `0..maxHops`; incremented on each forward, dropped once `hopCount >= maxHops` |
| `maxHops` | `1 B` | `1..5` |
| `expiresAtMs` | `8 B` | Wall-clock expiry epoch milliseconds (`> 0`) |
| `ciphertextLen` | `2 B` | `1..2048` bytes |
| `ciphertext` | `N B` | Opaque authenticated encrypted payload (relays cannot decrypt) |

No sender identity, permanent public key, display name, or plaintext body is included in relay headers.

---

## 3. Quotas, Eviction & Abuse Controls

| Parameter | Limit |
|---|---|
| Forwarding default | **Disabled (opt-in)** |
| Max stored envelopes | `64` |
| Max total queued ciphertext bytes | `128 KiB` (`131,072` bytes) |
| Max envelopes per `recipientTag` | `8` |
| Max hop count | `5` |
| Max TTL | `24 hours` (`86,400,000 ms`) |
| Seen/replay ID cache capacity | `512` IDs (LRU eviction) |

**Deterministic eviction order when over quota:**
1. Prune all expired envelopes (`nowWallMs >= expiresAtMs`).
2. Evict lowest-priority entry: highest `hopCount` first, then earliest `expiresAtMs`, then oldest insertion sequence.

An envelope whose `envelopeId` already exists in the queue **or** in the bounded seen-ID cache is dropped immediately as a duplicate/replay across multiple relay paths.

---

## 4. Threat Model & Honest Limitations

- **Content confidentiality:** Relays handle only opaque `ciphertext` and cannot read message bodies once sealed recipient encryption is attached.
- **Malicious relays:** Can drop, delay, reorder, or attempt to flood envelopes. Mitigated by hop/TTL bounds, per-tag quotas, strict binary decoding, and deduplication. A malicious relay cannot silently alter ciphertext once authenticated by the recipient.
- **Traffic-analysis limitation:** Even with an 8-byte opaque `recipientTag`, nearby observers or participating relays can observe packet timing, size, and repeated tags within a tag's validity window. Nearo does not claim anonymity against a global passive BLE observer.
- **Battery impact:** Relay participation must remain opt-in and respect discovery/foreground-service budgets.
