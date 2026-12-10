# `verify-support-claude` (v3, experimental)

| | |
| --- | --- |
| Runtime file | `backend/src/main/resources/prompts/verify-support-claude/v1.md` (v1), `backend/src/main/resources/prompts/verify-support-claude/v2.md` (v2), `backend/src/main/resources/prompts/verify-support-claude/v3.md` (v3, clause-aware, latest) |
| Output schema | `backend/src/main/resources/schemas/llm/verify-support-claude.v1.schema.json` (v1), `backend/src/main/resources/schemas/llm/verify-support-claude.v2.schema.json` (v2), `backend/src/main/resources/schemas/llm/verify-support-claude.v3.schema.json` (v3, latest) |
| Role | `VERIFIER_FALLBACK` (Claude Haiku, effort low) |
| Phase | P6 (FR-44, FR-45) |
| Eval | v1, v2: set `citations`, metrics M-04, M-05. v3: set `clause-aware`, metrics M-05, M-06, M-11 |

## Purpose

Check (c) of the citation verifier (architecture §7.3): does the text of one statute section support
a stated claim? It uses a separate, stricter Claude prompt used when no Gemini model is configured or reachable; results are flagged `SAME_FAMILY`.

## Where it runs

- Step `VERIFY` and again in `CORRECT`, only for a citation whose existence and quote checks passed.

## Input and output

- `claim` and `quote` (untrusted): produced by another model, escaped inside `<contract_clause>`. They never hold a contract clause.
- `section_text` and `translation_text` (trusted): from the statute corpus.
- Output: `{ label, confidence, reason }` with `label` one of `SUPPORTS`, `PARTIAL`, `CONTRADICTS`, `UNRELATED`. `SUPPORTS` with confidence of at least 0.70 passes (architecture §7.4).

## Version 3: clause-aware (ADR-0033)

Version 3 is used only when a clause context exists and `shromikai.verify.clause-aware` is `true`
(default `false`). Version 2 stays the prompt for every citation without a clause context, so the 72
recorded `citations` cases replay unchanged; the code pins version 2 explicitly (`SupportVerifier`).

- Extra inputs `clause_type` (a `ClauseType` name) and `clause_facts` (parameter, number, unit): both
  `trusted`, both derived data. The verifier still never receives clause text (R-06).
- Extra output `governs`: `GOVERNS`, `RELATED_ONLY` or `DOES_NOT_GOVERN`. The decision table lets only
  `GOVERNS` pass a `SUPPORTS` citation; otherwise it is `UNCERTAIN` with reason
  `SUBJECT_NOT_GOVERNED`. The answer can only demote, never promote.
- Claude only: there is no Gemini mirror, so Gemini is not asked when a clause context exists. A
  failure of v3 leaves the citation `UNCERTAIN` (it does not fall back to the clause-blind prompt).
- Not released yet: `status: experimental`, not in `prompts/LOCK`. It is locked before the held-out
  run so that the run uses a frozen file; a change after that is a new version.

## Failure handling

Invalid output after one repair counts as `UNRELATED`. A provider failure, timeout or refusal on the primary verifier falls back to `verify-support-claude`; if that fails too, the citation is `UNCERTAIN` (`VERIFIER_UNAVAILABLE`), never `VERIFIED`.

## Safety

The system prompt declares the claim and quote untrusted and forbids using any law that is not in the supplied text. The verifier never receives contract text (`VerifierInputTest`).

## Changelog

- v1 (2026-11-11): initial version; status `experimental` until its report on the `citations` set is attached.
- v2 (2026-11-11): the one-sentence reason of at most 200 characters is now a schema limit and the output cap is 250 tokens (was 150), so the largest allowed answer (about 182 tokens at measured rates) fits; wording unchanged. v1 is kept as it was (ADR-0019).
- v3 (2026-12-10): clause-aware version with `clause_type`, `clause_facts` and the `governs` answer (ADR-0033); v1 and v2 are kept as they were.
