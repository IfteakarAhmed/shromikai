# ADR-0034: Local PII extractor: chunks in flight, call timeout, warm-up and readiness

| Field | Value |
| --- | --- |
| Status | **Accepted** by the project owner (15 Dec 2026), with the measured numbers as they stand. The decisions (items 1 to 7) were taken by the owner on 11 Dec 2026. |
| Date | 2026-12-11 |
| Deciders | Project owner (the pre-registered rule; the 120 s timeout, the 5,000-character limit, the realistic warm-up chunk), Claude (author) |
| Related | ADR-0003, ADR-0014, ADR-0025; rules R-03, R-05, R-07; FR-04, FR-29, FR-31; `eval/reports/pii-model-benchmark.md`, `eval/reports/pii-timeout-followup.md`, `docs/health-checks.md` |

## Context

The local PII model (`qwen2.5:7b-instruct`, unchanged) runs on Ollama, CPU only in every measurement
here (a MacBook Air, Docker VM with 8 CPUs and 10.6 GiB). The benchmark of 11 Dec 2026 showed:

- a cold load of 80 to 145 s against a call timeout of 30 s: the first request after a start fails
  closed;
- four chunks in flight (the old constant) failed 5 of 15 contract runs, two in flight 4 of 15 and
  one at a time 1 of 15, all at the 30 s timeout;
- a single chunk call can take more than 30 s even with the model loaded.

Nothing leaked in any failure: a chunk that fails twice stops the analysis before any cloud call
(R-03). The cost is availability.

## Decision

1. **Chunks in flight are a setting**: `shromikai.privacy.local-model-parallelism`, 1 to 8,
   **default 2**. The default follows the rule the owner fixed before the measurement: choose 2 only
   if it has no more failed runs than 1 and a lower median, else 1. Result in
   `eval/reports/pii-timeout-followup.md`: 0 failed runs of 15 for both, median 23,233 ms for 2
   against 30,900 ms for 1 (n = 15 each).
2. **The call timeout of the `LOCAL_PII` role is a setting**: `shromikai.models.local-pii-timeout`,
   **default 120 s** (it was 90 s in the first version of this ADR and in the follow-up run). The
   owner raised it because one 2-in-flight call took 88.6 s, 98 % of 90 s: with 120 s that call
   would have used 74 % of the timeout, a margin of about 31 s. The effective timeout is the larger
   of it and the prompt's `timeout_seconds`, and only for that role (option A). `pii-extract` v1 is
   unchanged (R-05: no new version, `LOCK` untouched); the front-matter value becomes a floor, which
   `docs/prompts/pii-extract.md` says. Fail-closed is unchanged: a timeout is a failed call, one
   retry, then `local-model-unavailable`; a chunk that fails twice therefore costs up to 2 × 120 s =
   240 s before the analysis stops. The 120 s value has no measurement of its own: the follow-up run
   used 90 s, and no call took longer than 89 s.
3. **Start-up warm-up** (`LocalModelWarmup`, profiles `demo` and `prod`, never `fake-models` or
   `test`): when the application is ready it sends one `pii-extract` request and one bge-m3
   request, retrying a failed one (12 attempts, 10 s apart). The first version sent a tiny text
   ("warm-up") and the first pass after it was still about twice as slow as the third (median 46.0 s
   and 49.0 s against 22.4 s and 20.8 s). **The warm-up now sends a realistic chunk**: 1,306
   characters of fully synthetic Bangla employment-contract wording (generic duties; no names, no
   numbers, no statute, no legal limit, nothing from a real contract) stored as
   `backend/src/main/resources/warmup/pii-extract-chunk-bn.txt`, which is one chunk of the real
   chunker. `WarmupChunkTest` checks its size, that the deterministic PII detector finds nothing in
   it, that it has no digits, and that the chat warm-up sends exactly it. Readiness semantics are
   unchanged. **Measured effect on the first pass: none.** Two runs with the realistic chunk (2 in flight,
   120 s timeout, 3 passes over the 5 contracts, 0 of 15 failed runs each, no OOM, no container swap
   in the second): the first run (`eval/reports/pii-warmup-first-pass.md`) had a 7.7 GiB Docker VM
   with container swap and VM paging and is not a clean comparison (first pass 52.5 s against 15.4 s
   later, warm-up 99 s). The **repeat with an 11.6 GiB VM** (`eval/reports/pii-warmup-first-pass-repeat.md`,
   no swap in the container or the VM, AC power, warm-up 55.6 s) gave a first-pass median of **51.9 s
   against 23.5 s** for the later passes (2.2 ×), and the slowest call was 78 s, 65 % of the 120 s
   timeout. The tiny warm-up gave 49.0 s against 18.4 s (2.7 ×) in the earlier 10.6 GiB run. The
   first pass is therefore not faster with the realistic chunk (51.9 s against 49.0 s; n = 5 each,
   run-to-run noise about ±30 %); the lower ratio comes from slower later passes (host swap grew from
   1.6 to 4.0 GB during the repeat). Not fixed. Untested idea, **not planned** (the owner
   decided on 15 Dec 2026 to run no more warm-up experiments): the single warm-up request may not
   exercise the second parallel slot of Ollama (`OLLAMA_NUM_PARALLEL=2`); two simultaneous warm-up
   requests would test it. The realistic chunk stays as committed. Because the first real request
   can still be slow, `docs/runbook.md` tells whoever judges the system to run one full analysis
   first.
