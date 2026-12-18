# ADR-0037: Live deployment on the owner's MacBook: runtime of the local model, recorded mode and the restart risk

| Field | Value |
| --- | --- |
| Status | **Proposed.** The owner accepted the runtime on 17 Dec 2026 with conditions, and sets this ADR to **Accepted** only after the 24 Dec soak confirms it (runbook, "Soak, 24 Dec"). The runtime follows the rule the owner fixed before the measurement, applied to a re-measurement the owner asked for after seeing the first result (post-hoc, stated below). |
| Date | 2026-12-17 |
| Deciders | Project owner (plan v3, the pre-registered rule, the re-measurement with a lowered Docker Desktop memory, the 4 GiB value), Claude (author) |
| Related | ADR-0003, ADR-0026, ADR-0027, ADR-0034; rules R-02, R-03, R-07, R-12; FR-85; `eval/reports/pii-native-vs-docker.md`, `eval/reports/stack-memory-recorded.json` |

## Context

The system is shown to the judges of the AI Builders Congress on 26 Dec 2026. It runs on the
owner's MacBook (Apple silicon, 16 GB), reached through Tailscale Funnel behind an nginx edge, with
the already submitted Vercel URL as the only front door (plan v3). The local PII model
(`qwen2.5:7b-instruct`) and bge-m3 can run in a Docker container (CPU only on a Mac) or in a native
Ollama (Metal GPU). The owner fixed a rule before measuring: choose native only if it has no more
failed runs, a lower median, a lower first-pass median, complete end-to-end recall and no more host
swap growth than Docker, on the same five synthetic contracts, three passes, two chunks in flight.

## (a) Decision: the runtime is native Ollama, chosen post-hoc

| Run | Docker Desktop VM | Failed | Median ms | First-pass median ms | End-to-end recall | Host swap before / after / settled |
| --- | --- | --- | --- | --- | --- | --- |
| `docker-7b` | 11.6 GiB | 0 of 15 | 16,933 | 45,889 | 36/36 | 562 / 2,997 MiB |
| `native-7b` (**first result**) | 11.6 GiB, left allocated | 0 of 15 | 14,472 | 19,996 | 36/36 | 3,395 / 9,698 MiB |
| `native-7b-reduced-vm` | 4 GiB | 0 of 15 | 8,821 | 8,821 | 36/36 | 6,470 / 1,189 / 1,189 MiB |

- **First result, unchanged:** the swap criterion failed (+6,303 MiB native against +2,436 MiB
  Docker), so the rule chose **Docker**. That result stays in the report as it was.
- **Why we measured again:** the Docker Desktop VM kept its 11.6 GiB while the native model ran, so the
  two memory users competed. The owner asked to re-measure with the VM at a production-realistic
  value, **as a labelled deviation chosen after seeing the first result**. The value comes from
  measured peaks of the stack without Ollama: 1,981 MiB (sum of kernel peaks; sampled simultaneous
  peak 1,763 MiB) in one recorded analysis plus one memo PDF, so 4 GiB with a margin of about 2×
  (`eval/reports/stack-memory-recorded.json`).
- **Result of the deviation:** all five criteria hold, so the runtime is **native Ollama (Metal)**,
  with `qwen2.5:7b-instruct` and bge-m3 pulled into it and `OLLAMA_NUM_PARALLEL=2`.
- **Why that is the choice:** with the same recall (36/36 end-to-end) it is faster at every
  measured point, and the Mac does not need an 11 GiB VM for a container Ollama (the Docker run had
  a kernel peak of 11,209 MiB).
