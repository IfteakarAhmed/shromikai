# ADR-0020: P7 decisions: obligations cap, new dependencies, memo caps, TTL and sync window

| Field | Value |
| --- | --- |
| Status | Accepted |
| Date | 2026-11-16 |
| Deciders | Backend/Data Engineer (TODO: name), Khandokar Ifteakar Ahmed (team lead) |
| Related | ADR-0005, ADR-0006, ADR-0016, ADR-0019; rules R-02, R-04, R-05; PRD FR-51 to FR-63; architecture §5.3 |

## Context

P7 adds the obligations checklist, the memo, the redline diff, PDF rendering and the public API.
Several choices differ from the plan in architecture §5.3 or add a dependency (AGENTS.md §9 items 1
and 5), so they are recorded here as they are made. Everything below was decided and tested offline;
no live call was made and no number below is a measurement of a live answer.

## Decision

1. **Obligations output cap is 3,500 tokens, not 1,500 (architecture §5.3).** The checklist is
   bounded in the schema to 6 items, each with an obligation of at most 100 characters, a trigger of
   at most 60, at most 3 clause IDs and at most one citation (quote at most 100, claim at most 80).
   `PromptAnswerBoundAuditTest` builds the largest valid answer (six Bangla-heavy items); it is
   about 2,600 tokens at the measured rates, so 1,500 would cut it and 3,500 leaves the 15% margin.
   The call runs beside the risk batches (off the critical path), timeout 40 s on Haiku. The
   §5.3 estimate of 12 s for it was a planning number for a smaller answer. If a live run shows
   answers far below the bound, lower the caps in a new version.
2. **New runtime dependency `io.github.java-diff-utils:java-diff-utils` 4.15** for the word-level
   redline (FR-52). Pure Java, no transitive dependencies, Apache-2.0. Tokens are Unicode letter
   runs with combining marks (a Bangla word stays whole) or single punctuation characters.
3. **A daily spend table** `daily_spend` (one row per Dhaka day, micro-US-dollars, no other data)
   backs the daily cap (FR-62). It is shared by all backend instances; a failed analysis adds its
   cost too. This changes what is stored (§9 item 3): money per day, no contract data.
4. **Obligations failure is not fatal.** A model failure leaves the checklist out with warning
   `obligations-unavailable`; an egress block or a spent budget still ends the job (R-03).
5. **Memo narrative caps.** `memo-bn` and `memo-en` v1 are bounded in the schema (summary at most
   600 characters, at most 5 steps of at most 140) with `max_output_tokens` 2,000 on Sonnet, effort
   low, timeout 40 s. The audit's largest answer (Bangla) fits with the 15% margin. Architecture
   §5.3 gave no cap for them.
6. **`baseline` v1 cap is 4,000 tokens.** At most 4 findings and 2 citations each, short texts. The
   audit first failed at a 3,500 cap (worst case 3,009 against 2,975 allowed), so the cap was
   raised before any live call; this is the audit doing its job (ADR-0019).
7. **The memo narrative is not fatal.** If `memo-*` cannot answer (invalid output, refusal,
   outage), the memo uses a fixed summary and fixed next steps built from counts only, and the
   result carries warning `memo-narrative-unavailable`. Architecture §5.5 listed these failures as
   stopping the job; stopping after the analysis was paid for helps nobody. Egress blocks and a
   spent budget still stop it.
8. **Memo module takes its own input records** (`MemoInput`), so it does not depend on `analysis`
   (AGENTS.md §4 matrix is unchanged). The composer refuses a finding that carries citation IDs
   without being `VERIFIED`.
9. **The 30 minutes run from completion (FR-54).** `JobStore` expired jobs 30 minutes after
   creation (P5 behaviour); a long analysis therefore lost up to 150 s of its life. Expiry is now
   30 minutes after `completedAt`, or after creation for a job that never completes (bounded by the
   150 s hard timeout). `JobStoreTest` and `AnalysisResultsTest` (controllable clock) cover 29 and
   31 minutes. The store also keeps `id → owner key` of expired or deleted jobs (at most 10,000,
   no contract data) so the owner gets `410 analysis-expired` and every other subject `404`.
