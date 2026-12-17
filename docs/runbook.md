# Runbook

Operating notes for running ShromikAI on a host with the local models (Ollama, CPU only unless
stated). Health URLs and compose health checks: [health-checks.md](health-checks.md).

## Before judging or demonstrating

**Run one full analysis on a synthetic contract first, to warm the local model.** The start-up
warm-up (`LocalModelWarmup`, ADR-0034) makes readiness (`GET /actuator/health/readiness`) turn `200`
only after the models answered, but the first real request was still about 2 to 3 times slower than
later ones in every measurement on the benchmark Mac (median first pass 49 to 52 s against 15 to 24 s
later; `eval/reports/pii-warmup-first-pass-repeat.md`). So, once readiness is `200`:

1. Open the app and analyse the bundled sample contract (the "sample" button, or `POST /api/v1/analyses`
   with `"sample": true`), or any synthetic contract under `eval/contracts/synthetic/`. Wait for it to
   finish. Never use a real contract for this.
2. Only then start judging, timing or demonstrating. Timings taken on the first analysis after a start
   are not representative.

Other limits worth knowing: in `demo` and `prod` text over 5,000 characters is refused with
`text-too-long` (`shromikai.intake.max-text-characters`); the local PII call timeout is 120 s
(`shromikai.models.local-pii-timeout`); two chunks are sent at a time
(`shromikai.privacy.local-model-parallelism`). All numbers are from a CPU-only Mac, not the Azure VM.

## The MacBook deployment (ADR-0037)

The judges reach the Vercel front door. It talks to this Mac through Tailscale Funnel
(`https://shromikai.tail1d4248.ts.net`) → nginx edge `127.0.0.1:8088` → backend → database,
Gotenberg and the **native Ollama** (a LaunchAgent on `127.0.0.1:11434`). Everything is driven by
`scripts/stack.sh`; Ollama by `scripts/ollama-agent.sh`. Secrets live only in `.env` (git-ignored).

### One launch method for Ollama

Only the LaunchAgent `com.shromikai.ollama` starts the native server (`/opt/homebrew/bin/ollama`,
`OLLAMA_HOST=127.0.0.1:11434`, `OLLAMA_NUM_PARALLEL=2`, `OLLAMA_KEEP_ALIVE=-1`). Two servers would fight
over the port and hold the models twice. State on this Mac on 17 Dec 2026, from
`sfltool dumpbtm` and `brew services list`:

- **Ollama.app** (`/Applications/Ollama.app`, 0.40.15) is installed. Its login item is **disabled**
  (`Disposition: [disabled…]`). It also contains an updater agent (Squirrel, enabled) that only checks
  for updates. Opening the app starts its own server on 11434, so do not open it. To make sure the login
  item stays off: *System Settings → General → Login Items & Extensions → Ollama → off*.
- **Homebrew** `ollama` 0.40.21 is the version that was measured; `brew services list` shows `none`
  for it (keep it so: `brew services stop ollama`). `brew pin ollama` stops `brew upgrade` from
  changing the measured version.
- `/usr/local/bin/ollama` is a link into Ollama.app (0.40.15). The agent uses the Homebrew path.
- Port 11436 was only for the benchmark of 17 Dec. The real stack uses 11434.

`scripts/ollama-agent.sh check` lists all of these; `install`, `status`, `start`, `stop` and
`uninstall` manage the agent (they never touch models).

### After a reboot: manual recovery (no auto-login, FileVault)

A LaunchAgent starts only when the owner logs in, and FileVault means someone must type the disk
password at the lock screen. So after a reboot, a power cut or a macOS update **nothing runs until the
owner logs in at the Mac**. Meanwhile the Vercel front door cannot reach the backend, so it shows the
static replay, always labelled **"recorded"** (R-12); judges never see an error page. Recovery, in order:

```bash
# 1. At the Mac: unlock the disk and log in. Docker Desktop and Tailscale start at login
#    (Docker Desktop: Settings > General > Start Docker Desktop when you sign in; memory 4 GiB).
pmset -g batt                          # must say: Now drawing from 'AC Power'
docker info > /dev/null && echo docker ok
scripts/ollama-agent.sh status         # agent: loaded, server: ..., model: qwen2.5:7b-instruct, bge-m3
# if it says "agent: not loaded":
scripts/ollama-agent.sh start
scripts/stack.sh up                    # idempotent; containers also come back with Docker Desktop
scripts/stack.sh status                # readiness 200, live-status, funnel, pressure
tailscale funnel status                # must list https://shromikai.tail1d4248.ts.net -> 127.0.0.1:8088
```

