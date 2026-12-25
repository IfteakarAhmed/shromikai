# Development log

Key prompts given to AI tools while building ShromikAI, and what they produced. Updated at the end of each phase.

## 2026-11-09 — Planning

- **Prompt (to Claude):** Read the event guide and judging criteria; recommend the best challenge and a full project plan we can build with Claude's help.
- **Result:** Chose JusticeSphere AI → Legal Copilot. Project plan with five core features, verified-citation architecture, evaluation plan and judging-criteria mapping.
- **Prompt (to ChatGPT):** Review Claude's plan critically.
- **Result:** Kept scope to one use case (employment contracts), added test-case structure, abstention rule, law-version handling. MCP moved to the final round.

## 2026-11-10 — Phase 1: Foundation

- **Prompt (to Claude):** Set up the repository with a Gradle + YAML Spring Boot backend and a React + TypeScript frontend.
- **Result:** Gradle build, `application.yml`, Flyway schema (law sections with versions, section graph, trace, review queue), docker-compose (pgvector + Ollama), `/api/v1/meta` endpoint, frontend shell showing backend status.

## 2026-11-10 — Plan update from the submission form

- **Prompt (to Claude):** Here are screenshots of every tab of the submission form; adjust the project so it scores well and write master prompts we can give one by one.
- **Result:** Added login + judge test accounts, MCP server, local LLM (Qwen via Ollama) for PII, independent verifier model, rule engine, n8n automation and a live /docs page to the plan. Wrote AGENTS.md, docs/build-prompts.md (11 phase prompts) and docs/submission-map.md.

## 2026-11-10 — Master prompt playbook v1

- **Prompt (to Claude):** Re-read the full participants guide, the judging criteria and the submission-form screenshots; write world-class master prompts (with test cases in code) so we can build the whole project in fresh Claude sessions; deliver as a PDF.
- **Result:** `docs/playbook/master-prompt-playbook.md` + PDF: usage guide (Bangla), timeline and cut line, judging and form traceability matrix, 13 phase prompts P0–P12 in XML-structured form with named tests and acceptance checks, an independent reviewer prompt (R) and a fix prompt (F).

## 2026-11-10 — P0: Specification