10. **The envelope key is derived when none is set.** `shromikai.memo.envelope-key` (env
    `ENVELOPE_KEY`) is used if present; otherwise the key is HMAC-SHA256(JWT secret,
    "shromikai-envelope-key-v1"), so a deployment needs no extra secret. The MAC covers the RFC 8785
    canonical payload, the key ID and the expiry. Numbers are canonicalised as shortest plain
    decimals, which equals the RFC form for the integers and values like 0.8 the result holds; a
    payload with exponent-form doubles is not supported (documented limit).
11. **New container: Gotenberg 8.21.1** (`gotenberg/gotenberg`, pinned tag) renders the memo PDF
    from the HTML of `MemoHtmlRenderer` (FR-55, ADR-0001). It is started with JavaScript off and a
    deny-list that blocks every URL except `data:` and the render's own page under `file:///tmp/` (without that exception Chromium cannot open the page it was given, found in P9 when the PDF was first rendered through the compose service), keeps its work on `tmpfs`, and only the backend
    reaches it (port bound to 127.0.0.1 in development, internal network in production). The memo
    HTML has no script, link, font or image URL; `MemoTemplateTest` proves it. `MemoPdfIT` (tag
    `slow`, Testcontainers, the same image) checks that 20 Bangla conjunct words are extractable,
    that a Bengali font is embedded and that the raster differs from a Chromium screenshot of the
    same HTML by at most 1% of the pixels. The test does not prove the PDF looks right on a
    phone; it proves the server's shaping matches Chromium's on one layout.
12. **Playbooks follow architecture §11.** V7 (not yet applied anywhere outside local test
    databases, so edited in place before first release) creates `playbook` and `playbook_rule`
    (version, side, `archived_at`), not a JSON column. A playbook rule has the semantics of a legal
    rule (`RuleEngine` is reused per rule on the clauses of the rule's type) but its deviation is a
    `PLAYBOOK` finding with `verificationStatus` `POLICY_ONLY`, no citation, no verifier call, no
    counter-offer and no review item; ids continue after the legal findings, and the memo labels it
    "Company policy (not law)". **Not done:** a `statuteSectionKey` on a playbook rule is stored but
    not turned into a verified citation (architecture §9 allows it); the API accepts and returns it.
13. **The daily cap answers `capacity-exhausted` (503), not `budget-exceeded`.** api.md §7 reserves
    `capacity-exhausted` for the daily cost cap and `budget-exceeded` for the per-analysis cap. The
    first draft of `DailyBudget` used the wrong code; fixed with its tests.
14. **FR-58 window: wait 45 s, then `202`.** The stage budgets add up to 84 s (p95 target 85 s), so
    a 60 s synchronous window could not hold for most analyses. `POST /api/v1/analyses` with JSON
    text of at most 8,000 characters starts the analysis in the background and waits at most
    `shromikai.analysis.sync-wait` (45 s). If the analysis ended it answers `200` with the result
    (or the problem of a failure); otherwise `202` with the job ID and the SSE URL, and the work
    continues. Multipart and longer text are always `202`. The 60 s of the PRD is therefore
    shortened to 45 s; this is in `docs/spec/api.md` §3 with this change.
15. **SSE derives its events from the in-memory trace.** Events are numbered by position in
    `AnalysisEvents` (one `stage` event with state `COMPLETED` per finished step, then `warning`s,
    then `completed` or `failed`), so a reconnect with `Last-Event-ID: n` replays n+1 onward with
    the same IDs. **Not done:** `STARTED` and `SKIPPED` states (only `COMPLETED` is sent); the
    stream polls the job every 100 ms rather than being pushed to.
16. **Concurrency limits (NFR-20).** Guests: 1 per device (`GuestQuotaService`). Organisation
    members: 5 per organisation. A signed-in user without an organisation: 2 (a choice of this
    phase; the PRD names only guest and organisation). All answer `429 concurrency-limit`.
17. **`Idempotency-Key`** is held in memory for 30 minutes (Caffeine, at most 10,000 entries) as
    subject, key, a body hash and the analysis ID; it does not survive a restart and is not shared
    between instances (single-instance deployment, architecture §16).
