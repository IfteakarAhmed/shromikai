# ADR-0033: Clause-aware support check (`verify-support-claude` v3)

| Field | Value |
| --- | --- |
| Status | Proposed (implemented behind a switch that is off; not evaluated; not accepted until the owner accepts a held-out result) |
| Date | 2026-12-10 |
| Deciders | Project owner (approved scope and design choices 1 to 4 on 2026-12-10), Claude (author) |
| Related | AGENTS.md R-01, R-04, R-05, R-06, R-07, R-10, R-12 and §9 items 4 and 5; PRD FR-44, FR-45, FR-47; architecture §7.3 and §7.4; evaluation M-05, M-06, M-11, M-31; ADR-0002, ADR-0004, ADR-0019, ADR-0031, ADR-0032; `docs/known-gaps.md` |

## Context

[ADR-0032](0032-clause-anchoring-rejected.md) rejected a structural rule for correct abstention
(M-11, 1 of 6): the signals that separate a generic section from a specific one in the corpus do not
separate the failing cases from the correct ones. It found the root cause: the support check judges
the claim against the section. A section that states a general proviso supports a claim that restates
that proviso (support 0.92 to 0.93 for `BLA-2006:3`), although the section says nothing about the
clause's subject (transfer). Nobody asks whether the section governs what the clause is about.

The verifier is not shown the clause on purpose: it receives the claim, the quote and the statute
text only (R-06, `VerifierInputTest`). The question therefore has to be answered without clause text.

## Decision

1. **A second question, answered from the clause type and typed facts only.** A new version of the
   Claude verifier prompt, `verify-support-claude` v3, also receives `clause_type` (a `ClauseType`
   name) and `clause_facts` (parameter, number, unit). Both are derived data, not contract text
   (AGENTS.md §2, glossary), so the verifier still never receives a contract clause and R-06 holds.
   Both variables are `trusted`; `claim` and `quote` stay `untrusted` inside `<contract_clause>`.
   Output gains `governs` ∈ {`GOVERNS`, `RELATED_ONLY`, `DOES_NOT_GOVERN`}, required by the v3 schema.
2. **A decision-table row that can only demote** (extends ADR-0002):

   | existence | quote | support | status |
   | --- | --- | --- | --- |
   | PASS | PASS | `SUPPORTS`, confidence ≥ 0.70, `governs` = `GOVERNS` or absent | `VERIFIED` |
   | PASS | PASS | `SUPPORTS`, `governs` = `RELATED_ONLY` or `DOES_NOT_GOVERN` | `UNCERTAIN`, `SUBJECT_NOT_GOVERNED` |

   Every other row is unchanged; `governs` has no effect on `PARTIAL`, `CONTRADICTS` or `UNRELATED`.
   A new reason code `SUBJECT_NOT_GOVERNED` is added to the enum of `docs/spec/api.md` §5.6 (additive;
   it can only appear while the switch below is on). `UNCERTAIN` is the abstention path of R-01: the
   finding is shown without a citation and goes to human review.
3. **Used only with a clause context, and only when switched on.** `shromikai.verify.clause-aware`
   (default `false`) lets `CitationVerifier` pass a claim's clause context to the support check. With
   the switch off, or for a claim without a context (the 72 citation cases, obligations, the baseline,
   rule claims), the request is the one of prompt v2: `SupportVerifier` pins `verify-support-claude`
   v2 explicitly (`ModelGateway.call(id, version, …)`), so releasing v3 as the newest version changes
   no existing request and every recorded fixture is still found by its request hash.
4. **Claude only; no Gemini mirror.** With a clause context the check runs on Claude (`SAME_FAMILY`);
   Gemini is not asked even when configured, and a failure of v3 leaves the citation `UNCERTAIN` (it
   never falls back to the clause-blind prompt, which would be more permissive). Consequence: while
   the switch is on, citations with a clause context lose the different-family verifier. This is a
   cost of the reduced scope (no `verify-support` v3) and is recorded in `docs/known-gaps.md`.
5. **Context wiring.** Before `VERIFY`, `AnalysisPipeline` gives every model-written claim the type
   of its finding's clause and the typed facts of the finding's clauses (`ClauseContexts`); a claim
   repaired by the corrective loop inherits the context of the claim it replaces.
6. **Release.** v3 is `experimental` and is added to `prompts/LOCK` before the held-out run, so that
   the run uses a frozen file. A change after that is a new version. Dev iteration may produce at most
   three versions.