If the funnel list is empty, `tailscale funnel --bg 8088` restores it (confirm this exact form in the
laptop drill of 23 to 25 Dec). The cold load after a restart takes tens of seconds (17 to 47 s were
measured); readiness is `503` until both models answered. Then run the sample analysis
([Before judging](#before-judging-or-demonstrating)). The watchdog LaunchAgent for `stack.sh watch` is
not built yet (planned 19 to 25 Dec).

### Docker Ollama: the tested fallback, one line each way

```bash
scripts/ollama-agent.sh stop       # free the memory of the native server first
scripts/stack.sh runtime docker    # OLLAMA_URL=http://ollama:11434, COMPOSE_PROFILES=docker-ollama, starts the container
scripts/stack.sh runtime native    # back: LaunchAgent (scripts/ollama-agent.sh start) and Docker Desktop at 4 GiB
```

The Docker path needs **Docker Desktop memory 12 GiB** (Ollama kernel peak of 11.2 GiB in the 16 Dec
benchmark) and pulls both models (about 6 GB) into the volume `shromikai-live_ollama-data` on the
first start; check `df -h` first (at least 10 GB must stay free). Covered by `ProdComposeContractTest`
and `StackScriptTest`; the 16 Dec Docker benchmark ran the same image and settings. A full switch drill
with the model pull is planned for 22 to 25 Dec. **Recorded mode on the backend** (`stack.sh mode
recorded`) replays only with CPU embeddings, so with the native runtime it answers `not-recorded`; the
browser's static replay does not depend on it (ADR-0037, point b).

### Morning checklist (26 Dec, and every rehearsal)

1. `pmset -g batt`: AC power. `df -h /`: at least 10 GB free.
2. `scripts/ollama-agent.sh status`: agent loaded, both models listed; `scripts/ollama-agent.sh check`
   shows one server only.
3. `scripts/stack.sh status`: `readiness: 200`, `live-status` says live, spend today is below the cap,
   the funnel is listed, and the last lines say **`swap used … OK`** and **`memory pressure: normal OK`**.
4. `scripts/stack.sh pressure` alone (exit 0 ok, 1 warning, 2 alert) gives the same two readings.
5. Run one sample analysis and wait for it (warms the model, see above); open the Vercel URL on a
   phone as well.

| Reading | OK | WARN | ALERT |
| --- | --- | --- | --- |
| Swap used | below 4,096 MiB | 4,096 MiB or more | 8,192 MiB or more |
| Memory pressure (system level) | normal | warning | critical |

Thresholds are from the 17 Dec benchmark (the run that ended at 9.7 GB of swap was slow; the settled
state of the good run was 1.2 GB) and are revisited after the soak. On WARN: quit other apps, check
`ps -axo rss,comm | sort -nr | head`. On ALERT before the event: stop, log out other work, restart the
Mac, recover as above, and check again. During the event: do not restart, note it in the log.

### Soak, 24 Dec (no spend, no cloud call)

Goal: the benchmark could not settle the swap trend (swap fell during the last run, so its criterion
held trivially). Run the real configuration for several hours and watch the trend.

- **Setup:** Docker Desktop 4 GiB, native Ollama agent on 11434, the stack up in live mode with the
  key **blank** or in recorded mode, the Mac on AC, nothing else heavy. No cloud call is possible: the
  load is the local PII model only.
- **Load:** repeated REDACT runs on the five synthetic contracts, two chunks in flight, as in the
  benchmark (`BENCH_PORT=11434 scripts/bench-pii-native.sh soak-NNN qwen2.5:7b-instruct 2 2 3
  eval/reports/runs/2026-12-24-soak`, one iteration after the other for at least 6 hours, about 3 to 4
  minutes each), with a short idle gap in between so macOS can settle. After the 21 Dec blank-key test
  passes, the same load can also go through the backend and the edge (REDACT, then a refused cloud call).
- **Recorded every minute** (a sampler to be written 22 to 23 Dec, same readings as `stack.sh pressure`):
  swap used, memory pressure level, free-memory percentage, Ollama resident memory, Docker VM memory.
- **Trouble criteria, fixed now, before the soak:** any failed run; swap used at ALERT (8,192 MiB) at
  any minute; memory pressure above normal for 5 minutes in a row; swap used rising by more than
  512 MiB per hour over the last 3 hours; median time per contract in the last third more than 1.5 times
  the median of the first ten iterations.
- **Decision:** none of these → ADR-0037 can be set to Accepted. Any of these → switch back with
  `scripts/stack.sh runtime docker` (and 12 GiB), as in the first result of the rule.

### The Vercel front door: build, rewrite and rehearsal probes

`vercel.json` builds `npm run build:live` (the boot gate and the exported replay files, ADR-0037) and
rewrites `/api/*` to `https://shromikai.tail1d4248.ts.net/api/$1`, before the single-page rewrite. The
probes need the preview deployment of branch `p11/mac-live` (pushed only after the owner says go) and
the probe service on the Mac:

```bash
scripts/stack.sh probe on
scripts/probe-vercel.sh --list https://<preview-url>      # prints the steps, sends nothing
scripts/probe-vercel.sh https://<preview-url>             # delay 100/115/125 s, sse 200 s, body ladder, blob, client-ip headers, caching, cookies, hsts
scripts/stack.sh probe off
scripts/smoke-vercel.sh https://<preview-url>             # no analysis, no spend
```

What each answer decides: the headers and spoof steps pick `CLIENT_IP_HEADER` (a header the caller cannot
set); delay and sse show how long a request or a stream may live behind Vercel; the body ladder shows
the largest upload that arrives; the cache step shows whether an API answer is ever kept by the CDN.
