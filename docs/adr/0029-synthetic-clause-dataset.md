# ADR-0029: Synthetic clause-level dataset

| Field | Value |
| --- | --- |
| Status | Proposed (no generation, pilot or model call has run) |
| Date | 2026-12-02 |
| Deciders | Project owner (chose all 22 `ClauseType` values, the headline format and the paperwork-first order), Claude (author) |
| Related | AGENTS.md R-02, R-03, R-05, R-07, R-10, R-12 and §9 items 3 and 5; `docs/spec/evaluation.md` §2.2; `docs/spec/api.md` §5.1; memory-recorded spend cap (US$3.30 total, US$1.60 demo reserve) |

## Context

A clause-level dataset of at least 10,000 clauses is required. Real employment contracts are not an
option: they hold personal data, no public Bangladeshi employment-contract dataset is known to the
team (a quick search, which is not proof that none exists), and R-02 forbids keeping contract text
at rest. The `contracts` eval set has 12 to 15 contracts, its splits are frozen and hashed, and its
metrics (M-29 to M-33) already report that clause types have a support of a few clauses each.

AGENTS.md §9 requires an ADR when a change alters what data is stored, for how long or where it is
sent (item 3), or changes which model serves a role or adds a role (item 5). This change commits
about 2,000 files of model-written text to git and sends specs to a cloud model to write them.

## Decision

1. **A separate set, `clauses`, in `eval/datasets/synthetic-clauses-v1/`.** The layout and rules
   are in `docs/spec/evaluation.md` §2.2 and §3. The frozen `contracts` splits, their hashes and all
   §6 metrics are untouched. No runner reads the folder without `-Pset=clauses`, and no metric is
   assigned to the set by this ADR.
2. **Size and headline.** About 1,000 synthetic contracts (about 500 Bangla–English pairs), 10 to 14
   clauses each, at least 10,000 clauses after near-duplicate removal and balancing. The headline is
   always "N clauses (N/2 translation pairs)", with N from `dataset-report.json`.
3. **All 22 `ClauseType` values** (`api.md` §5.1), with quotas of at least 400 clauses per
   substantive type and at least 150 for `OTHER`. Quotas are targets, not claims.
4. **Synthetic, and said so.** Every README, report and claim states that the data is synthetic and
   not a real-world dataset, that the English text is model-translated, and that labels come from
   construction and are checked only on a sample. It is never called "real-world".
5. **Planted risk by construction; legal facts from the corpus only.** Gold labels come from a spec
   built without a model from `planting-table.yaml` (section key, limit, verbatim quote, checked
   against the corpus by `QuoteMatcher` at load time). `data/rules/` is not used while its rules are
   draft. The generator receives only spec values and is never asked to recall law (R-10).
6. **Dataset-generation prompts are dev-time tooling, not runtime prompts.** They live beside the
   dataset (`eval/datasets/synthetic-clauses-v1/prompts/`), not under
   `backend/src/main/resources/prompts/`. R-05 governs prompts the running service uses; these never
   run in the service, are not in the prompt catalogue (AGENTS.md §5.5), `LOCK` or `promptLint`, and
   no `model_role` is added. Their ID and version are recorded in each file's `.meta.yml`, and a
   released version is never edited, only superseded by `v{n+1}`. If the team later wants them in
   the runtime registry, that needs a new ADR.
7. **Model calls go through the existing path.** Generation uses the existing provider adapters,
   `ModelGateway` (schema validation, repair, cost ledger) and egress guard, under the ledger purpose
   prefix `dataset:`, so its spend is separate from `eval:`. A cloud call carries only spec values
   and invented canary values, never user contract text, so R-03 is not engaged. The model is the
   cheapest that can write acceptable Bangla, chosen after the pilot.
8. **Pilot first, hard cap.** Ten contracts (five pairs) are generated with a hard spend cap before
   anything else. The owner sets the cap and confirms the live balance; it must never touch the
   US$1.60 demo reserve and never raise the existing caps. The pilot's token and USD figures, and
   the projection for the full run, go in the dataset report. The full run needs the owner's explicit
   yes in chat. If the projection is too high, the fallback is a model-written phrasing bank
   assembled by deterministic slot-filling, and the pilot decides whether its template artifacts are
   acceptable.
9. **Provenance and scanning.** Every contract has a `.meta.yml` source record and a
   `MANIFEST.sha256` entry. The fixture scanner (R-02) is extended to the folder before any
   generated file is committed.
10. **Review.** At least 300 spot-checked clauses, two-reviewer κ on 60, a Bangla-speaker check of 40
    pairs, 40 full contracts read, and a legal-link check of 30 planted risks if a legal reviewer is
    available. No file is marked reviewed by Claude. `reviewed_by` and any legal-review flag stay
    unset until a named person sets them.
11. **Scope.** Not part of any phase tag. It starts after P12 and does not change the submission
    claims or any number already reported.

## Consequences

- About 2,000 text files and a derived JSONL enter git, an estimated few megabytes (not measured).
  Nothing in them is contract text from a user (R-02): all values are invented and come from a
  canary pool extended beyond `canaries.yml`.
- A new spend category exists (`dataset:`). Until the pilot has run, no cost figure is claimed.
- The set can support later clause-typing and fact-extraction measurements, but any number from it
  must come from runner output (R-07) and must name its size as "N clauses (N/2 translation pairs)".
- Template-like wording could make the set easy to classify and so overstate accuracy. The
  diversity controls and the coverage report exist to expose this, and the README names it as a
  limitation.
- Model-translated Bangla may contain errors the spot-check can miss. The sample size bounds, but
  does not remove, this risk.
- Legal links are by construction and unreviewed unless a legal reviewer completes the check.

## Alternatives

- **Collect real contracts with consent.** Rejected: privacy, ethics approval and R-02, and too slow.
- **Treat the data as real-world, or call it "10,000 contracts".** Rejected: dishonest (R-07, R-12).
- **Add the clauses to `eval/contracts/`.** Rejected: it would change frozen splits and hashes and
  risk contaminating the `test` split.
- **Put the generation prompts in the runtime registry.** Rejected for now: it would add catalogue
  entries, a model role and `LOCK` churn for tooling the service never runs.
- **Local-only generation (qwen2.5:7b on Ollama).** Not chosen: Bangla quality is doubtful and it
  has not been measured. It can still be tried in the pilot if the owner asks.
- **No model: hand-written clauses.** Rejected: not feasible for about 5,000 distinct clauses.

## Verification

- `docs/spec/evaluation.md` §2.2 and §3 match this ADR (same commit series).
- The planting-table loader fails on a missing or altered quote (a test with the fictional pack `xx`).
- The extended fixture scanner fails on PII-shaped values outside the canary pool and on a file with
  no source record.
- `dataset-report.json` records counts per type and language, dedup rejections, grid coverage, pilot
  cost, spot-check results with counts and Wilson intervals, and the git SHA, corpus release,
  prompt versions and model IDs (R-07).
- Before any release, an independent review (Prompt R) in a fresh session. No tag until then.