## Evaluation protocol (fixed before any run)

* **Sets.** `eval/heldout/clause-aware-v1/`, frozen by SHA-256 before any run (`MANIFEST.sha256`,
  checked by `HeldoutSetsTest`): dev 30 items (15 abstain, 15 verify) for iteration; held-out 36 items
  (15, 15 and six hand-built items of the opposite kind), run once per prompt version. Selection by
  fixed seed 20261210 from the synthetic dataset's `dev` and `test` splits (ADR-0029).
* **What the labels are.** Verify item: the planting-table section, verbatim quote and a claim that
  restates the planted limit; expected `VERIFIED`. Abstain item: a planted vague clause with no
  citable section; the cited section is the top-1 local search hit and the claim restates that
  section's first sentence (this reproduces the observed failure); expected not `VERIFIED`. Labels come
  from the planting specification, not from Claude's reading; the clause text is model-generated; the
  six hand-built items were drafted by Claude. **No person has reviewed any label yet.** A lawyer
  review sheet (`eval/heldout/review/lawyer-review-sheet.html`, 24 entries, answers blank) is
  prepared; a result is "unreviewed" until it comes back.
* **Level.** Verifier level (the support check on a fixed claim), not pipeline level: a demoted
  finding would start repair and counter-offer calls that no recording covers. M-06 and M-11 figures
  say that they ignore the repair loop.
* **Not tuned on.** Neither the 72 citation cases nor the 63 recorded real claims (the 50 `VERIFIED`
  LLM-origin citations and the 13 `SUPPORT_PARTIAL`) may be used to change a prompt, a threshold or
  a rule. They are run once, to report effects.
* **Guards (pre-registered).** M-05 stays 16 of 20 (the 72-case replay and a request-equality test);
  M-06 stays 29 of 36 with no lost match; no `UNCERTAIN` or `REJECTED` result becomes more permissive
  (`GovernsDecisionTableTest`). If a guard fails: stop and report; no tuning.
* **Proposed acceptance gate (for the owner to confirm or change before the held-out run).** On the
  held-out set at least 14 of 18 abstain items not `VERIFIED` and at most 1 of 18 verify items
  demoted; on the 63 recorded claims, counts of demoted claims by gold class are reported next to the
  guards. These numbers are proposals, not results.
* **Expectation, stated now.** v3 may stop the three transfer findings shown on `BLA-2006:3`. The
  role case is listed under `APPOINTMENT_AND_ROLE` and the wage case under `WAGES`, so a clause-type
  glossary may call the section related-but-governing; the best realistic M-11 is 4 of 6 (or 4 of 5
  without the unadjudicated `BLA-2006:148` wage label). Report both, with counts.
* **Cost.** A held-out and dev run needs at most 255 Haiku calls (about US$0.06 to US$0.08); none is
  made before the owner says yes. Recording is record-missing only and respects the spend ledger.

## Consequences

* Positive: the verifier is asked the question that was missing, without seeing a clause; the
  change can only demote; everything existing is unchanged with the switch off.
* Negative: one more model answer to trust; Claude-only while on (loss of the different-family
  check for those claims); abstain items are a synthetic proxy; the glossary in the prompt is a
  list of subject matters and may be wrong at boundaries (for example a section about a
  neighbouring matter).
* Risk of over-demotion: a valid control demoted lowers M-05; this is why the guard runs on the 72
  cases and the held-out verify items measure it.

## Alternatives considered

* Show the verifier the clause text: rejected, R-06 and R-02; the verifier is the part of the chain
  that must not see contract text.
* A structural rule from corpus structure: tried and rejected, [ADR-0032](0032-clause-anchoring-rejected.md).
* A `verify-support` v3 for Gemini: cut from this scope; may follow after the Claude result.
* Pipeline-level evaluation: later; it needs recordings of the repair loop.
* Upgrading `SUPPORT_PARTIAL` to `VERIFIED` to compensate: rejected (loosens the verifier).

## Verification

`GovernsDecisionTableTest` (demote only, monotonic, unchanged table without an answer),
`ClauseAwareSupportTest` (v3 path, Claude only, no clause text, v2 request byte-identical without a
context, old versions unchanged), `VerifierInputTest`, `ClauseContextsTest`, `PromptGoldenTest`
(v2 golden unchanged, v3 golden), `PromptAnswerBoundAuditTest`, `HeldoutSetsTest` (frozen files),
`./gradlew promptLint`, and the 72-case replay recorded under `eval/reports/runs/`.
