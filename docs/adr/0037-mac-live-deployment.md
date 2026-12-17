# ADR-0037: Live deployment on the owner's MacBook: runtime of the local model, recorded mode and the restart risk

| Field | Value |
| --- | --- |
| Status | **Proposed.** The owner has not yet reviewed this text. The runtime in (a) follows the rule the owner fixed before the measurement, applied to a re-measurement the owner asked for after seeing the first result (post-hoc, stated below). |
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
  `static-replay-unavailable` problem. **Open until 18 Dec:** the boot gate that switches to the
  replay when the backend probe fails is not written yet. It must keep this property (the fallback
  is the static replay and never a recorded-mode backend), and a test must pin it.
- **So the CPU bge-m3 container is needed only** to run `MODE=recorded` on the Mac, for rehearsal
  or if recorded mode were ever exposed behind the Funnel. It is then started as the `ollama`
  service of `docker-compose.prod.yml` (profile `docker-ollama`) with bge-m3 only and
  `OLLAMA_URL=http://ollama:11434`. Measured: 1,424 MiB sampled, 2,549 MiB kernel peak (includes
  page cache). Docker Desktop memory for that rehearsal should therefore be about 6 GiB, not the
  4 GiB of the stack without Ollama.

## (c) Operational risk: a native process that must survive a reboot

With Docker, `restart: unless-stopped` brings Ollama back with Docker Desktop. A native process has
no such guarantee, and the live mode refuses to be ready without it (the readiness group waits for
both models, ADR-0034). Risks, and what exists or does not exist yet:

1. **The process must start by itself** after a reboot, a crash or a macOS update. Intended:
   a LaunchAgent with `RunAtLoad` and `KeepAlive`, carrying `OLLAMA_HOST`, `OLLAMA_NUM_PARALLEL=2`
   and `OLLAMA_KEEP_ALIVE` in its plist. **Not built yet** (plan: 19 to 25 Dec). A LaunchAgent runs
   only for a logged-in user, so the Mac needs automatic login, or a LaunchDaemon with the
   corresponding permissions; this is a decision for the owner.
2. **Docker Desktop must also start at login**, and its 4 GiB setting must stay.
3. **Sleep and power:** the Mac must not sleep (AC power, `caffeinate` or `pmset`), and a closed lid
   or a battery drain takes the service down.
4. **Cold load after a restart** takes tens of seconds (warm-up 17 s in the last run, 47 s in
   the first). Until the models answer, `/actuator/health/readiness` is 503, the backend is not
   ready, and the front door must show the recorded replay, labelled "recorded" (R-12); the live
   path must never return a half-ready answer.
5. **Memory:** the model stays resident (`keep_alive` unlimited), about 5 GB of GPU memory
   (`size_vram` 4,990,278,040 B), next to a 4 GiB Docker VM and macOS on a 16 GB machine. Do not
   run other heavy work on the Mac during the event.
6. **Drills** (23 to 25 Dec): reboot the Mac with nothing started by hand; kill the Ollama process;
   stop Docker Desktop; each must end with the service coming back by itself or the front door
   showing the recorded replay.

## Alternatives

- **Ollama in Docker (the first result).** Chosen by the rule on the first measurement. Rejected
  after the deviation because it was 2 to 5 times slower on first-pass and median times and needs an
  11 GiB VM; it stays the fallback if the LaunchAgent cannot be made reliable.
- **A cloud VM (Azure) for the model.** Dropped by the owner; the data of a contract never leaves
  the machine before redaction (R-03) and the cost would be extra.
- **Serving recorded mode from native embeddings.** Rejected: measured as `not-recorded`.

## Consequences

- The deployment runs `demo` with real models (never `prod`), daily cap US$1.50 and per-job cap
  US$0.60, 120 s local-model timeout and a 5,000-character limit passed by environment and pinned by
  a contract test.
- `scripts/stack.sh` and `docker-compose.prod.yml` carry the stack; `down` stops every profile and
  deletes no volume; the backend health check follows the mode.
- `OLLAMA_URL` for the live stack points at the native server; the default in `deploy/mac.env.example`
  and the port to use (11434) still have to be fixed with the LaunchAgent.

## Verification

`eval/reports/pii-native-vs-docker.md` (generated by `./gradlew benchPiiReport`), the raw results in
`eval/reports/runs/2026-12-17-native-vs-docker/`, `PiiBenchReportTest`, `ProdComposeContractTest`,
`StackScriptTest`, `DeploymentEnvBindingTest`, the smoke run of `scripts/smoke-deploy.sh` against the
edge in recorded mode with a CPU bge-m3 (analysis and memo PDF pass), and
`eval/reports/stack-memory-recorded.json`. The LaunchAgent and the reboot drills are not done.
