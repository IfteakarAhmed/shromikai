# ADR-0031: Gemini free tier as the cross-family verifier, for synthetic data only

| Field | Value |
| --- | --- |
| Status | Proposed (code and tests done; live results pending, see Verification) |
| Date | 2026-12-10 |
| Deciders | Project owner (approved the plan on 2026-12-10), Claude (author) |
| Related | ADR-0005 (model routing), ADR-0018 (Gemini verifier dropped; superseded in part by this ADR), AGENTS.md R-01, R-03, R-07, R-12 and §9 items 1, 3 and 5; PRD FR-44; architecture §7.6; evaluation M-04, M-05, M-31 |

## Context

ADR-0018 dropped the Gemini verifier because `generateContent` answered HTTP 404 and 403 for the
team's key, and the 2.5 models were closed to new users. Every verified citation was therefore
`SAME_FAMILY`: the support check (check c) was a second Claude prompt, so its mistakes can correlate
with the risk agent's. On 2026-12-10 a one-time `ListModels` call with the team's key listed several
Flash-class models that support `generateContent` (the `gemini-3.x` families among them).
`ListModels` shows neither quota nor whether a model answers for this key, which is what ADR-0018's
404s were about, so a model is only known to work after one real call.

The key belongs to a free-tier (unpaid) account. Google's Gemini API additional terms (effective
2026-03-23) say that for unpaid use Google uses submitted content and the generated responses to
provide, improve and develop its products and machine-learning technologies, and that human
reviewers may read, annotate and process API input and output. For a paid account (a Cloud project
with an active billing account) Google does not use prompts or responses to improve its products and
logs them only to detect violations of its prohibited-use policy. The free tier also has low request
limits (requests per minute and per day, applied per project; daily quotas reset at midnight Pacific
time).

## Decision

1. **Gemini serves the support check when a model is configured.** `GEMINI_MODEL` (env var, under
   `shromikai.models.verifier`) names it; no model ID is hardcoded. A result checked by Gemini
   carries `verifierIndependence = DIFFERENT_FAMILY` (wire value unchanged; the UI and the docs say
   "cross-family"). `GEMINI_MODEL` stays empty by default, so nothing changes until an operator
   sets it. The judge model has its own variable, `GEMINI_JUDGE_MODEL`, so enabling the verifier
   does not also route `explanation-judge` to Gemini.
2. **The free tier is accepted only for synthetic demo and evaluation contracts.** Real user data
   needs the paid tier. `shromikai.gemini.data-policy` (`GEMINI_DATA_POLICY`, default `FREE_TIER`)
   states which terms apply to the configured key; it is the operator's declaration, not something
   the code can verify. The `prod` profile refuses to start when a Gemini model is configured and
   the policy is not `PAID` (`StartupGuards`).
3. **What Google receives is unchanged by this ADR and stays within R-03.** Only the redacted claim,
   the quote and the public statute text go to the verifier (`VerifierInputTest`); the egress guard
   in the Gemini adapter blocks any payload with a detected or known PII value (`PRIVACY_BLOCK`
   audit event, `GeminiEgressGuardIT`); an egress block stops the analysis and is not turned into a
   Claude fallback. Even so, on the free tier that redacted text is used by Google, which is why
   decision 2 limits it to synthetic data.
4. **The UI says so.** The analysis result provenance carries `verifierDataPolicy` (`FREE_TIER`,
   `PAID` or `NOT_APPLICABLE`; an optional field, so earlier recordings stay valid). When it is
   `FREE_TIER` the result view and the "Why?" sheet show a notice in Bangla and English near the
   verification step. The "Why?" sheet names the model that served each citation and whether the
   check was cross-family or same-family.
