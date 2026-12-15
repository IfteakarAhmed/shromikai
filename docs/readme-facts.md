# README facts: where every figure comes from

Every number and factual claim in [`README.md`](../README.md), with the file and line it was taken
from, so it can be re-verified before 26 December 2026 (R-07, R-12). Line numbers are those of
commit `fea53d4` (branch `main` when the README was redesigned). If a source file is regenerated,
re-check each row and update the README in the same commit.

**How to re-verify:** open each source at the line given and compare the value. Evaluation figures
must come from a file generated under `eval/reports/`; nothing here is typed in by hand.

## Evaluation figures (eval/reports/report.md, run p10a)

| README figure | Value in README | Source | Line |
| --- | --- | --- | --- |
| Corpus release of the run | 2026.11.11-1 | `eval/reports/report.md` | 9 |
| Models per prompt (Sonnet for risk, counter-offer, memo; Haiku for clause facts, obligations) | as stated | `eval/reports/report.md` | 11 |
| Support check is same family, no Gemini | `SAME_FAMILY` | `eval/reports/report.md` | 12 |
| 5 synthetic contracts, worker side | 5 | `eval/reports/report.md` | 15 |
| Label files reviewed | 0 of 5 | `eval/reports/report.md` | 16 |
| Adversarial citation cases | 72, 0 reviewed | `eval/reports/report.md` | 17 |
| M-01 unverified citations shown: plain LLM / ShromikAI | 21 of 21 / 0 of 66 | `eval/reports/report.md` | 23 (also 38, 74) |
| M-03 raw citations not resolvable: plain LLM / ShromikAI | 21 of 21 (17 contract clauses, 4 malformed) / 0 of 65 | `eval/reports/report.md` | 24 (also 71) |
| M-04 fabricated citations caught, independent adversarial set | 52 of 52 | `eval/reports/report.md` | 25 (details 41) |
| M-11 correct abstention | 1 of 6, target ≥ 0.90, missed | `eval/reports/report.md` | 26 (also 48) |
| M-16 PII values in cloud-bound requests: plain LLM / ShromikAI | 0 of 11 / 0 of 277 | `eval/reports/report.md` | 28 (also 53, 72) |
| M-19 latency p95 | 98.4 s (n = 3), reference ≤ 85 s, missed; mixed live and replayed calls | `eval/reports/report.md` | 29 (basis 56) |
| M-20 cost per contract, median: plain LLM / ShromikAI | US$0.016 (n = 3) / US$0.348 (n = 4), target median ≤ US$0.40 | `eval/reports/report.md` | 30 |
| M-20 p95 cost | US$0.420 (`p95Usd=0.419877`, rounded) | `eval/reports/report.md` | 57 |
| M-05 valid citations accepted | 16 of 20, target ≥ 0.90, missed | `eval/reports/report.md` | 42 |
| M-06 risk recall (not in README body; checked) | 29 of 36 | `eval/reports/report.md` | 43 |
| M-07 risk precision, lower bound | 29 of 50, target ≥ 0.75, missed | `eval/reports/report.md` | 44 |
| M-17 contract text at rest | 0 of 12 scans | `eval/reports/report.md` | 54 |
| No-verifier ablation | 15 of 60 first-attempt claims would be shown unverified | `eval/reports/report.md` | 149 |
| `syn-bn-03` fails closed | FAILED (privacy-guard-blocked) | `eval/reports/report.md` | 172; reason in `docs/known-gaps.md` line 45 |
| Weak citation `BLA-2006:3` passed the verifier | as stated | `eval/reports/report.md` | 196; `docs/known-gaps.md` line 54 |
| Caveats in the NOTE box | small sample, synthetic, dev split, unreviewed labels, same family | `eval/reports/report.md` | 175 to 192 |

## Corpus figures (eval/reports/corpus-quality.md)

| README figure | Value | Source | Line |
| --- | --- | --- | --- |
| Bangladesh Labour Act 2006, current sections | 368 | `eval/reports/corpus-quality.md` | 12 |
| Contract Act 1872, current sections | 195 | `eval/reports/corpus-quality.md` | 13 |
| Labour Rules 2015 not on the portal | 0 sections, NOT_PUBLISHED_ON_PORTAL | `eval/reports/corpus-quality.md` | 14, 22 |
| No amendment history | `AMENDED_BY` edges: 0 | `eval/reports/corpus-quality.md` | 39 |
| Portal publishes only the current text | as stated | `docs/adr/0011-statute-corpus-acquisition.md` | 22 to 24 |
| Amended sections carry no commencement date | `effectiveFrom: null` on an amended section | `frontend/public/replay/laws/BLA-2006_108_amend-2018.en.json` | 14 |
| EPZ and sector acts not ingested (expansion item) | as stated | `docs/spec/PRD.md` | 431; corpus lists only BLA-2006 and CA-1872 |

## Repository facts (counts and versions)