4. **Readiness**: the indicator `localModelWarmup` is the only member besides `readinessState` of the
   readiness group, `GET /actuator/health/readiness` (`503` until both models answered). It is kept
   out of the liveness group `/actuator/health`; `ReadinessEndpointIT` found that it had leaked
   into it, which would have made a platform restart the application while the models load.
   URL and a compose snippet: `docs/health-checks.md`.
5. **Models stay loaded**: both Ollama adapters send `keep_alive: "-1m"`
   (`shromikai.ollama.keep-alive`). Ollama 0.40.16 rejects the bare `"-1"` with HTTP 400 ("missing
   unit in duration"); `"-1m"` was checked against a live container (expiry in the year 2319), and
   `OllamaKeepAliveTest` pins the string.

6. **Input limit for demo and prod (option 1 of the owner's choice)**:
   `shromikai.intake.max-text-characters`, default 60,000 (today's limit, unchanged in `dev`,
   `test` and the default profile), **5,000 in `demo` and `prod`**, the size the evaluation contracts
   cover (the five synthetic contracts have 1,328 to 2,002 characters). The check is in
   `IntakeService` and counts Unicode code points after NFC normalisation, for pasted text, a text
   file, and the text read from a PDF or images. A longer text is refused with the new problem type
   **`text-too-long`** (`422`, api.md §7, bn and en titles), whose document carries `maxCharacters`
   and `characters` (also in the final `failed` event of the progress stream), so a client can
   explain the reason with the real numbers. The frontend shows `problems.text-too-long` (bn and en)
   with those numbers and says the limit comes from this server's own hardware; no other frontend
   change, and the client-side check of 60,000 characters in `upload.ts` stays as it is. A text
   within the API's own maximum (60,000) but over the configured limit is refused; for a PDF or
   images it is refused after reading; a text over 60,000 is still refused with the old
   `validation-failed`. 5,000 characters are 4 chunks: about 49 s at the median and 177 s at the
   maximum measured chunk time with 2 in flight (generated table in the report).
7. **Not decided: option 2 (per-chunk progress events and a REDACT deadline)** is kept as a possible
   follow-up in `docs/known-gaps.md`. Until it is built REDACT has no overall deadline (the 150 s
   hard timeout starts after it), which the 5,000-character limit bounds but does not remove: four
   chunks that each fail twice would take 4 × 240 s / 2 in flight = 480 s before the analysis stops.

No change to the model, the prompt files, `docker-compose.yml` (its `OLLAMA_NUM_PARALLEL=4` and
`OLLAMA_KEEP_ALIVE=30m` are untouched; the setting above sends the keep-alive per request) or
`role-words.yaml`.

## Measured results (this Mac, CPU only; not the Azure VM)

From `eval/reports/pii-timeout-followup.md`, generated by `./gradlew benchPiiReport`, 3 passes over
the 5 synthetic contracts, power on AC, Docker VM 8 CPUs and 11,429,847,040 B:

| Configuration | Median / max ms per contract | Failed runs | Peak RAM (kernel / anon) |
| --- | --- | --- | --- |
| before: 7b, 1 in flight, 30 s timeout, no warm-up class | 22,839 / 45,352 | 1 of 15 | 9,044 / 5,829 MiB |
| 7b, 1 in flight, 90 s timeout, warm-up, keep-alive | 30,900 / 71,496 | 0 of 15 | 10,170 / 7,031 MiB |
| 7b, 2 in flight, same | 23,233 / 88,624 | 0 of 15 | 7,681 / 7,030 MiB |

Caveats, all from the same report:

- **The first pass is slow in both new runs even after the warm-up** (median 46.0 s and 49.0 s in
  pass 1, against 22.4 s and 20.8 s in pass 3). The warm-up uses a tiny text and does not fully
  prepare the model for a full-size request. The medians above include that first pass.
- **`7b-p1` is slower than the earlier `7b-seq`** (30.9 s against 22.8 s) with the same settings
  except the timeout and the loaded bge-m3, and the host swap grew by about 1.7 GiB during it. That
  run-to-run spread is as large as the difference between 1 and 2 in flight, so the rule's result
  is real but not a strong one.
- **The slowest successful call of the 2-in-flight run took 89 s, 98 % of the 90 s timeout**
  (68 % for one in flight). A slower host would fail closed more often with 2 in flight. Setting
  `local-model-parallelism` to 1 is one value; The owner kept the default 2 (the pre-registered rule); the 120 s timeout is the answer to this tail.
- No container was OOM-killed or swapped; host swap grew during the runs (see the report).
- The model answers differed between passes for 2 of 5 contracts at 2 in flight, none at 1.
  Recall was the same in every pass of both runs (36 of 36 end to end).

## The worst case for long inputs (decided: item 6)

The intake accepted text of up to 60,000 characters; the real chunker cuts it into **46 chunks**.
**REDACT is not bounded by the 150 s hard timeout**: the deadline is created when the pipeline starts
(`AnalysisPipeline`), after INTAKE, REDACT and CLASSIFY (`AnalysisService.execute`), and no step
timeout is applied to REDACT (the key `redact` of `step-timeouts` is read only inside the pipeline).
Only the per-call timeout and the number of chunks limit it. The architecture's planning budget for
REDACT is 6 s; the other stages' planning budgets sum to about 86 s (§5.3). Estimated REDACT time
(generated table in `eval/reports/pii-timeout-followup.md`; waves × measured per-chunk time, median
and maximum; measured with the 90 s timeout):

| Input (characters) | Chunks | 1 in flight | 2 in flight |
| --- | --- | --- | --- |
| 2,000 | 2 | 41 s (119 s) | 25 s (89 s) |
| 5,000 | 4 | 82 s (238 s) | 49 s (177 s) |
| 10,000 | 8 | 163 s (476 s) | 99 s (354 s) |
| 15,000 | 12 | 245 s (714 s) | 148 s (532 s) |
| 20,000 | 16 | 327 s (952 s) | 198 s (709 s) |
| 30,000 | 23 | 469 s (1,368 s) | 297 s (1,063 s) |
| 60,000 | 46 | 939 s (2,737 s) | 569 s (2,038 s) |

The estimates come from nine full-size calls per configuration and are not a measurement of a long
run. A job is kept in memory for a limited time (30 minutes), and the synchronous API returns after
`sync-wait` (45 s) with a job to poll. The owner was offered three options (a lower input limit, a
REDACT deadline with progress events, both) and **chose option 1**, with the limit at 5,000
characters; the trade-offs that were put to the owner:

| Option | What changes | Good | Bad |
| --- | --- | --- | --- |
| **1. Lower input limit in demo and prod (chosen)** | A setting for the maximum text length and the `text-too-long` problem | Smallest change; predictable wait; no new API or UI | Long contracts are refused; the maximum case is still long (177 s at 5,000 characters); the limit is tuned to this hardware |
| 2. A REDACT deadline plus chunk progress events (not chosen; follow-up in known-gaps) | A step timeout for REDACT that fails closed; "chunk i of n" events in the job's SSE and polling data; bn and en strings; frontend | Long contracts are still analysed; the user sees movement | More code across analysis, API and frontend; long waits; the deadline has to scale with the chunk count |
| 3. Both | | Bounded and visible | Both costs |

A larger `hard-timeout` alone does **not** help: it does not apply to REDACT. The real fix for time
is faster inference (more cores or a GPU); the Azure VM's per-chunk time is not measured and must not
be inferred from this Mac.

## Consequences

- Availability on CPU-only hosts improves (no failed run at 90 s in the follow-up run; 1 of 15 at
  30 s before), at the price of a longer wait before a failure becomes visible: a failing chunk can
  take 2 × 120 s = 240 s.
- Demo and prod refuse contracts over 5,000 characters (about two to three pages of text); a user
  with a longer contract has to send the relevant clauses. `dev` and `test` keep 60,000.
- **Tail risk of 2 chunks in flight stays** (the owner kept the default 2): the slowest call took
  98 % of the 90 s timeout in the follow-up run; 120 s gives a margin, but a slower host can still
  fail closed more often, and one value (`local-model-parallelism: 1`) reverts it.
- Readiness and liveness are separate; a deployment must probe readiness for start-up order and
  liveness for restarts (`docs/health-checks.md`).
- Memory: 7b and bge-m3 both stay loaded (kernel peak 7.7 to 10.2 GiB in the runs, anonymous peak
  7.0 GiB). A host needs about 11 GiB for Ollama alone, which is not measured on any other host.
- The architecture's REDACT planning budget (6 s) is wrong for CPU-only hosts; the spec says so.

## Alternatives

- **A new `pii-extract` v2 with `timeout_seconds: 90`** (option B of the plan): new file, `LOCK`
  update, mirror, `promptLint` and a dev-split report (DoD item 6) for a change that is not about the
  prompt. Rejected for now.
- **Keep one chunk at a time**: the safer value if the 2-in-flight tail (98 % of the timeout) is a
  worry; one setting away.
- **Change `OLLAMA_NUM_PARALLEL` or `OLLAMA_KEEP_ALIVE` in `docker-compose.yml`**: not requested;
  the per-request keep-alive makes the second one unnecessary.

## Verification

`LocalEntityExtractorParallelismTest`, `LocalModelSettingsTest`, `LocalPiiTimeoutTest` (other roles
untouched, fail-closed kept), `LocalModelWarmupTest` (no readiness before, readiness after, retry, no
repeat of a model that answered, never ready when the model never answers, no failure text in the
details, profiles), `ReadinessConfigTest`, `ReadinessEndpointIT` (503 then 200 over HTTP, liveness
stays 200), `OllamaKeepAliveTest`, `PiiBenchReportTest`; the measurement
`eval/reports/pii-timeout-followup.md` with its raw results in
`eval/reports/runs/2026-12-11-pii-timeout/`. Two integration tests that need the development
database could not run (database stopped).