- **Sample and conditions (owner's condition 6):** the three runs **started under different load**:
  load average before 3.98 (`docker-7b`), 13.85 (`native-7b`) and 2.69 (`native-7b-reduced-vm`), and
  with different host swap at the start (562, 3,395 and 6,470 MiB). The sample is **15 runs per
  configuration on one machine**, five synthetic contracts by one author, three passes each. The
  differences in time are large (median 16,933, 14,472 and 8,821 ms), but part of the native result
  may be less load and less memory competition rather than the runtime alone. This is why the ADR
  stays Proposed until the soak.
- **What this result does not show:**
  - The swap criterion holds only because swap *fell* by 5,280 MiB during the run (the starting
    value was left over from earlier work), so it does not show that native uses less swap than
    Docker. The first run, with the VM at 11.6 GiB, is the only run where swap growth was compared with
    both models loaded.
  - The runs started under different load: load average before 3.98, 13.85 and 2.69.
  - One machine, 15 runs per configuration, five synthetic contracts by one author.
  - The chosen configuration was not the pre-registered one: the rule would have chosen Docker.
    This ADR records that the choice is post-hoc.
- **REDACT budget:** the 150 s hard timeout does not cover REDACT (ADR-0034); the 5,000-character
  limit bounds it. Estimate at the limit with native, from measured calls: 17 s at the median and
  27 s at the maximum for the reduced-VM run (report, section on the REDACT budget).

## (b) CPU bge-m3 container: only for recorded-mode rehearsal; the Vercel fallback does not need it

- **What was measured:** recorded mode (`demo,fake-models,local-embeddings`) replays recordings that
  were made with a CPU bge-m3. With the query embeddings served by the native Ollama (Metal) the
  analysis answered `not-recorded`; with a CPU bge-m3 in a container it answered from the
  recordings (13 findings, all citations verified, memo PDF 204,007 bytes). It is also stated in
  the report.
- **Live mode does not depend on it.** The `local-embeddings` bean exists only under the profile
  combination `fake-models & local-embeddings` (`AiConfiguration.LocalEmbeddings`,
  `application.yml`). In `demo` with real models, retrieval embeds with bge-m3 on whichever Ollama
  `OLLAMA_URL` names, and there is no recording to match.
- **The Vercel fallback does not need it, verified in code.** The fallback is the static recorded
  replay (ADR-0027): `frontend/src/api/replay.ts` answers the API layer only from files under
  `replay/` that `scripts/export-replay.mjs` saved earlier (`fetch(.../replay/<file>)`); it has no
  server, no Ollama and no embeddings, and a request no file answers gets an honest
  `static-replay-unavailable` problem. **The boot gate (18 Dec) keeps this property:** the Vercel build (`VITE_LIVE_FALLBACK=1`,
`npm run build:live`) asks `GET /api/v1/live-status` once before it draws anything
(`BootGate`, `probeLiveStatus`). Only a JSON answer whose `live` is the boolean `true` means live; a
network error, a 4 s timeout, a CDN error page, the single-page index served by a missing rewrite,
invalid JSON or an unknown reason all start the replay instead, labelled "recorded" with the reason
(daily cap, warming up, degraded, not configured, recorded mode, unreachable). In the replay every API
call is answered from files under `replay/`; `replayNeedsNoServer.test.ts` pins that (the sample flow
makes only `replay/<file>` requests, a request no file answers is refused without a network call, and
the module's code has no `/api/` fetch, no Ollama, no embedding and no live-status). Known limit: the
gate decides once at start; a backend that fails later shows the usual error of that request and
needs a reload to reach the replay. **Built 19 Dec:** after a failed live request (no answer, a 5xx, or an upload the proxies refused) the upload page and the analysis page offer a clearly labelled "switch to the recorded replay" action, which says it is a recording; the visitor's own mistakes (a quota, a validation, a file that is too large) do not offer it. The click forgets what the live system answered and redraws the app as the replay with the reason "you chose the recorded replay", so a backend that fails mid-demo needs no reload.
- **So the CPU bge-m3 container is needed only** to run `MODE=recorded` on the Mac, for rehearsal
  or if recorded mode were ever exposed behind the Funnel. It is then started as the `ollama`
  service of `docker-compose.prod.yml` (profile `docker-ollama`) with bge-m3 only and
  `OLLAMA_URL=http://ollama:11434`. Measured: 1,424 MiB sampled, 2,549 MiB kernel peak (includes
  page cache). Docker Desktop memory for that rehearsal should therefore be about 6 GiB, not the
  4 GiB of the stack without Ollama.

## (c) Operational risk: a native process that must survive a reboot

With Docker, `restart: unless-stopped` brings Ollama back with Docker Desktop. A native process has
no such guarantee, and the live mode refuses to be ready without it (the readiness group waits for
both models, ADR-0034). Decisions and risks:

1. **One launch method.** The LaunchAgent `com.shromikai.ollama` (`deploy/mac/com.shromikai.ollama.plist`,
   installed by `scripts/ollama-agent.sh`): `/opt/homebrew/bin/ollama serve`, `OLLAMA_HOST=127.0.0.1:11434`
   (the **default port**; 11436 was test-only), `OLLAMA_NUM_PARALLEL=2`, `OLLAMA_KEEP_ALIVE=-1` (checked:
   Ollama 0.40.21 reads it as an unlimited duration), `RunAtLoad`, `KeepAlive`. Checked on this Mac on
   17 Dec 2026: Ollama.app (0.40.15) is installed but its login item is disabled and `brew services`
   shows none, so no second server starts by itself; opening the app by hand would start one. The
   Homebrew binary (0.40.21) is the measured one; `/usr/local/bin/ollama` is a link into the app
   (0.40.15). A test pins the plist.
2. **No auto-login (FileVault).** A LaunchAgent runs only for a logged-in user, so after a reboot,
   a power cut or a macOS update **nothing runs until the owner logs in at the Mac**. The recovery
   needs a person; the runbook has the exact commands. Meanwhile the front door shows the static replay,
   labelled "recorded" (R-12), so judges see no error page.
3. **Docker Desktop and Tailscale must also start at login**; Docker Desktop stays at 4 GiB.
4. **Sleep and power:** the Mac must not sleep (AC power, `caffeinate` or `pmset`); a closed lid or a
   battery drain takes the service down.
5. **Cold load after a start** takes tens of seconds (warm-up 17 s in the last run, 47 s in the first).
   Until the models answer, `/actuator/health/readiness` is 503 and the backend is not ready.
6. **Memory:** the model stays resident, about 5 GB of GPU memory (`size_vram` 4,990,278,040 B), next to
   a 4 GiB Docker VM and macOS on a 16 GB machine. `scripts/stack.sh status` and `pressure` report swap
   used (warning at 4,096 MiB, alert at 8,192 MiB) and the system memory-pressure level; the runbook's
   morning checklist uses them.
7. **The watchdog does not fall back to the recorded backend mode with the native runtime**, because
   recorded mode would answer `not-recorded` (point b); it notifies the owner and the browser shows the
   replay. With the Docker runtime it still falls back after 15 minutes without readiness.
8. **Drills** (23 to 25 Dec): reboot the Mac and recover by hand with the runbook; kill the Ollama
   process (the agent must restart it); stop Docker Desktop; switch to the Docker runtime and back. Each
   must end with the service back or the front door showing the recorded replay.

## Fallback and soak

- **Docker Ollama stays a working, tested path** in `docker-compose.prod.yml` (profile `docker-ollama`,
  no host port, so it can never collide with the native server): `scripts/stack.sh runtime docker` and
  `scripts/stack.sh runtime native` switch each way in one line and edit only `OLLAMA_URL` and
  `COMPOSE_PROFILES` in `.env`. It needs **Docker Desktop memory 12 GiB** (kernel peak of 11,209 MiB). Tested
  by `ProdComposeContractTest` and `StackScriptTest`, and by the 16 Dec Docker benchmark with the same
  image and settings; a full switch drill with the model pull is planned for 22 to 25 Dec.
- **Soak on 24 Dec, no spend and no cloud call:** repeated local REDACT runs for at least 6 hours with swap
  and memory pressure recorded every minute. Criteria fixed in the runbook before it starts: any failed
  run, swap at 8,192 MiB, memory pressure above normal for 5 minutes in a row, swap rising by more than
  512 MiB per hour over the last 3 hours, or a median time more than 1.5 times that of the first ten
  iterations. If any holds, the runtime goes back to Docker; if none holds, the owner sets this ADR to
  Accepted.

## (d) What the Vercel rewrite allows (probes of 18 Dec 2026)

Measured with `scripts/probe-vercel.sh` against the preview deployment and, for the layers, directly
against the Funnel (n is small; one machine, one home uplink, the rewrite going to `bom1`):

- **First byte:** a request that waits 100 s is answered; 115 s answered after 125 s in all; 125 s
  failed with a 502 at 122.8 s. Vercel's limit for the first byte is about 120 s, so no single request
  may need longer: the analysis POST answers 202 at once and the work runs behind it, the memo render is
  limited to 90 s, and a stream stays open (a 200 s event stream delivered 40 of 40 ticks).
- **Request bodies:** the layers were separated. The local edge took 5 to 11 MB, and the **Funnel
  directly took 6 to 10 MB without a failure**, so nginx, the Funnel and the backend are not the limit.
  Through Vercel there is **no clean boundary**: 256 KB and 512 KB passed 8 of 8 times each, 1 MB 7 of 9,
  1.5 MB 2 of 6, 2 to 4 MB about half the time, and 6 to 10 MB never; failures come fast (2 to 3 s) with
  `ROUTER_EXTERNAL_TARGET_CONNECTION_ERROR` from Vercel's router. The earlier ladder (1, 4, 5 MB passed)
  was one lucky run of the same flaky behaviour. Decision: the live build refuses above **512 KB**
  (`LIVE_MAX_BYTES`) with a bn/en message that names the limit, and makes photos smaller still (200 KB
  each instead of 1 MB) so two pages fit; the 5,000-character text limit means a live contract is about
  two pages anyway. A 413, 502 or 504 without a problem document on an upload over 128 KB shows a
  bn/en "the server could not take this upload" message. The root cause on Vercel's side is not
  established; **if large uploads must work, the option is to send the upload straight from the
  browser to the Funnel address** (CORS, bearer token), which passed 10 MB: it changes the front door
  and needs the owner's decision.
- **Client address:** `CLIENT_IP_HEADER=x-vercel-forwarded-for`. Vercel overwrites it with the client
  address, `x-real-ip` can be set by the caller and `x-forwarded-for` carries a Vercel address. The
  backend honours it only from a local or private peer, which the Funnel hop is, so **a caller that
  reaches the Funnel directly can set it too**. Residual risk: only the per-IP limits (20 per minute
  measured: the first 429 came at request 20) can be shifted or evaded; the daily cost cap, the
  running-jobs cap, the quotas and the intake limits do not use it.
- **Caching, cookies, HSTS:** an API answer was not cached; the refresh cookie kept HttpOnly, Secure and
  SameSite=Strict; HSTS was present (`smoke-vercel.sh` passed all checks).

## Alternatives

- **Ollama in Docker (the first result).** Chosen by the rule on the first measurement. Not chosen
  after the deviation because it was 2 to 5 times slower on first-pass and median times and needs a
  12 GiB VM; it stays a tested fallback (see above).
- **A cloud VM (Azure) for the model.** Dropped by the owner; the data of a contract never leaves
  the machine before redaction (R-03) and the cost would be extra.
- **Serving recorded mode from native embeddings.** Rejected: measured as `not-recorded`.

## Consequences

- The deployment runs `demo` with real models (never `prod`), daily cap US$1.50 and per-job cap
  US$0.60, 120 s local-model timeout and a 5,000-character limit passed by environment and pinned by
  a contract test.
- `scripts/stack.sh` and `docker-compose.prod.yml` carry the stack; `down` stops every profile and
  deletes no volume; the backend health check follows the mode.
- `OLLAMA_URL` for the live stack is `http://host.docker.internal:11434` (the LaunchAgent); the
  container fallback uses `http://ollama:11434`.

- **The edge follows a recreated backend (19 Dec 2026).** nginx asks Docker's DNS at request time
  (`resolver 127.0.0.11 valid=5s`, a variable in every `proxy_pass`) instead of keeping the address it
  resolved at start; on 18 Dec a reload left the edge on 503 until it was restarted. Measured on the
  Mac: after `stack.sh reload` the edge answered 200 again 5.4 s and 4.7 s after the backend was
  recreated (9 and 8 answers of 503 in between, the edge not restarted); `EdgeDynamicUpstreamIT`
  recreates a throwaway backend with a new address in front of the real `nginx.conf`. Compose calls now
  use the recorded release (`.stack-release`, `.stack-edge-release`) instead of the `dev` tag, and
  `stack.sh deploy-edge` rebuilds only the edge. Not run on the real stack: `mode live`, which needs
  the API key and the local models and could reach a cloud model; it ends in the same backend recreate.

- **Watchdog as a LaunchAgent (19 Dec 2026).** `scripts/watch-agent.sh` installs
  `com.shromikai.watchdog` (`stack.sh watch`, login start, `KeepAlive`), a sibling of the Ollama agent.
  Two guards keep it from fighting the owner: a stopped-on-purpose flag (`down`) and a busy marker of
  the operations that recreate containers; notices repeat at most every 30 minutes. Both agents are
  prepared and tested (templates, dry-run), and are installed by the owner (runbook).

## Verification

`eval/reports/pii-native-vs-docker.md` (generated by `./gradlew benchPiiReport`), the raw results in
`eval/reports/runs/2026-12-17-native-vs-docker/`, `PiiBenchReportTest`, `ProdComposeContractTest`,
`StackScriptTest`, `DeploymentEnvBindingTest`, the smoke run of `scripts/smoke-deploy.sh` against the
edge in recorded mode with a CPU bge-m3 (analysis and memo PDF pass), and
`eval/reports/stack-memory-recorded.json`, `OllamaAgentTest`. The LaunchAgent is not installed yet,
and the reboot drills and the soak are not done.
