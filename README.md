<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="frontend/public/brand/lockup-bn.svg">
  <img src="frontend/public/brand/lockup-bn-light.svg" alt="শ্রমিকAI logo: a shield with the Bangla letters শ্র and a verified check" height="72">
</picture>

# ShromikAI (<span lang="bn">শ্রমিকAI</span>)

<p lang="bn"><strong>চাকরির চুক্তির ঝুঁকি খুঁজে বের করে, প্রতিটি আইনের ধারা যাচাই করে।</strong></p>

Finds the risks in a Bangladeshi employment contract and verifies every statute citation, or says it cannot.

Workers often sign without legal review, and general chatbots cite section numbers and quotes that do not exist. ShromikAI shows a citation only after checking it against the official statute text, and it redacts personal data on its own server before any cloud call ([PRD §2](docs/spec/PRD.md#2-problem)).

[![CI](https://github.com/IfteakarAhmed/shromikai/actions/workflows/ci.yml/badge.svg)](https://github.com/IfteakarAhmed/shromikai/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-informational)](LICENSE)
![Java 21](https://img.shields.io/badge/Java-21-informational)
![Spring Boot 3.5.16](https://img.shields.io/badge/Spring%20Boot-3.5.16-informational)
![React 19](https://img.shields.io/badge/React-19-informational)

</div>

> [!IMPORTANT]
> **Demo: <https://shromikai.vercel.app>**
>
> - **What you normally see:** a recorded replay of one synthetic sample contract (worker's side, Bangla output). It makes no model call, and every screen says "recorded" ([ADR-0027](docs/adr/0027-static-recorded-replay.md)).
> - **Live, only while we run it:** when it opens, the site asks the team's own computer whether live analysis is on ([ADR-0037](docs/adr/0037-mac-live-deployment.md), proposed). Only if the answer is yes can you analyse a contract; otherwise you get the replay and a banner says why. That computer is not always on, so we do not promise live analysis.
> - **Login:** one-click demo account, no password.
> - **Data:** the replay uses a synthetic contract only. In a live session, use made-up contracts only; do not upload a real one.
> - <span lang="bn">**এটা আইনি পরামর্শ নয়।**</span> **Not legal advice.**

<p align="center">
  <img src="docs/img/p9/C3-results-top-light-1280.png" width="820" alt="ShromikAI result page in Bangla: a headline counts the big problems in the contract, a green check seal says verification finished, and tiles count the risks, uncertain findings and verified citations. A banner marks the answers as recorded.">
  <br><sub>Result page, Bangla UI. Recorded run on a synthetic contract (profiles <code>demo</code>, <code>fake-models</code>).</sub>
</p>

**Contents:** [3-minute path](#judges-3-minute-path) · [How it works](#how-it-works) · [vs a plain LLM](#shromikai-vs-a-plain-llm) · [Proof](#proof-not-adjectives) · [Experiments](#experiments-we-ran-and-what-they-showed) · [Innovation](#innovation--ai-native-design) · [Architecture](#technical-excellence--architecture) · [Business](#business-value--commercial-viability) · [Scale](#global-scalability--real-world-impact) · [Responsible AI](#responsible-ai-data-sovereignty--presentation) · [For AI reviewers](#for-ai-reviewers) · [License](#license) · [More](#more)

## Judge's 3-minute path

The path is for the recorded replay, which needs no server.

| Step | What to do | Time |
| --- | --- | --- |
| 1 | Open the demo (link above). Note the "recorded replay" banner. | 10 s |
| 2 | Click **<span lang="bn">কর্মী হিসেবে ডেমো</span>** (Demo as a worker). Use the **English** button in the header to switch language at any time. | 10 s |
| 3 | Click **<span lang="bn">নমুনা চুক্তি দিয়ে দেখুন</span>** (Try a sample contract). The recorded result opens at once. | 20 s |
| 4 | Open a risk card's citation chip: the sheet shows the stored section of the Bangladesh Labour Act with the matched quote highlighted, its version and a link to the official source. Under **<span lang="bn">বিস্তারিত</span>** (Details), press **<span lang="bn">কেন?</span>** (Why?) to see the checks. | 60 s |
| 5 | Download the memo PDF from **<span lang="bn">এখন কী করবেন</span>** (What to do now). | 30 s |

**Where is UNCERTAIN (<span lang="bn">অনিশ্চিত</span>)?** Every finding of the recorded sample passes verification, so the replay has none. The left screenshot is a recorded run with the legal rules off: a risk whose citation failed is shown without one and sent to human review.

<table>
  <tr>
    <td width="50%"><img src="docs/img/p9/C3-card-uncertain-light-1280.png" alt="Two risk cards in Bangla. The first is marked serious and '? অনিশ্চিত' (uncertain), shows no citation and says it was sent for human review, with a link to the review status. The second is marked '✓ যাচাইকৃত' (verified) and carries a citation chip for the Bangladesh Labour Act 2006."><br><sub>UNCERTAIN next to VERIFIED. Recorded run on a synthetic contract (rules off).</sub></td>
    <td width="50%"><img src="docs/img/p9/C3-citation-sheet-light-1280.png" alt="Citation sheet for Bangladesh Labour Act 2006, section 108, version amend-2018. The full section text is shown with the verified quote highlighted, and a button opens the official source."><br><sub>A verified citation: stored official text, quote highlighted. Recorded run on a synthetic contract.</sub></td>
  </tr>
</table>

**Read the code: 3 files that matter**

1. [`VerifiedCitation.java`](backend/src/main/java/bd/shromikai/verify/VerifiedCitation.java): the only citation type that can reach a user. Its constructor is package-private to `verify`, and [`ArchitectureTest`](backend/src/test/java/bd/shromikai/ArchitectureTest.java) fails the build if any other module calls it.
2. [`DecisionTable.java`](backend/src/main/java/bd/shromikai/verify/DecisionTable.java): the three checks (existence and currency, quote match, support) as one pure function that returns `VERIFIED`, `UNCERTAIN` or `REJECTED`.
3. [`PrivacyEgressGuard.java`](backend/src/main/java/bd/shromikai/privacy/PrivacyEgressGuard.java): every cloud request is re-scanned for personal data before it leaves; one hit blocks the call and writes a content-free audit event.

## How it works

```mermaid
flowchart TD
    IN["Contract<br/>PDF, photo or pasted text<br/>Bangla or English"]

    subgraph SERVER["ON THE SERVER: the original text and personal data never leave this box"]
        S1["Step 1: Intake<br/>text extraction, local Tesseract OCR,<br/>Bijoy conversion, clause split"]
        S2["Step 2: Local PII shield<br/>detectors + qwen2.5 on Ollama<br/>names become placeholders like [PERSON_1]"]
        S3["Step 3: Hybrid retrieval + rule engine<br/>bge-m3 vectors + full text + law graph<br/>deterministic rules from data/rules"]
        EG["Egress guard<br/>re-scans every cloud request<br/>and blocks it if personal data remains"]
        S5A["Step 5a: Existence and quote checks<br/>against the stored official text"]
        UN["UNCERTAIN<br/>no citation shown<br/>sent to human review"]
        S6["Step 6: Memo PDF, redlines, REST API, MCP<br/>names restored in memory only"]
    end

    subgraph CLOUD["CLOUD: redacted clauses and public statute text only"]
        S4["Step 4: Claude agents<br/>risk agent, counter-offer, clause facts"]
        S5B["Step 5b: Support check<br/>a separate Claude prompt"]
    end

    IN --> S1 --> S2 --> S3 --> EG --> S4
    S4 -- "claimed citations" --> S5A
    S5A -- "pass" --> S5B
    S5A -- "fail, after one repair try" --> UN
    S5B -- "supports: VERIFIED" --> S6
    S5B -- "not supported" --> UN
    UN --> S6
```

1. **Intake:** PDFs, scans and photos are read and OCR'd on the server; no cloud vision model sees a document ([ADR-0014](docs/adr/0014-contract-intake-and-privacy-shield.md)).
2. **Local PII shield:** detectors plus a local model swap personal data for typed placeholders; if the model is down, the analysis fails rather than send raw text ([ADR-0003](docs/adr/0003-local-pii-redaction.md)).
3. **Retrieval and rules:** each clause gets candidate sections from the statute corpus, and reviewed numeric rules (YAML data) run as plain code ([ADR-0012](docs/adr/0012-retrieval-design-and-model-gateway.md)).
4. **Claude agents:** the risk agent argues the user's side and may cite only the candidate sections; every answer is schema-checked ([ADR-0015](docs/adr/0015-intelligence-core-implementation.md)).
5. **Verifier:** a citation is shown only if the section exists and is current, the quote matches the stored text, and a separate prompt finds that the section supports the claim ([ADR-0002](docs/adr/0002-verification-first.md)).
6. **Output:** memo, redlines and an obligations checklist, also served to other AI agents over MCP ([docs/mcp.md](docs/mcp.md)).

## ShromikAI vs a plain LLM

From [`eval/reports/report.md`](eval/reports/report.md) (run p10a, corpus release 2026.11.11-1). The plain LLM is the same Claude Sonnet model with no retrieval and no verifier.

| Measure | Plain LLM | ShromikAI |
| --- | --- | --- |
| Unverified citations shown to the user (M-01) | 21 of 21 | **0 of 66** |
| Raw citations that match no statute section (M-03) | 21 of 21 (17 cite the contract itself, 4 malformed) | 0 of 65 |
| Fabricated citations caught, adversarial set (M-04) | not applicable | **52 of 52** |
| Unverified claims that would show without the verifier (ablation) | not applicable | 15 of 60 |
| Personal-data values in cloud-bound requests (M-16)¹ | 0 of 11 requests | 0 of 277 requests |
| Contract text found at rest (M-17) | not measured | 0 of 12 scans |
| Model cost per contract, median (M-20) | US$0.016 (n = 3) | US$0.348 (n = 4) |

**Where we miss our own targets (reported, not hidden):**

| Measure | Result | Target |
| --- | --- | --- |
| Correct abstention when no section supports a risk (M-11) | 1 of 6 | ≥ 0.90 |
| Valid citations accepted (M-05) | 16 of 20 | ≥ 0.90 |
| Risk precision, lower bound (M-07) | 29 of 50 | ≥ 0.75 |
| Latency p95, text input (M-19) | 98.4 s (n = 3, mixed live and replayed calls) | ≤ 85 s |

> [!NOTE]
> **Indicative only:** 5 synthetic contracts, worker side, one run each, no frozen test split; labels are unreviewed Claude drafts (0 of 5 reviewed); the support check is Claude judging Claude. ¹Both arms ran behind the same local redaction, so M-16 shows the guard held, not what a plain chatbot would leak. [All limitations](eval/reports/report.md#limitations).

## Proof, not adjectives

| Claim | How it is enforced | Proof |
| --- | --- | --- |
| Only verified citations reach users (R-01) | Package-private `VerifiedCitation` constructor, ArchUnit rule | [`ArchitectureTest`](backend/src/test/java/bd/shromikai/ArchitectureTest.java), [`AllResponsesCarryOnlyVerifiedCitationsIT`](backend/src/test/java/bd/shromikai/analysis/AllResponsesCarryOnlyVerifiedCitationsIT.java); M-01 0 of 66 |
| Models cite only retrieved sections | Candidate keys become a per-request enum in the output schema | [`CitationOutsideRetrievedSetTest`](backend/src/test/java/bd/shromikai/verify/CitationOutsideRetrievedSetTest.java), [`ModelGatewayDynamicEnumTest`](backend/src/test/java/bd/shromikai/shared/ai/ModelGatewayDynamicEnumTest.java) |
| One decision table for every citation | Pure function; impossible combinations throw | [`VerificationDecisionTableTest`](backend/src/test/java/bd/shromikai/verify/VerificationDecisionTableTest.java); M-04 52 of 52 |
| PII redacted locally, fail closed (R-03) | Egress guard in every cloud adapter | [`EgressGuardTest`](backend/src/test/java/bd/shromikai/privacy/EgressGuardTest.java), [`EgressPlumbingIT`](backend/src/test/java/bd/shromikai/privacy/EgressPlumbingIT.java), [`FailClosedIT`](backend/src/test/java/bd/shromikai/analysis/FailClosedIT.java); M-16 0 of 277 |
| No contract text at rest (R-02) | In-memory jobs, masked `SensitiveText`, log redaction | [`NoContractPersistenceIT`](backend/src/test/java/bd/shromikai/privacy/NoContractPersistenceIT.java); M-17 0 of 12 |
| Model output is schema-validated (R-04) | Validate, one repair, then abstain | [`ModelGatewayTest`](backend/src/test/java/bd/shromikai/shared/ai/ModelGatewayTest.java) |
| Contract text cannot instruct the model (R-06) | Escaped untrusted elements; agents have no tools | [`PromptRendererTest`](backend/src/test/java/bd/shromikai/shared/ai/PromptRendererTest.java), [`PromptInjectionTest`](backend/src/test/java/bd/shromikai/analysis/PromptInjectionTest.java) |
| No legal rule from memory (R-10) | Each rule quote is checked against the corpus at startup | [`RuleLoaderFailFastTest`](backend/src/test/java/bd/shromikai/rules/RuleLoaderFailFastTest.java) |
| The side changes wording, not findings | Same conflicts for worker and employer | [`SideSymmetryIT`](backend/src/test/java/bd/shromikai/analysis/SideSymmetryIT.java) (stand-ins, fictional act) |
| Numbers come from code (R-07) | Reports record git SHA, corpus, prompts, models | [`ReportGeneratorTest`](backend/src/test/java/bd/shromikai/eval/ReportGeneratorTest.java), [`eval/reports/`](eval/reports/) |

## Experiments we ran and what they showed

<details>
<summary><strong>Findings:</strong> the 7b local model had 36 of 36 values redacted against 34 of 36 for 3b (intervals overlap), and Gemini accepted 15 of 20 valid citations against 16 of 20 for Claude Haiku, with 52 of 52 fabricated citations not verified by either.</summary>

Both are small, indicative and reported with their misses.

**Local PII model: `qwen2.5:7b-instruct` (used) vs `qwen2.5:3b-instruct`** ([`pii-model-benchmark.md`](eval/reports/pii-model-benchmark.md), 5 synthetic contracts, 36 gold values, CPU only):

| | 7b, one chunk at a time | 3b, one chunk at a time |
| --- | --- | --- |
| Personal values no longer in the redacted text (end-to-end recall) | 36 of 36 | 34 of 36 |
| Median time to redact one contract | 22.8 s (n = 14) | 12.7 s (n = 15) |
| Runs that failed closed | 1 of 15 | 0 of 15 |

The report states that the 95 % intervals overlap, so this sample cannot separate the two models; the production model stays 7b. Its measured slowness led to [ADR-0034](docs/adr/0034-local-pii-concurrency-timeout-and-warm-up.md): two chunks in flight (0 of 15 failed runs against 0 of 15 for one, median 23.2 s against 30.9 s, [follow-up](eval/reports/pii-timeout-followup.md)), a 120 s call timeout, and a 5,000-character limit in demo and prod. A realistic warm-up did not speed up the first request: 51.9 s against 23.5 s for later ones, n = 5 ([repeat](eval/reports/pii-warmup-first-pass-repeat.md)).

**Gemini as a cross-family support check, evaluation only** ([`citation-comparison.md`](eval/reports/runs/2026-12-10-p10b-gemini/citation-comparison.md), the same 72 adversarial cases, free tier, synthetic data only, [ADR-0031](docs/adr/0031-gemini-free-tier-cross-family-verifier.md)):

| | Claude Haiku (same family) | Gemini `gemini-3.6-flash` |
| --- | --- | --- |
| Valid citations accepted (M-05) | 16 of 20 | 15 of 20 |
| Fabricated citations not shown as verified | 52 of 52 | 52 of 52 |
| Verifier failures that ended UNCERTAIN | 0 | 1 |

Gemini was not better and is not part of the headline results above or of the recorded demo; it is off by default.
</details>

## Innovation & AI-native design

- **Verification-first:** a citation is only a claim until three checks pass; otherwise the risk shows as <span lang="bn">অনিশ্চিত</span> with no citation and goes to a person ([ADR-0002](docs/adr/0002-verification-first.md)).
- **Narrow agents under a state machine:** PII extraction, classification, facts, a risk agent as opposing counsel, counter-offer, support check and memo, beside a deterministic rule engine ([PRD §3](docs/spec/PRD.md#3-fit-to-the-challenge)).
- **Corrective loop:** a failed citation gets new candidates and one repair attempt before falling back to uncertain ([`CorrectiveLoop.java`](backend/src/main/java/bd/shromikai/analysis/CorrectiveLoop.java)).
- **Compare mode:** a plain LLM runs on the same contract, and its claims are labelled non-citations, never law ([ADR-0022](docs/adr/0022-compare-baseline-claims-exemption.md)).

## Technical excellence & architecture

- **Boundaries are tests:** 14 backend modules whose dependency matrix ArchUnit checks on every build ([AGENTS.md §4](AGENTS.md#4-module-map-and-allowed-dependencies)).
- **Prompts are versioned files** with output schemas and a SHA-256 lock that fails the build on change ([`prompts/LOCK`](backend/src/main/resources/prompts/LOCK), [library](docs/prompts/README.md)).
- **Decisions are recorded:** 35 [ADRs](docs/adr/): 29 accepted, 5 proposed, 1 rejected after measurement ([ADR-0032](docs/adr/0032-clause-anchoring-rejected.md)).
- **CI on every push:** Testcontainers tests, ArchUnit, prompt lint, fixture scanner, coverage gates and frontend budgets; no step calls a paid API ([`ci.yml`](.github/workflows/ci.yml)).

## Business value & commercial viability

- **Users** ([PRD §4](docs/spec/PRD.md#4-personas)): workers on a phone, free and in Bangla; HR officers and SME owners checking templates, with company playbooks labelled *policy*, never *law*; legal-aid NGOs and agent builders through the API and MCP.
- **Measured cost:** median US$0.348 per contract (n = 4), p95 US$0.420; target median US$0.40 ([report](eval/reports/report.md)). A US$1.00 per-analysis cap and a daily budget stop runaway spend ([`application.yml`](backend/src/main/resources/application.yml)).
- **Planned, not launched** ([PRD §11](docs/spec/PRD.md#11-business-model-and-global-readiness)): free worker tier, HR subscription, usage-based API and MCP, a free NGO quota, packs licensed per country; prices at least 3 × measured p95 cost. No customer interviews are recorded yet.

## Global scalability & real-world impact

- **Jurisdiction packs are data:** [`data/packs/bd.yaml`](data/packs/bd.yaml), [`data/rules/`](data/rules/), [`data/mappings/`](data/mappings/). Tests use a fictional pack `xx` ([`xx-rules.yaml`](backend/src/test/resources/packs/xx/xx-rules.yaml)); the test that loads a whole new pack (`JurisdictionPackIT`) is specified, not written yet.
- **MCP server for other agents:** 5 tools; law search and section lookup run locally with no cloud call ([docs/mcp.md](docs/mcp.md)).
- **Low bandwidth:** CI caps initial JavaScript at 200 KB gzip and the lite landing page at 1.5 MB ([`ci.yml`](.github/workflows/ci.yml)).
- **Next packs (planned):** Bangladesh EPZ and sector acts, the Gulf migrant-worker corridor, South Asia, Africa ([PRD §11](docs/spec/PRD.md#11-business-model-and-global-readiness)).

## Responsible AI, data sovereignty & presentation

| Leaves the server (to the Anthropic API) | Never leaves the server |
| --- | --- |
| Clauses after redaction, with placeholders such as `[PERSON_1]` | The uploaded file, its images and the original text |
| Typed clause facts (parameter, number, unit) | Names, IDs, phone numbers, addresses (the placeholder map lives in memory for at most 30 minutes) |
| Candidate sections of public statute text | Embeddings and vector search (bge-m3 on local Ollama) |
| The user's side and wording preferences | OCR (local Tesseract) and personal-data detection (local qwen2.5) |

- **Fail closed:** if the local model is down or the guard finds personal data, the analysis stops; it never falls back to raw text ([`FailClosedIT`](backend/src/test/java/bd/shromikai/analysis/FailClosedIT.java)).
- **No contract text at rest:** not in the database, logs, temp files or traces; 0 hits in 12 scans (M-17, [ADR-0006](docs/adr/0006-data-flow-and-retention-v1-1.md)).
- **Honest labels:** every result, memo and MCP answer says <span lang="bn">এটা আইনি পরামর্শ নয়</span>; recordings say "recorded"; scripted examples say so.

**Limitations** ([full list](docs/known-gaps.md)):

- **Known gap, CI is red:** 2 of 403 integration tests (`CitationReplayGuardIT`, `HeldoutSetsFreezeIT`) need the local development database and statute corpus. They pass on a development machine with that database and fail without it, which includes CI. The CI backend job on `main` has been failing since 3 December 2026 (that first failure predates these two tests). `HeldoutSetsFreezeIT` currently proves little: its input file is absent, so it only starts the application ([dev log](docs/dev-log.md)).
- The recorded replay shows one sample contract: no upload, compare, admin or MCP there.
- Two acts in the corpus: Bangladesh Labour Act 2006 (368 current sections) and Contract Act 1872 (195). Labour Rules 2015 were not on the official portal; EPZ and sector acts are not ingested ([corpus report](eval/reports/corpus-quality.md)).
- Current text only: no amendment history, and amended sections carry no commencement date ([ADR-0011](docs/adr/0011-statute-corpus-acquisition.md)).
- The 8 legal rules were drafted by Claude and reviewed by a team member, not yet by a lawyer.
- Small synthetic eval sets with unreviewed AI labels; a same-family verifier; a weakly related section (`BLA-2006:3`) can still pass.
- Bangla contract `syn-bn-03` failed closed in the reported run (role words redacted as name parts). A fix is in the code ([ADR-0025 addendum](docs/adr/0025-bangla-role-words-not-redacted.md)) but has had no live rerun, so the report still shows the pre-fix block. A failure costs availability, not privacy.
- On CPU-only hosts the local PII step is slow: the demo and prod profiles refuse text over **5,000 characters** (`text-too-long`), the local model call times out at **120 s**, and the first request after a start can take about twice as long as later ones ([ADR-0034](docs/adr/0034-local-pii-concurrency-timeout-and-warm-up.md), [known gaps](docs/known-gaps.md)).

## For AI reviewers

- **What:** analyses one Bangladeshi employment contract (Bangla or English; PDF, photo or text) for the worker or employer: risks with severity, verified statute citations, plain-Bangla explanations, redlines, an obligations checklist and a memo PDF. Not legal advice.
- **Stack:** Java 21, Spring Boot 3.5.16, PostgreSQL 17 + pgvector, Ollama (bge-m3, qwen2.5:7b-instruct), Tesseract; React 19, TypeScript, Vite (Bangla default UI).
- **Models (measured run):** Claude Sonnet 5.5 for risk, counter-offer, memo; Claude Haiku 5.5 for facts, obligations and the support check (`SAME_FAMILY`); no Gemini.
- **Mechanisms:** local PII redaction and an egress guard; hybrid retrieval over an ingested statute corpus; citations restricted to retrieved sections; three-check verifier (existence and currency, quote match, support); `UNCERTAIN` abstention routed to human review; schema-validated model output; locked prompts; MCP server.
- **Evidence:** [`eval/reports/report.md`](eval/reports/report.md) (unverified citations shown: 0 of 66 vs plain LLM 21 of 21; fabricated citations caught: 52 of 52; PII in cloud requests: 0 of 277; median cost US$0.348, n = 4), tests in [Proof](#proof-not-adjectives), [ADRs](docs/adr/).
- **Limitations:** the public link shows a recorded replay unless the team's computer is running live; 5 synthetic contracts, unreviewed labels; correct abstention 1 of 6; p95 latency 98.4 s vs 85 s reference; two acts; rules not lawyer-reviewed ([known gaps](docs/known-gaps.md)).

## License

The **source code and our original documentation are MIT-licensed** ([LICENSE](LICENSE), Copyright (c) 2026 ShromikAI team).

**Statute text is not covered.** Text of Bangladeshi statutes comes from the Laws of Bangladesh portal (bdlaws.minlaw.gov.bd), an official government publication, and is not covered by the MIT License. The ingested corpus is fetched at run time and `data/raw/` is git-ignored, but some statute text is committed: test fixtures of two acts (`backend/src/test/resources/fixtures/law/`), 32 section files of the recorded replay (`frontend/public/replay/laws/`), and quotes in `data/rules/bd-labour.yaml` and `eval/citations/adversarial.jsonl`. Those parts keep the publisher's terms, which we have not checked.

**Third parties:** fonts (Tiro Bangla, Hind Siliguri, Space Grotesk) are SIL OFL 1.1 npm packages; the production npm and Maven dependencies we read declare MIT, ISC, BSD or Apache-2.0. Details, and what we did not check (model weights, container images, some Maven packages), are in [NOTICE](NOTICE). This is not a legal review.

## More

<details>
<summary><strong>Run locally</strong> (recorded demo, no cloud call)</summary>

Needs JDK 21, Node.js 24 (`frontend/.nvmrc`) and Docker. Gradle 8.14 does not run on JDK 25, so the Gradle JVM must be 21.

```bash
cp .env.example .env
```

Set `JWT_SECRET` (at least 32 bytes, for example `openssl rand -base64 48`) and a `DEMO_PASSWORD` of your own (12 or more characters) in `.env`. Then:

```bash
./scripts/dev-up.sh
```

```bash
./scripts/demo-backend.sh
```

```bash
cd frontend && npm install && npm run dev
```

Open <http://localhost:5173> and use a one-click demo account. `dev-up.sh` starts PostgreSQL and Ollama and pulls `bge-m3` and `qwen2.5:7b-instruct` (several GB). `demo-backend.sh` runs profiles `demo` and `fake-models` with the cloud keys removed, so every answer is a recorded replay of the synthetic sample. To see the uncertain card, start it as `DEMO_RULES=off ./scripts/demo-backend.sh`. The statute corpus must be ingested once with `cd backend && ./gradlew ingestLaws`, with your own contact address in `SCRAPER_CONTACT` (see [ADR-0011](docs/adr/0011-statute-corpus-acquisition.md)).

Quality gates, as CI runs them:

```bash
cd backend && ./gradlew check
```

```bash
cd frontend && npm run lint && npm run typecheck && npm test && npm run build
```

All commands, including evaluation: [AGENTS.md §11](AGENTS.md#11-how-to-run-everything).
</details>

<details>
<summary><strong>Configuration</strong></summary>

Secrets come only from the environment; see [`.env.example`](.env.example) for every variable. Behaviour lives in [`application.yml`](backend/src/main/resources/application.yml) under `shromikai.*`, with profiles `default`, `dev`, `test`, `demo`, `prod`, `mcp` and `fake-models`. Model IDs live under `shromikai.models.*`. `prod` refuses to start together with `demo` or `fake-models` ([`StartupGuards.java`](backend/src/main/java/bd/shromikai/shared/config/StartupGuards.java)). Never commit `.env`.
</details>

<details>
<summary><strong>MCP quick start</strong></summary>

```bash
cd backend && SPRING_PROFILES_ACTIVE=dev,demo,mcp ./gradlew bootRun
```

Set `DEMO_PASSWORD` and `JWT_SECRET` in the environment first. The endpoint is `http://localhost:8080/mcp` (Streamable HTTP) and needs an API key with scope `mcp`, created by the demo admin. Key creation, the Claude Desktop configuration and an MCP Inspector walkthrough are in [docs/mcp.md](docs/mcp.md). `search_bd_law`, `get_law_section` and `list_jurisdiction_packs` cost nothing; `verify_legal_citation` and `analyze_employment_contract` call Claude with redacted text only.
</details>

<details>
<summary><strong>Tech stack</strong></summary>

| Part | Technology |
| --- | --- |
| Backend | Java 21, Spring Boot 3.5.16, Spring AI 1.1.8 (Ollama, MCP server), Anthropic Java SDK 3.7.0, Gradle (Groovy DSL) |
| Data | PostgreSQL 17 + pgvector, Flyway migrations, `JdbcClient` (no JPA) |
| Cloud models | Claude Sonnet 5.5 and Claude Haiku 5.5. A Gemini verifier is implemented and off by default ([ADR-0031](docs/adr/0031-gemini-free-tier-cross-family-verifier.md)) |
| Local models | Ollama: bge-m3 (embeddings), qwen2.5:7b-instruct (personal-data detection); Tesseract OCR |
| Frontend | React 19, TypeScript (strict), Vite, Tailwind CSS, TanStack Query, i18next (Bangla first) |
| Documents | Gotenberg (memo PDF) |
</details>

<details>
<summary><strong>Repository map</strong></summary>

```
backend/     Spring Boot API, AI pipeline, citation verifier, MCP server, evaluation harness
frontend/    React web app, /docs hub, static replay files (public/replay)
data/        Jurisdiction pack, legal rules, ILO and topic mappings, privacy word lists
eval/        Synthetic contracts, labels, adversarial citations, retrieval questions, reports
docs/spec/   Specification: PRD, architecture, API, test strategy, evaluation, traceability
docs/adr/    Architecture decision records
docs/        Prompt library, MCP guide, known gaps, dev log, team, tooling disclosure
```
</details>

<details>
<summary><strong>Documentation index</strong></summary>

- Rules for people and AI agents: [AGENTS.md](AGENTS.md)
- Specification: [PRD](docs/spec/PRD.md), [architecture](docs/spec/architecture.md), [API](docs/spec/api.md), [test strategy](docs/spec/test-strategy.md), [evaluation](docs/spec/evaluation.md), [traceability](docs/spec/traceability.md)
- Decisions: [docs/adr/](docs/adr/) (ADR-0001 to ADR-0034 and ADR-0037: 29 accepted, 5 proposed, 1 rejected)
- Prompts: [docs/prompts/](docs/prompts/README.md); MCP: [docs/mcp.md](docs/mcp.md)
- Evaluation: [report](eval/reports/report.md), [retrieval](eval/reports/retrieval.md), [corpus quality](eval/reports/corpus-quality.md), [PII model benchmark](eval/reports/pii-model-benchmark.md), [Gemini comparison](eval/reports/runs/2026-12-10-p10b-gemini/citation-comparison.md)
- Operations: [health checks](docs/health-checks.md), [runbook](docs/runbook.md)
- Honesty: [known gaps](docs/known-gaps.md), [tooling disclosure](docs/tooling-disclosure.md), [AI tools](docs/ai-tools.md)
- History: [dev log](docs/dev-log.md), [playbook](docs/playbook/master-prompt-playbook.md)
- Sources for every figure in this README: [docs/readme-facts.md](docs/readme-facts.md)
</details>

<details>
<summary><strong>More screenshots</strong></summary>

<img src="docs/img/p9/C3-memo-light-1280.png" width="820" alt="Memo page in Bangla: each risk has a heading, a plain explanation and the cited sections, followed by proposed revised clauses.">
<br><sub>Memo. Recorded run on a synthetic contract.</sub>

<img src="docs/img/p9/C4-compare-result-light-1280.png" width="820" alt="Compare page in Bangla: a warning says the numbers come from a scripted example, not a measurement; tiles count the plain AI's citations, how many were rejected, and the verified citations in ShromikAI's result.">
<br><sub>Compare mode. The plain-AI side is a scripted example in the recorded demo, and the page says so.</sub>
</details>

<details>
<summary><strong>Team</strong></summary>

Team **Cosmic Duo**, International AI Builders Congress 2026, JusticeSphere AI → Legal Copilot: Khandokar Ifteakar Ahmed (team lead), Afroza Khatun, Fahim Miah (law student) and Jawad Ahmed. Roles: [docs/team.md](docs/team.md). The legal member is a law student; the 8 legal rules still await lawyer review.
</details>

---

<p align="center"><sub><span lang="bn">এটা আইনি পরামর্শ নয়। গুরুত্বপূর্ণ সিদ্ধান্তের আগে একজন আইনজীবীর সাথে কথা বলুন।</span><br>This is not legal advice. Talk to a lawyer before an important decision.</sub></p>
