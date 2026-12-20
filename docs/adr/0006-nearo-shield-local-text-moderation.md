# ADR-0006: Nearo Shield Local Text Moderation Policy and Pipeline

- **Status:** Accepted — standalone pure-Java engine foundation implemented on `dev` (not yet enabled by default in `ChatManager` until user-configurable Settings UI is added)
- **Target milestone:** `v1.15.0` (Phase 16 — implemented early as a zero-permission, offline-only foundation)
- **Requires new Android permissions?** No (zero `INTERNET`, zero telemetry)
- **New dependencies?** None (uses standard JDK/Android `java.text.Normalizer` + Unicode script checks)

---

## 1. Purpose & Non-Negotiable Privacy Rules

Nearo Shield provides **configurable, strictly on-device** moderation for targeted abuse, threats, and discriminatory harassment over English, Hindi (Devanagari), Gujarati, Hinglish, and Romanized Hindi/Gujarati — **without uploading messages, retaining plaintext logs, or suppressing neutral discussion**.

### Privacy guarantees
- **100% local:** zero network requests, zero third-party moderation APIs, zero analytics.
- **Zero plaintext retention:** `ShieldDecision` returns only an action (`ALLOW`, `WARN`, `BLOCK`), a `ShieldCategory` enum, and a non-sensitive rule reason code — **never** the message text or matched substring logged anywhere.
- **Non-mutating:** canonicalization and confusable skeletons are used **strictly for internal matching** and never alter displayed or transmitted message text.
- **Honest enforcement model:** Because a modified or older client can bypass sender-side checks, **receivers must always apply their own local policy** after decryption.

---

## 2. Policy Categories & Neutral-Discussion Protection

| Category | Default action (when Shield enabled) | Separate toggle? | Neutral-mention rule |
|---|---|---|---|
| `THREAT` | `BLOCK` | Policy group: Hate & Threats | Educational/historical quotes without direct targeting may downgrade to `WARN` or `ALLOW` |
| `HARASSMENT` | `WARN` | Policy group: Hate & Threats | Direct personal targeting required |
| `HATE_RELIGION` | `BLOCK` | Policy group: Hate & Threats | **Never** blocks neutral religion names or discussion |
| `HATE_CASTE` | `BLOCK` | Policy group: Hate & Threats | **Never** blocks neutral caste/history/discrimination discussion |
| `HATE_NATIONALITY` | `BLOCK` | Policy group: Hate & Threats | **Never** blocks neutral nationality/news/geography discussion |
| `PROFANITY` | `ALLOW` (opt-in `WARN` or `BLOCK`) | **Yes — independent toggle** | Separate from hate, threat, and harassment policies |

**Key invariant:** Bare identity terms (religion, caste, nationality) **never** trigger a `WARN` or `BLOCK` on their own. Targeted hate rules require **co-occurrence** of an identity term with an explicit dehumanization, hatred, expulsion, or violent-targeting predicate (or an unambiguous targeted threat phrase).

---

## 3. On-Device Processing Pipeline

1. **Bounded input check:** reject/skip lengths beyond Nearo's max message size (`1000` chars) cleanly without regex catastrophic backtracking.
2. **Unicode normalization & invisible stripping:** apply `Normalizer.Form.NFKC`, remove zero-width/format characters (`\u200B`, `\u200C`, `\u200D`, `\u2060`, `\uFEFF`, soft hyphen), and fold case with `Locale.ROOT`.
3. **Script detection:** identify presence of `LATIN`, `DEVANAGARI`, and `GUJARATI` code blocks (`ScriptDetector`). Script identification informs matching only — it is **never** a hate-speech signal by itself.
4. **Confusable skeleton (UTS #39-inspired subset):** map common Cyrillic/Greek lookalikes and leetspeak substitutions (`0→o`, `1→i`, `3→e`, `4→a`, `5→s`, `@→a`, `$→s`, `!→i`) and collapse excessive repeated letters (`3+ → 1`) + separator obfuscation (`k.i.l.l` / `k-i-l-l` → `kill`) strictly in an internal matching buffer.
5. **Context-sensitive lexical & phrase matching:**
   - Match threats, targeted harassment, and identity + hatred/dehumanization predicates across Latin (English/Hinglish/Romanized), Devanagari (Hindi), and Gujarati rules.
   - Apply neutral/discussion context check (e.g., quotation, educational/anti-hate framing such as `"against hate"`, `"history of"`, `"discussion about"`, `"reported that"`) to avoid false positives on counterspeech and educational discussion.
   - Apply independent `ProfanityPolicy` (`ALLOW`, `WARN`, `BLOCK`).
6. **Policy resolution:** return highest-severity decision (`BLOCK > WARN > ALLOW`) with category and redacted reason code.

---

## 4. Known Limitations & Future Hardening

- **Not an ML context classifier:** deterministic lexical + predicate matching cannot catch nuanced sarcasm, coded slang, or novel phrasing; false negatives remain possible.
- **No automatic moderation of voice:** voice moderation (Phase 17) remains deferred and must never drop calls on low-confidence transcription.
- **Dictionary integrity:** future downloadable/updateable rule packs MUST use the signed offline manifest format from [ADR-0004](0004-signed-update-metadata-verification.md) rather than unsigned files.
- **Evaluation corpus:** `NearoShieldEngineTest` tracks explicit neutral-discussion, counterspeech, obfuscation, and multilingual test cases; expand this corpus with community-reviewed examples before enabling Shield by default.