| README figure | Value | Source | Line |
| --- | --- | --- | --- |
| Java version | 21 | `backend/build.gradle` | 15 |
| Spring Boot version | 3.5.16 | `backend/build.gradle` | 4 |
| Spring AI version | 1.1.8 | `backend/build.gradle` | 44 |
| Anthropic Java SDK version | 3.7.0 | `backend/build.gradle` | 78 |
| React version | 19 (`^19.0.0`) | `frontend/package.json` | 30 |
| Model IDs (Sonnet 5.5, Haiku 5.5; Gemini verifier empty by default) | as stated | `backend/src/main/resources/application.yml` | 109 to 112 |
| Per-analysis cap | US$1.00 | `backend/src/main/resources/application.yml` | 152 |
| Daily budget | US$50 (README says "a daily budget") | `backend/src/main/resources/application.yml` | 154 |
| No CI step calls a paid API | as stated | `.github/workflows/ci.yml` | 1 |
| Initial JavaScript within 200 KB gzip | 200 KB | `.github/workflows/ci.yml` | 64 |
| Lite landing within 1.5 MB | 1.5 MB | `.github/workflows/ci.yml` | 68 |
| 14 backend modules | 14 | `AGENTS.md` | 89 to 102 |
| 33 ADRs (0001 to 0033) | 33 | `ls docs/adr` | (file count) |
| 8 legal rules, all `active`, reviewed by a team member, not a lawyer | 8 | `data/rules/bd-labour.yaml` (8 `- id:` entries, 8 `status: active`); `docs/known-gaps.md` | 150 (known gaps) |
| MCP server has 5 tools; search, lookup and list make no cloud call | 5 | `docs/mcp.md` | 19, 28 to 32 |
| Placeholder map lives in memory at most 30 minutes | 30 minutes | `AGENTS.md` | 43 |
| Pricing rule: list price ≥ 3 × measured p95 model cost (hypothesis) | 3 × | `docs/spec/PRD.md` | 415 |
| Problem statement (workers sign without review; chatbots invent citations) | no numbers | `docs/spec/PRD.md` | 39 to 50 |
| Bangla and English taglines | `app.tagline` | `frontend/src/i18n/bn.json`, `frontend/src/i18n/en.json` | key `app.tagline` |
| Personas: worker, HR/SME, legal-aid NGO | as stated | `docs/spec/PRD.md` | 72 to 74 |
| Planned tiers: free worker, HR subscription, usage-based API and MCP, NGO quota, packs per country | planned, not launched | `docs/spec/PRD.md` | 406 to 412 |
| `JurisdictionPackIT` specified, not written | as stated | `docs/spec/PRD.md` line 337; no file named `JurisdictionPackIT*` exists under `backend/` | 337 |
| No customer interviews or letters of interest yet | as stated | `docs/validation/` does not exist (PRD lines 417 and 427 name it as the place) | |
| UNCERTAIN card appears only with `DEMO_RULES=off` | as stated | `docs/known-gaps.md` | 149 |
| Live link is a static recorded replay | as stated | `docs/adr/0027-static-recorded-replay.md` | Decision 1 to 7 |
| Team names still TODO | as stated | `docs/team.md` | 17 to 23 |
| No license file | as stated | no `LICENSE*` at the repository root | |

## Screenshots used

All are existing captures of the local recorded demo (profiles `demo` and `fake-models`, synthetic
sample contract), taken by the Playwright journey (`frontend/e2e/journey.spec.ts`) in P9 increment C3
and C4 (`docs/dev-log.md`, C3 report). Each is under 400 KB.

| File | Size | Mode |
| --- | --- | --- |
| `docs/img/p9/C3-results-top-light-1280.png` | 314 KB | rules on |
| `docs/img/p9/C3-card-uncertain-light-1280.png` | 185 KB | rules off (`DEMO_RULES=off`) |
| `docs/img/p9/C3-citation-sheet-light-1280.png` | 208 KB | rules on |
| `docs/img/p9/C3-memo-light-1280.png` | 232 KB | rules on |
| `docs/img/p9/C4-compare-result-light-1280.png` | 309 KB | rules on; plain-AI side is a scripted example |

## Deliberately left out (could not be verified)

- A license badge: there is no license file.
- Test counts and coverage percentages: no generated report of them is committed.
- Market size, user numbers, partners, unions, revenue: no source in the repository.
- Gemini cross-family verifier results (`eval/reports/runs/2026-12-10-p10b-gemini`): a separate run,
  below target, not part of the headline report; mentioned only as "implemented and off by default".
- The local PII benchmark and timeout work on branch `p10/pii-benchmark` (ADR-0034): not merged into
  `main`, so not cited.
- A live URL: none is confirmed. `shromikai.vercel.app` appears only inside a unit test
  (`frontend/src/lib/siteUrl.test.ts`), which does not prove a deployment.
