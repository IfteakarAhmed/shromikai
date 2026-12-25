# README facts: where every figure comes from

Every number and factual claim in [`README.md`](../README.md), with the file and line it was taken
from, so it can be re-verified before 26 December 2026 (R-07, R-12). Line numbers are those of
commit `d7e6a4b` (`main` after the PII benchmark branch was merged; the README was rebased onto it). If a source file is regenerated,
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
| Per-analysis cap | US$1.00 | `backend/src/main/resources/application.yml` | 153 |
| Daily budget | US$50 (README says "a daily budget") | `backend/src/main/resources/application.yml` | 155 |
| No CI step calls a paid API | as stated | `.github/workflows/ci.yml` | 1 |
| Initial JavaScript within 200 KB gzip | 200 KB | `.github/workflows/ci.yml` | 64 |
| Lite landing within 1.5 MB | 1.5 MB | `.github/workflows/ci.yml` | 68 |
| 14 backend modules | 14 | `AGENTS.md` | 89 to 102 |
| 35 ADRs (0001 to 0034 and 0037): 29 accepted, 5 proposed (0029, 0030, 0031, 0033, 0037), 1 rejected (0032) | 35 / 29 / 5 / 1 | `docs/adr/*.md`, row `Status` of each file (line 3 or 5); recount with `ls docs/adr \| wc -l`. Accepted includes 0016, 0018, 0023 (with notes) and 0026 (not deployed) | 3 to 5 |
| 8 legal rules, all `active`, reviewed by a team member, not a lawyer | 8 | `data/rules/bd-labour.yaml` (8 `- id:` entries, 8 `status: active`); `docs/known-gaps.md` | 153 (known gaps) |
| MCP server has 5 tools; search, lookup and list make no cloud call | 5 | `docs/mcp.md` | 19, 28 to 32 |
| Placeholder map lives in memory at most 30 minutes | 30 minutes | `AGENTS.md` | 43 |
| Pricing rule: list price ≥ 3 × measured p95 model cost (hypothesis) | 3 × | `docs/spec/PRD.md` | 415 |
| Problem statement (workers sign without review; chatbots invent citations) | no numbers | `docs/spec/PRD.md` | 39 to 50 |
| Bangla and English taglines | `app.tagline` | `frontend/src/i18n/bn.json`, `frontend/src/i18n/en.json` | key `app.tagline` |
| Personas: worker, HR/SME, legal-aid NGO | as stated | `docs/spec/PRD.md` | 72 to 74 |
| Planned tiers: free worker, HR subscription, usage-based API and MCP, NGO quota, packs per country | planned, not launched | `docs/spec/PRD.md` | 406 to 412 |
| `JurisdictionPackIT` specified, not written | as stated | `docs/spec/PRD.md` line 337; no file named `JurisdictionPackIT*` exists under `backend/` | 337 |
| No customer interviews or letters of interest yet | as stated | `docs/validation/` does not exist (PRD lines 417 and 427 name it as the place) | |
| UNCERTAIN card appears only with `DEMO_RULES=off` | as stated | `docs/known-gaps.md` | 152 |
| Demo link `https://shromikai.vercel.app` shows a recorded replay unless the team's computer answers as live (the URL was given by the project owner; not fetched or checked here) | as stated | `vercel.json`; `frontend/src/components/shell/BootGate.tsx`; `docs/adr/0027-static-recorded-replay.md`; `docs/adr/0037-mac-live-deployment.md` | section (d) |
| Four team members, names, roles and activities | as given by the project owner in chat (names as registered on the hackathon platform); no other source | `docs/team.md` | 6 to 13 |
| Lawyer review of the 8 rules is pending; legal member is a law student | as stated | `docs/known-gaps.md` | 153 |
| MIT license, "Copyright (c) 2026 ShromikAI team" (wording given by the project owner) | MIT | `LICENSE` | 1 to 3 |

## Local PII model benchmark and ADR-0034 (added after the merge of the PII branch)