5. **Free-tier resilience.** The adapter takes a slot from a client-side pacer before every HTTP
   request (limits `shromikai.gemini.requests-per-minute`, default 5, and `requests-per-day`, default
   100: conservative defaults, set from the model's real limits). A short wait for a free minute slot
   is accepted (`max-pacing-wait`, 10 s); a longer one, the daily limit or a cool-down is a
   rejection that sends nothing. On HTTP 408, 429, 5xx and connection errors the adapter makes the
   standard two retries (500 ms, then 1 s). A 429 that survives them starts a cool-down for the
   delay Google named (`Retry-After` or `RetryInfo.retryDelay`), or 60 s, during which Gemini is not
   called.
6. **Fallback and failure semantics.** When Gemini cannot give a verdict (error status after the
   retries, rejection by the pacer, timeout, refusal, or output that is still invalid after the
   gateway's one repair) `SupportVerifier` asks the separate Claude prompt `verify-support-claude`
   (`SAME_FAMILY`). If that fails too, the result is `UNAVAILABLE`, which the decision table maps to
   `UNCERTAIN` with reason `VERIFIER_UNAVAILABLE`. A 429 can never become a `VERIFIED`. Output that
   is invalid from Claude alone (no Gemini configured) keeps its earlier rule (counts as
   `UNRELATED`); after a failed Gemini attempt it is `UNCERTAIN`, because both verifiers failed.
   The per-citation verification result records the model that served it (`modelId`) and its
   independence. `shromikai.gemini.claude-fallback-enabled` (default `true`) is switched off only for
   a Gemini-only evaluation run, so that a Gemini failure leaves the finding `UNCERTAIN` and no
   Anthropic call is possible.
7. **Thinking tokens.** Gemini 3 models think by default and the thinking tokens count against
   `maxOutputTokens`. For models other than 2.5 the adapter adds `thinking-headroom-tokens` (default
   1024) to the output limit, so a short verdict is not cut off; the answer itself stays bounded by
   the schema. The `thinkingLevel` is configuration (`GEMINI_THINKING_LEVEL`, empty by default). Note
   for the record: the pages of Google's current documentation read on 2026-12-10 describe the
   Interactions API; they did not document these `generateContent` fields, so the headroom and the
   level are confirmed only by the live smoke call.
8. **Accounting.** Free-tier calls cost US$0 and are recorded in their own ledger
   (`.live-spend/gemini-free-ledger.json`: call count, requests, tokens, outcome). The dollar ledger
   (`LiveSpendLedger`, US$3.30 cap, eval cap US$1.45) is never written for them. A refused call
   keeps a content-free diagnostic (HTTP status, `error.status`, quota ID and metric, the limit,
   the model, the retry delay; never Google's message text). Each entry carries a fingerprint of the
   key (the first 8 hex characters of the SHA-256 of the whole key, never the key), and only entries
   of the current key count against the daily limit, because the quota belongs to the key's
   project; the evaluation's `incomplete.json` records the same fingerprint, so a resume with
   another key is not blocked by the old key's reset time.

## Consequences

- Cross-family verification becomes possible, and measurable, without Anthropic spend. A running
  system keeps working when Gemini is down or rate-limited, with a visible loss of independence
  (`MIXED` or `SAME_FAMILY` in the provenance, and the existing `verifier-same-family` warning).
- On the free tier the daily limit caps how many analyses can be verified by Gemini; the rest fall
  back to Claude or become `UNCERTAIN`. That is a deliberate choice over silently waiting.
- A new data flow exists in the free-tier configuration (redacted claims to Google, which may train
  on them). It is acceptable only under decision 2; the notice and the `prod` guard exist so that it
  is not forgotten. Operators must declare the policy truthfully.
- `verifierDataPolicy` is an additive API field (`api.md` §5.12, OpenAPI snapshot updated).
- ADR-0018 stays accepted for the period when no Gemini model works; its decision 1 (Claude as the
  verifier) remains the behaviour whenever `GEMINI_MODEL` is empty.

## Alternatives

- **Pay for Gemini now.** Removes the data concern but costs money the team does not have to spare;
  kept as the required step for real user data.
- **Another cloud family (OpenAI or others).** A new adapter, a new key, a new row in the data-flow
  tables; not needed while a Gemini model answers.
- **A local model as verifier.** Weaker, and the local model is already too slow on the development
  machine (architecture §18.6 C39).
- **Wait indefinitely on 429.** Hides latency and starves the analysis deadline; a fallback or an
  `UNCERTAIN` is more honest.

## Verification

- Unit and WireMock tests: `GeminiPacerTest`, `GeminiChatAdapterIT` (200, 404, 403, 429 with and
  without recovery, cool-down, `RetryInfo`, thinking), `SupportCheckContractTest` (fallback on every
  failure kind, `UNCERTAIN` when both fail, Claude switched off), `GeminiEgressGuardIT`
  (`PRIVACY_BLOCK`), `StartupGuardsTest`, `AnalysisResultsTest`, `WhySheet.test.tsx`.
- Live, free tier, opt-in: `GeminiFreeTierSmokeIT` (`-PliveOk=gemini-smoke`, at most three HTTP
  requests). Run on 2026-12-10 with the fictional statute sentence: `gemini-3.7-flash` did not
  answer within the prompt's 15 s timeout (one request, `gemini-timeout`); `gemini-3.6-flash`
  answered in 3.4 s with a schema-valid `SUPPORTS` verdict (578 input tokens, 359 output tokens
  including thinking, finish reason `STOP`). The thinking tokens alone exceed the prompt's 250-token
  output cap, which is why decision 7's headroom is needed. This is a smoke check, not an
  evaluation.
- 72-case verifier evaluation, after the owner's approval (2026-12-10, `gemini-3.6-flash`, Claude
  fallback off, Anthropic key blank, free-tier ledger only; step `citations-gemini`, run folder
  `eval/reports/runs/2026-12-10-p10b-gemini`; no threshold or prompt tuned). The plan was 42 model
  calls (the cases that reach the support check). **It ran in two parts on two keys.** The first key
  scored 51 cases (21 answered calls) and stopped on HTTP 429 at its 22nd call with the pacer at 5
  requests per minute; its 429 body was not logged, so the quota that was hit is unknown (the
  diagnostics of decision 8 were added afterwards). The owner then replaced the key with another
  team member's (a fresh project); the ledger and the resume guard now record a key fingerprint, so
  a new key counts from zero. The run resumed at 3 requests per minute: 21 calls, no 429. The 51
  cases of part one come from recordings made with the first key, the other 21 from the second key;
  the model and the prompts are the same.
  Result: M-05 0.750 (15 of 20), M-31 precision 1.000 (15 of 15) and recall 0.750 (15 of 20),
  fabricated citations not VERIFIED 52 of 52, next to Haiku 0.800 (16 of 20), 1.000 (16 of 16),
  0.800 and 52 of 52. One valid control was UNCERTAIN because the call failed
  (`gemini-max-tokens`); mean latency 3652 ms per call (41 calls; 3167 ms on the first key, 4162
  ms on the second). Both verifiers are below the 0.90 target on valid controls. Cross-family
  verification is measured, but it is **not** claimed for any recorded or demo result, which remain
  same-family until an operator enables `GEMINI_MODEL` and a result is recorded with it.
