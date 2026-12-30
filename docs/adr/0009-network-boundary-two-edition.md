# ADR-0009: Two-Edition Network Boundary (Direction Adopted from Owner ADR-001)

- **Status:** Accepted — **architecture direction only** (no code, flavor, manifest, Gradle, dependency, or permission changes authorized by this document)
- **Decision date:** 2026-12-30
- **Source owner ADR:** `agent/nearo_architecture_adrs/ADR-001-NETWORK-BOUNDARY.md` (local package)
- **Supersedes (direction only):** Future roadmap direction note in [ADR-0005](0005-local-transport-contract-and-network-boundary.md) — `bleOnly` stays strictly zero-`INTERNET` and zero-location indefinitely while future LAN/Internet P2P is planned for a **separate edition** (`connected`) with its own application ID and manifest allowlist.
- **Implementation status:** Not implemented. Requires a separate approved implementation ADR before any Gradle flavor, permission, or transport code change.

---

## 1. Decision Summary

1. **Preserve the strict BLE-only edition (`bleOnly`):**
   - Retains the existing package identity (`com.nearo.app`) and auditable zero-`INTERNET`, zero-location manifest guarantee.
   - CI continues to fail `bleOnly` if `android.permission.INTERNET`, unapproved network/location permissions, or network SDKs appear in the merged release manifest or runtime classpath.
2. **Approve a separate network-capable edition (`connected`, direction only):**
   - Distinct application ID (candidate for discussion: `com.nearo.app.connect` — not yet finalized), separate manifest overlay, and separately reviewed dependency graph.
   - Optional transports follow Stage A (**LAN / mDNS**) → Stage B (**Wi-Fi Direct / Wi-Fi Aware**) → Stage C (**Internet P2P / WebRTC**) → Stage D (**Voice / group media**, each requiring its own security ADR).
   - **No runtime-toggle compromise:** A single APK carrying `INTERNET` cannot honestly satisfy a manifest-level zero-network guarantee even when toggled off.
3. **Shared security invariants across both editions:**
   - Transport-independent identity & mandatory application-layer E2EE.
   - No silent downgrade across transports or protocol profiles.
   - No central accounts or central plaintext message storage; no hidden telemetry.
   - Explicit user consent for network discovery/connections; offline BLE operation remains viable even if network paths fail.
   - Metadata exposure (LAN presence, direct IP, STUN/TURN/signaling visibility) must be documented honestly before Stage C; do not promise IP anonymity.

---

## 2. Preconditions Before Any Code Change

Before implementing `bleOnly` / `connected` flavors or any network adapter:

- Confirm final flavor names, display names, application IDs, signing keys, and distribution channels.
- Confirm whether/how identity or contact migration works across separate Android sandboxes.
- Audit the existing `Transport` contract for BLE-specific assumptions and define explicit transport conformance tests (loss, duplication, reordering, disconnection, cancellation, malformed frames, bounds, reconnect).
- Create separate CI manifest and dependency audits for both artifacts.
- Obtain explicit owner approval on the dedicated implementation ADR for Stage A (LAN).

---

## 3. Repository Alignment Note

The checked-in `README.md` documents Phases 0–8 only; later phase numbering (Phases 9–18) belongs strictly to the separate local roadmap and is not fabricated into existing `v0.1.0–v0.9.0-alpha` release history.