| README figure | Value | Source | Line |
| --- | --- | --- | --- |
| End-to-end recall, 7b / 3b | 36 of 36 / 34 of 36 | `eval/reports/pii-model-benchmark.md` | 41 (separation statement 83) |
| 36 gold values, 5 synthetic contracts | 36, 5 | `eval/reports/pii-model-benchmark.md` | 5 |
| Median ms per contract, 7b-seq / 3b-seq | 22,839 (n = 14) / 12,729 (n = 15) | `eval/reports/pii-model-benchmark.md` | 20, 23 |
| Failed runs (fail closed), 7b-seq / 3b-seq | 1 of 15 / 0 of 15 (n completed 14 and 15) | `eval/reports/pii-model-benchmark.md` | 20, 23 |
| Intervals overlap, sample cannot separate the models | as stated | `eval/reports/pii-model-benchmark.md` | 83 |
| 2 chunks in flight vs 1: median 23,233 vs 30,900 ms, 0 of 15 failed each | as stated | `eval/reports/pii-timeout-followup.md` | 20 to 21 (ADR-0034 decision 1) |
| First pass 51.9 s vs 23.5 s later, n = 5 / 10 | 51,930 / 23,525 ms | `eval/reports/pii-warmup-first-pass-repeat.md` | 101 |
| Call timeout 120 s (default; the follow-up run used 90 s) | 120 s | `docs/adr/0034-local-pii-concurrency-timeout-and-warm-up.md` | decision 2 |
| Text limit 5,000 characters in demo and prod, 60,000 otherwise; error `text-too-long` | 5,000 | `backend/src/main/resources/application.yml` lines 227, 336, 348; ADR-0034 decision 6 | |
| `syn-bn-03` fix in code, no live rerun | as stated | `docs/known-gaps.md` | 45; `docs/adr/0025-bangla-role-words-not-redacted.md` addendum |
| Warm-up and local first request slower | as stated | `docs/known-gaps.md` | "The first request after the warm-up" row |

## Gemini evaluation-only experiment

| README figure | Value | Source | Line |
| --- | --- | --- | --- |
| Valid citations accepted, Haiku / Gemini | 16 of 20 / 15 of 20 | `eval/reports/runs/2026-12-10-p10b-gemini/citation-comparison.md` | 7, 14 |
| Fabricated citations not VERIFIED, both | 52 of 52 | same | 8, 15 |
| Verifier failures ending UNCERTAIN, Haiku / Gemini | 0 / 1 | same | 9, 16 |
| Model, 72 cases, free tier, synthetic only | `gemini-3.6-flash`, 72 | same; `docs/adr/0031-gemini-free-tier-cross-family-verifier.md` line 37 | 3 |
| Gemini off by default | `verifier: ${GEMINI_MODEL:}` empty | `backend/src/main/resources/application.yml` | 111 |

## License facts (README "License" section, badge, NOTICE)

| README claim | Source |
| --- | --- |
| `data/raw/` is git-ignored; `git ls-files data` lists only mappings, packs, privacy and rules | `.gitignore` line 26; `git ls-files data` |
| Statute text is committed in two Act fixtures (print and index HTML of the Labour Act 2006 and Contract Act 1872) | `backend/src/test/resources/fixtures/law/{labour-act-2006,contract-act-1872}/` |
| 32 section files in the replay | `ls frontend/public/replay/laws` (32 files: 16 sections, bn and en); `frontend/public/replay/manifest.json` (`citedSections`: 16) |
| Quotes of sections in rules and adversarial cases | `data/rules/bd-labour.yaml` (`quote:` keys); `eval/citations/adversarial.jsonl` (`quote` field) |
| Fonts are OFL-1.1 packages 5.3.0 | `frontend/package-lock.json` (`license` fields of `node_modules/@fontsource/*`) |
| Tiro Bangla copyright 2020 The Indigo Project Authors; logo outlines treated as artwork | `docs/adr/0028-brand-mark-and-icons.md` lines 54 to 61 |
| Production npm packages: 58 entries, MIT 41, ISC 11, OFL-1.1 3, BSD-3-Clause 1, Apache-2.0 1, combined 1 | `frontend/package-lock.json`, entries without `dev: true` |
| Maven licenses (Apache-2.0, MIT for jsoup, BSD-2-Clause for PostgreSQL) | `<license>` in POMs in `~/.gradle/caches/modules-2` (machine-local, re-check with a build); dependency list in `backend/build.gradle` lines 63 to 116 |
| Not checked: model weights, container images, Tesseract data, Python dev packages, `design/lovable`, springdoc, java-diff-utils, pdfbox, flyway | `NOTICE` section 5 and section 4 |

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

- Test counts and coverage percentages: no generated report of them is committed.
- Market size, user numbers, partners, unions, revenue: no source in the repository.
- Gemini and PII benchmark results are now cited, but only as the separate small experiments above,
  never as part of the headline report.
- Latency of the whole analysis on the 5,000-character limit: ADR-0034 gives estimates (49 s median,
  177 s maximum chunk time for 4 chunks); the README does not repeat them.
- The word "live" for the demo: the README promises no live analysis. It says the site can offer it only while the team's computer runs in live mode; no live-mode run of that deployment is recorded in this repository.