- **Prompt (to Claude Code):** The P0 prompt from the master prompt playbook: act as principal engineer and product architect and write the specification layer (AGENTS.md, PRD, architecture, API, test strategy, evaluation, ADR-0001 to ADR-0005, team, traceability), documents only; first read the repository and propose the outline and the 10 most important design decisions for approval.
- **Result:** The team approved the outline and decisions. The specification was written, then rebased onto the playbook commits and aligned with the playbook (the spec adopts the playbook's phases, auth design, intake limits, retrieval parameters, API paths, eval layout and test names; the playbook was edited to v1.1 where it conflicted with approved decisions). Self-reviewed against the quality bar and judging criteria; tagged `spec-v1`. Phase report below.

## Phase report - P0

- **Summary:** Wrote specification v1 aligned with the master prompt playbook: `AGENTS.md`, a PRD with 89 functional requirements (grouped by playbook phase P1 to P12), 21 non-functional requirements and 14 KPIs, architecture, API, test-strategy and evaluation specs (26 metrics), 5 ADRs, team roles and a traceability matrix. Recorded 12 Phase 1 conflicts and 6 playbook corrections (architecture §18). No application code changed.
- **Files created or changed:**
  - Created: `AGENTS.md` (replaces the 25-line version from the plan commit), `CLAUDE.md` (replaced), `docs/spec/PRD.md`, `docs/spec/architecture.md`, `docs/spec/api.md`, `docs/spec/test-strategy.md`, `docs/spec/evaluation.md`, `docs/spec/traceability.md`, `docs/adr/0001-stack.md` to `docs/adr/0005-model-routing.md`, `docs/team.md`.
  - Changed: `README.md` (stack, spec and playbook links), `docs/architecture.md` (now a pointer), `docs/prompts/README.md` (prompt catalogue and standard), `docs/tooling-disclosure.md` (runtime models and what each receives), `docs/playbook/master-prompt-playbook.md` (v1.1 corrections), `docs/submission-map.md` (MCP tool count, agent-framework wording, pointer to traceability), `docs/dev-log.md` (this entry).
- **Key decisions and ADRs:**
  1. Verification is a hard gate: `VERIFIED` / `UNCERTAIN` / `REJECTED`, no `WEAK`; `PARTIAL` support becomes `UNCERTAIN`; only `verify` can construct `VerifiedCitation` (ADR-0002).
  2. The risk agent can cite only retrieved sections: per-request schema `enum` plus a `NOT_IN_CANDIDATES` existence check; a corrective loop rewrites the query and re-retrieves once (ADR-0002).
  3. Deterministic rule engine on typed facts; rules in reviewed YAML whose quotes are checked against the corpus at startup (ADR-0002, ADR-0004).
  4. Local-first intake: local OCR, Bijoy conversion, two-stage local PII redaction with `[TYPE_n]` placeholders, egress guard, fail closed (ADR-0003).
  5. "Contract text" defined as any span of 8 or more tokens or any PII value; none of it at rest; canary tests prove it (ADR-0003).
  6. Asynchronous jobs with SSE; redacted result in memory for at most 30 minutes (playbook value, was 15); memo PDF rendered by Gotenberg from an HMAC-signed envelope (ADR-0001, ADR-0003).
  7. Model routing by role, including query rewriting and the counter-offer agent; Gemini Flash as independent verifier and calibrated judge (ADR-0005).
  8. Claude through the official Anthropic Java SDK behind `ChatPort`; no sampling parameters; structured outputs and `effort` (ADR-0001, ADR-0005).
  9. Runtime prompts as immutable versioned files with linted front matter and `<contract_clause>` isolation (`AGENTS.md` §5).
  10. PostgreSQL only: one section = one embedding, full-text search, one-hop graph; jurisdiction packs as data (ADR-0004).
  - Adopted from the playbook: phases P0 to P12 with dates and the cut line; JWT auth with roles `WORKER`, `HR`, `ADMIN` and one-click demo access; intake limits (10 MB, 15 pages); retrieval parameters; API paths; MCP tool names; eval layout and runner; test names.
  - Added to the playbook: guest tokens so workers need no account, and `/demo-hr` so judges can see the HR journey.
  - On reflection, the MCP tool `analyze_employment_contract` does not conflict with an approved decision: it runs the same pipeline and privacy shield as `POST /api/v1/analyses` and stores nothing, so the spec adopts it with a no-echo rule (FR-66) instead of removing it.
- **Open questions for the team:**
  1. Who holds each role in `docs/team.md`? The event needs 3 to 5 named members; the third member (ideally a law student) is also needed as legal reviewer before rule review (P6) and label review (P10).
  2. Do we have a GPU host with at least 16 GB VRAM for the judging period? Without one, NFR-01 is met only in the CPU-only mode (120 s target).
  3. Will we have a Gemini API key? Without it, every support check runs on the same-family fallback and the LLM-as-judge cannot be used.
  4. Do the terms of use of bdlaws.minlaw.gov.bd and ILO NORMLEX allow automated fetching at one request per second? If not, P3 uses manual downloads with attribution.
  5. Who owns the Anthropic and Google accounts, and which data-retention settings are available? These go into `docs/tooling-disclosure.md` at P11.
  6. Hosting provider, domain and daily cost cap (default US$50) for the public demo?
  7. Is the cost target acceptable? The proposal estimated about US$0.30 per analysis; the itemised derivation (PRD §9.1) gives about US$0.41, so NFR-03 sets the median target at US$0.40.
  8. Can the NRB advisor arrange the customer interviews and letters of interest that test pricing hypotheses H-1 to H-4?
  9. Should the playbook PDF be regenerated from the v1.1 Markdown? The PDF still shows v1.0 wording (including the `WEAK` status).
- **Next phase prerequisites (P1):**
  1. Role owners named in `docs/team.md`.
  2. Exact versions chosen and pinned: latest Spring AI 1.x GA release for Spring Boot 3.5, Anthropic Java SDK, Ollama image tag.
  3. P1 scope as in the playbook P1 prompt plus the Phase 1 fixes C2, C3, C6, C8, C10 and C12 (architecture §18.1) and migration `V2__foundation.sql`.
  4. Developer machines: Docker with at least 16 GB memory; `scripts/dev-up.sh` pulls `bge-m3` and `qwen2.5:7b-instruct`.
  5. GitHub Actions enabled for the repository (CI badge in P1).

## 2026-11-10 — P0 review fixes: specification v1.1

- **Prompt (to Claude Code):** Apply the 14 fixes from the independent Phase 0 review (Prompt R verdict PASS WITH FIXES) to the specification only, re-check every document, and tag `spec-v1.1`.
- **Result:** Specification v1.1 and playbook v1.2. The signed envelope holds the re-identified result, and `MemoFromRealResponseIT` renders a memo from a real response. SSE uses a fetch-based client with a Bearer header, and tokens are never accepted in URLs. Free-text law search makes no cloud call, and MCP claims are redacted locally. The 8-token rule now also covers `claimed_claim`. Module-matrix violations are fixed without changing the matrix (`QuoteMatcher` in `shared.text`, the codec signs JSON trees, re-identification goes through `analysis`). The retrieval smoke check is a `retrieval` service. Latency and cost budgets are reconciled: parallel risk batches, counter-offers after verification, output caps, a stated output-speed assumption, NFR-01 split by input kind, and an estimate of about US$0.34 per analysis. Conflicts C13 to C17 are recorded. Metrics M-27 and M-28 are added, and the unassigned tests now have phases. The playbook disclaimer and wording are aligned with the spec, and the outdated PDF is deleted. Traceability gains team-bonus rows and a proof-test column. Three ADRs were added: ADR-0006 (data flow and retention), ADR-0007 (citation origins `MAPPING` and `EXTERNAL`) and ADR-0008 (latency and cost budget). Architecture §18.3 maps each fix to where it landed. No application code changed; `spec-v1` is kept and `spec-v1.1` added.
- **Open for the team:** output-speed assumptions in architecture §5.3 must be measured in P6; Gemini pricing and the exact Spring AI 1.1.x patch are pinned at P6 and P1.

## 2026-11-10 — P1: Foundation, quality gates and CI

- **Prompt (to Claude Code):** The P1 prompt from the master prompt playbook: audit the Phase 1 foundation (commit `7209544`) against the spec and bring it up to standard (build, profiles, quality gates, AI ports and fakes, problem documents, request IDs, log redaction, meta and health, compose, CI, README), tests first, then the standard phase report.
- **Result:** The plan (files, dependencies, test list and three decisions where the prompt and the spec disagreed) was approved as recommended: `promptLint` built in P1, a thin Gemini adapter in P1, and springdoc in P1 so the frontend types are generated. Report below.

## Phase report - P1

- **Summary:** The foundation now builds on Spring Boot 3.5.16 and Spring AI 1.1.8 with Claude through the Anthropic Java SDK, behind `ChatPort` and `EmbeddingPort` with deterministic fakes. `./gradlew check` enforces the module matrix, JUnit tags, the log-key allowlist, the prompt standard, the fixture rules, Spotless and JaCoCo. The React app is Bangla first with generated API types, and CI covers the backend, the frontend and fixtures. Phase 1 conflicts C2, C3, C6, C8, C10, C12, C15, C16 and C17 are fixed.
- **Files created or changed:**
  - **Backend build:** `build.gradle` (Boot 3.5.16, Spring AI BOM 1.1.8, Anthropic SDK 3.7.0; Spring AI Anthropic starter removed; test tasks `test` / `integrationTest` / `slowTest` / `liveTest` by tag; JaCoCo gates; `promptLint`, `checkFixtures`, `requirementsReport`), `settings.gradle` (foojay toolchain resolver), `gradle.properties`, `Dockerfile` (non-root, `-XX:-HeapDumpOnOutOfMemoryError`).
  - **Configuration:** `application.yml` with profiles `default`, `dev`, `test`, `fake-models`, `demo`, `prod`, `mcp`. It sets `spring.ai.model.chat: ollama` (C2), has no Claude sampling options (C3), uses a multipart threshold of 11 MB (C12), never pulls models at startup, caps Spring AI retries at 2, and keeps `shromikai.models.*`, providers and fake-model settings.
  - **Migration:** `V2__foundation.sql`. It adds `law_section.content_hash` and `parser_version`, plus `audit_event` with append-only triggers. Deletes are allowed only for rows older than 12 months, for the retention job.
  - **`shared` module:**
    - `SensitiveText`.
    - `config/` (`ShromikaiProperties`, `StartupGuards`): startup fails if `store-contracts` is true or `prod` and `demo` are active together.
    - `problem/` (`ProblemType` covering all api.md §7 codes in bn and en, `ProblemException`).
    - `web/RequestIdFilter`.
    - `logging/` (`LogKeys`, `LogRedactor`, `AllowlistJsonFormatter`).
    - `json/JsonSchemas`.
  - **`shared.ai` module:**
    - Ports and types: `ChatPort`, `EmbeddingPort`, `EgressGuard`, request and response types, model exceptions.
    - `internal/FailClosedEgressGuard`, which blocks every cloud call until P5, and `internal/Backoff`.
    - Cloud adapters: `anthropic/AnthropicChatAdapter` and `gemini/GeminiChatAdapter`.
    - Ollama: `ollama/` (chat and embedding adapters, health indicator `ollama`).
    - Fakes: `fake/` (`FakeChatPort`, `FakeEmbeddingPort`, failure modes).
    - Wiring: `AiConfiguration`.
  - **Other modules:**
    - `law`: `CorpusStatsService` and `law.internal.CorpusStatsRepository`.
    - `api`: `MetaController` and `Meta`. `api.internal` holds `WebConfig` (moved from `bd.shromikai.config`, all methods allowed, C6 and C10), `GlobalProblemHandler`, `ProblemErrorController`, `ProblemFactory` and `OpenApiConfig`.
    - `trace`: package placeholder.
    - `prompts/LOCK`.
  - **Backend tests and tooling (`src/test`):**
    - Test classes: 14 unit and 8 integration.
    - `testsupport/` (`@Requirement`, `@IntegrationTest`, the shared pgvector container, `BlockExternalHostsExtension`, tag samples).
    - `tooling/` (`PromptLint`, `FixtureScanner`, `RequirementsReport`).
    - Resources: test schemas, the `xx-echo` fixture, `fixtures/canaries.yml`.
  - **Frontend:**
    - Config: `package.json` (scripts `lint`, `typecheck`, `test`, `build`, `gen:api`, `check:bundle`), `eslint.config.js` (typescript-eslint strict), `.prettierrc.json`, `vite.config.ts` (Vitest with a 70 % statement gate), `tsconfig*.json`, `.nvmrc`, `.vscode/extensions.json`, `scripts/check-bundle-size.mjs`.
    - App: `index.html` (no font CDN), `src/App.tsx`, `src/main.tsx`, `src/fonts.ts` (self-hosted Hind Siliguri), `src/i18n/{bn,en}.json`.
    - API: `src/api/client.ts`, `src/api/openapi.json` (snapshot), `src/api/types.ts` (generated).
    - Tests: `src/test/` (MSW, setup), `App.test.tsx`, `i18n.test.ts`, `client.test.ts`.
    - Removed `src/api.ts`.
  - **Infrastructure:** `docker-compose.yml` (pinned `pgvector/pgvector:0.8.7-pg17` and `ollama/ollama:0.40.16`, health checks, named volumes, configurable `DB_PORT`; C8), `scripts/dev-up.sh`, `scripts/check-fixtures`, `.env.example` (every §12 variable, `ANTHROPIC_MODEL` removed; C16), `.gitignore` (`data/raw/`; C15).
  - **CI and docs:** `.github/workflows/ci.yml` (jobs `backend`, `frontend`, `fixtures`), README (CI badge, macOS quickstart for IntelliJ and VS Code), ADR-0001 (version log, springdoc moved to P1, Hind Siliguri row), api.md §7 and §11 (`method-not-allowed`, `not-acceptable`, `instance` format, OpenAPI from P1).
- **Tests added and passing:** 107 backend unit tests in 14 classes, 35 integration tests in 8 classes, and 14 frontend tests in 3 files. All pass.
  - **Named P1 tests (test-strategy §16):** `ApplicationContextIT` (5), `MetaControllerIT` (3), `ProblemDetailsIT` (8), `RequestIdFilterTest` (5), `LogRedactionTest` (17 including parameterised cases), `HealthIndicatorsIT` (3), `ArchitectureTest` (module matrix, cycles, rules 1 to 7), `TestTaggingRulesTest` (2, including negative samples), `LogAllowlistTest` (3, including a negative sample and a drift check against architecture §15), `FakeChatPortTest` (10), and frontend `App.test.tsx` (5).
  - **Additional:**
    - Adapter contract tests: `AnthropicChatAdapterIT` (7: no sampling parameters, `output_config`, effort, `x-api-key` and no Bearer token, refusal-fallback beta on `REASONING`, refusal, invalid JSON, 2 retries, guard blocks before sending), `GeminiChatAdapterIT` (4), `OllamaAdaptersIT` (4).
    - API and tooling: `OpenApiSnapshotIT`, `PromptLintTest` (11), `FixtureScannerTest` (5), `RequirementsReportTest` (2).
    - Shared types and infrastructure: `BackoffTest` (4), `StartupGuardsTest` (3), `SharedTypesTest` (5), `FakeEmbeddingPortTest` (2), `BlockExternalHostsExtensionTest` (3).
    - Frontend: `i18n.test.ts` (4), `client.test.ts` (5).
  - **Requirement report:** FR-01 to FR-04, NFR-04, NFR-05, NFR-06, NFR-09, NFR-15, NFR-18 and NFR-19 each have at least one test.
- **Coverage of touched packages:**
  - **Backend overall: 788/893 lines (88.2 %).** The ≥ 70 % gate passes. The ≥ 80 % package gates for `verify`, `rules`, `privacy`, `retrieval` and `shared.text` apply from the phase that adds code there; those packages are empty.

  | Package | Lines | Coverage |
  | --- | --- | --- |
  | `bd.shromikai.api` | 25/25 | 100.0 % |
  | `bd.shromikai.api.internal` | 133/173 | 76.9 % |
  | `bd.shromikai.law`, `law.internal` | 16/16 | 100.0 % |
  | `bd.shromikai.shared` | 10/10 | 100.0 % |
  | `bd.shromikai.shared.ai` | 57/66 | 86.4 % |
  | `bd.shromikai.shared.ai.anthropic` | 77/82 | 93.9 % |
  | `bd.shromikai.shared.ai.fake` | 132/146 | 90.4 % |
  | `bd.shromikai.shared.ai.gemini` | 64/73 | 87.7 % |
  | `bd.shromikai.shared.ai.internal` | 20/23 | 87.0 % |
  | `bd.shromikai.shared.ai.ollama` | 80/89 | 89.9 % |
  | `bd.shromikai.shared.config` | 10/10 | 100.0 % |
  | `bd.shromikai.shared.json` | 22/28 | 78.6 % |
  | `bd.shromikai.shared.logging` | 56/58 | 96.6 % |
  | `bd.shromikai.shared.problem` | 67/74 | 90.5 % |
  | `bd.shromikai.shared.web` | 19/20 | 95.0 % |

  - **Frontend:** statements 39/40 (97.5 %), branches 30/32 (93.75 %). The ≥ 70 % gate passes.
- **Acceptance commands with output** (macOS, JDK 21.0.9, Node 24.15, Docker 29.9):
  - `cd backend && ./gradlew clean check requirementsReport`: `checkFixtures: OK`, `promptLint: OK`, `test` 107/107, `integrationTest` 35/35 (Testcontainers `pgvector/pgvector:0.8.7-pg17`), `jacocoTestCoverageVerification` and `spotlessCheck` pass, `BUILD SUCCESSFUL in 21s`.
  - `cd frontend && npm run lint && npm run typecheck && npm test && npm run build && npm run check:bundle`:
    - lint: `All matched files use Prettier code style!`
    - tests: `Tests 14 passed (14)`, `Statements: 97.5%`
    - build: `✓ built`
    - bundle: `initial JavaScript: 96.8 KB gzip (limit 200 KB)`
  - **Live run:** `DB_PORT=5433 docker compose up -d db`, because port 5432 was already taken on this machine. The backend ran through Gradle `bootRun` (profile `dev`, `DB_URL` on port 5433) and the frontend through `npm run dev`.
    - `GET /api/v1/meta` returned the configured model IDs and zero corpus counts.
    - `GET /actuator/health`: `db` `UP`. `ollama` was `DOWN` with `missingModels: [bge-m3, qwen2.5:7b-instruct]`, because a local Ollama 0.40.15 answered without the models pulled.
    - An unknown route with `Accept-Language: en` returned a `not-found` problem document.
    - <http://localhost:5173> showed **চালু (সংস্করণ 0.1.0)** with no console errors.
  - **Not yet run:** CI on GitHub (nothing pushed), and the IntelliJ run configuration (the backend ran through the same Gradle `bootRun` task from the terminal).
- **Key decisions and ADRs:**
  1. **`promptLint` exists from P1.** It checks AGENTS.md §5.3 rules 1, 2 and 4 to 7, the LOCK file and the mirror documents. It is tested on synthetic samples and passes on zero real prompts. Rule 3 (escaping) is tested on `PromptRenderer` in P5.
  2. **Thin `GeminiChatAdapter` in P1.** It uses JSON mode, temperature 0 and the key in a header, with a WireMock test. `SupportCheckContractTest` stays in P6.
  3. **springdoc moved from P7 to P1 (ADR-0001).** The frontend types are generated from a committed OpenAPI snapshot. `OpenApiSnapshotIT` and the CI type-drift step keep the snapshot, the API and the types in sync. Every property is required, and JSpecify `@Nullable` components are marked `nullable`.
  4. **`FailClosedEgressGuard` blocks every cloud call until the privacy module provides the real guard (R-03).** Each cloud adapter requires a guard and calls it before sending. Ollama calls are local and fail closed with `local-model-unavailable`.
  5. **Log lines carry only the architecture §15 keys, plus redaction.** Project loggers emit message templates, never formatted arguments. Throwables are reduced to `reasonCode` = the exception class name. Third-party messages and all values pass through `LogRedactor` (NID, mobile numbers in both digit forms, e-mail, text over 200 characters).
  6. **`Problem.instance` is the route template plus `#` plus the request ID, never the raw path.** Raw paths can carry identifiers. Braces are percent-encoded. Two codes were added to api.md §7: `method-not-allowed` (405) and `not-acceptable` (406).
  7. **`*Test` classes must carry the `unit` tag, and the `test` task includes only `unit`.** An untagged unit test therefore cannot be skipped silently. Test methods outside a `*Test` or `*IT` class fail `TestTaggingRulesTest`.
  8. **Anthropic SDK 3.7 sends `apiKey` as a Bearer token.** The adapter sets `x-api-key` explicitly, and the contract test asserts that no `Authorization` header is sent.
  9. **Version log in ADR-0001.** Spring AI 1.1.8, Boot 3.5.16, the SDK, test libraries, image tags and frontend toolchain versions are recorded there. TypeScript moved to 5.9 because MSW 3 needs it. No new ADR: every dependency is in ADR-0001's table.
- **Known gaps:**
  - **Test-first order was not strict.** In several places the production code and its tests were written in the same step, with the tests run before integration. DoD item 2 asks for tests before code.
  - **`ModelGateway`, `PromptRegistry`, `PromptRenderer` and `LlmCallListener` are not built yet.** They arrive with the first prompt (P4/P5). Until then nothing validates and repairs model output in production code, apart from the fakes' fixture validation.
  - **Cloud calls are impossible until P5 replaces `FailClosedEgressGuard`.** P4 (`query-rewrite`) runs in parallel with P5 and must wait for the guard or coordinate with it.
  - **The Claude adapter sends the prompt's schema unchanged.** Reducing it to the subset the API accepts (ADR-0005) is left to P4/P6, when real schemas exist.
  - **`OllamaEmbeddingAdapter` has no per-call timeout of its own.** It relies on the Spring AI HTTP client. Chat calls do enforce the prompt timeout.
  - **JSpecify `@NullMarked` is not applied package-wide yet.**
  - **The OpenAPI document keeps a cosmetic `"default": null` on the `Meta` and `MetaCorpus` component schemas.** It comes from springdoc.
  - **`/api/v1/meta` returns `corpus.release` and `lastRefreshAt` as `null` until P3, and `audit` as `null` until P9.**
  - **Not done in this session:** `scripts/dev-up.sh` was syntax-checked but not run end to end, because the models are several GB on a slow link. The GitHub Actions run is pending.
  - **DoD items 10 and 11 are still open:** a human runs the acceptance check, then Prompt R reviews in a fresh session. The `phase-1` tag is created locally as the prompt asks and must be moved if a review fix changes the code.
- **Open questions for the team:**
  1. Who runs the P1 acceptance check on their own machine, including the IntelliJ run configuration and `./scripts/dev-up.sh` with the model pulls?
  2. Shall we push `main` and the `phase-1` tag now so CI runs, before the Prompt R review?
  3. Port 5432 is taken on the development Mac. Should the default `DB_PORT` stay 5432?
- **Next phase prerequisites:**
  - **P2:** `JWT_SECRET` and `DEMO_PASSWORD` in `.env` and the IntelliJ run configuration; React Router is added in P2.
  - **P3:** a decision on automated fetching (P0 question 4).
  - **P4/P5:** Ollama models pulled (`./scripts/dev-up.sh`), and the real `EgressGuard` (P5) before any cloud call.

## Fix report - P1 review (PASS WITH FIXES, 11 items)
- **Root cause:** the P1 code was checked against the happy path. Nothing asserted the edge cases
  the review found: separated phone digits, framework statuses without a specific code, the
  ERROR dispatch, client-facing reason codes, `$ref` nullability. Each fix starts with a test for it.
- **Fixes (test first; every new test failed before its fix):**
  1. `LogRedactor` accepts a space or hyphen after `+880` and between digit groups. `LogRedactionTest` covers 5 formats in Latin and Bangla digits. `FixtureScannerTest` rejects `+880 1712-345678` (FR-03, R-02).
  2. Rule 3 now covers only `com.anthropic..` and Spring AI `chat`, `embedding`, `model` and `ollama`. `shouldAllowMcp_toUseSpringAiMcpAndToolTypes` passes, using a test-only `org.springframework.ai.mcp` stand-in (NFR-15; unblocks P8).
  3. `createResponseEntity` and `/error` keep the framework status. `ResponseStatusException(409)` now returns 409 with code `validation-failed`, where it used to return 400 (FR-02).
  4. `ShromikaiProperties.Provider.toString()` masks the key. `ShromikaiPropertiesTest` covers `Provider`, `Providers` and `ShromikaiProperties`.
  5. `RequestIdFilter` reuses the request attribute on ERROR dispatch. `ProblemDetailsIT.shouldKeepTheRequestId_whenAFilterThrows` checks that the header, `traceId` and the MDC ID seen by the failing filter are all equal (FR-03).
  6. `ArchitectureTest` builds every rule per root package. Samples in `testsupport.archsamples` violate each rule, and each rule must report its sample.
  7. Cloud adapters map provider 4xx (other than 408/429) to `ModelRequestRejectedException`, which is `internal-error` and never retried. They pass `Retry-After` through on 429/503 (`RetryAfter`, delay-seconds or HTTP-date). `ModelException` keeps the reason code out of `detail`; it goes to logs only (NFR-04).
  8. jsoup and PDFBox are removed from `build.gradle` until P3 and P5. ADR-0001 version log updated.
  9. OpenAPI has `Problem` and `ProblemError` as every operation's `default` response. `Meta.audit` and `latestEval` are typed, and nullable `$ref`s are emitted as `allOf` + `nullable`. `types.ts` is regenerated and the hand-written `Problem` interface is deleted.
  10. ADR-0009 covers the trigger-only approach for `audit_event` and the P9 anonymisation path, which is a `SECURITY DEFINER` function with a transaction-local flag. Architecture §11.3 and T-15 were updated, and `ApplicationContextIT` now also asserts that `TRUNCATE` fails.
  11. `OllamaHealthIndicator` is `@Profile("!fake-models")` (`FakeModelsHealthIT`). Gemini strips `$schema` and `$id`. `bn.json` has no English words, enforced by a new i18n test. The version is shown in Bangla digits (`formatVersion`).
- **Acceptance commands:** JDK 21 (Gradle 8.14 does not run on the default JDK 25).
  - `cd backend && ./gradlew clean check requirementsReport`: `test` 139/139, `integrationTest` 43/43, `checkFixtures: OK`, `promptLint: OK`, `BUILD SUCCESSFUL`.
  - `cd frontend && npm run lint && npm run typecheck && npm test && npm run build && npm run check:bundle`: 17/17 tests, 96.9 KB gzip.
- **Known gaps:**
  - Unmapped 4xx framework statuses carry the code `validation-failed`, because api.md §7 has no generic conflict code.
  - The ArchUnit `org.springframework.ai.mcp` stand-in is removed once P8 adds the MCP starter.
  - DoD items 10 and 11 must be re-run: the human acceptance check, then Prompt R on the fixed commit.

## Phase report - P2
- **Summary:** Stateless JWT login with rotating refresh tokens, roles WORKER, HR and ADMIN, guest and one-click demo access, account lockout, rate limits, an append-only audit trail, security headers and CORS, and the Bangla login, protected-route and demo-route frontend (FR-05 to FR-11).
- **Files created or changed:**
  - Backend `auth` (`JwtService`, `AuthService`, `AuthRateLimiter`, `GuestQuotaService`, repositories, `DemoAccountSeeder`), `trace` (`AuditService`, `AuditEvent`, closed JSON Schema for the detail), `shared.Hashing`.
  - Backend `api`: `AuthController`, `DemoAuthController`, DTOs, and in `api.internal` the `SecurityConfig` with its filters and problem handlers.
  - `V3__identity.sql`. `application.yml` (`shromikai.auth.*`, `shromikai.quotas.*`), `StartupGuards` (JWT secret length).
  - Frontend `api/auth.ts`, `auth/*`, `pages/*`, new routes, `bn` and `en` strings, regenerated OpenAPI types.
  - Docs: `api.md` §2.1 and the object table, `architecture.md` (`app_user.locale`, guest concurrency, T-23), ADR-0010, README.
- **Tests added and passing:**
  - Backend: unit 160/160, integration 127/127, `./gradlew check requirementsReport` BUILD SUCCESSFUL, `promptLint: OK`, `checkFixtures: OK`.
  - New classes (about 80 tests): `JwtServiceTest` (13), `GuestQuotaServiceTest` (5), `DemoProfileGuardTest` (3), `AuthControllerIT` (19), `RoleAccessIT` (23 matrix cases plus 4), `GuestTokenIT` (7), `RateLimitIT`, `RateLimitPerUserIT`, `DemoLoginIT` (10), `DemoLoginDisabledIT` (2), `AuditEventIT` (7), `SecurityHeadersIT` (7), `SecurityHeadersProdIT`.
  - Updated: `ApplicationContextIT` (V3 applied, identity tables, `citext`), `ProblemDetailsIT` (now calls as a signed-in worker, because unknown routes need a session).
  - Frontend: 39/39 (`LoginForm` 7, session and logout 11, demo login 4, existing 17 moved or kept). Lint, typecheck and build pass; initial JavaScript is 113.7 KB gzip (limit 200); `npm audit --omit=dev`: 0 vulnerabilities.
- **Coverage of touched packages (JaCoCo line):** `auth` 97 % (289/299), `auth.internal` 97 %, `trace` 92 %, `api` 93 %, `api.internal` 91 %, whole backend 93 % (1541/1665).
- **Acceptance commands with output:**
  - `cd backend && ./gradlew check requirementsReport`: `BUILD SUCCESSFUL`.
  - `cd frontend && npm run lint && npm run typecheck && npm test && npm run build && npm run check:bundle`: all pass, `initial JavaScript: 113.7 KB gzip`.
  - Browser, backend with `SPRING_PROFILES_ACTIVE=demo,dev` on port 8081 (port 8080 was held by another running instance) and Vite on 5174: `/demo-user` landed on `/app`; a reload of `/admin` kept the session through the refresh cookie and showed the Bangla 403 page for the worker; `/demo-admin` landed on `/admin` with the admin link; `/demo-hr` landed on `/app`; sign out sent a reload of `/app` to the login page and left `localStorage`, `sessionStorage` and `document.cookie` empty; the empty login form showed both Bangla validation messages and a wrong password showed `ইমেইল বা পাসওয়ার্ড ভুল।`. Response headers carried CSP, `nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer` and `no-store`; the backend log held no JWT and no cookie name; four audit rows had only reason codes and roles.
  - Not run in a browser: a normal (non-demo) successful login, because the demo password was random and not shown. `AuthControllerIT` and the frontend tests cover it.
- **Key decisions and ADRs:** ADR-0010 (Spring Security, Nimbus, Bucket4j, React Router; no CSRF token because only the SameSite=Strict refresh cookie authenticates by cookie; URL-pattern authorisation with a default of authenticated; in-memory rate limits and guest quotas for P2). `app_user.locale` was added to V3 because `Me` and `UserInput` carry it.
- **Known gaps:**
  - Guest quota counters are in memory until `usage_counter` (V6, P7). The analyses endpoint does not exist yet; `GuestTokenIT` uses a test-only probe controller on the real path, and the real controller replaces it in P6.
  - The same holds for admin, playbook, review-item and law paths (probe controllers, `@Hidden`, test profile only).
  - Rate-limit buckets are per instance. The client IP is the connection's remote address, so behind a proxy all users would share one bucket until P11 trusts the proxy's forwarded header.
  - `PATCH /auth/me` (FR-56, P7), `DELETE /auth/me` (FR-78, P9) and API keys (P8) are not implemented. Only the password change (E-10) is.
  - The access token of a disabled user stays valid up to 15 minutes. Disabled users cannot log in or refresh.
  - `DemoAuthController` reuses `AuthController` for its cookie logic by composition; a small shared helper would be cleaner.
  - AGENTS.md §7 items 10 and 11 are open: the human acceptance check and Prompt R in a fresh session. The tag `phase-2` is therefore **not** created yet.
- **Open questions for the team:**
  1. Run the acceptance check and Prompt R, then tag `phase-2` on the commit that passes.
  2. Should the HR demo land on `/app` until the playbook page exists in P9 (current behaviour)?
  3. A process (probably the IDE run configuration) holds port 8080 with the old code; restart it so it picks up V3 and the new `JWT_SECRET` requirement.
- **Next phase prerequisites:** `JWT_SECRET` (and `DEMO_PASSWORD` for demo) in `.env` and the IntelliJ run configuration. P3 needs the decision on automated fetching (P0 question 4).

## Phase report - P3 (statute corpus, knowledge graph, quality report)

Status: code, tests, documentation and the **live ingestion run are done**; the **ILO conventions
and the acceptance check are still open** (see Known gaps). The tag `phase-3` is therefore **not**
created.

- **Summary:**
  - A versioned, hash-tracked statute corpus pipeline for the Bangladesh pack: polite scraper,
    parsers for the bdlaws index and print view, amendment footnotes turned into version labels,
    a section graph (`REFERS_TO`, `USES_DEFINITION`, `AMENDED_BY`, `ALIGNS_WITH`), idempotent
    upsert with one corpus release per run and a quality report that fails the run on a missing
    source URL.
  - `GET /api/v1/meta` now shows the latest release, counts and refresh time.
- **Files created or changed:**
  - Backend `shared.text` (`BanglaNormalizer`, `NormalisedText`, `QuoteMatcher`), `shared.Hashing`
    (byte overload); `law` (`SectionKey`, `SectionNumbers`, `IloMappingLoader`, `IngestOutcome`,
    `LawIngestService`) and `law.internal` (scraper: `PoliteFetcher`, `RobotsPolicy`, `RawCache`,
    `ActAcquirer`, `PdfActParser`; parsing: `ActParser`, `AmendmentParser`, `SubsectionSplitter`,
    `BanglaDates`; graph: `CrossReferenceExtractor`, `DefinitionExtractor`; storage:
    `LawRepository`, `VersionPlanner`, `IngestOrchestrator`, `QualityReport`; wiring:
    `PackManifest`, properties, CLI runner, ILO mapping startup check); `api.AdminLawController`.
  - `V4__corpus.sql`; `application.yml` (`shromikai.scraper.*`, `shromikai.ingest.*`);
    `data/packs/bd.yaml`, `data/mappings/bd-ilo.yaml` (no rows yet); Gradle task `ingestLaws`.
  - Fixtures: `backend/src/test/resources/fixtures/law/` (saved rows of the real pages, provenance in
    `PROVENANCE.md`). Regenerated OpenAPI snapshot and frontend types.
  - Docs: ADR-0011, ADR-0001 version log, architecture §11.2 and §18.4, api.md E-41, README.
- **Tests added and passing:**
  - Unit 308/308 (148 new), integration 134/134 (7 new), `./gradlew check requirementsReport`
    BUILD SUCCESSFUL, `promptLint: OK`, `checkFixtures: OK`; frontend lint, typecheck, tests and
    build pass.
  - New: `BanglaNormalizerPropertyTest` (7 jqwik properties), `BanglaNormalizerTest` (9),
    `QuoteMatcherTest` (8), `SectionNumbersTest`, `SectionParserGoldenTest` (13),
    `AmendmentParserTest` (11), `CrossReferenceExtractorTest` (31), `DefinitionExtractorTest` (4),
    `ScraperPolicyTest` (19, WireMock), `IngestCliRunnerTest` (5), `PackManifestTest` (3), `QualityReportTest` (10),
    `IloMappingLoaderTest` (12), `IngestionIdempotencyIT` (7).
  - Updated: `ApplicationContextIT` (V4), `MetaControllerIT` (`section_key`), `TestTaggingRulesTest`
    (reads jqwik's `@Tag` and `@Property`).
- **Coverage of touched packages (JaCoCo line):** `shared.text` 100 % (85/85, gate 80 %), `law` 90 %
  (137/153), `law.internal` 88 % (1366/1544), `api` 94 %, whole backend 91 % (3120/3438).
- **Acceptance commands with output:**
  - `cd backend && ./gradlew check requirementsReport`: `BUILD SUCCESSFUL`.
  - `cd backend && ./gradlew ingestLaws` against the live portal: first attempt failed (see the
    follow-up below), after the fix it printed `ingestion finished ... status SUCCEEDED` and created
    corpus release `2026.11.11-1` (2 acts, 563 current sections in the dev database). The run takes
    about 47 s, most of it the portal building `/act-print-952.html`.
- **Quality report summary** (from `eval/reports/corpus-quality.md`, release `2026.11.11-1`, git
  `3485159` plus the uncommitted fixes of the follow-up; status PASSED):
  - BLA-2006: 369 versions, 368 current, 1 omitted, 0 of 368 empty texts, 0 of 369 missing source
    URL, 0 duplicate numbers; 5 amending acts detected from footnotes.
  - CA-1872: 197 versions, 195 current, 2 omitted, 0 of 195 empty texts, 0 of 197 missing source URL,
    0 duplicate numbers; 4 amending acts detected.
  - BLR-2015: not published on the portal (recorded as missing, optional).
  - Edges: REFERS_TO 176, USES_DEFINITION 366, AMENDED_BY 0 (nothing was ingested earlier),
    ALIGNS_WITH 0; 2 references unresolved. "Missing translation" is 368 of 368 and 195 of 195: the
    portal publishes one language per act.
  - ILO: C001, C029, C095 and C132 skipped as unreviewed. The report lists 5 sampled sections with
    seed `1941556536324032468` for your manual comparison.
- **Key decisions and ADRs:** ADR-0011 (corpus acquisition, versioning and section keys).
  Highlights: print view plus index instead of ~370 section requests; amending acts read from
  footnote citations; versions are never reconstructed; omitted sections stored non-current;
  Bangla suffix letters mapped to Latin letters for keys; NORMLEX saved by hand because of the
  Cloudflare challenge (no bypass); one run at a time through a PostgreSQL advisory lock; the whole
  run commits or rolls back, so a failed quality check leaves the corpus unchanged.
- **Known gaps:**
  - ILO conventions are not ingested: the pack lists C001, C029, C095 and
    C132 as proposed (by the playbook), none has a `reviewed_by`, and no NORMLEX page has been
    saved. The NORMLEX parser is not written because the page structure has not been seen;
    Bangladesh's ratification status is therefore not recorded yet.
  - `data/mappings/bd-ilo.yaml` has no rows. Drafting rows needs the ILO texts in the corpus
    (quotes are copied from it, never from memory).
  - Older versions of amended sections do not exist: the portal publishes only current text. Only
    re-ingestion over time creates non-current versions. `effective_from` is set for original text
    only (act publication date); amended versions have none.
  - Sub-sections are parsed (for references) but not stored as rows. `USES_DEFINITION` matches
    terms by word start, so it is generous (almost every section links to the definitions section).
  - The Labour Rules 2015 were not in the portal's alphabetical index on 2026-11-11; the pack records
    them as optional and the run reports them as missing.
  - The PDF fallback has a test but no real PDF source configured (the pack has no `pdf_url`).
  - Tests and code were written in the same batches, not strictly red-first; the golden
    expectations were checked against the saved pages by hand.
  - AGENTS.md §7 items 10 and 11 are open (human acceptance check, Prompt R in a fresh session).
- **Open questions for the team:**
  1. Save the four NORMLEX pages (text and Bangladesh ratification) under `data/raw/ilo/` and name
     the legal reviewer who sets `reviewed_by` in `data/packs/bd.yaml`.
  2. Compare the 5 sampled sections of the generated report with the official site.
  3. Run Prompt R in a fresh session, then tag `phase-3` on the commit that passes.
- **Next phase prerequisites:** P4 needs the corpus ingested (this phase's real run) and Ollama
  with `bge-m3` pulled for the embedding backfill.

### P3 follow-up: `ingestLaws` failed with empty log placeholders

- **Symptom:** the log showed `acquiring act {}` and, 33 s later, `ingestion could not run: {}`.
- **Why the placeholders were empty:** by design, not by accident. `AllowlistJsonFormatter` prints
  only the message *template* for `bd.shromikai.*` loggers; values reach the log only as
  allowlisted keys (NFR-18, R-02). The P3 code passed values as `{}` arguments, so they were
  dropped. Fixed: the runner, orchestrator and fetcher log `errorCode`, `reasonCode` (exception
  class), `httpStatus` and `status`; failure lines are reduced to leading code words (for example
  `ACT_FAILED/BLA-2006/HTML_UNUSABLE`), so URLs and free text stay in the report only.
  `IngestCliRunnerTest` failed first with exactly the literal `{}` lines.
- **Real cause:** `/act-print-952.html` (2 MB) is built slowly by the portal: first byte after 0.26 s,
  whole page after about 20 s (measured with curl, also with gzip, which only shrinks it to 215 KB),
  and the scraper's 30 s limit is for the *whole* response, so a slower moment ended in
  `SocketTimeoutException: Read timeout`. jsoup reports a slow body as an `UncheckedIOException`,
  which the fetcher did not catch, so there was no retry and no per-act report, and the run died.
- **Fixes:** the body is read inside the request method and a slow body becomes a retryable
  `FetchException` (`UNREACHABLE`, at most 2 retries); an unexpected exception while acquiring an
  act becomes that act's failure in the report; `shromikai.scraper.timeout` is 180 s. Two WireMock
  tests reproduce the failure first (a dribbling body).
- **Checked and unchanged:** the scraper only sends `GET` (`ScraperPolicyTest` asserts no other
  method reaches the server); `robots.txt` handling is unchanged; the contact from `.env` appears
  only in the User-Agent.


## Phase report - P4 (hybrid retrieval, graph expansion, query rewriting, law API)

Status: code, tests, documentation and the live embedding and evaluation runs are done. The
**FR-23 acceptance comparison is not met** (hybrid + graph is below vector only on hit@5; explained
and with a proposed fix below), the **query-rewrite row was not run** (no `ANTHROPIC_API_KEY`), and
AGENTS.md §7 items 10 and 11 (human acceptance check, Prompt R in a fresh session) are open. The tag
`phase-4` is therefore **not** created, as for P3.

> **Update (P4 follow-up, ADR-0013):** the FR-23 comparison is now met (hybrid + graph hit@5 40/40);
> see the follow-up section below. The rewrite row is deliberately left "not run" until an
> `ANTHROPIC_API_KEY` is available, and `phase-4` is still not created (human acceptance and Prompt R open).

- **Summary:**
  - Embedding backfill (bge-m3, skips unchanged sections, V5 tracking columns), hybrid search
    (pgvector top 20 + full-text top 20, RRF k = 60, top 8), one-hop graph context (at most 4),
    topic-map additions (at most 4), Caffeine query cache, `query-rewrite` v1 behind a new
    `ModelGateway`, and the four `/api/v1/laws` endpoints. Free-text search is local only.
  - `RetrievalMetrics` is shared with the future smoke service; `./gradlew evalRetrieval` wrote
    `eval/reports/retrieval.md` at git `79baa9f` over 40 draft questions.
  - Result: vector only beat hybrid on this corpus. The text list adds noise (details below).
- **Files created or changed:**
  - `retrieval/`: `RrfFusion`, `RetrievalMetrics`, `RetrievalService`, `SearchOptions`, `Retrieval`,
    `RetrievalResult`, `RetrievalOrigin`, `QueryRewriter`, `EmbeddingBackfillService`,
    `BackfillResult`; `retrieval/internal/`: repository, `GraphExpander`, `TopicMap`,
    `RetrievalCache`, `ModelGatewayQueryRewriter`, `EmbeddingCliRunner`, properties.
  - `shared/ai/`: `Prompt`, `PromptRegistry`, `PromptRenderer`, `ModelGateway`.
  - `law/`: `LawReadService`, `Act`, `ActSummary`, `Section`, `SectionRef`, `law/internal/LawReadRepository`.
  - `api/`: `LawController`, `api/internal/SearchRateLimiter`, `ApiProperties`.
  - `V5__embedding_tracking.sql`; `prompts/query-rewrite/v1.md`, its schema and
    `docs/prompts/query-rewrite.md`; `data/mappings/bd-topics.yaml` (draft);
    `eval/retrieval/questions.jsonl`; `build.gradle` (Caffeine, `embedLaws`, `evalRetrieval`);
    `application.yml` (`shromikai.retrieval`, `shromikai.api`); OpenAPI snapshot and generated
    frontend types; ADR-0012; architecture §8 and api.md clarifications.
- **Tests added and passing:** 65 new tests, all green; `./gradlew check` (spotless, ArchUnit,
  `promptLint`, fixture scanner, coverage gates) and the frontend lint, typecheck and tests pass
  (507 backend tests in total). Unit: `RrfFusionTest` 6, `RetrievalMetricsTest` 6,
  `GraphExpanderTest` 3, `TopicMapTest` 3, `RetrievalCacheTest` 4, `QueryRewriteContractTest` 7,
  `EmbeddingCliRunnerTest` 2, `PromptRendererTest` 3, `ModelGatewayTest` 4,
  `SearchRateLimiterTest` 2. Integration (Testcontainers + `FakeEmbeddingPort`): `HybridSearchIT` 6,
  `GraphExpansionIT` 5, `EmbeddingBackfillIT` 5, `LawApiIT` 9. `RetrievalEvalRunnerIT`
  (`@Tag("eval")`) produced the table below. The `RoleAccessIT` probe for `/api/v1/laws` was
  removed because the real controller replaced it (still 200 for every signed-in role).
- **Coverage of touched packages:** `retrieval` 93 % of lines (368 of 396; gate 80 %), of which
  `retrieval.internal` 95 %; `shared.ai` 88 % (66 of 75); backend overall 91 %.
- **Acceptance commands with output:**
  - `./gradlew embedLaws`: `embedded=566 skipped=0 truncated=1` in 6 min 40 s on local Ollama (one
    truncated section: `BLA-2006:2@amend-2026`, the definitions section). A second run embeds
    nothing (`EmbeddingBackfillIT`).
  - `./gradlew evalRetrieval` (corpus release 2026.11.11-1, 566 sections embedded):

| Method | hit@5 | MRR@10 | recall@8 | mean ms/query |
| --- | ---: | ---: | ---: | ---: |
| Vector only | 1.000 (40/40) | 0.963 | 1.000 | 141 |
| Text only | 0.150 (6/40) | 0.081 | 0.225 | 21 |
| Hybrid (RRF) | 0.900 (36/40) | 0.725 | 0.950 | 58 |
| Hybrid + graph | 0.900 (36/40) | 0.725 | 0.963 | 56 |
| Hybrid + graph + rewrite | not run | not run | not run | not run |

  By question language:

| Method | Bangla hit@5 | Bangla MRR@10 | English hit@5 | English MRR@10 |
| --- | ---: | ---: | ---: | ---: |
| Vector only | 1.000 (19/19) | 0.947 | 1.000 (21/21) | 0.976 |
| Text only | 0.211 (4/19) | 0.101 | 0.095 (2/21) | 0.063 |
| Hybrid (RRF) | 0.789 (15/19) | 0.549 | 1.000 (21/21) | 0.885 |
| Hybrid + graph | 0.789 (15/19) | 0.549 | 1.000 (21/21) | 0.885 |

  Report: `eval/reports/retrieval.md` / `.json` (generated; nothing edited by hand).
- **FR-23 acceptance check: not met, with the reason.** Hybrid + graph hit@5 is 36/40, vector only
  40/40. Targets (not results) are hit@5 ≥ 0.80 and recall@8 ≥ 0.85; hybrid + graph is above both
  on these draft questions (0.900, 0.963), but the clause "at least as good as the best single
  method" fails. Why:
  - The text list is weak: text only 6/40 (Bangla 4/19, English 2/21). English questions cannot
    match lexically, because 368 of the 563 current sections are in Bangla only (BLA-2006) and the
    text index has no translation.
  - For Bangla the OR query is dominated by function words. Measured on the development database
    (`ts_stat`, diagnostic only): `কোন` is in 313 of 563 current BD sections, `বা` in 264, `এবং` in
    251, `জন্য` in 233. They outrank the one or two discriminating words.
  - Plain RRF gives the weak text list the same weight as the strong vector list, so a text rank 1
    on a wrong section pushes a correct vector rank 1 down. All four misses are Bangla questions
    (rq-004, rq-014, rq-032, rq-040; listed with their top results in the report).
  - Graph expansion raised recall@8 from 0.950 to 0.963 and did not change hit@5 or MRR (it only
    appends context after the ranked list).
- **Proposed fix (not applied):** (1) build the text query from discriminating lexemes only: drop
  lexemes whose document frequency is above a threshold, or weight by IDF; (2) for a query whose
  script differs from the act's authoritative language, let the text list contribute less or not at
  all; (3) only if (1) and (2) are not enough, weighted RRF (a change to FR-19 and an ADR). I did
  not apply any of them: the 40 questions are the test split, and tuning on them would make the
  next table a training result (evaluation.md §11). Needed first: a separate `dev` question set of
  at least 30 questions, written and checked by a team member, to tune on; then one run on the
  test set.
- **Key decisions and ADRs:** ADR-0012 (Caffeine; V5 columns; the gateway arrives now; OR text
  query; definitions-first graph order; topic-map resolution; evaluation design).
- **Known gaps:**
  - The `Hybrid + graph + rewrite` row is **not run**: `ANTHROPIC_API_KEY` is empty in `.env`. The
    code path is covered by `QueryRewriteContractTest` against a WireMock stand-in whose response
    bodies are hand-written in the Messages API shape (not recorded from a live call). In a running
    application every cloud call is blocked by the fail-closed egress guard until P5, so rewriting
    always falls back to the raw clause for now.
  - All 40 questions and the topic map are `draft`: drafted by me from the ingested text, not
    reviewed. The eval report says so and shows `checked` results separately (0 of 40).
  - `bd-topics.yaml` maps 16 of the 22 clause types; the others have no clear section in the
    ingested acts and are left out on purpose. `expected_for` is empty (the corpus has no
    `WORKER_CATEGORY` terms). The topic map is off in every ablation row.
  - The corpus has no ILO sections, so the jurisdiction filter is tested on fixtures only.
  - The truncated-section list is in `law_section.embedding_truncated`, not in the P3 quality
    report (FR-18 asks for the quality report); the count is in the `embedLaws` output.
  - `query-rewrite` v1 is `experimental` and not in `prompts/LOCK`; there is no dev-split report
    for it yet (AGENTS.md §7 item 6). No cost ledger or `LlmCallListener` yet (P6/P7).
  - `lang` is accepted and does not filter; `RetrievalSmokeService` and the admin smoke endpoint
    are P11; the 60 per minute search limit is tested at unit level, not through HTTP.
  - `RrfFusion` and `RetrievalMetrics` were written just before their tests, and the other tests in
    the same batches as the code, not strictly red-first.
  - Environment note: Gradle's default JDK here is 25 and Spotless fails on it; use
    `export JAVA_HOME=$(/usr/libexec/java_home -v 21)` (as the README says).
  - AGENTS.md §7 items 10 and 11 are open.
- **Open questions for the team:**
  1. Put `ANTHROPIC_API_KEY` in `.env` and re-run `./gradlew evalRetrieval` to fill the rewrite row
     (about 40 Haiku calls).
  2. Review and check the 40 questions (`status: checked`, `checkedBy`) and `bd-topics.yaml`
     (`reviewed_by`).
  3. Approve the proposed text-list fix and assign the 30-question `dev` set.
  4. Run Prompt R in a fresh session, then `git tag phase-4` on the commit that passes.
- **Next phase prerequisites:** P5 (intake and privacy shield) replaces the fail-closed egress
  guard; P6 needs the retrieval API (`RetrievalService.search` with `SearchOptions.forClause`) and
  a decision on the text-list fix, because the candidate set feeds the risk agent.


### P4 follow-up: text-list fix on a dev set (ADR-0013)

The "proposed fix" of the P4 report was approved ("Start dev set + fix") and applied the way it was
proposed: a separate dev set first, then one run on the test set. The earlier statement
"`phase-4` not created because FR-23 is not met" now has a different reason (below).

- **Dev set:** `eval/retrieval/dev-questions.jsonl`, 37 draft questions (16 Bangla, 21 English), written
  from 37 sections that no test question expects (key sets disjoint). `RetrievalDevTuningIT`
  evaluated eight text-query variants on it with a selection rule fixed before the run (highest
  hybrid + graph hit@5, then MRR@10, then fewer knobs). Report: `eval/reports/retrieval-dev.md`
  (git `aa1c970`):

| Text query variant | Text only hit@5 | Hybrid hit@5 | Hybrid MRR@10 | Hybrid + graph hit@5 | Hybrid + graph MRR@10 | Hybrid + graph recall@8 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| untuned (P4 first run) | 0.216 (8/37) | 0.946 (35/37) | 0.709 | 0.946 (35/37) | 0.709 | 1.000 |
| df ≤ 0.2 | 0.351 (13/37) | 0.946 (35/37) | 0.771 | 0.946 (35/37) | 0.771 | 1.000 |
| df ≤ 0.1 | 0.514 (19/37) | 1.000 (37/37) | 0.830 | 1.000 (37/37) | 0.830 | 1.000 |
| df ≤ 0.05 | 0.514 (19/37) | 1.000 (37/37) | 0.812 | 1.000 (37/37) | 0.812 | 1.000 |
| language filter | 0.216 (8/37) | 0.946 (35/37) | 0.709 | 0.946 (35/37) | 0.709 | 1.000 |
| df ≤ 0.2 + language filter | 0.351 (13/37) | 0.946 (35/37) | 0.771 | 0.946 (35/37) | 0.771 | 1.000 |
| df ≤ 0.1 + language filter | 0.514 (19/37) | 1.000 (37/37) | 0.830 | 1.000 (37/37) | 0.830 | 1.000 |
| df ≤ 0.05 + language filter | 0.514 (19/37) | 1.000 (37/37) | 0.825 | 1.000 (37/37) | 0.825 | 1.000 |

  **Selected by the rule: df ≤ 0.1** (max doc freq 0.1, language filter false). The language filter changed no dev metric, so it ships off (the option stays, tested).
- **Change:** `TextQueryBuilder` drops query words that occur in more than 10 % of the current
  sections (floor of 20 sections; at least the 3 rarest words are kept); document frequencies
  come from `ts_stat` and are cached 10 minutes. RRF and its constants are unchanged.
- **Test set, run once after selection** (`eval/reports/retrieval.md`, git `aa1c970`, the same 40
  draft questions as before; the last two rows re-measure the untuned query in the same run):

| Method | hit@5 | MRR@10 | recall@8 | mean ms/query |
| --- | ---: | ---: | ---: | ---: |
| Vector only | 1.000 (40/40) | 0.963 | 1.000 | 151 |
| Text only | 0.425 (17/40) | 0.349 | 0.488 | 12 |
| Hybrid (RRF) | 1.000 (40/40) | 0.810 | 0.988 | 43 |
| Hybrid + graph | 1.000 (40/40) | 0.810 | 1.000 | 42 |
| Hybrid + graph + rewrite | not run | not run | not run | not run |
| Text only, untuned text query (reference) | 0.150 (6/40) | 0.081 | 0.225 | 20 |
| Hybrid + graph, untuned text query (reference) | 0.900 (36/40) | 0.725 | 0.963 | 53 |

  By question language:

| Method | Bangla hit@5 | Bangla MRR@10 | English hit@5 | English MRR@10 |
| --- | ---: | ---: | ---: | ---: |
| Vector only | 1.000 (19/19) | 0.947 | 1.000 (21/21) | 0.976 |
| Text only | 0.737 (14/19) | 0.603 | 0.143 (3/21) | 0.119 |
| Hybrid (RRF) | 1.000 (19/19) | 0.781 | 1.000 (21/21) | 0.837 |
| Hybrid + graph | 1.000 (19/19) | 0.781 | 1.000 (21/21) | 0.837 |
| Text only, untuned text query (reference) | 0.211 (4/19) | 0.101 | 0.095 (2/21) | 0.063 |
| Hybrid + graph, untuned text query (reference) | 0.789 (15/19) | 0.549 | 1.000 (21/21) | 0.885 |

- **Reading the result honestly:**
  - The FR-23 clause is met: hybrid + graph hit@5 is 40/40, equal to vector only (40/40). Before the
    change it was 36/40.
  - It is a tie on hit@5, not a win. Vector only still has the better MRR@10 (0.963 against 0.810)
    and the better English MRR: on this corpus, with these questions, the text list improves
    recall of the candidate set (recall@8 1.000) but does not improve the ranking over vector
    alone. Text only is still weak for English questions (3/21), as expected for a
    mostly-Bangla corpus.
  - The dev and test sets are small (37 and 40 questions) and both are drafts written by the
    same author, so differences of one or two questions are not evidence of anything.
  - Selection used only dev data. The test set was run once with the selected setting, plus the
    untuned reference rows; no other variant was run on it.
- **Still open:** the `Hybrid + graph + rewrite` row (no `ANTHROPIC_API_KEY`); review of both
  question sets and the topic map; AGENTS.md §7 items 10 and 11 (human acceptance, Prompt R), so
  `phase-4` is still **not** created. Whether to prefer vector-heavy fusion (higher MRR) is a
  decision for P6, which will see real clauses rather than questions; it needs its own ADR.

## Phase report - P5 (contract intake and local privacy shield)

Status: code, tests, documentation and ADR-0014 are done and `./gradlew check slowTest` is green on
this machine. **Not done:** the live acceptance run against real Claude and real `qwen2.5:7b-instruct`
(no `ANTHROPIC_API_KEY` here), the PII recall measurement (M-25), AGENTS.md §7 items 10 and 11
(human acceptance check, Prompt R in a fresh session). The tag `phase-5` is therefore **not**
created, as for P3 and P4 (`phase-4` is also still untagged).

- **Summary:**
  - Intake (`ingest`): magic-byte validation, PDFBox text with a memory-only stream cache, scanned
    pages and images through local Tesseract (`ben+eng`, stdin/stdout, no files), legacy-font Bangla
    conversion with OCR fallback, repeated header/footer removal, hyphenation repair, numbered
    paragraphs, language detection, per-page OCR confidence.
  - Privacy shield (`privacy`): deterministic detectors for 11 PII types, local `pii-extract`
    (two attempts, then fail closed), typed placeholders held only in the job's memory, the real
    egress guard in every cloud adapter (detectors plus Aho–Corasick over the job's values, audit
    event, metric), instruction-like-text detector.
  - Segmentation and classification (`analysis`): rule-based splitter with a `clause-segment`
    fallback, `clause-classify` with the document-type gate, in-memory `JobStore` (30 minutes),
    pipeline `INTAKE`→`OCR`→`REDACT`→`CLASSIFY` with content-free trace events, `dev`-profile
    debug endpoints, five synthetic contracts.
- **Files created or changed:**
  - `ingest/`: `IntakeService`, `IntakeProperties`, `IntakeConfiguration`, `IntakeResult`,
    `IntakeParagraph`, `PageQuality`, `InputKind`, `UnreadableDocumentException`; `ingest/internal/`:
    `MagicBytes`, `FileType`, `PdfDocument`, `ImageDecoder`, `BijoyConverter`,
    `HeaderFooterRemover`, `HyphenationRepair`, `Paragrapher`, `OcrEngine`, `TesseractCliEngine`.
  - `privacy/`: `PiiType`, `PiiMatch`, `PiiDetector`, `PlaceholderMap`, `Redactor`, `Reidentifier`,
    `LocalEntities`, `LocalEntityExtractor`, `PrivacyShield`, `RedactedParagraph`,
    `PrivacyEgressGuard`, `InjectionDetector`; `privacy/internal/`: `Keywords` (+ `keywords.yml`),
    `AhoCorasick`.
  - `analysis/`: `AnalysisService`, `AnalysisJob`, `JobStore`, `Clause`, `ClauseType`,
    `ClauseFlag`, `ClauseSegmenter`, `ClauseClassifier`, `Para`, `Stage`, `TraceEvent`.
  - `api/`: `DevAnalysisController` (profile `dev`); `GlobalProblemHandler` adds `pages` to problem
    documents. `shared/`: `EgressContext`, `ChatRequest` (optional context), `ModelGateway`
    (context overloads), `AiConfiguration` (fail-closed stand-in removed), `ProblemException`
    (`pages`). `trace/AuditService` constructor made public.
  - Prompts: `pii-extract`, `clause-segment`, `clause-classify` (v1, experimental) with schemas and
    `docs/prompts/*.md`. Config: `shromikai.intake.*`, `server.tomcat.max-swallow-size`.
  - `eval/contracts/synthetic/` (5 contracts with meta and entities files), `docker/tesseract/`,
    OCR fixtures `fixtures/ocr/`, rental-agreement fixture, `canaries.yml` filled.
  - Docs: ADR-0014, architecture §10.1 and §18.5 (C24 to C27, migration renumbering), api.md E-45
    and E-45a, prompts README, README.
- **Tests added and passing:** `./gradlew test` 476 unit tests, `integrationTest` 199, `slowTest` 3 (`OcrIT`), 0 failures, 0 skipped, in the last run. New in P5: detector table (24 positive and 9 negative rows) and 3 jqwik properties, round-trip, guard, extractor, injection, Aho–Corasick, magic bytes, Bijoy, header/footer, segmenter (5 contracts), PDF/OCR intake, pipeline ITs and the persistence scan.
  - Named tests of test-strategy §16 for P5: `MagicBytesTest`, `PdfTextExtractorIT`,
    `BijoyConverterTest`, `OcrIT` (slow), `PiiDetectorTest` (+ `PiiDetectorPropertyTest`, jqwik),
    `RedactionRoundTripTest`, `EgressGuardTest`, `NoPiiLeavesTheBoxIT`, `FailClosedIT`,
    `NoContractPersistenceIT`, `ClauseSegmenterTest`, `DocumentGateIT`, `DevEndpointIT`,
    `PromptInjectionTest`, `PromptRendererTest` (existing; covers the escaped closing tag).
  - Also: `AhoCorasickTest`, `InjectionDetectorTest`, `LocalEntityExtractorTest`,
    `HeaderFooterAndHyphenationTest`, `SyntheticContractsTest`, `DevEndpointEnabledIT`.
- **Coverage of touched packages (JaCoCo line, unit + integration):** `privacy` 97.2 % (342/352), `privacy.internal` 94.7 % (72/76), `analysis` 91.2 % (353/387), `ingest` 84.8 % (168/198), `ingest.internal` 74.4 % (293/394).
  The 80 % gate for `privacy` passes.
- **Acceptance commands with output:**
  - `./gradlew check` → `BUILD SUCCESSFUL` (tests, integration tests, JaCoCo gates, `promptLint: OK`, `checkFixtures: OK`, Spotless).
  - `./gradlew slowTest` → `OcrIT` 3 tests green on `shromikai-tesseract`: mean confidence 92.0,
    character accuracy 0.963 on the synthetic Bangla and English image (one image, so read it as a
    smoke result, not a rate); the blurred copy yields no words and fails with
    `unreadable-document`, `pages: [2]`.
  - Debug endpoint, per synthetic contract (`DevEndpointEnabledIT`, `dev` + `test` profiles): redacted
    clauses with types and confidence, expected clause counts 11, 9, 10, 11, 10, no original value in
    the response, `PRIVACY_BLOCK` count unchanged. `NoPiiLeavesTheBoxIT` (real Claude adapter and real
    guard against WireMock): zero blocked calls and no identifier in any captured request for all five
    contracts, also with the local model returning nothing for NID, phone, e-mail, passport, DOB.
  - **Not run:** the same flow against real Claude and real Ollama.
- **Key decisions and ADRs:** ADR-0014 (money, durations and employment dates stay, restating
  ADR-0003; Tesseract as a child process instead of `tess4j`; per-job `EgressContext` on
  `ChatRequest`; `CLASSIFIED` as the end state of P5; E-45a). Spec findings C24 to C27.
- **Known gaps:**
  - No live run with a real model: the `pii-extract`, `clause-segment` and `clause-classify` prompts
    were exercised against stubs and WireMock only. Their dev-split reports and M-25 (recall per PII
    type) need the evaluation runner (P10) and a key; the prompts stay `experimental` and are not
    in `LOCK`.
  - A person's name that the local model does not return is not caught by the value search (RK-02);
    detectors only catch identifiers with a pattern. The guard cannot close that gap, M-25 will measure it.
  - `BijoyConverter` maps letters, vowel signs, reph, ya-phala, ra-phala and `ক্ষ`; rarer conjunct
    glyphs are not mapped. It was tested on hand-written word pairs, not on a real Bijoy PDF; pages
    below 0.90 Bengali letters after conversion go to OCR.
  - PDF text-layer tests use English text (the test PDF builder has no Bangla font); a Bangla
    text-layer PDF was not tested. OCR was measured on one synthetic image, not on phone photos.
  - The PDF time limit is one budget (10 s plus four OCR timeouts) around the whole read, not a
    separate 10 s parse limit. There is no `AbuseLimitsIT`; the decompression-bomb PNG and the
    11 MB and 16-page cases are in `PdfTextExtractorIT` and `DevEndpointEnabledIT`.
  - `NoContractPersistenceIT` runs the pipeline on the fake model port inside Spring; the real
    cloud adapter path is covered by `NoPiiLeavesTheBoxIT`. `review_item.*` and `analysis_trace.detail`
    do not exist yet; the scan reads every text and jsonb column, so it covers them once P6 creates
    them, and it names `audit_event.detail` explicitly.
  - The temp-directory scan looks 4 levels deep at files up to 8 MB.
  - Spotless needs a JDK 21 here (Gradle on JDK 25 fails with google-java-format 1.28.0); I ran
    `JAVA_HOME=…/jdk-21.jdk ./gradlew spotlessApply check`.
  - `slowTest` needs Docker and builds the `shromikai-tesseract` image on first use (apt over the network).
- **Open questions for the team:**
  - Provide an `ANTHROPIC_API_KEY` for a live run of the dev endpoint, or accept the WireMock proof for P5?
  - Run the human acceptance check and Prompt R, then tag `phase-5` (and `phase-4`).
  - Production image: install `tesseract-ocr`, `tesseract-ocr-ben`, `tesseract-ocr-eng` (P11).
- **Next phase prerequisites:** P6 creates `V6__analysis.sql` (not V5, C26), consumes `Clause`,
  `AnalysisJob` and `JobStore`, and calls `ModelGateway` with the job's `EgressContext` for every
  cloud prompt (`clause-facts`, `risk-analysis`, …).

## Fix report - review of phases 3 to 5 (01359f9..HEAD, PASS WITH FIXES)
- **Fixed** (review item number in brackets):
  - #1 `TesseractCliEngine` read stdout to the end before `waitFor`, so a hung child blocked the
    thread forever. Stdin and stdout now run on their own threads, one deadline covers the child,
    output is capped at 8 MiB. `TesseractCliEngineTest`: sleeping child, endless output, failing child.
  - #2 `IntakeService` decoded every image up front. Images and PDF pages are now decoded inside
    their OCR slot (at most `ocr-parallel` live), OCR has a deadline on the image path too, and a
    service-wide `max-concurrent` semaphore answers `capacity-exhausted`. `AbuseLimitsIT`: 10 MB+1
    upload, 16-page PDF, 20,000 x 20,000 PNG bomb, decoded-image peak, hung OCR, global limit.
  - #4 `Redactor` matched exact UTF-16 text. It now matches case-insensitively on NFC with an offset
    map back to the original, at word boundaries, also on each name part (surname alone), minimum 3
    characters. `RedactorMatchingTest`: case, NFD/NFC, split Bangla vowel sign, surname only,
    "Ali" inside "Alibaba", short parts.
  - #5 `QueryRewriter.rewrite(clause, EgressContext)` passes the job context to `ModelGateway`;
    `RetrievalService.search` has an overload with the context (the old signature uses
    `EgressContext.NONE`, for public law questions and the eval). Test shows the guard's known-value
    stage blocks a clause the detectors cannot see.
  - #3 `NoPiiLeavesTheBoxIT` renamed `EgressPlumbingIT` (name, comment and every doc reference
    except history in this log): it proves wiring with an extractor that is handed the labelled
    entities. New negative test: an extractor that returns no person lets the name reach the cloud payload.
  - #6 `JobStore` now has a scheduled sweep (60 s) and `max-jobs` (200, `capacity-exhausted`);
    `JobStoreTest` with a fake clock.
  - #9 `PoliteFetcher`: https when the host answers on it (one probe per host, http fallback),
    redirects followed only within the request's host (`REDIRECT_OFF_HOST`), body capped at 32 MiB
    (`BODY_TOO_LARGE`, never truncated). Tests for off-host redirect, same-host redirect, cap, http fallback.
  - #10, #11 `TextRequest` validated (`@NotNull @Size(200..60000)`, `@Valid`); `StartupGuards`
    refuses `prod` together with `dev`. Tests: `DevEndpointEnabledIT`, `StartupGuardsTest`.
  - #12 `RetrievalCache` key is the SHA-256 of the normalised query.
  - #7 `RetrievalEvalRunner` now writes the MRR@10 regression, saturation and draft
    notices into the acceptance section; `eval/reports/retrieval.md` carries the same paragraphs
    (hand-applied, measured numbers untouched, to be regenerated on the next `evalRetrieval`).
  - #19 Gradle 8.14 cannot run on JDK 25 (class file 69), so `gradle/gradle-daemon-jvm.properties`
    pins the daemon to JDK 21 (the compile toolchain was already 21); `./gradlew check` and
    `spotlessApply` work from a JDK 25 shell. This replaces the earlier "use a JDK 21" workaround.
- **Known gaps (not fixed here, by decision):** ILO mapping review; weighted RRF (hybrid MRR@10 is
  below vector only); harder retrieval questions (set is saturated) and review of the 40 draft
  questions; real-Ollama `slow` test for PII recall (M-16/M-25), the plumbing test is not that;
  README details; ADR deciders; the https path of the scraper has no positive test (WireMock serves
  plain http only), only the fallback.

## Phase report - P6 (intelligence core)

Status: code, tests, documentation and ADR-0015 to ADR-0019 are done; `./gradlew check` and
`integrationTest` are green on this machine (2026-11-11). **Not done:** the human acceptance check,
Prompt R in a fresh session (AGENTS.md §7 items 10 and 11), any evaluation report (P10), the live
side-swap run and the full M-19 measurement (both skipped by decision, to stay inside a US$3 cap).
The tag `phase-6` is therefore **not** created. What the live evidence does and does not show is
in "Honest limits" below and in [`docs/known-gaps.md`](known-gaps.md).

- **Summary:**
  - `rules`: fail-fast rule loader, deterministic engine over typed `ClauseFact`s, eight Bangladesh
    rules, all `draft` (none is evaluated until a person other than the drafter reviews it).
  - `verify`: three-check citation verifier (existence and currency, quote match, independent
    support) with the decision table, review items and `VerifiedCitation` (package-private
    constructor). Only verified citations reach the `dev` endpoint (R-01).
  - `analysis`: orchestrator `RETRIEVE ∥ RULES → RISK → VERIFY → CORRECT → COMPOSE → COMPLETE`
    (`FAILED` from any state), fact extraction, risk agent, corrective loop, counter-offer agent
    with a rule re-check, finding merge, per-job budget, migration `V6__analysis.sql`.
  - Live evidence: one contract, `syn-en-02` (worker side), recorded as hash-addressed fixtures and
    replayable offline.
- **Files created or changed** (307 files since `origin/main`, main sources listed by module):
  - `rules/`: `RuleLoader`, `RuleSet`, `Rule`, `RuleEngine`, `RuleComparator`, `RuleViolation`,
    `ClauseFact`, `FactParameter`, `Unit`, `Severity`, `RulesConfiguration`, `RulesProperties`;
    `data/rules/bd-labour.yaml`, `schemas/rules.schema.json`.
  - `verify/`: `CitationVerifier`, `DecisionTable`, `VerifiedCitation`, `ClaimedCitation`,
    `Verdict`, `VerificationResult`, `ReviewItem`, `ReviewItemFactory`, `ReviewItemStore`;
    `internal/`: `ExistenceCheck`, `QuoteCheck`, `SupportVerifier`, `JdbcReviewItemStore`,
    `LawSectionLookup`.
  - `analysis/`: `AnalysisPipeline`, `ModelSession`, `RiskAgent`, `CorrectiveLoop`,
    `CounterOfferAgent`, `FactExtractor`, `RegexFacts`, `FindingMerge`, `FindingVerifier`,
    `ReviewQueue`, `CandidateRetriever`, `CandidateSet`, `Finding`, `Redline`,
    `AnalysisRunStore`, `AnalysisProperties`; `ClauseClassifier` (batch bound).
  - `shared/ai/`: dynamic enums (`SchemaEnums`, `DynamicEnum`), `LlmCallListener`, `CostCalculator`,
    `PricingProperties`, stop reason and usage in `ChatResponse`, `AnthropicSchemaSubset`, thinking
    off per model, hash-addressed `FakeChatPort`; `shared/text/OverlapChecker`.
  - `law/`: `LawReadService.lookup`; `privacy/PiiDetector` NID-over-phone tie-break; `api/`
    `DevAnalysisController` (`POST /api/v1/dev/analyses?full=true&side=`, `GET …/{id}/findings`).
  - Prompts (all `experimental`): `clause-facts` v1, `risk-analysis` v1 and v2, `risk-citation-repair`
    v1 and v2, `counter-offer` v1 and v2, `verify-support` v1 and v2, `verify-support-claude` v1 and
    v2, each with schema and `docs/prompts/*.md`; `prompts/LOCK` pins 11 released prompt files.
  - Tests and tooling: see below; `scripts/demo-fake-citation.sh`; live tooling under
    `src/test/java/bd/shromikai/testsupport/live` and `analysis/live` (opt-in with `-PliveOk`).
  - Docs: ADR-0015 to ADR-0019, architecture §5.3 budgets and §18.6 findings C28 to C44, PRD NFR-01 and
    KPI-08, `evaluation.md` M-19, `docs/known-gaps.md`, `docs/rules-review-checklist.md`.
- **Tests added and passing:** `./gradlew check`: 781 unit tests, 0 failures; `integrationTest`: 235
  tests, 0 failures; `promptLint` and `checkFixtures` OK. Named tests of the phase prompt:
  `VerificationDecisionTableTest`, `CitationOutsideRetrievedSetTest`, `FakeCitationInjectionTest`,
  `RuleLoaderFailFastTest`, `RuleEngineTest` and its jqwik property test, `RiskAgentSchemaTest`,
  `FindingMergeTest`, `CounterOfferRuleCheckIT`, `OrchestratorStateMachineTest`, `GoldenAnalysisIT`,
  `SideSymmetryIT`, `AllResponsesCarryOnlyVerifiedCitationsIT`. Added for the live runs and
  budgets: `PromptFreezeTest`, `PromptGoldenTest`, `RiskAnswerSizeTest`,
  `CounterOfferAnswerSizeTest`, `RepairAnswerSizeTest`, `PromptAnswerBoundAuditTest`,
  `CorrectiveLoopCandidatesTest`, `LiveSpendLedgerTest` (cap, per-prompt limits, tripwire),
  `AnthropicSchemaSubsetTest`, `ClauseClassifierBatchTest`. One live test (`LiveContractIT`,
  opt-in) recorded the contract; it is skipped without `-PliveOk=record`.
- **Coverage of touched packages** (JaCoCo line coverage, unit tests): `verify` 94.0%
  (406/432), `rules` 94.7% (233/246), `analysis` 94.5% (1,648/1,743), `privacy` 96.9% (467/482),
  `retrieval` 95.3% (444/466), `shared.text` 99.2% (125/126), `shared.ai` 90.9% (763/839); overall
  92.7% (7,555/8,148). Gates (80% for `verify`, `rules`, `privacy`, `retrieval`, `shared.text`)
  hold.
- **Acceptance commands with output:**
  - `./gradlew check` → `BUILD SUCCESSFUL` (`promptLint: OK`, `checkFixtures: OK`).
  - `./gradlew integrationTest` → 235 tests, 0 failures.
  - `scripts/demo-fake-citation.sh` runs offline: a model that invents a section is stopped by the
    verifier and the finding is `UNCERTAIN` without a citation.
  - Live (opt-in, real providers, cap US$3.00; ledger US$0.984 after all runs):
    `./gradlew liveTest -PliveOk=record -Pcontract=syn-en-02 --tests '*LiveContractIT'` replays the
    recorded steps and went live only for the verifier, repair and counter-offers in the last run:
    status `ANALYSED`, 11 findings, 10 VERIFIED and 1 UNCERTAIN, 0 REJECTED, 10 redlines, none cut
    or dropped; that run's live calls cost US$0.139 (verifier US$0.004, repair US$0.066,
    counter-offers US$0.069).
  - Live smoke: one Claude Haiku call succeeded; the Gemini call never produced an answer (see below).
- **Measured live cost** (ledger, every call of every run of this phase, 122 calls, US$0.984 of the
  US$3.00 cap): `risk-analysis` US$0.495 (10 calls, including the first v1 attempt that was cut at
  its cap and the batch tests), `risk-citation-repair` US$0.332 (6), `counter-offer` US$0.141
  (19), `verify-support-claude` US$0.009 (38), Haiku steps (`query-rewrite`, `clause-classify`,
  `clause-facts`) US$0.008. Much of that is money spent finding the output bounds (C38 to C42, C44),
  not the price of one analysis. The first complete run took 36 s end to end and cost about
  US$0.35 with v1 repair and counter-offer prompts; no run since has measured all stages live
  at once (the last run replayed RISK).
- **Key decisions and ADRs:**
  - ADR-0015: P6 choices (types in `rules`, dynamic enums in the gateway, per-job budget, US$3 live
    cap, cheapest model per role, rules stay `draft`, review items, `dev` endpoint, hash-addressed
    recordings, Claude thinking off).
  - ADR-0016: risk answer bound (v2, 3,000 tokens) and revised RISK budget. ADR-0017: counter-offer
    v2 (900 tokens), at most 12 candidate sections per repair call, COMPOSE 17 s, NFR-01 p95 targets
    85 s and 95 s. ADR-0018: Gemini verifier dropped for now. ADR-0019: answer-size audit of every
    prompt and the v2 prompts it produced.
- **Honest limits (what the evidence does not show):**
  - **All verification is `SAME_FAMILY`.** The independent verifier of §7.6 (Gemini Flash) was
    never run live: the key had no access to `generateContent` on the 3.x models, 2.5 is closed to
    new users, and the Interactions API would need a new adapter. Every verified citation was
    judged by Claude Haiku, the same family as the agents, and carries the warning
    `verifier-same-family`. No result may be called independently or cross-family verified. The
    Gemini adapter and the `verify-support` prompt exist but are tested only against stand-ins.
  - **One contract, one side, one recording.** `syn-en-02`, worker side. No side-swap run, no
    Bangla contract, no `test` split, no metric of M-01 to M-14 computed from live data. The
    pipeline integration tests use scripted stand-ins on a fictional act and prove behaviour, not
    model quality.
  - **One run is not a median.** The 36 s figure is a single sample; the stage budgets (84 s and
    92 s) are planning numbers until M-19 is measured (P10). The cost per analysis is likewise one
    sample, and the repair and counter-offer prompts changed after it.
  - **Recall is capped by design and not measured.** `risk-analysis` v2 reports at most three
    findings per batch (four batches). In both live runs the non-compete clause (c9) was not
    reported. Recall loss is unmeasured.
  - **`clause-facts` is not bounded.** Its schema has no limit on facts per clause, so its answer
    can pass the 600-token cap. Mitigation: at most four clauses per call, a cut call is split, a
    clause still cut gets no facts. A v2 with a bound would change the risk-step hashes and cost
    about US$0.18 to re-record. `clause-segment` and `pii-extract` are also unbounded, with a safe
    failure each (ADR-0019).
  - **Weak relevance can pass.** The support check judges the claim against the section, not
    whether the section bears on the clause: the transfer finding f9 (the risk agent's own confidence 0.55 in the finding, not the verifier's) was verified
    against `BLA-2006:3`. One finding (f7, resignation needs permission) stays `UNCERTAIN` after
    one repair, which is the intended outcome.
  - **The local PII model was a stand-in for the live runs.** `qwen2.5:7b-instruct` in Docker
    without a GPU timed out, so the recordings use the contract's ground-truth entity list for that
    step only. PII recall on the real model is unmeasured (M-16, M-25).
  - **Rules need human review.** All eight rules are `draft`; none was evaluated in any run
    (`RULES activeRules=0, draftRules=8`). `reviewed_by` is empty and was never set by the drafter.
    The checklist is `docs/rules-review-checklist.md`.
  - **ILO mapping is empty.** `iloReferences` is `[]`; the mapping rows are unreviewed (FR-16, R-10).
  - **FR-58 window to revisit in P7.** `POST /api/v1/analyses` answers text synchronously when it
    finishes within 60 s, but the stage budgets add up to 84 s (p95 target 85 s). P7 decides
    between a shorter text limit, a longer window or always `202`.
  - Statute sections are not prompt-cached (only the system prompt is); prompts are `experimental`
    with no dev-split report; the memo, public API, re-identification and signing are P7.
- **Open questions for the team:**
  - Review the eight rules (`docs/rules-review-checklist.md`) and say "rule X reviewed" for each one
    that holds; then set `reviewed_by` with the note "team member, not a lawyer".
  - Get a Gemini key and model that work, or accept `SAME_FAMILY` for the submission and say so.
  - Is a `clause-facts` v2 worth a re-recording before more contracts are recorded?
  - Which contracts to record next (cap: 3 in total, US$1.20 each) and when to run the Bangla one.
  - Run the human acceptance check and Prompt R, then tag `phase-6`.
- **Next phase prerequisites:** P7 consumes `AnalysisPipeline` and `AnalysisJob.Outcome`
  (findings, verdicts, redlines, review items), `AnalysisService.resultFor` for re-identification
  and signing, and the `CostCalculator`/`LlmCallListener` for the cost ledger (FR-62). It must decide
  the FR-58 window, add the persistent cost ledger and daily cap, and keep the prompts' output
  bounds (`PromptAnswerBoundAuditTest` fails for any new prompt that is not bounded or listed).

## Fix report - Prompt R review of P6 (PASS WITH FIXES), offline

- **Fixed, each with a failing test first (items 1 to 3 shown red before the fix):**
  1. R-02/FR-50: review items now overlap-check against every clause of the document (an OMISSION
     finding names none), and a claimed quote that copies 8 tokens is dropped. New
     `NoContractPersistenceIT` cases (copied quote; omission copying from another clause) and a
     `ReviewItemFactoryTest` case.
  2. R-03/FR-44: `VerificationContext` carries the job's `EgressContext` and a document overlap
     index; `SupportVerifier` passes the context to the gateway and does not send a claim that
     copies the document (result `Unavailable`, finding stays `UNCERTAIN`). `SupportVerifierEgressTest`.
  3. A timeout or outage in the repair call leaves the finding `UNCERTAIN`; in the counter-offer or
     its fact check it becomes a `counter-offer-dropped` warning. Egress blocks still fail the job.
     The old "counter-offer provider outage -> FAILED" case now uses an egress block.
  4. `expected_topics_missing` stays empty: no category-to-topics data exists. Documented in
     `docs/known-gaps.md` and ADR-0015.
  5. `counter-offer-unchecked` warning when no rule could check a redline; `SideSymmetryIT` runs
     with the active fictional xx rules and asserts a rule finding. Golden snapshots gained the new
     warning (only that line changed).
  6. Startup fails when a rule is active and no corpus release exists (`RuleLoaderFailFastTest`).
  7. Docs: review-ticket gap (P7), api.md E-45b, 0.55 clarified as the finding's own confidence.
  8. Recorded, not fixed: merge key, repair reason codes, budget race, clean-up (known-gaps).
- **No prompt, prompt hash or live recording was touched; no live call was made.**
- `./gradlew check` and the frontend suite pass. `phase-6` is not tagged.

## Phase report - P7

- **Summary:** Memo (summary and next steps from `memo-bn`/`memo-en`, the rest assembled without a model), word-level redlines, a verified obligations checklist, re-identified and HMAC-signed results, PDF through Gotenberg, playbooks with policy findings, the public analyses API with SSE, the review queue and tickets, cost ledger with cache tokens and a daily cap. Compare (FR-59) and `PATCH /auth/me` (FR-56) are **not done**. `phase-7` is not tagged. No live model call was made; every model answer in the tests is a scripted stand-in or schema-checked fixture, not recorded model output (R-07).
- **Files:** backend `memo` (new module: `MemoComposer`, `MemoHtmlRenderer`, `RedlineDiff`, `GotenbergClient`, `MemoRenderService`), `analysis` (`AnalysisResults`, `AnalysisRunner`, `AnalysisEvents`, `ObligationsAgent`, `MemoNarrator`, `DailyBudget`, pipeline hooks), `rules` (playbooks), `verify` (`SignedResultCodec`, `ReviewDesk`), `trace` (`RetentionJob`), `api` (analyses, memos, playbooks, review controllers), `shared.json.CanonicalJson`, migration `V7`, prompts `obligations`, `memo-bn`, `memo-en`, `baseline` (all `experimental`), `docker-compose.yml` (Gotenberg 8.21.1), ADR-0020 (17 items), `api.md`, `known-gaps.md`.
- **Tests:** `./gradlew check` passes: 860 unit and 282 integration tests (plus `MemoPdfIT`, tag `slow`, run separately: 3 tests, real Gotenberg). Frontend `lint`, `typecheck`, `test` and `build` pass. New named tests: `RedlineDiffTest`, `ObligationsAgentTest`, `ObligationsExportIT`, `MemoComposerContractTest`, `PlainLanguageLintTest`, `ProfilePersonalisationTest`, `MemoNarratorTest`, `MemoEnvelopeTest`, `CanonicalJsonTest`, `AnalysisResultsTest` (re-identification, TTL 29/31 min, 404 vs 410), `JobStoreTest`, `MemoTemplateTest`, `MemoRenderServiceTest`, `GotenbergClientIT`, `MemoPdfIT`, `MemoFromRealResponseIT`, `PlaybookRuleTest`, `PlaybookFindingsTest`, `PlaybookApiIT`, `CrossOrganisationIsolationIT`, `AnalysesApiIT`, `AnalysisAccessIT`, `ConcurrencyLimitIT`, `ReviewDecisionIT`, `ReviewTicketIT`, `CostLedgerTest`, `DailyBudgetTest`, `BudgetIT`, `DeterminismIT`, `RetentionJobIT`, `OpenApiContractTest`, answer-size audit entries for four new prompts.
- **Not written red first (test and code in one step):** `ObligationsAgentTest`, `MemoNarratorTest`, `CanonicalJsonTest`, `MemoEnvelopeTest`, `AnalysisResultsTest`, `PlaybookRuleTest`, `MemoRenderServiceTest`, `GotenbergClientIT`, `MemoComposerContractTest` (code existed when the test first ran). Red first: `RedlineDiffTest` (compile-red), `CostLedgerTest`/`DailyBudgetTest` (compile-red), the `JobStoreTest` completion test, `MemoTemplateTest` (one assertion fixed after a real failure), the answer-size audit (failed `baseline` at 3,500 tokens, cap raised to 4,000). `DeterminismIT`, `RetentionJobIT`, `OpenApiContractTest` were written after the code.
- **Coverage:** the JaCoCo package gates (80% for `verify`, `rules`, `retrieval`, `privacy`, `shared.text`) pass inside `check`; I did not record per-package percentages.
- **Acceptance commands:** not run by a person. `./gradlew check` and the frontend commands above passed on this machine. Acceptance check 1 (one API call returns a Bangla memo, redlines and obligations JSON) is what `AnalysesApiIT.shortJsonText...` asserts with stand-in models; `/swagger-ui` was not opened. The trace shows cost and cache usage (`AnalysesApiIT.theTraceShowsCostAndCacheUsage...`).
- **Example cost breakdown:** none from a live run (spend cap, no live calls). The ledger is proven on recorded token counts (`CostLedgerTest`: 1,000 + 4,000 cache-write and 500 + 4,000 cache-read tokens on a Haiku stand-in, totals equal the sum of the priced calls). A real breakdown needs a live run on the next approved recording.
- **Key decisions (ADR-0020):** obligations cap 3,500 tokens (architecture said 1,500); `memo-*` cap 2,000 and `baseline` 4,000; memo narrative falls back to a fixed text instead of failing; the 30-minute TTL runs from completion; envelope key derived from the JWT secret when unset; daily cap answers `capacity-exhausted`; FR-58 window is 45 s; playbooks as tables with policy-only findings; Gotenberg as a new container; concurrency limits 1/5/2.
- **Known gaps (also in `docs/known-gaps.md`):** compare and `PATCH /auth/me` missing; playbook `statuteSectionKey` unverified; result `clauses[].facts` empty; SSE sends only `COMPLETED` events; no `usage_event`/`MEMO_RENDER`; memo clarity unmeasured; new prompts have no dev-split report; PDF test proves shaping against Chromium on one layout, not phone rendering; canonical JSON supports plain decimals only; admin, API-key and usage endpoints are later phases.
- **Flake found and explained:** `AnalysesApiIT` twice failed with a 30 s Hikari timeout. Cause: tests that returned `202` left analyses running, and `@AfterEach` deleted the corpus and runs under them (seen as a `NullPointerException` in `RetrievalService` and a starved test pool). `ApiAnalysisIT` now waits for running jobs first; 4 isolated reruns and two full `check` runs passed. The product-side robustness issue (retrieval NPE when a section vanishes mid-run) is not fixed.
- **Open questions for the team:** accept the 45 s window and update the PRD; decide whether compare and the profile endpoint stay in P7; run a live recording of the new prompts under the US$3 cap; review the eight draft rules (unchanged from P6); decide on `RetrievalService` behaviour when a section disappears mid-analysis.
- **Next phase prerequisites:** P8 (MCP) reuses `AnalysisService.resultFor`, `AnalysisRunner` and `ReviewDesk`; it needs `usage_event`, API keys and the cross-organisation tests for them.

### P7 addendum: compare, profile endpoint, provenance bug

- **Compare (FR-59) built:** `POST /api/v1/compare` (always `202`, counts as 2 analyses for a guest), `GET /api/v1/compare/{id}` (`202` until the baseline has run), events (the analysis events; compare ID = analysis ID). `BaselineAgent` runs the `baseline` prompt on the redacted text through the job's egress guard, then every citation goes through the same `CitationVerifier` (origin `BASELINE`). A citation that fails is returned only as a claim with `REJECTED` or `UNCERTAIN` and its reason codes, never as a citation (R-01). `CompareApiIT`: fabricated section `REJECTED` with `SECTION_NOT_FOUND`, real one `VERIFIED`, unavailable baseline, guest quota weight, 404 for others. The `baseline` cap of 4,000 tokens is size-proved by `PromptAnswerBoundAuditTest` (unchanged, passes).
- **`PATCH /api/v1/auth/me` (FR-56) built:** locale and profile, validated with pointers, guests 403, omitted fields stay, and an analysis without a profile uses the account's. `ProfileUpdateIT` was written first and failed (3 of 5) before the code; `StoredProfileIT` after the code.
- **Not red first:** `CompareApiIT` (code existed when the test first ran).
- **Real bug found by `DeterminismIT`:** provenance (`promptVersions`, `models`) was collected per stage, and RISK runs `risk-analysis` and `obligations` in parallel, so one of them was missing at random. Now kept per prompt in `ModelSession.provenance()` (test added in `CostLedgerTest`, red first). `DeterminismIT` passed 5 of 5 reruns after the fix; it failed 1 of 4 before.
- **Final check on this machine:** `./gradlew check` passes (861 unit, 292 integration tests); frontend `lint`, `typecheck`, `test` (39) and `build` pass.
- **Remaining gaps:** see `docs/known-gaps.md` (compare baseline runs after the analysis; stored profile `side` not applied; no `usage_event`; SSE sends only `COMPLETED`).

## Phase report - P8 (MCP server)

- **Summary:** An MCP server (Spring AI 1.1.8, MCP Java SDK 0.18.3) on **Streamable HTTP** at `/mcp`, profile `mcp`, with 5 tools, 1 resource template and 1 prompt, protected by organisation API keys (`shk_` + 40 base62, SHA-256 only, shown once, scopes, 60 calls per minute per key, audit events, one `usage_event` per call). `phase-8` and `phase-7` are **not** tagged. No live model call was made; every model answer in the tests is a scripted stand-in (R-07).
- **Tools and transport:** `search_bd_law` (local, no cloud call), `get_law_section`, `verify_legal_citation` (3 checks, origin `EXTERNAL`, claim redacted locally first), `analyze_employment_contract` (full pipeline, placeholders kept, nothing stored), `list_jurisdiction_packs`; resource `law://bd/{act_code}/{section_no}` (`text/markdown`); prompt `review-employment-contract`. Transport Streamable HTTP only (negotiated protocol 2025-11-25 with the SDK client). Details, Claude Desktop and Inspector steps, security posture: [`docs/mcp.md`](mcp.md).
- **Files:** migration `V8__api_keys.sql` (`api_key`, `usage_event`); `auth` (`ApiKeyService`, `ApiKeyGenerator`, `ApiKeyPrincipal`, `UsageService`); `api` (`AdminApiKeyController` E-37/E-38, `ApiKeyAuthenticationFilter`, `SecurityConfig`, `SecurityProblemHandlers`); `analysis` (`ClaimRedactionService`, `ExternalAnalysisService`); `law` (`PackInfo`, `PackCatalogReader`, `LawReadService.packs()`); `shared.json.SnakeCase`; new module `mcp` (`McpServerConfiguration`, `McpServerSpecifications`, `McpCallGuard`, `LawTools`, `VerifyTool`, `AnalyzeTool`, `McpToolCatalog`, `Args`, `McpProperties`); resources `mcp/tools/*.json`, `mcp/prompts/review-employment-contract.md`, `application-mcp.yml`; `JsonSchemas` moved to json-schema-validator 2.0.0; ADR-0021; `docs/mcp.md`; `api.md`, `architecture.md` and `known-gaps.md` updated; OpenAPI snapshot and `types.ts` regenerated.
- **Tests added and passing:** `./gradlew check` passes: **878 unit and 329 integration tests** (was 861 and 292). Named: `McpToolSchemaTest` (5), `McpServerIT` (12), `McpAuthIT` (7), `McpRateLimitIT` (1), `McpPrivacyIT` (5), `NoPiiLeavesTheBoxIT` (3), `CrossOrganisationIsolationIT` (+2: keys, usage events, MCP-started analyses), `ApiKeyAdminIT` (5), `ApiKeyGeneratorTest` (4), `ClaimRedactionServiceTest` (4), `SnakeCaseTest` (4), `EgressPlumbingIT` (+1: an MCP claim through the real Claude adapter and guard), `ApplicationContextIT` (+1 for V8, and the migration list now ends at 8). Frontend `lint`, `typecheck`, `test` (39) and `build` pass; no frontend code changed (only the generated API types).
- **Test-first honesty:** the tests were written before the code, but most were first run once the code existed (`McpAuthIT`, `McpServerIT`, `McpPrivacyIT`, `NoPiiLeavesTheBoxIT`, `ApiKeyAdminIT`, `ClaimRedactionServiceTest`, `ApiKeyGeneratorTest`, `McpToolSchemaTest`); I did not watch them fail against missing behaviour. Red first: `SnakeCaseTest` (1 of 4 failed before the fix), `McpAuthIT` and `ApiKeyAdminIT` failed once on setup problems (see below) before they could test anything.
- **Real problems found and fixed:**
  1. The MCP SDK 0.18.3 needs `json-schema-validator` 2.x; our pin 1.5.9 made the server fail at start (`NoClassDefFoundError`). `JsonSchemas` is the only user and was ported; all schema tests pass.
  2. `SnakeCase` turned the severity keys `CRITICAL`, `HIGH` into `c_r_i_t_i_c_a_l`: found by reading a real session transcript, then `SnakeCaseTest` (red first) and the fix; `McpServerIT` asserts the keys.
  3. `./gradlew check` ran out of heap (512 MB default) once the `mcp` profile added Spring contexts to the integration suite; the test tasks now get 2 GB (`build.gradle`).
  4. The starter's server starts on every profile once it is on the classpath; `spring.ai.mcp.server.enabled=false` by default and `true` in `application-mcp.yml`.
  5. Two stand-in details: the shared WireMock transformer answers 500 for a prompt it does not know (the new `EgressPlumbingIT` case uses a plain stub), and `@ActiveProfiles` on a test class replaces the profiles of `@IntegrationTest` (`McpIT` names `test` and `mcp`).
- **Coverage:** JaCoCo gates (80% for `verify`, `rules`, `privacy`, `retrieval`, `shared.text`) pass inside `check`; per-package percentages were not recorded.
- **Acceptance commands:** not run by a person. The five tools were called by the official Java SDK client in `McpServerIT` (fictional pack `xx`, stand-in models): a real section with a supporting claim is `VERIFIED`, a fabricated one `REJECTED` (`SECTION_NOT_FOUND`). MCP Inspector and Claude Desktop were **not** run; the exact steps and screenshot names (`docs/img/mcp-*.png`) are in `docs/mcp.md`. The `mcp-remote` configuration follows that tool's documentation and is untested.
- **Key decisions (ADR-0021):** MCP starter on Streamable HTTP behind the `mcp` profile; keys authenticate only `/mcp` in P8; the limit counts tool calls and resource reads (not protocol traffic); problems are tool errors; tool definitions are data files; a contract-repeating text is replaced by a fixed notice instead of failing the call; the job is deleted when the result is built; `V8` creates `api_key` and `usage_event` (the spec's "usage_event in V6/V7" was wrong and is corrected).
- **Conflicts between the prompt and the spec (resolved as shown, none silently):** (a) the prompt says check what exists from P2 and P7: nothing existed, so V8 creates both tables; (b) api.md E-37 says name 1 to 60 characters and a plain `ApiKey[]` list: followed, my first draft used 80 and `{items}`; (c) api.md §8 says 60 per minute "across REST and MCP": only MCP exists for keys, so the limit counts MCP calls; (d) `docs/spec/test-strategy.md` §16 lists the P8 tests: all exist, and `NoPiiLeavesTheBoxIT` (named in the prompt) is new, not an extension, because no such class existed; (e) R-10: the tool examples contain no statute text or numbers, and `McpServerIT` uses the fictional pack rather than a real section; verifying a real Bangladesh section is part of the acceptance check.
- **Known gaps (also in `docs/known-gaps.md`):** keys do not open REST endpoints; `usage_event` only for MCP calls; per-instance in-memory buckets; the quote passes a 92% match before reaching the support model; no screenshots yet; development MCP servers not recorded; `search_bd_law` ignores `language`; MCP analyses cannot be fetched again; `OrchestratorStateMachineTest` failed once in a full run (parallel stage order) and passed on reruns, also without my changes.
- **Open questions for the team:** run Inspector and Claude Desktop and save the screenshots; list the MCP servers you actually used while building (the doc says "none recorded" for the P8 session); decide whether keys should open REST (`analyses`, `laws`) before P9; accept a flaky-test fix for `OrchestratorStateMachineTest` (assert the set of events, not their order); the live recording of the new `/mcp` calls waits for the next approved spend; run Prompt R on P8 in a fresh session, then tag.
- **Next phase prerequisites:** P9 needs the admin usage and API-key views over `usage_event` and `api_key` (E-37, E-38 exist; the usage endpoints do not), the `/admin/api-keys` UI, and a decision on `ANALYSIS` usage events for user requests.

## Fix entry - P7 and P8 review (Prompt R: PASS WITH FIXES), 2026-11-12

- **Fixed, test first, one commit each:** (1) `OrchestratorStateMachineTest` no longer assumes which of the two parallel prompts the RISK trace event names (the first attempt, lookup by `promptId`, still failed in the full run; the event itself is racy, now a known gap); (2) API IT cleanup waits on running jobs and `RUNNING` run rows and resets the test clock; (3) R-01, persistence and injection tests extended to memo, obligations, compare, MCP and playbook paths (the scanner now reads `section_key`); (4) `MemoNarrator` refuses statute references; (5) audit rows for bad API keys limited to 5 a minute per address; (6) `shromikai.mcp.analyze-per-key-per-day` (10); (7) ADR-0022; (8) PRD FR-58 45 s (`docs(spec)`); (9) `V9`; (10) null-safe profile validation, per-request profile validated, profile text sanitised, multipart idempotency hash over file bytes; (11) future-dated changelog dates in four unlocked prompt files; (12) open gaps recorded in `docs/known-gaps.md`.
- **Checks on this machine:** `./gradlew check` passes (901 unit, 345 integration tests); frontend `lint`, `typecheck`, `test`, `build` pass. No live calls, no recording, no frozen prompt edited, no tag.
- **Not done:** the V9 test was first run after the migration existed; AGENTS.md R-01 does not name the ADR-0022 exemption yet.

## Phase report - P9 (web experience, increments A, B and C)

- **Summary:** The React web app is built against the real API: landing with a 3D hero, upload, live progress, results with verified and uncertain findings, citation sheet, why drawer, redline, duties, memo and PDF, compare mode, review ticket, profile, the admin console (review queue, playbooks, API keys, usage and cost, trace) and the `/docs` hub. Increment C also added the backend for the admin usage report (KPI-12 to KPI-14), REST usage events and the admin trace. Not tagged: no `phase-9`, nothing pushed.
- **Files (Increment C):** backend `trace/UsageReportService`, `api/AdminUsageController`, `api/AdminTraceController`, `api/internal/RestUsageRecorder`, `analysis/AnalysisFinishedListener` (+ the runner calls it), `AnalysisResults.traceAny`, `MemoController` writes `MEMO_RENDER`, nullable markers on key and playbook records, `usage-report` schema; frontend `features/admin/*` (layout, overview, review page and detail, playbooks, API keys, usage and charts, trace), `features/docs/*` (layout, index, architecture with two hand-drawn SVGs, data, security, audit, evaluation, prompts, MCP, known gaps, in-house Markdown renderer, build-time report readers), `api/admin.ts`, `lib/enums.ts`, `lib/format.ts` helpers, `e2e/admin.spec.ts`, `e2e/docs.spec.ts`, a11y, layout and screenshot specs; `docs/api.md`, `docs/known-gaps.md`, 26 pictures `docs/img/p9/C-*`.
- **Tests added and passing:** backend `./gradlew check` passes: **924 unit and 376 integration tests**; new: `AdminUsageIT` (4: hand-computed KPIs, null KPIs with no data, 400 for a bad window, 403 for a worker), `RestUsageEventsIT` (4), `AdminTraceIT` (2). Frontend `npm test`: **237 unit tests in 37 files**, statement coverage **86.12 %** (1893 of 2198); new: `admin.test.tsx` (12), `docs.test.tsx` (8), `markdown.test.tsx` (8), `noHardCodedMetrics.test.ts` (1, fails on any percentage literal in sources or translations). Playwright (both 390 and 1280 projects, bn and en): the a11y, layout, admin and docs specs gave 201 passed and 3 failed; the 3 were an axe `aria-hidden-focus` on the evaluation chart, fixed (charts have no keyboard layer; the table beside them has every number) and re-run green, and a later colour-contrast flake on the animated nav pills, fixed by removing the transition; the re-run of both is 16 of 16 green. Earlier increments' specs were green at their commits and were not re-run in full after the last C changes.
- **Coverage of touched backend packages:** the JaCoCo gates inside `check` pass; per-package percentages are not recorded.
- **Acceptance commands:** `./scripts/dev-up.sh`, `E2E=1 ./scripts/demo-backend.sh`, `cd frontend && npm run dev`, then `/demo-user`, `/demo-hr`, `/demo-admin`; `cd frontend && npm run lint && npm run typecheck && npm test && npm run build && npm run check:bundle` (initial JavaScript 168.9 KB gzip, limit 200; hero 172.6 KB, limit 200; Recharts is a lazy 114 KB chunk); `npx playwright test`. **Not run by a person yet** (AGENTS.md §7 item 10).
- **Key decisions:** ADR-0023 (frontend dependencies, Recharts lazy; plain three.js instead of react-three-fiber), ADR-0022 (compare baseline claims are labelled non-citations). KPIs cover the 7 days ending at `to`; days are Asia/Dhaka; `memoDownloadRate` is not capped at 1 (the schema had said it was). Usage events record the organisation only, because a job does not know the user.
- **Real problems found and fixed in C:** the OpenAPI types lost the nullability of key and playbook fields (fixed at the source with `@Schema(nullable = true)`, then regenerated); duplicate SVG marker ids across the two architecture pictures; Recharts' focusable layer inside an `aria-hidden` chart; the old demo backend on port 8080 lacked the new endpoints, so the e2e needed a restart; leftover API keys of earlier runs made a revoke test brittle.
- **Known gaps:** see `docs/known-gaps.md` (P9 section): English documents inside the Bangla docs pages, no contract evaluation numbers until P10, model cost kept 30 days, no admin user pages or account deletion, no `API_CALL` events, the sample's test canary in the memo and counter-offer.
- **Re-recording the demo fixtures without the canary (not run, needs approval):** the seven current prompt sets would be re-recorded, about 123,189 input, 12,814 output and 32,395 cache-read tokens, about **US$0.29** for one clean run (about US$0.45 with retries), against US$0.98 spent of the US$3.00 cap.
- **Open questions for the team:** approve or decline the re-recording; run the acceptance by hand; run Prompt R in a fresh session; decide whether admin user management and `DELETE /auth/me` (FR-78) belong in P9 or later; decide whether `/docs/pitch` and `/docs/team` (FR-74) are wanted.
- **Next phase prerequisites:** P10 needs `eval/reports/report.json` so `/docs/evaluation` and `/docs/audit` can show contract numbers; the `latestEval` block of `/api/v1/meta` is still `null`.

## Fix entry - P9 Increment C review (canary-free recording, full re-run), 2026-11-16

- **Live spend (no live call after it):** first re-recording US$0.4280 (succeeded), then a second run of US$0.2399 that failed with `internal-error`, caused by my deleting the older recordings that unchanged clauses still replay before checking the demo. Total US$0.6679; ledger US$1.6515 of 3.00, **US$0.0515 over the US$1.60 stop line** set for this recording.
- **Recordings:** union of the new recordings and the older ones without the marker; three old counter-offer recordings that carried the marker removed. Demo run: 11 findings, 9 VERIFIED, no marker in result, redlines, counter-offers or memo.
- **Real bug found:** `AnalysisProperties.Budget` had a two-argument convenience constructor, so Spring ignored `shromikai.budget.daily-usd` and the cap was always the default 50 (`BudgetBindingTest`, red first). `scripts/demo-backend.sh` (cloud keys removed) now sets `SHROMIKAI_BUDGET_DAILYUSD`; shipped default and prod keep 50 (`DailyBudgetDefaultTest`).
- **Checks after the last fixture restore:** `./gradlew check` passes (930 unit, 376 integration); frontend lint, typecheck, 241 unit tests (86.23 % statements), build and bundle (169.5 KB) pass; Playwright full suite, 390 and 1280, bn and en: 252 passed, 8 skipped (the opt-in screenshot specs), 0 failed. An earlier run had 4 failures in `result-tabs`: the first risk now rests on two sections, so the "section exists" text appears twice; a test assumption, not a UI bug (fixed with `.first()`). Another earlier run failed on the demo's daily budget (`capacity-exhausted`), an environment artifact (replayed answers are priced at their original cost), shown by `cap=50000000 spent=50027250` in a debug log.
- **Screenshots:** all 86 retaken. Fixed after review: Latin AM or PM in Bangla dates, a memo ratio rounded to zero, Latin digits in rule numbers, wrapped key dates, wrapped chart axis labels, a clipped evaluation table, a clipped and crossing architecture picture, English analysis warnings, a raw `SAME_FAMILY` code, the scripted model ID in compare, and English scripted duties.

## Rules activation (not yet committed), 2026-11-16

- Rules 1 to 8 of `data/rules/bd-labour.yaml` set to `active` with `reviewed_by: Khandokar Ifteakar Ahmed` ("team member, not a lawyer"; author stays "Claude (draft, phase P6)", a different person). The AI-assisted cross-check is recorded only as a note, not as a reviewer. **Rules reviewed by a team member, not a lawyer; lawyer review pending.**
- `./gradlew checkRules`: 8 checked (8 active), every quote is in its current section. `./gradlew check` passes once the test profile loads no rule file (`shromikai.rules.files: []` in `application-test.yml`): with active rules the application refuses to start without a corpus release, which failed 325 of 376 integration tests.
- **Demo blocked:** with the rules active the recorded demo fails with `not-recorded` at the risk step (`risk-analysis v2`); see the report for the calls that would need a live recording. Nothing was recorded.

## Fix entry - active rules, recorded demo, two demo modes, 2026-11-16

- **Record for the active rules (record-missing only, nothing deleted):** US$0.1900 in this step (US$0.1061, US$0.0521 and US$0.0318: risk-analysis 2, repair 1, counter-offer 5, clause-facts 12, memo-bn 1, verify 1, query-rewrite 1); ledger US$1.8415 of 3.00. Two earlier live runs stopped on my own per-prompt limits (a limit of 0 for `query-rewrite`, then for `clause-facts`, which the counter-offer re-check needs). A free comparison of request hashes showed live and demo are identical.
- **Default demo (rules on):** 13 findings, all VERIFIED; the rule engine produces the overtime, daily hours, weekly rest and festival holiday findings (`BLA-2006:108`, `100`, `103`, `118`). The old model finding "12 hours, no overtime" and the probation finding are no longer uncertain (probation cites `BLA-2006:4`). `DEMO_RULES=off` gives the earlier result (2 uncertain).
- **Checks:** `./gradlew check` passes; frontend lint, typecheck, 242 unit tests, build, bundle (169.6 KB) pass; Playwright default mode 244 passed, 8 skipped (screenshots), 0 failed; `DEMO_RULES=off` mode 20 passed (the `@rules-off` tests), 0 failed.
- **Rules reviewed by a team member, not a lawyer; lawyer review pending.**

## Increment D1 report - cinematic WebGL landing, 2026-11-16

- **Summary:** The landing is a story in six HTML chapters (Bangla first) over one fixed, procedural WebGL scene that follows native scroll. Three tiers come from pure, tested functions: cinematic (capable desktops), standard (the earlier framed scene), lite (a poster rendered from the scene). Phones, slow connections, data saver, reduced motion and low-bandwidth mode default to lite with a visible "দৃশ্য চালু করুন" switch; the scene has a "স্থির ছবি" switch. The choice is kept in memory only. Not tagged.
- **Files:** `frontend/src/features/landing/cinematic/` (`tier`, `timeline`, `damp`, `quality`, `capabilities`, `useSceneTier`, `shaders`, `textures`, `scene`, `CinematicScene`, dev-only `renderEntry` with `scene-render.html`), `LandingPage`, `SceneToggle`, `HeroFrame` (`mode` prop), `Layout` (ink surface on `/`), banner and footer opaque over the canvas, `index.css`, `bn.json`/`en.json` (`story.*`, `scene.*`; the old `howItWorks` and comparison text moved into the chapters), `index.html` (social tags), `scripts/render-scene.mjs`, `scripts/check-bundle-size.mjs` (manifest-based), `scripts/check-lite-transfer.mjs`, `vite.config.ts` (`build.manifest`), `e2e/cinematic.spec.ts`, ADR-0023 amended, pictures `docs/img/p9/D-*`.
- **Scene (all procedural):** glass sheets with a fresnel rim and unreadable ruled lines from a runtime canvas texture; redaction bars by shader progress; a shield ring gathering from particles; a lattice of law-section cards with light pulses towards three matched cards (one amber candidate); three check rings locking in sequence, an emerald seal stamping with a repeating shockwave; a coral card cracking (Voronoi) and dissolving (noise threshold) into particles beside a steady emerald card; light shafts; twinkling dust with size attenuation; pointer parallax; a custom bloom (bright pass, half and quarter blur, composite). No text, logo or number in the scene; the invented-law chapter says "এই দৃশ্যটি বোঝানোর জন্য আঁকা উদাহরণ, কোনো পরিমাপের ফল নয়" and contains no digits (tested).
- **Tests written first (red before green, every new unit):** `tier.test.ts` (25), `timeline.test.ts` (16), `damp.test.ts` (4), `quality.test.ts` (7), `capabilities.test.ts` (4), `LandingPage.test.tsx` (10), two new `HeroFrame` cases. Red runs: 50 of 50 on stubs, then 6 of 29 for the forced tiers and the capability reader, 9 of 10 for the landing, 2 of 7 for `HeroFrame`. Frontend `npm test`: **310 passed in 44 files**, statements **87.19 %** (2056 of 2358).
- **Playwright** (`e2e/cinematic.spec.ts`, SwiftShader flags): phone gets the poster and fetches no scene code, then can turn the standard scene on; desktop `?scene=cinematic` draws one fixed WebGL2 canvas and the switch removes it; mouse-wheel scrolling moves the page and the camera (no hijacking); keyboard only (skip link first, then every control reachable and in view); axe zero serious or critical on lite, standard and cinematic, bn and en, dark and light, at 390 and 1280. Full default suite: **273 passed, 9 skipped (opt-in pictures), 0 failed**; after the last switch-placement fix the cinematic, layout, locale and console specs were re-run: 76 passed, 4 skipped. **`DEMO_RULES=off` was not run:** port 8080 is held by a backend I did not start, so I did not restart it in that mode.
- **Budgets (`npm run check:bundle`, `npm run check:lite`):** initial JavaScript 171.2 KB gzip (was 169.6 KB; +1.6 KB for the tier code and chapter strings, no scene code); cinematic scene 133.3 KB gzip including three.js (limit 300); standard hero 124.7 KB + 36.7 KB poster = 161.4 KB (limit 200); lite landing at 390 px against the production build 478.4 KB over 12 requests (limit 1536).
- **What headless shows and does not show:** SwiftShader draws the real shaders, so the frames show geometry, colours, redaction, rings, seal, the dissolve and the chapter overlays. It is slow (a few frames a second at 1280 × 800), so the adaptive quality lowers particles and turns bloom off during the frame test: the frames show the reduced levels, not full quality. Motion, smoothness, frame rate, the damping feel, pointer parallax and the twinkle cannot be judged from stills. The 0 % frame is at timeline 0.06 (the header sits above the hero); the 50 % frame falls on the boundary between the search and verification chapters, so two chapter panels are on screen while the camera is in flight; at 100 % of the timeline the page bottom covers part of the finale. The raw scene stills used during tuning were made with `scripts/render-scene.mjs --frames` (bloom on, fixed clock).
- **Known gaps:** the `og:image` URL is relative until the deployment has a fixed address (P11); the build manifest is published in `dist/.vite/` (file names only); on the cinematic tier a strip of the scene shows in the footer's top margin; no live animation was reviewed by a person yet.
- **Open questions:** run `DEMO_RULES=off npm run e2e` once port 8080 is free (or tell me to restart that backend); review the live animation in Chrome; confirm the chapter copy.

## Fix entry - D-A: black shapes on a real GPU, frame-time overlay, 2026-11-16

- **Bug (D1 review, real Chrome on a real GPU):** large black diagonal shapes over the cinematic scene in the hero and chapters 1 to 3. Reproduced in the desktop app's browser pane and in headless Chromium on Metal (Apple M3, ANGLE Metal, half-float render targets); never under SwiftShader, where adaptive quality had turned bloom off.
- **Diagnosis with the new dev flags:** all layers on: shapes; `?shafts=off`: gone; `?bloom=off`: gone. Guarding only the shaft's `pow(1.0 - x, 2.5)` removed them, with the reversed `smoothstep` still in place. **Root cause:** at the edge of a shaft plane `x` can slightly exceed 1, Metal returns NaN for `pow` of a negative base, and the half-float bloom chain (bright pass, blur at half and quarter size) spread each NaN pixel into blocky black parallelograms.
- **Fix:** every `pow` and `sqrt` base clamped; reversed `smoothstep` calls rewritten as `1 - smoothstep(lo, hi, x)`; `safeNormalize`; point sizes divide by `max(-mv.z, 0.1)`; the bright, blur and composite passes clamp colour to 0 to 16. Additive layers already had `depthWrite: false` and additive blending.
- **Tests first:** `shaderLint.test.ts` (3; red with 23 violations, then green), `devFlags.test.ts` (5) and `perfStats.test.ts` (3) red on stubs then green; Playwright "no large pure-black region" at six timeline points with `?quality=3` (bloom pinned on): **red on Metal with the old shaders** (a fully black 32 × 32 block at timeline 0.1), green on Metal and on SwiftShader with the fix. `E2E_GL=metal` runs the cinematic spec on the Mac GPU.
- **Dev-only flags** (ignored in production builds): `?bloom=off`, `?shafts=off`, `?particles=off`, `?sheets=off`, `?quality=0..3` (pins quality), `?perf=1` (fps, average and 95th-percentile frame time, quality, pixel ratio, size, draw calls, triangles, twice a second). On the M3 in the desktop browser pane: about 60 fps, 16.7 ms average, 17.6 ms p95, at quality 3 with bloom on.
- **Checks:** lint, typecheck, **321 unit tests** (87.41 % statements), build, bundle (initial 171.2 KB, cinematic 134.1 KB, standard hero 161.4 KB), lite 478.4 KB; cinematic spec on Metal 30 passed, 8 skipped; **`DEMO_RULES=off` project: 20 passed, 6 skipped, 0 failed** (backend restarted in that mode with the user's permission, then restored to the default mode; rules-on spec 8 of 8 after the restore). The report frames `D-landing-cinematic-*` were retaken on Metal with bloom on.
- **Not yet done:** confirmation on the reviewer's own GPU.

## Increment C1 report - fonts, tokens, app shell and shared primitives, 2026-11-16

- **Summary:** One cinematic visual language for the whole site, in CSS and SVG only (WebGL stays on the landing): layered ink-navy surfaces, glass panels with a highlight and depth, three soft glow orbs behind the app pages, slow scroll reveals (transform only), route transitions through the View Transitions API, button lift and press, a glowing primary action, glass sheets. Dark is the default; light is a pale-mist variant of the same language. Type pairing C, self-hosted: Tiro Bangla (headings from 24 px), Hind Siliguri 400/600 (body, 18 px), Space Grotesk 500/700 (numerals and interface labels). Not tagged.
- **Files:** `src/fonts.ts`, `src/index.css` (tokens for both themes, base type, glass, `font-display`, `font-ui`, `.btn`, `.reveal`, `.ambient`, view-transition and sheet styles, tables and form fields), `lib/viewTransition.ts`, `components/ui/` (`buttonClass`, `Button` with transition-aware `LinkButton`, `Badge`, `GlassCard` with `reveal`, `Tabs`, `EmptyState`, `ErrorState`, `Disclaimer`), `components/shell/AmbientBackdrop.tsx`, `Header` (transition-aware nav, 56 px phone targets), `Layout` (backdrop on app pages, not on the landing), `scripts/check-bundle-size.mjs` (font budget), ADR-0023 amended, `package.json` (two Fontsource packages), `e2e/visual.spec.ts`, pictures `docs/img/p9/C1-*`.
- **Tests first (red, then green):** `styles/tokens.test.ts` (4: tokens exist, ink-navy ground, every text colour at 4.5:1 or more on its surfaces in dark and in light), `styles/fonts.test.ts` (3: exact subsets and weights, no font CDN, family tokens; 2 of 3 red), `components/ui/ui.test.tsx` (7: 56 px phone targets, badge face, card reveal, view transition with fallbacks for low bandwidth, reduced motion and modified clicks), `AmbientBackdrop.test.tsx` (3), `pages/Layout.test.tsx` (2). Red run: 5 of 7 and 7 of 12 failed before the code. Frontend `npm test`: **340 passed in 52 files**, statements 87.36 %.
- **Playwright `e2e/visual.spec.ts`:** the three faces load from the bundle and no request goes to a font CDN; conjuncts শ্র ক্ষ স্ক ত্র শ্ব ঞ্চ ন্ত (measured with canvas ink bounds) fit their line boxes for the page heading, a section heading and 18 px body text, at 390 and 1280; body text 18 px; every control on `/`, `/login` and `/app` at least 56 px tall on a phone; orbs float, stay still with reduced motion and vanish in low-bandwidth mode. Full default suite: 281 passed, 17 skipped, **2 failed** in the first run (`layout.spec` desktop, bn and en: buttons inside cards below the fold measured 43 px while their reveal transform included a 0.985 scale). Fixed in the app, not the test: the reveal now only moves cards and never scales them; `layout.spec` and `visual.spec` re-run: 41 passed, 7 skipped.
- **Budgets:** initial JavaScript 171.6 KB gzip (+0.4 KB); fonts 302.8 KB in 8 woff2 files (limit 320 KB; a page fetches only the subsets it uses); cinematic scene 134.1 KB; lite landing 501.0 KB (was 478.4 KB; limit 1536 KB).
- **Tiro Bangla readability (screenshots `C1-conjuncts-*`, `C1-landing-*`):** conjuncts are clean at heading sizes. Two findings: at about 20 px Tiro Bangla looks thin beside Hind Siliguri body text, so headings smaller than 24 px now use Hind Siliguri 600; Tiro Bangla's danda (।) carries a wide left side bearing, so a heading that ends in a danda shows a visible gap ("চোখে ।"). Not changed; open question below.
- **Known gaps:** the pages themselves (results, progress, compare, admin, docs) keep their current markup; their redesign is C2 and C3. Back and forward buttons change routes without a transition (only link clicks start one). The font gate was not shown red against an earlier build.
- **Open questions:** keep the danda as Tiro Bangla draws it, or end headings without a danda; review the light theme.

## Increment C2a report - navbar fix, both themes everywhere, dawn landing scene, 2026-11-17

- **Summary:** The header no longer overlaps or wraps at any width; the landing follows the chosen theme like every other page; the cinematic scene takes its colours from a theme palette: night sky in dark, soft dawn in light. Committed locally, **not pushed** (C2a is waiting for review). Not tagged.
- **Navbar bug (reproduced before the fix):** at 1280 in English the theme button overlapped the language button and "Sign out" wrapped; at 1024 and 1280 "Sign out" and "সাইন আউট" wrapped; English at 1036 px scrolled sideways. Cause: the right-hand control group could shrink, so its fixed-size buttons overflowed onto each other. Fix: the full desktop navigation and actions start at 1280 px (below that the menu holds them), every header control is `shrink-0 whitespace-nowrap`, and the low-bandwidth switch is compact in the header (icon and state; the words are its accessible name and tooltip) and full in the menu.
- **Dawn and night:** `cinematic/palette.ts` (pure, tested) builds the scene palette from the theme tokens: night uses additive glow and full bloom; dawn uses a lavender-to-peach sky with a low warm sun, frosted glass, navy strokes and redaction bars, a luminous emerald for glows, warm dust, normal blending and a gentle bloom (additive light washes out on a bright sky). A sky gradient pass draws first. The scene is rebuilt when the theme changes. The poster has a dawn version (21.5 KB) beside the night one (38.5 KB); a visit downloads only the one for its theme. The landing no longer forces the ink surface.
- **Tests first (red, then green):** `e2e/header.spec.ts` (4 widths x bn and en x signed out, admin and worker, menu closed and open: no overlap, no wrap within a text run, no horizontal scroll; red on the old header with "Sign out" wrapping and a 1036 px scroll, green after); `shell.test.tsx` (compact low-bandwidth switch keeps its name and state); `palette.test.ts` (4: night and dawn properties, token colours kept, hex values); `Layout.test.tsx` (the landing follows the theme); `HeroFrame.test.tsx` (dawn poster in light). Red runs: 1 of 1, 4 of 4 and 2 of 2 failed before the code. The NaN render test now runs in both themes with `data-scheme` checked; dawn also fails on large pure-white blocks. On Metal and on SwiftShader: 2 of 2 passed.
- **Checks:** lint, typecheck, **350 unit tests** (87.45 % statements), build, bundle (initial 171.8 KB, standard hero 163.2 KB with the larger poster, cinematic scene 134.9 KB, fonts 302.8 KB), lite landing 503.0 KB; full default Playwright suite **288 passed, 22 skipped, 0 failed**. The `DEMO_RULES=off` project was not re-run in C2a (planned for the C5 sweep).
- **Pictures:** `docs/img/p9/C2a-dawn-{0,25,42,75}-{1280,390}.png` and the same in `C2a-night-*` (Metal, real GPU, the real page with its chapters), `C2a-header-{bn,en}-{390,768,1024,1280}.png`. The posters and the social image were re-rendered with the new shaders.
- **Not polished yet (by request):** dawn is a first pass for review: the seal's check mark is navy on a mid emerald, the lattice is quiet at dawn, the shockwave reads as a grey ring.

## Increment C2a polish and C2b report - dawn polish, CSS 3D depth system, 2026-11-17

- **Summary:** The three dawn items are fixed (seal check mark AA, visible law lattice, soft shockwave) and the C2b depth system is in: cards float in CSS 3D (no WebGL), lean towards a fine pointer, lift their badges, text, citations and actions in front of the glass, carry a soft light edge and a pointer glow, and the orbs and page headers drift on scroll. Touch, reduced motion and low-bandwidth mode keep the same look, flat. C2a (3 commits) is pushed; the polish and C2b commits are local and **not pushed**. Not tagged.
- **Dawn polish (tests first, 4 of 8 palette tests red before):** the seal's check mark takes near-white or deep navy, whichever reads better on the seal green (4.5:1 or more, tested for six greens in both schemes); at dawn the lattice has navy lines (3:1 on the sky), a 3.6 opacity scale and a weak distance fade; the shockwave is a gaussian ring of saturated emerald light (saturation at least 0.4, 1.8:1 against both skies) instead of a hard ring. Both-theme NaN and blow-out render test: 2 of 2 on Metal and on SwiftShader; dawn and night frames retaken on Metal, now including the seal chapter (58.4 %).
- **Depth system:** `GlassCard` keeps its glass and glow on two hidden layers behind the content, so the backdrop blur never sits on the element that tilts (a blur, overflow or filter would flatten the 3D scene; a test rejects those properties on `.depth-card`). `lib/tilt.ts` (pure): 6 degrees for a card, fading to 1.5 for a document of 1120 px or more, the edge under the pointer is pressed away; tilt only with a fine pointer, motion allowed and low-bandwidth mode off; touch pointers never start it. Children marked `lift-1` or `lift-2` use `translate: 0 0 Npx`, which works inside the 3D scene. The scroll reveal now animates `translate` (not `transform`) and no longer holds its end value (`backwards`), so it cannot fight the tilt or the hover lift (the C1 version held `transform: none` and would have cancelled the hover lift). Orbs drift at three speeds and page headers rise 16 px on scroll through CSS scroll-driven animations, only with a fine pointer. Print drops the glass, glow, tilt and lifts.
- **Applied to:** every `GlassCard` (stat tiles, risk and redline cards, duties, compare columns, audience and docs cards, admin tiles); the risk card lifts its badge row, text, citations, review message and actions; the memo is a floating document (tilts about 1.5 degrees); forms and big containers (upload, login, profile, compare start, playbook and API-key forms, review detail) use `depth="still"`: same glass and light edge, no tilt. Header tables and the `<details>` panels still use the plain `glass-panel`; they join in C3 and C4.
- **Tests first (red, then green):** `lib/tilt.test.ts` (9), `components/ui/GlassCard.test.tsx` (10: layers, props kept, tilt, settle, big documents, still, reduced motion, low bandwidth, no fine pointer, touch), `styles/depth.test.ts` (9: no flattening property on a tilting card, blur only on the glass layer, reveal and tilt use different properties, reveal does not hold its end value, lifts use z, parallax only with a fine pointer, reduced motion, low bandwidth and print fallbacks). Red run: 23 of 28 failed. `e2e/depth.spec.ts`: tilt, lifts, blur on the glass layer, settling flat, the why button clickable inside a leaning card, reduced motion, low bandwidth, touch (mobile project), orb and header drift, print, axe with a card leaning in both themes; run against the previous `GlassCard` it failed 7 of 8 (red), against the new one 9 passed.
- **Checks:** lint, typecheck, **382 unit tests** (87.67 % statements), build, bundle (initial 172.5 KB, fonts 302.8 KB, cinematic 135.3 KB), lite landing 504.4 KB. Full default Playwright suite: **295 passed, 35 skipped, 2 failed**; both failures were the Bangla variant of `admin.spec` FR-73 and are **not caused by this change**: the demo database now holds over 1,000 analyses from today's suite runs, so the admin tile prints "১,১০০টির মধ্যে ১,০৫৯টি" with a thousands separator and the test's pattern allowed only digits. The pattern now accepts separators (same assertion); the spec passes (8 of 8). The rest of the suite was not re-run after that one-line test change. The `DEMO_RULES=off` project was not run in C2b (planned for C5).
- **Pictures:** `docs/img/p9/C2b-*`: login, results top, results with a card leaning, memo, compare and landing cards, in dark and light, at 1280 and 390.
- **Known gaps:** the leaning is subtle by design; Chrome on a real display is the way to judge it (the screenshots can show only a still of it). Plain `glass-panel` surfaces (tables, `<details>`, figures) do not have depth yet. The citation and why sheets (dialogs) keep their slide-in and get their treatment in C3.

## Increment C3 report - worker journey, 2026-11-17

- **Summary:** The worker journey in the new visual language, under the honesty rules: three numbered upload steps, a lit six-stage progress screen, a result that opens with a plain Bangla sentence of big problems (counted by the API), a "যাচাই শেষ" seal shown only when verification truly finished, "এখন কী করবেন" built only from parts the result has, compact risk cards, floating sheets, and lifted redline, duty, compare and ticket cards. Committed locally, **not pushed**. Not tagged.
- **Honesty rules, as built and tested:**
  - **Seal:** shown only when the status is `SUCCEEDED`, a verifier ran (`verifierIndependence` is not `NONE`), there is at least one finding and every finding has a final status (`VERIFIED`, `UNCERTAIN`, `POLICY_ONLY`); its counts are `summary.verifiedFindings` and `summary.uncertainFindings`.
  - **Big problems:** `CRITICAL + HIGH` from `summary.findingsBySeverity`; the e2e check compares the sentence with the API's severity counts on screen. A line under it says what "big" means.
  - **এখন কী করবেন:** links only to parts this result has (proposals if there are redlines, the review status if something is uncertain and a ticket exists, duties if there are obligations, the memo); a test rejects legal-action words (মামলা, আদালত, sue, court, hire a lawyer, you should and others) in these strings; a note under the list says "এটা আইনি পরামর্শ নয়", and the result disclaimer stays (R-12).
  - **Uncertain findings:** "? অনিশ্চিত" and "মানুষের পর্যালোচনার জন্য পাঠানো হয়েছে" stay in view on the compact card (outside বিস্তারিত), with the link to the review status; never a citation chip.
- **Compact risk card:** marks (severity, verification, source label for rule and playbook findings), title, the first sentence, the verified citation chips and the proposal or ticket link stay in view; the rest of the explanation, why it matters, the side note, the kind, the non-obvious mark, the clause numbers and the "কেন?" button fold under বিস্তারিত.
- **Plain Bangla labels (11, for review; English adjusted to match):** severity.high উচ্চ ঝুঁকি → বড় ঝুঁকি; results.nonObvious চোখে পড়ে না এমন → সহজে চোখে পড়ে না; finding.nonObvious চোখে পড়ে না এমন ঝুঁকি → সহজে চোখে পড়ে না এমন ঝুঁকি; kind.CONFLICT আইনের সাথে অসঙ্গতি → আইনের সাথে মেলে না; kind.OMISSION যা থাকা উচিত ছিল → চুক্তিতে যা বাদ পড়েছে; kind.INTERACTION শর্তে শর্তে সংঘাত → দুটি শর্তে বিরোধ; tabs.proposals প্রস্তাবিত নতুন ধারা → বদলানোর প্রস্তাব; finding.seeProposal প্রস্তাবিত নতুন ধারা → বদলানোর প্রস্তাব দেখুন; tabs.duties দায়িত্ব-তালিকা → কার কী দায়িত্ব; progress.steps.classifying ধারাগুলো চেনা → শর্তগুলো চেনা (ধারা is kept for sections of the law); finding.clauses চুক্তির শর্ত → চুক্তির শর্ত নম্বর. Unchanged on purpose: যাচাইকৃত, অনিশ্চিত, the review message, "নির্দিষ্ট আইনি সীমা", "নীতি (আইন নয়)". Three unit tests that hard-coded the old words now expect the new ones (same assertions).
- **Tests first (red, then green):** `lib/resultSummary.test.ts` (12 red on stubs), `ResultsView.test.tsx` (9; 4 red, the negative cases held already), compact-card tests in `result.test.tsx` (3; 1 red), upload steps (1 red), `ProgressView.test.tsx` (3; 2 red), CSS (2 red: 3D sheet entrance, seal with reduced motion), `GlassCard` lean held over controls (1 red). Unit total at the end of C3: **415 passed** (87.81 % statements).
- **Leaning cards and clicks (C2b depth system), and the decision taken:** the e2e found that a click inside a leaning card could miss. Fixed on the way: clicking বিস্তারিত no longer flattens a card (only keyboard focus does, `:has(:focus-visible)`), and every direct child of a leaning card sits on its own 3D plane. Even so, the why-button check inside a leaning risk card failed again in two full runs while it passed alone (Chrome hit-tests content inside a `preserve-3d` card against the wrong box). **By the reviewer's decision (usability before effect), a card that holds any control (link, button, fold, checkbox, form field) never leans**; it keeps the glass, the light edge, the pointer glow and its lift classes (the lifts show depth only on a leaning card). Leaning stays on read-only cards: stat tiles, the plain AI's claims on the compare page, read-only docs and admin tiles. A `MutationObserver` re-checks a card when its content changes. Unit test (red first): a card with a button, a link, a fold or a checkbox never leans while its glow follows the pointer; a text-only card still leans. The depth spec now leans and lifts a compare-page claim card, checks that risk and duty cards with controls stay flat and that their why button and checkbox work. The earlier unit test "holds its lean still over a control" described behaviour this decision removed and was replaced by the new rule test.
- **Environment issue, not a code bug:** the demo worker's stored profile had been set to IT/software, "Backend Developer", BASIC, en (not by a test); the profile is part of the recorded risk-analysis request, so every analysis failed with `not-recorded` at the RISK step. The profile was reset to the seeded empty profile in the local demo database (`app_user.profile = '{}'`); it can be set again on the profile page.
- **Backend restart (announced):** default mode → `DEMO_RULES=off` → default mode. Rules-off project: **24 passed, 10 skipped, 0 failed** (includes the new uncertain-card and ticket check); rules-on spec 8 of 8 after the restore.
- **Checks:** lint, typecheck, **415 unit tests** (87.81 % statements), build; budgets: initial JavaScript 175.1 KB (limit 200), fonts 302.8 KB (limit 320), standard hero 163.2 KB, cinematic 135.3 KB, lite landing 507.6 KB. **Final full default Playwright run: 315 passed, 41 skipped, 0 failed, none flaky** (skips: opt-in pictures, project-specific tests, and the `@rules-off` tests that run in the other mode). Two earlier full runs each had one failure, the leaning-card why click, which led to the decision above.
- **Pictures (bn, dark and light, 390 and 1280; 64 files):** `docs/img/p9/C3-{upload, progress, results-top, next-steps, card-compact, card-details, citation-sheet, why-sheet, proposals, duties, memo, profile, compare}-*` in the default mode, and `C3-{results-top-uncertain, card-uncertain, ticket}-*` in the rules-off mode.
- **Known gaps:** the profile page and the review ticket keep their layout (only the shared cards changed); the compare page was not restructured beyond its cards and header; back and forward still change routes without a transition; the C2b picture `C2b-results-card-hover-*` shows a risk card leaning, which no longer happens (risk cards hold controls).

## Increment C4 report - admin, docs, auth, 403 and 404, 2026-11-17

- **Summary:** The admin console, the docs hub, the sign-in pages and the error pages now share the C1 to C3 language: one themed table, one themed form field, one chart theme, depth on read-only cards (a card that holds a control never leans, as decided in C3), architecture pictures redrawn for both themes and for phones, restructured profile, ticket and compare pages, and Back and Forward inside a View Transition. Committed locally, **not pushed**. No tag. No live call; `data/rules`, prompts and fixtures untouched.
- **Pushed first:** the nine C1 to C3 commits (`git pull --rebase`, then push, `7e2c367..e1475c6`).
- **What changed:**
  - **Tables:** `components/ui/TableShell` (one glass card that never leans, a keyboard-reachable scroll region, `.data-table` with a themed header, hover and current-row tints) replaces eight hand-made shells (usage, API keys, trace, review, docs data, evaluation, Markdown tables). The memo's own table is left as it is (it prints).
  - **Forms:** one `.field` class (`components/ui/field.ts`): themed surface, an edge that reaches 3:1 on every surface in both themes, placeholder, hover, glowing focus, error and disabled states. `--input` is now opaque (it was 85 % alpha, so its ratio could not be measured) and was lightened to pass 3:1 (dark 2.2 to 3.0 or more, light 2.67 to 3.0 or more). Every page uses it; a scan test fails on `border-input`.
  - **Charts:** `lib/chartTheme.ts` (tokens only): the usage series are green, blue, amber, coral, grey (amber was next to orange before), a thin card-coloured edge between stacked marks, themed axes, grid, tooltip, cursor and legend text. Every series reaches 3:1 on the card surfaces in both themes. The charts sit on glass cards.
  - **Glass surfaces:** only the site header still uses the plain `glass-panel`; error states, provenance notes, the next-steps links, the method fold and the list items of the usage and data pages are `GlassCard`s (automatically flat when they hold a control).
  - **Architecture pictures:** each has a wide drawing (from lg) and a tall one for narrower screens; gradients, a green private-network zone, green glow on local boxes, amber dashed path for the only way out (redacted text), box outlines on the 3:1 edge. No fixed colour anywhere, unique ids, text 12 px or more at 390 and at the lg breakpoint (computed in a test and measured in the browser).
  - **403 and 404:** `StatusPage` (large decorative code in Bangla digits, the reason, three ways out for 404; "use another account" for 403). Login is two columns on desktop; the one-click demo states are cards with a spinner.
  - **Profile:** two-column fields and a side card, built only from fixed text, saying what a profile changes and what it never changes. **Ticket:** a code card with an icon, a summary computed from the answer (items, decided), a timeline with one node per finding. **Compare:** a summary card with the sentence and three numbers from the response (labelled উদাহরণ for a scripted example), the two columns marked by a coloured rule, the start page as two cards side by side.
  - **Back and Forward:** `lib/backForward.ts` wraps the browser history so the router hears about a POP only inside `document.startViewTransition` (the browser takes its picture of the old page first). It needs `unstable_HistoryRouter` (`useTransitions` off, `v5Compat` on); the name says unstable, the contract is small, and a unit test and an e2e test would show a change. Reduced motion, low bandwidth and browsers without View Transitions get the plain change.
- **Tests first (unit red, then green):** `tokens.test` (+6: field edge 3:1, opaque edge, chart series 3:1; 3 red), `surfaces.test` (8, all red: field class, table class, no ad-hoc shells, only the header uses glass-panel, chart theme), `chartTheme.test` (5), `TableShell.test` (5), `ArchitectureDiagrams.test` (14: 12 red), `ErrorPages.test` (4), `backForward.test` (6), `DemoLoginPage`, `ticket`, `profile`, `compare`, `markdown` additions. Red run at the start: 29 of 456 failed. Unit total **474 passed in 67 files**, statements **88.17 %** (2304 of 2613). The e2e `e2e/c4.spec.ts` was written after the code; shown red afterwards by setting the sources aside (`git stash`): 9 of 10 failed on the old code (the tenth, reduced motion, holds on both, as a negative test must).
- **Real problems found and fixed (the full suite found three):**
  1. *Compare summary numbers* in a `<dl>` with a badge inside: axe `definition-list` (serious) in 8 runs. Now a list; unit test added.
  2. *A table wider than a phone widened the whole page* (layout viewport 796 px on `/admin/api-keys`, 674 on `/docs/data`; the API-key test could not click). Cause: a visually hidden text inside a cell is absolutely positioned, and the scroll region was not its containing block, so it escaped the clip. Fix: the region is `relative`; unit test and an e2e "never widens the page" check for five table pages.
  3. *Inline code on `/docs/mcp` and `/docs/prompts`* widened the phone page (438 and 646 px). Now breaks anywhere; unit test; the same e2e check covers seven docs pages.
  Also: the compare stat tiles and the 3-line client box of the tall architecture drawing were adjusted after looking at the pictures.
- **Checks:** lint, typecheck, build pass; budgets: initial JavaScript 176.9 KB gzip (limit 200; was 175.1), fonts 302.8 KB (limit 320), standard hero 163.2 KB, cinematic 135.3 KB, lite landing 508.9 KB over 12 requests. Playwright, default mode, final full run after the last change: **399 passed, 45 skipped, 0 failed, none flaky** (skips: opt-in pictures, project-specific tests, the `@rules-off` tests that run in the other mode). `a11y.spec` (both locales, both themes, admin, docs, login, compare) 128 of 128. **`DEMO_RULES=off`: 24 passed, 10 skipped, 0 failed** (the backend, started by an earlier session of mine, was stopped for it and is started again afterwards in the default mode).
- **Pictures (bn, dark and light, 390 and 1280; 80 files):** `docs/img/p9/C4-{login, 403, 404, profile, ticket-code, compare-start, compare-result, compare-result-full, admin-home, admin-review, admin-playbooks, admin-api-keys, admin-usage, admin-trace, docs-index, docs-architecture, docs-data, docs-evaluation, docs-audit, docs-security}-*`. Pictures at 390 are 1024 px wide (device scale 2.625). The review list is empty in the default demo mode (no uncertain finding), so `admin-review` shows the empty state.
- **Known gaps (also in `docs/known-gaps.md`):** the Back and Forward transition has only been seen as a started transition (counted in the browser), not as motion by a person; the browser's own swipe-back gesture on a phone shows the browser's animation, not ours; the usage chart remains a picture of its table; the demo database holds about a hundred API keys of earlier test runs, so the API-key page is long; English documents inside the Bangla docs pages (unchanged); `/docs/pitch`, `/docs/team`, admin users and account deletion still deferred.

## Phase report - P9 review fixes (Prompt F, 2026-11-17)
- **Summary:** Prompt R returned PASS WITH FIXES for P9 (A to D). The blocker (analysis deadline read the wall clock while tests fixed the clock in 2026-11) is fixed and the other findings are applied. Nothing was pushed or tagged; no live API calls; `data/rules`, prompts and recordings untouched. The report text I received stopped inside finding 2, so I worked from your fix list.
- **Files changed:** `AnalysisPipeline` (`Deadline` takes the injected `Clock`; unused `JobData.started` removed), `StartupGuards` (+ `StartupGuardsTest`), `DeadlineClockTest` (new), `frontend/scripts/check-lite-transfer.mjs`, `frontend/e2e/screenshots.spec.ts`, `StorageGuard.test.tsx`, `.github/workflows/ci.yml`, `design/lovable/` banners, README, AGENTS.md §10, PRD (NFR-10 note, FR-73/74/78, §14), `docs/spec/test-strategy.md`, `docs/spec/traceability.md`, `docs/spec/architecture.md` (profile table), `docs/known-gaps.md`, `docs/rules-review-checklist.md`, `docs/lawyer-review-pack.md`, `docs/demo-script-notes.md` (new); 62 images removed.
- **Tests added (red first):** `DeadlineClockTest` (2 tests; the 2020 clock failed before the fix), `StartupGuardsTest.shouldRefuseToStart_whenProdAndFakeModelsAreActive` (failed before the fix), `StorageGuard` now uses a real `indexedDB` spy (the old check was always true in jsdom).
- **Gates today:** `./gradlew check` green (BUILD SUCCESSFUL, `jacocoTestCoverageVerification` ran; 1,313 tests, 0 failures). Frontend: lint, typecheck, `npm test` (474 passed), build, `check:bundle` (fonts 302.8 KB of 320), `check:lite` (510 KB, 12 requests) all pass.
- **NFR-10:** `check:lite` now loads the lite landing under CDP throttling (400 kbps, 400 ms RTT). Three runs: load event 4.7 s, first link or button visible 4.8 to 4.9 s. This is a proxy, not time-to-interactive; the pass limit is a 30 s guard. The claim is restated as a target in the PRD note, `docs/known-gaps.md` and the script comment.
- **Other fixed-date tests:** wall-clock reads left in `main` are `System.nanoTime()` intervals (OCR timeout, politeness delay, stats TTL, model latency) and `Instant.now()` in the law scraper and HTTP retry-after parsing; none compares against a test clock. Tests with 2026-11 dates (`PlaybookFindingsTest`, `JobStoreTest`, `MemoEnvelopeTest`, `PipelineHarness` and others) pass the clock into the code they exercise. `PipelineHarness` still fixes the citation verifier's clock at 2026-11-16 on purpose (statute currency check); it does not use the deadline.
- **API key screenshots:** removed `C-admin-api-key-secret-{390,1280}.png` (the 1280 one showed a full key) and stopped the screenshot spec taking it. In the local demo database I revoked the key (`shk_GgRv…`) and the 9 other active keys with the same screenshot-run name "ডেমো কী" (10 rows, `revoked_at` set). Git history is not rewritten, so the old image stays in earlier commits; the key is revoked, so it no longer works.
- **Decisions:** `design/lovable/` took the banner option, not deletion (its mock text is wired into its components and nothing outside imports it; the banner is in the README, both mock files and both locale files). CI runs `check:lite` but not Playwright; test-strategy §12 says so and lists the two existing projects. FR-73 (users) and FR-78 moved to P11, FR-74 contract numbers to P10, pitch, team and Mermaid to P12. No ADR needed (no new dependency; the `prod` + `fake-models` guard is covered by the architecture profile table).
- **Known gaps:** NFR-10 not demonstrated as interactive; BLA-2006:3 card documented as the same-family limitation (fix after 20 Nov); e2e and axe run locally only; `mobile-webkit`, `mobile-narrow`, `desktop-firefox` do not exist; the PRD note lists a "CI run" for `check:lite` that has not run on GitHub yet.
- **Open questions:** the report you pasted was cut off at finding 2; please paste the rest if it lists more fixes. Do you want `design/lovable/` deleted after all?
- **Next:** push on your word, then re-run Prompt R; no `phase-9` tag until the acceptance check and Prompt R PASS.

## Phase report - P9 re-review fixes (2026-11-17)
- **Summary:** four small fixes from the Prompt R re-review; docs and tests only. Nothing pushed, no tag, no live calls, rules, prompts and fixtures untouched.
- **Tests:** `DeadlineClockTest` now has `theDeadlineExpiresWhenTheInjectedClockPassesTheHardTimeout` (a clock that jumps an hour after the run starts ends the job `FAILED`; it fails on the old wall-clock code and passed 6 reruns in a row), and the future-clock test is renamed `aClockFarInTheFutureAlsoLetsTheAnalysisFinish`.
- **Docs:** `docs/known-gaps.md` gains the line that no CI step compares rule quotes with the corpus (`checkRules` is opt-in); the PRD NFR-10 note says `check:lite` runs in CI (run #35 for `779a251`, green).
- **Screenshots:** removed `C2b-compare-dark-390` (same as `C3-compare-dark-390`), `C1-landing-hero-type-1280` (same as `C1-landing-lite-1280`) and three `C4-admin-*-light-390` images that were copies of the 403 page (the shot ran as a worker). The last is a gap: those three admin pages have no light 390 px picture until the screenshot run is repeated.
- **Gates:** `./gradlew check` green; frontend lint, typecheck, `npm test` (474), build, `check:bundle`, `check:lite` (510 KB, load 4.7 s) pass.

## Phase report - P10 (evaluation, observability)
- Summary: evaluation harness (`./gradlew evaluate`), Micrometer metrics, `eval-smoke` CI gate and `/docs/evaluation` from `report.json`. Run `p10a` on 5 synthetic contracts (worker side, one run), live spend US$0.7407 of the US$1.45 eval cap (ledger total US$2.5821 of US$3.30). 0 reviewed labels.
- Headline (from `eval/reports/report.md`, generated at 8afa315; indicative, fewer than 10 contracts). **Superseded by the final report** (`eval/reports/report.md` after the P10 follow-up; its numbers are in the follow-up below): this table is kept as the record of that moment and its figures are out of date (for example M-01 now 0 of 66, M-16 0 of 277, M-11 1 of 6, M-19 98.4 s with n = 3, M-20 n = 4):

| Metric | Baseline | ShromikAI | Target |
| --- | --- | --- | --- |
| M-01 unverified citations shown | 1.000 (21 of 21) | 0.000 (0 of 48) | 0 |
| M-03 objectively fabricated | 1.000 (21 of 21): 17 cite the contract's own clauses, 4 malformed statute keys | raw claims 0.000 (0 of 46) | reported |
| M-04 fabricated caught | n/a | 1.000 (73 of 73), 0 misses; independent part 52 of 52 adversarial | 0 misses |
| M-05 valid citations accepted | n/a | 0.800 (16 of 20), missed | ≥ 0.90 |
| M-11 correct abstention | n/a | 0.200 (1 of 5), missed | ≥ 0.90 |
| M-16 PII in cloud requests | 0 (of 11) | 0 (of 207) | 0 |
| M-19 latency p95 | n/a | 85.5 s (n = 2; 45.8 s without the local PII step), missed | ≤ 85 s |
| M-20 cost per contract median | US$0.016 (n = 3) | US$0.348 (n = 3) | ≤ US$0.40 |
| M-25 PII recall (local model) | n/a | 1.000 (36 of 36) | |
| M-06 / M-07 / M-10 vs draft labels | n/a | 23 of 27 / ≥ 23 of 37 / 11 of 23 | |

- Not available / not done: M-02, M-27, M-28 (no reviewer), M-21, M-26 (judge cut), M-13 (no pairs), M-14 (employer side not run), M-18 (no injection set), M-22 (facts not kept), M-24 (no OCR set), no-rules ablation, variance repeat.
- Failures: `syn-bn-01` and `syn-bn-03` fail closed with `privacy-guard-blocked` (both systems): the local PII model labels role words (মালিক, কর্মচারী, স্বাক্ষর) as names, inflected forms survive redaction, and the egress guard blocks. No PII left; Bangla availability is the problem. `syn-en-01`'s first run hit the harness's 60-call limit (fixed, rerun replayed; US$0.38 + US$0.04).
- Tests added: MetricFormulaTest, LabelSchemaTest, ReportGeneratorTest, ReportAssemblerTest, JudgeCalibrationTest, EvalGateTest, AdversarialGeneratorTest, EvalRunnerSmokeIT, MetricsIT, FixtureScannerTest (llm-eval); frontend evaluationContracts.test.tsx. `./gradlew check` green before the live runs; frontend 477 unit tests, 152 e2e (docs, a11y) green after.
- Decisions: ADR-0024; ADR-0015 cap amendment. Two privacy tests now assert a zero counter instead of an absent one (counter registered up front).
- Notes: 171 eval recordings landed partly in two `fix(eval)` commits (54c516f, 8620409); five are marked `schemaInvalidAsRecorded`.
- Known gaps: see `docs/known-gaps.md` (P10). Open for the team: law student review of `eval/labels/export/labels.csv` and `eval/citations/claims-draft.yaml`; fix the local PII over-extraction; baseline prompt fairness review.
- Not done yet: Prompt R review, human acceptance check, `/api/v1/meta` latestEval still null. No push, no tag.

## P10 follow-up - Bangla fail-closed fix (17 Nov 2026)
- Summary: role words the local model labels as names (মালিক, কর্মচারী, স্বাক্ষর) are no longer redacted when they are the whole value; allowlist in `data/privacy/role-words.yaml` (draft, unreviewed), ADR-0025. `syn-bn-01` now passes the egress guard live. `syn-bn-03` is **not** fixed (name-part path, see below). Local commits only: no push, no tag.
- Tests (red first, then green): `BanglaRoleWordsFailClosedTest` (5), `RoleWordAllowlistTest`; full unit suite passed before the live runs. Red run failed as in P10 (`known-value-found`).
- Local check on all 5 contracts (no cloud, run `p10b`): PII recall 36 of 36. Role words kept: syn-bn-01 16 of 16, syn-bn-02 8 of 8, syn-en-01 21 of 21, syn-en-02 8 of 8, **syn-bn-03 5 of 9** (`কর্মচারী` 0 of 3, `স্বাক্ষর` 0 of 1). Run `p10c` (syn-bn-03 only) reproduced it and shows the redacted paragraphs.
- Cause on syn-bn-03: the model returns a longer value containing the role word; `Redactor` redacts every name part separately. Fix not applied: it needs the allowlist for name parts, beyond "whole values only"; owner to decide.
- Live run, `syn-bn-01`, ShromikAI only, record-missing, cap US$0.45: 48 live calls, US$0.3890, no privacy block, M-16 0 of 254 requests. It did **not** finish: `SpendCapException` at COMPOSE (memo) stopped it, outcome `FAILED(internal-error)`. Spend: eval US$1.1297 of 1.45, ledger US$2.9711 of 3.30. Not rerun (stop-and-report rule). The report was regenerated by the runner (`-Pstep=report -PrunId=p10a`); the earlier `privacy-guard-blocked` failure stays listed as superseded; no result file was edited by hand.
- Not done: Prompt R review, human acceptance, `syn-bn-03` fix, completing the `syn-bn-01` run.
- Gates after the live run: `./gradlew check` green; frontend lint, typecheck, unit tests and build green (e2e not rerun: no UI change). Two new recordings that broke their schema as recorded (`risk-citation-repair` and `verify-support-claude`, syn-bn-01) carry `schemaInvalidAsRecorded: true`, as in P10; their answers are unchanged.
- Owner decisions, 17 Nov (later): (1) rerun `syn-bn-01` once with step cap US$0.10: 48 replayed + 9 live calls, US$0.0545, again `FAILED(internal-error)` at COMPOSE (`SpendCapException`, the memo call's worst-case reservation did not fit the step cap; the exception text is not logged, so this is inferred). Stopped, no retry. (2) The allowlist is not extended to name parts; `syn-bn-03` stays fail-closed, fix planned after submission. (3) No further live spend: eval US$1.1841 of 1.45, ledger US$3.0256 of 3.30. Report regenerated by the runner (M-16 0 of 263). Bangla result, honestly: `syn-bn-02` analysed; `syn-bn-01` passes the guard but has no result; `syn-bn-03` fails closed. The earlier expectation "2 of 3 analysed" did not hold.
- Final rerun of `syn-bn-01` (17 Nov, one attempt, step cap US$0.20, ShromikAI only, record-missing): `ANALYSED`, 13 findings, 18 shown, 57 replayed + 14 live calls, live spend US$0.0450, 98.4 s, no spend-guard refusal. Before it, the harness was changed to write each refusal's message (prompt, model, max output tokens, cap passed, reservation, amounts; no text) to `notes.md`; the rerun produced none, so the earlier refusals' cause remains inferred. Fixtures, prompts, rules and allowlist untouched; `checkFixtures` ok. Report regenerated by the runner: 4 ShromikAI analyses, M-01 0 of 66, M-16 0 of 277, M-20 median US$0.348 (n = 4), M-19 p95 98.4 s (n = 3, mixed replay and live, missed), M-06 29 of 36, M-07 29 of 50, M-11 1 of 6, all against draft labels. M-25 (36 of 36) still comes from the run before the allowlist.
- Spend: eval US$1.2291 of 1.45, ledger US$3.0706 of 3.30 (final rerun US$0.0450). No further live spend.
- Bangla, final: `syn-bn-02` and `syn-bn-01` analysed; `syn-bn-03` fails closed (planned after submission).

## P10 Prompt R fixes (17 Nov 2026)
- Review: Prompt R on `phase-9..HEAD` returned PASS WITH FIXES (12 findings, none blocking). Fixes applied here; no live call, no new recording, no change to prompts, rules, `role-words.yaml` or the allowlist logic.
- Report wording (regenerated by the runner, `-Pstep=report -PrunId=p10a`, no result file edited): the headline M-03 baseline cell reads "not resolvable against the corpus" with what the citations pointed at (17 cite the contract's own clauses, 4 malformed keys); the M-04 cell shows the independent adversarial catch rate (52 of 52) apart from the 21 baseline and 0 raw-agent citations caught by the same check that defines them; M-01 and M-12 say "4 analysed, 1 failed closed"; M-19 lists live and replayed calls per contract and is called mixed, with a limitation; one known-failure line says the `privacy-guard-blocked` runs predate ADR-0025 and were not rerun. `/docs/evaluation` follows `report.json`.
- Tests added (red first where behaviour changed): headline cells and M-01/M-12/M-19 basis (`ReportGeneratorTest`, `MetricFormulaTest`, `ReportAssemblerTest`); scanner rejects a `schemaInvalidAsRecorded` fixture whose answer is valid (`FixtureScannerTest`; all 7 real marks pass); `BanglaRoleWordsFailClosedTest` longer person value with a role word still blocked; `docs.test.tsx` uses a toy report for the reviewed-label count.
- Harness: the role-word note writer, which can quote a redacted paragraph, refuses contract IDs that are not synthetic.
- Docs: traceability FR-79 to FR-83, NFR-21 and FR-74 set to real statuses; known-gaps (abstention 1 of 6, `syn-bn-01` four outcomes, M-19 mix, `role-words.yaml` loaded in production while draft, `syn-bn-03` block expected not confirmed); ADR-0025 notes the draft list.
- Approval and spend of the `syn-bn-01` reruns: the second rerun (US$0.0450, step cap US$0.20, completed) was approved by the owner in chat on 17 Nov 2026 by sending the rerun prompt; the first rerun (US$0.0545, cap US$0.10) is the one recorded above as an owner decision. Live spend on `syn-bn-01` across all attempts: ShromikAI US$0.3890 (cap US$0.45, stopped), US$0.0545 (cap US$0.10, stopped), US$0.0450 (cap US$0.20, completed), about US$0.4885 in total; the pre-fix attempt was blocked at the guard before any live ShromikAI call, and the baseline's blocked call cost US$0.0002. Ledger unchanged by these fixes: US$3.0706 of 3.30; eval US$1.2291 of 1.45.
- Still open: human acceptance check, Prompt R re-review, review of the labels, the claims draft and the role-word list, `syn-bn-03` fix after submission. No push, no tag.

## Phase report - P11 minimal deploy (19 Nov 2026, submission day)
- Summary: a one-container image for a Hugging Face Space (Docker SDK) that serves the recorded demo: nginx (built frontend and `/api` proxy on port 7860), PostgreSQL 17 with pgvector (corpus restored at start), Ollama with bge-m3 only (baked in), the backend in `demo,fake-models,local-embeddings` (no `prod`, no API key) and Gotenberg for the memo PDF. Everything is labelled "recorded" (R-12). Not pushed, not deployed, no tag; prompts, rules, recordings and eval reports untouched.
- Files created: `deploy/hf/{Dockerfile,entrypoint.sh,nginx.conf.template,README.md}` (Space card, `app_port: 7860`), `scripts/{export-corpus.sh,build-hf-space.sh,smoke-deploy.sh}`, `.github/workflows/keepalive.yml`, `docs/adr/0026-recorded-only-judging-deployment.md`, `frontend/src/lib/siteUrl.test.ts`. Changed: `frontend/index.html` and `vite.config.ts` (absolute `og:image` and `og:url` through `%SITE_URL%`), `.gitignore` (corpus archive and `build/`), `docs/known-gaps.md` (P11 section).
- Tests: frontend `siteUrl.test.ts` (2, written first; the Docker build then caught a strict-type error in it, fixed). Frontend gates: lint, typecheck, 480 unit tests (69 files, 88.2 % statements) and build green; the build with `SITE_URL` set produced absolute `og:image` and `og:url`. Backend not changed, so `./gradlew check` was not re-run. No e2e run.
- Container, built and run on the developer's machine (arm64, `--memory 16g --cpus 2`): image 4.39 GB; `/api/v1/meta` answered 200 after 12 to 19 s from `docker run`; about 2.0 GB of memory in use. `scripts/smoke-deploy.sh http://localhost:7860`: 1 meta (recordedDemo present), 2 `/healthz` and `/actuator/health` UP, 3 demo login 200 and refresh cookie `HttpOnly; SameSite=Strict; Secure`, 4 sample analysis 13 findings with `verificationStatus` VERIFIED on every finding that has citations and `provenance.recorded=true`, **no `not-recorded` (embedding-drift check passed on arm64 only; the x86 run happens after deploy)**, 5 memo PDF 191 kB through Gotenberg, 6 `/`, `/docs`, `/docs/evaluation`, `/docs/pitch`, `/demo-user`, `/swagger-ui/index.html` 200 and an absolute `og:image`, 7 skipped (needs an https address): all other checks passed. A browser run (built-in browser) of `/demo-user` then the sample showed the recorded banner and the result page. The container runs as uid 1000; the demo password was not found in the container log or process list; a wrong password gave 401, the right one 200.
- Found while testing: Gotenberg needs a binary path for each of its modules, so LibreOffice, its unoconverter and pdftk are stubs (the memo is HTML to PDF through Chromium); nginx first forwarded `Host` without the port, which made the backend treat a same-origin POST as cross-origin (403) on a non-default port; both fixed and re-tested.
- Decisions: ADR-0026 (single container, no `prod`, bge-m3 in Ollama, allowlisted corpus archive, single origin, raised daily budget as in `demo-backend.sh`, keep-alive workflow).
- Known gaps: `docs/known-gaps.md` (P11). Main ones: recordings only (no upload or other-language analysis); no persistence; the Space is amd64 and was not run on its real hardware; embeddings may differ in the last digits from the recording machine (no x86 build or run locally, by owner decision; check 4 on x86 is untested until the live Space is smoked); open the direct `*.hf.space` address, not the embedded view; FR-84, FR-86 to FR-88 open.
- Corpus archive: `scripts/export-corpus.sh` wrote 3.6 MB (`deploy/hf/corpus.dump`, git-ignored): schema, Flyway history and rows of `law_act`, `law_section`, `section_edge`, `law_term`, `corpus_release` only (566 sections); the script refuses an archive with rows of any other table. Binary files of the Space (this archive, `gradle-wrapper.jar`, the jpg and two webp images) are tracked with Git LFS through a `.gitattributes` that `scripts/build-hf-space.sh` writes; a dry-run commit of the staging directory (905 files) showed those five in `git lfs ls-files`.
- Open questions for the team: Space name and owner; whether to set `JWT_SECRET` and `DB_PASSWORD` as secrets (optional, random per start otherwise); the live smoke run on the Space (above all check 4, the x86 embedding-drift check) is still to do. An emulated amd64 build was started and then stopped on the owner's instruction; it was not used and its image was deleted.
- Next prerequisites: create the Space, push the staging directory, set the secret `DEMO_PASSWORD` and the repository variable `SPACE_URL`, run `scripts/smoke-deploy.sh` against the live address, then the human acceptance check and Prompt R.

## Phase report - P11 static recorded replay (19 Nov 2026, submission day)
- Summary: Docker Spaces are locked for the owner's Hugging Face account (paid), so ADR-0026's Space cannot be deployed. A static build of the frontend (`VITE_STATIC_REPLAY=1`) now serves the sample flow from files that `scripts/export-replay.mjs` saved from the real responses of the local demo backend (port 8080, profiles demo and fake-models, left running). Deployable to Vercel (`vercel.json`) or Hugging Face Static. Not pushed, not deployed, no tag; prompts, rules, recordings and eval reports untouched.
- Files created: `frontend/src/api/{replay.ts,errors.ts}`, `frontend/src/lib/siteUrl.ts`, `frontend/src/components/shell/StaticReplayBanner.tsx`, `frontend/src/pages/ReplayUnavailablePage.tsx`, `frontend/scripts/{export-replay.mjs,replay-export-core.mjs,replay-files.mjs}` (+ `.d.mts`), `frontend/public/replay/` (42 files, 948 kB, exported), `vercel.json`, `docs/adr/0027-static-recorded-replay.md`, tests below. Changed: `api/client.ts` (hands calls to the replay in that mode), `App.tsx` (routes that need a live server), `Layout.tsx`, `UploadPage.tsx`, `AuditPage.tsx`, i18n bn/en (`replay.*`, `problems.static-replay-unavailable`), `index.html`/`vite.config.ts` (`VITE_SITE_URL`, replay files only in replay builds), `.prettierignore`, `package.json` (`export:replay`, `build:replay`), `known-gaps.md`, ADR-0026 status.
- Tests (written before the code; red, then green): `replay.test.ts` (14: meta, login, refresh and sign-out, sample versus other documents, result, trace, sections, memo PDF, every live call refused, missing file, replay off), `replayFiles.test.ts`, `replayExport.test.ts` (7: cited sections, removals, secrets, SHA-256), `replayData.test.ts` (8: manifest and SHA-256 of every exported file, both languages, cited sections present, recorded and sample flags, VERIFIED citations, no token or secret, removals recorded, PDFs), `StaticReplayBanner.test.tsx` (7: five routes in Bangla, English, absent when live), `ReplayUnavailable.test.tsx` (6), `UploadPage.replay.test.tsx`, `docs.test.tsx` (audit note), `siteUrl.test.ts` (`resolveSiteUrl`).
- Gates: `npm run lint`, `typecheck`, `test` (531 passed in 76 files, 88.5 % statements), `build` and `check:bundle` (initial JS 178.3 KB gzip of 200) all green; a normal build leaves `dist/replay` out. Backend not changed, so `./gradlew check` was not re-run; Playwright not run.
- Export: 43 files first, 42 after the unreachable event stream was dropped; 13 findings, 16 cited sections, bn and en; five removals (meta audit x2, reviewTicket x2, login token), all in `manifest.json`. `bn` and `en` results are from the same run; the memo PDFs are the backend's own render.
- Browser check of the built replay (`vite preview`, which would have proxied `/api` to the live backend): home with both banners, `/demo-user`, sample, findings, "Why?", a cited section, suggested changes, duties, memo PDF fetched from `/replay/memo.bn.pdf`, Bangla and English, dark and light, `/docs/audit`; the page's resource list showed no `/api` request in any state. A first re-check failed because a normal build had overwritten `dist`; the replay was rebuilt and the check repeated.
- Decisions: ADR-0027 (a build mode, files are real responses with listed removals, the integrity test, every other call refused honestly, label on every screen, absolute social URLs from `VITE_SITE_URL`, `SITE_URL` or Vercel's host).
- Known gaps: `docs/known-gaps.md` (P11 static recorded replay). Main: one request only (sample, worker, Bangla output), no upload, compare, profile, admin, HR demo or HTML memo; the files are a snapshot of 19 Nov; results appear at once.
- Open questions for the team: the Vercel project name and the production URL (set `VITE_SITE_URL` if the address is custom); whether to also publish the same `dist` on Hugging Face Static.
- Next prerequisites: deploy on Vercel, open the live URL in a browser in both languages and themes, human acceptance check, Prompt R.

## Phase report - P11 static replay UX fix (20 Nov 2026)
- Summary: on the static recorded replay (`VITE_STATIC_REPLAY=1`) every control that needs a live server is now visibly disabled (`aria-disabled`, dimmed, still focusable, no destination on links) with a short inline note in bn and en (`replay.liveOnly`: "Needs a live server; this site is a recorded replay. Use 'Try a sample contract'."), and a click or Enter moves focus to the note instead of doing nothing. "Try a sample contract" leads the upload page as the one primary action. Frontend only; no prompt, rule, recording or report changed.
- Files created: `frontend/src/components/ui/{LiveOnly.tsx,liveOnlyProps.ts}`, tests `Header.replay.test.tsx`, `LandingPage.replay.test.tsx`, `ResultsView.replay.test.tsx`. Changed: `UploadPage.tsx` (file choice, drop zone, photos, text, employer side, Analyse), `Header.tsx` (Compare, Profile, Playbooks, Admin, Sign in), `LandingPage.tsx` (own contract, HR and admin demos, compare), `ResultsView.tsx` (compare), `StaticReplayBanner.tsx` (its sentence is where header links send focus), i18n bn/en (`replay.liveOnly`; `replay.explain` lost the sentence the notes now carry).
- Tests (red first): 31 replay tests across four files, incl. aria-disabled, dimming, note text in bn and en, focus on click, a refused drop, sample before and visually primary over Analyse, no live-only href left on the landing page. `UploadPage.replay.test.tsx` no longer asserts a natively disabled fieldset: the controls are `aria-disabled` instead, so keyboard and screen-reader users reach the note. Gates: lint, typecheck, 552 tests, build and `check:bundle` (initial JS 178.8 KB gzip of 200) green; the replay build's budgets also pass.
- Browser check on the built replay (`npm run build:replay`, `vite preview`): landing notes, upload page, sample, results, "Why?", suggested changes, duties, memo PDF (blob `application/pdf`, 204371 bytes), and a click on Analyse leaves focus on its note.
- Known gaps: "Share another contract" on the results page still links to `/app` (which now leads with the sample); the HR and admin demo pages, `/login` and the other live-only routes still show the earlier "not in the static replay" page when reached by URL. A review ticket link is not gated because the recording has no ticket.

## Phase report - P11 static replay header cleanup (20 Nov 2026)
- Summary: on the static recorded replay only (`VITE_STATIC_REPLAY=1`), Compare, Profile, Playbooks, Admin, Sign in and Sign out are no longer shown in the header (desktop row and mobile menu), nor the "Signed in as ..." line, nor the Compare buttons on the landing story and the results page. The two top banners are one: "Recorded replay of one sample contract, not a live server. Upload and accounts need the full version." (bn and en); the separate recorded-demo banner and the upload page's recorded-demo note are not shown on the replay, so nothing is said twice. The "recorded" label stays (this banner, the "Sample data (recorded)" badge on the result). "Try a sample contract" stays primary; "Share your own contract" and the HR and admin demos stay visibly disabled with their note. Live builds unchanged; no prompt, rule, recording or report touched.
- Files changed: `Header.tsx`, `StaticReplayBanner.tsx`, `RecordedBanner.tsx`, `LandingPage.tsx`, `ResultsView.tsx`, `UploadPage.tsx`, `liveOnlyProps.ts` (the banner-focus constant is gone with the disabled header links), i18n bn/en (`replay.label` shortened, `replay.explain` replaced by `replay.banner`), replay tests of the header, banner, landing, results and upload page (rewritten first; 12 red, then green).
- Gates: lint, typecheck, 554 tests, build and `check:bundle` green on the live and the replay build (initial JS 178.7 KB and 174.2 KB gzip of 200). Browser check of the built replay: home (one banner, header and mobile menu with Analyse, Documentation and the toggles only), sample, "Why?", suggested changes, duties, memo PDF (`application/pdf`, 204371 bytes), cold load and F5 on `/docs`, `/docs/evaluation`, `/docs/audit`, `/docs/prompts` and `/docs/known-gaps`: each renders, no alert, no failed request.
- Known gaps: `/login`, `/app/compare` and the other live-only routes still answer with the "not in the static replay" page if typed by URL; "Share another contract" on the result still links to `/app`.

## P10 follow-up - local PII model benchmark and syn-bn-03 fix (11 Dec 2026)
- Summary: `qwen2.5:7b-instruct` (production) and `qwen2.5:3b-instruct` compared on the 5 synthetic contracts and their gold lists (36 values), plus 7b with 2 and 4 chunks in flight. Generated report: `eval/reports/pii-model-benchmark.md` (.json), raw results and environment files in `eval/reports/runs/2026-12-11-pii-bench/`. No cloud call, no spend; production model, prompt and call timeout unchanged. `syn-bn-03` fail-closed bug reproduced with real 7b answers (test first) and fixed (ADR-0025 addendum). Local commits only: no push, no tag.
- Benchmark harness: `./gradlew benchPii` / `benchPiiReport`, `scripts/bench-pii-model.sh` (throwaway Ollama container per configuration, model volume read-only, cgroup memory, OOM, swap, power and thermal state recorded). `PiiBenchMetricsTest`, `PiiBenchReportTest`.
- Fix: `Redactor` no longer redacts a role word on its own as a name part of a person value; the whole value is still redacted. `ModelAnswerReplayTest` (5 contracts, real answers in `fixtures/pii-extract/`, goldens made before the change for the 4 other contracts), `BanglaRoleWordsFailClosedTest` (the test that pinned the old block was rewritten; added a surname that is also a role word, and an English name). `data/privacy/role-words.yaml` untouched (draft, `reviewed_by: null`).
- Result, honestly: on this sample the two models cannot be separated statistically (all intervals overlap; see the report). 3b left 2 of 36 gold values in the redacted text (an ORG in `syn-bn-02`, an ADDRESS in `syn-bn-03`) in all 3 passes; 7b left none. 7b hit the 30 s call timeout on this CPU-only Docker setup (fail closed, counts per configuration in the report), 3b did not.
- Known gaps: five synthetic contracts by one author; CPU-only Docker on a MacBook Air; the live cloud path for `syn-bn-03` was not rerun (no spend by instruction); the 7b answers differ between passes for some contracts even at temperature 0.
- Open questions for the team: whether to pursue a model change (needs an ADR, see the report summary in the session); review of `role-words.yaml` by a Bangla reader.

## P10 follow-up - 7b timeout task (11 Dec 2026)
- Summary: chunks in flight, the call timeout of the local PII role, a start-up warm-up with a readiness endpoint and keep-alive are settings or components now (ADR-0034). 7b stays; `pii-extract` v1, `docker-compose.yml` and `role-words.yaml` untouched. Local commits only: no push, no tag.
- Settings: `shromikai.privacy.local-model-parallelism` (1 to 8, default 2 by the owner's pre-registered rule), `shromikai.models.local-pii-timeout` (90 s, LOCAL_PII only, larger of it and the prompt's value), `shromikai.ollama.keep-alive` (`-1m`; the bare `-1` is rejected by Ollama, found against a live container). `LocalModelWarmup` (demo and prod, not fake-models or test), `GET /actuator/health/readiness`; `ReadinessEndpointIT` found the warm-up leaking into liveness, fixed.
- Measurement (this Mac, CPU only, AC power, Docker VM 8 CPUs and 11,429,847,040 B; not the Azure VM): `eval/reports/pii-timeout-followup.md`. 7b with 1 and with 2 in flight: 0 of 15 failed runs each, median 30,900 and 23,233 ms. First pass slow after warm-up in both; the slowest 2-in-flight call took 98 % of the timeout. REDACT is outside the hard timeout (found while computing the 60,000-character worst case, 46 chunks); options in the ADR, owner decision open.
- Tests: 1306 unit tests pass; integration 393 of 395 pass (two need the dev database, stopped).
- Open: owner choice for the input and REDACT limits (ADR-0034); a backend health check in the production compose file; first-request slowness after the warm-up.
- 15 Dec 2026 first-pass re-measurement (`eval/reports/pii-warmup-first-pass.md`): realistic warm-up chunk, 2 in flight, 120 s timeout, 0 of 15 failed. First pass median 52.5 s against 15.4 s later (3.4 ×); no improvement over the tiny warm-up (2.7 ×). Not a clean comparison: Docker VM 7.7 GiB instead of 10.6 GiB, container swap and VM paging, warm-up 99 s. Local commits only; no push, no tag.
- 15 Dec 2026 repeat with an 11.6 GiB Docker VM, AC power (`eval/reports/pii-warmup-first-pass-repeat.md`): 0 of 15 failed, no swap in the container or the VM, warm-up 55.6 s. First pass 51.9 s against 23.5 s later (2.2 ×); the realistic warm-up chunk did not speed up the first pass (tiny text: 49.0 s). Untested guess: second parallel slot not warmed. Local commits only; no push, no tag.

## Known gap recorded before the final (25 Dec 2026)

- **2 of 403 integration tests fail without the local dev database and corpus:** `CitationReplayGuardIT` (the 72 citation cases replay unchanged) and `HeldoutSetsFreezeIT`. Both start the application with profile `dev` against `localhost:5432`.
- **Checked on 25 Dec:** with the dev database running, both pass. On a clean clone without `.env` and without the database, exactly these two fail; the other 401 integration tests pass, and the 1457 unit tests pass on macOS and in a Linux container.
- **CI:** the backend job fails on `p11/mac-live` and `p12/final-merge`; the job logs were not read (no GitHub sign-in), so the cause in CI is inferred from the clean-clone run. The backend job on `main` has been red since 3 Dec (commit `ad7af6f`), before these two tests existed there.
- **`HeldoutSetsFreezeIT` proves little today:** its input file is absent, so it returns as soon as the application has started.
- **Not fixed now, on the owner's decision:** a fix with a committed corpus fixture would add more statute text to the public repository and is too large a change the day before the final. The tests are unchanged (R-08).
