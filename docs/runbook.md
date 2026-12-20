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
([Before judging](#before-judging-or-demonstrating)). The watchdog is a LaunchAgent too (below).

### The two LaunchAgents: install, check, remove (owner's commands)

Both start at login, not at boot (no auto-login, FileVault), come back after a crash (`KeepAlive`, 30 s
throttle) and write to `~/Library/Logs/shromikai-*.log`. Each script prints its commands with
`--dry-run` first and touches no model, no container and no data.

```bash
scripts/ollama-agent.sh check                # Ollama.app login item off, brew services none, nothing else on 11434
scripts/ollama-agent.sh install              # native Ollama on 127.0.0.1:11434
scripts/ollama-agent.sh status
scripts/watch-agent.sh check                 # no terminal 'stack.sh watch' running
scripts/watch-agent.sh install               # the watchdog (stack.sh watch, one look every 30 s)
scripts/watch-agent.sh status
scripts/watch-agent.sh stop                  # unload for now; uninstall removes the file
```

The watchdog leaves the stack alone while it was stopped on purpose (`stack.sh down` sets
`.stack-stopped`, `up` clears it) and while an operation runs (`reload`, `mode`, `deploy`, `probe` and the
like set `.stack-busy`; a marker older than 20 minutes counts as left behind). It repeats the battery and
disk notices at most every 30 minutes. It never starts the stack on its own after a login: `stack.sh up`
is the owner's command, and until then the Vercel front door shows the recorded replay. Do not run
`stack.sh watch` in a terminal as well.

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
rewrites `/api/*` to `https://shromikai.tail1d4248.ts.net/api/$1`, before the single-page rewrite.

**The probe routes are public while they exist.** `scripts/stack.sh probe on [minutes]` opens
`/api/__probe/*` through the Funnel for 30 minutes by default (1 to 120). Safeguards, each tested:
it is refused in live mode (`stack.sh mode live` and `stack.sh up` in live mode close it first); the edge
itself opens the routes only in recorded mode with an expiry at most two hours away and closes them at
that time, even if nobody runs `probe off` and even after a restart; `stack.sh status` shows
`probe: ON until HH:MM (N min left) … PUBLIC` (or `EXPIRED`); `down` and the watchdog close it too. The
probes send no analysis and start no model: no spend, no cloud call.

#### Rehearsal day, in order (on the Mac, in the project folder)

```bash
cd /Users/ifteakarahmed/shromikai-live
# 0. Preconditions: AC power, at least 12 GB free for the image build, Docker Desktop running at 4 GiB.
pmset -g batt; df -h /; docker info > /dev/null && echo docker ok
git status --short; git log --oneline -1            # a clean tree on p11/mac-live
# 1. Start the stack in recorded mode (no key in the process; the probes need no Ollama).
grep '^MODE=' .env                                   # must say MODE=recorded
scripts/stack.sh up                                  # builds the release of HEAD; waits for readiness
scripts/stack.sh status                              # readiness 200, "probe: off", pressure OK
# 2. Publish the edge through Tailscale Funnel and verify it.
#    If `tailscale` is not on the PATH: alias tailscale=/Applications/Tailscale.app/Contents/MacOS/Tailscale
tailscale funnel --bg 8088
tailscale funnel status          # expect: https://shromikai.tail1d4248.ts.net (Funnel on) and  / proxy http://127.0.0.1:8088
curl -sS https://shromikai.tail1d4248.ts.net/api/v1/live-status; echo
                                 # expect JSON: {"live":false,"mode":"RECORDED","reason":"RECORDED_MODE"}
# 3. Open the probe routes for 45 minutes (recorded mode only) and check the flag.
scripts/stack.sh probe on 45
scripts/stack.sh status          # expect: probe: ON until HH:MM (45 min left) ... PUBLIC
# 4. Settings for the probe scripts, from the environment (never as an argument, never pasted in a chat).
export PROBE_BASE_URL='https://shromikai-git-p11-mac-live-ifteakhar00kgs-projects.vercel.app'
#    Only if Vercel Deployment Protection is switched on for previews (it is off now): read it silently.
#    read -rs VERCEL_PROTECTION_BYPASS; export VERCEL_PROTECTION_BYPASS
scripts/probe-vercel.sh --list                       # prints the steps, sends nothing
# 5. Run the probes, short ones first (about 12 minutes in all); copy the PASS/FAIL lines back.
scripts/probe-vercel.sh headers spoof cache cookies
scripts/probe-vercel.sh body blob                       # body ladder 1 to 10 MB; PROBE_BODY_MB="6 7" for chosen sizes
scripts/probe-vercel.sh delay                        # 100, 115 and 125 s: about 6 minutes
scripts/probe-vercel.sh sse                          # 200 s
scripts/smoke-vercel.sh                              # no analysis, no spend
scripts/probe-vercel.sh limit                        # last: it uses up the demo-login limit for a minute
# 6. Close the probe routes, then check that they are closed from outside.
scripts/stack.sh probe off
scripts/stack.sh status                              # expect: probe: off
curl -s -o /dev/null -w '%{http_code}\n' https://shromikai.tail1d4248.ts.net/api/__probe/headers   # must not be 200
```

If a probe fails, copy its line (they never print a secret) and keep the probe window short: it closes by
itself at the printed time. `tailscale funnel reset` removes the Funnel if you want it off again. What each
answer decides: the headers and spoof steps pick `CLIENT_IP_HEADER` (a header the caller cannot set);
delay and sse show how long a request or a stream may live behind Vercel; the body ladder shows the largest
upload that arrives; the cache step shows whether an API answer is ever kept by the CDN.

### Recreating the backend, releases and the edge

Since 19 Dec the edge follows a recreated backend on its own (within about 5 s, measured): `reload`, `mode
live|recorded` and the watchdog's fallback need no edge restart. `scripts/stack.sh deploy-edge` rebuilds
and restarts only the edge from the committed HEAD; `deploy` and `up` do both. The releases that run are
in `.stack-release` (backend) and `.stack-edge-release` (edge); every `stack.sh` command uses them, so a
`reload` never starts or builds the unversioned `dev` images.

### Drill day, 20 Dec (recorded mode only: no cloud call, no spend, no `mode live`, no prune)

Everything below runs in recorded mode with the stack of release `8596348`, both LaunchAgents loaded
and the Funnel on. `scripts/drill-poll.sh` only reads (GET `live-status` through the edge, through the
Funnel, optionally through the Vercel preview, and the Ollama version); it starts no analysis. The pass
limits were fixed before the drills and are not changed after seeing a result.

One honest limit first. In recorded mode `live-status` answers `live:false, reason RECORDED_MODE`, so
the front door shows the replay from the start and the "switch to the recorded replay" button (offered
only after a failed request in a session that started live) **cannot appear in this drill**. The button
is covered by tests (`SwitchToReplay`, `UploadPage`, `AnalysisPage`, `BootGate`); its click in a real
browser needs a live-mode session and is one more line on the list of the day that mode live is allowed
(your yes at that moment). Drill 1 checks what a recorded-mode visitor does see when the backend is gone.

Set once in every terminal used (Terminal tab A is the poller, tab B is for commands):

```bash
cd /Users/ifteakarahmed/shromikai-live
export PROBE_BASE_URL=https://shromikai-git-p11-mac-live-ifteakhar00kgs-projects.vercel.app
```

If the preview asks for a Vercel login (401), set `VERCEL_PROTECTION_BYPASS` yourself in that terminal;
never paste its value into chat or a file.

#### Before any drill (2 minutes)

```bash
scripts/stack.sh status
```
```bash
scripts/watch-agent.sh status
scripts/ollama-agent.sh status
```

Expected: `mode: recorded readiness: 200`, `probe: off`, `Funnel on`, `AC Power`, disk at least 10 GB, agent
`loaded` twice, Ollama with both models. Paste the `status` output of the first command back.

#### Drill 1: backend stop while the Vercel preview is open

Expected: the replay keeps working with no server (it is static); a **new** load of the preview shows the
replay with the reason "unreachable"; the watchdog starts the backend by itself and the edge answers again.

Tab A:

```bash
scripts/drill-poll.sh d1-backend-stop 300
```

1. In the browser open the preview, switch to the recorded sample analysis and leave the tab open.
2. Tab B, stop only the backend container (the watchdog is expected to bring it back):

```bash
docker stop shromikai-live-backend-1
```

3. In the open tab click through the sample analysis and the memo: it must still work and say
   "recorded" (R-12). Then open the preview in a **new** tab: the banner must show the replay with the
   reason "unreachable" (or similar), never a blank page or a live claim.
4. Wait. Do not run `stack.sh up`. The watchdog looks every 30 s, then recreates the backend.
5. After the poller shows `edge: 503 -> 200` and `vercel: ... -> 200`, press Ctrl-C in tab A.

Pass: step 3 as described; edge back to 200 within **120 s** of `docker stop` without a command from you;
`scripts/stack.sh status` shows `readiness: 200`. Fail: a blank page, a banner without the word
"recorded", or no recovery after 120 s (then run `scripts/stack.sh up` and paste `scripts/watch-agent.sh status`).
Paste back: the summary lines of the poller, a one-line description of the new-tab banner, and
`scripts/stack.sh status`.

#### Drill 2: Mac internet off for 2 minutes

Expected: the stack keeps running (the edge stays 200 locally); the Funnel and the preview fail while
the Mac is offline; a new preview load shows the replay ("unreachable"); after reconnecting Tailscale
re-establishes the Funnel without a command.

Tab A (the poller needs no internet for the edge and Ollama lines):

```bash
scripts/drill-poll.sh d2-internet-off 420
```

Tab B (Wi-Fi device is `en0` on this Mac; if Ethernet is plugged in, unplug it first):

```bash
networksetup -setairportpower en0 off
```

On the phone (own mobile data, not this Mac's network) open the preview once while it is off: it must show
the replay with "recorded". After exactly 2 minutes:

```bash
networksetup -setairportpower en0 on
```

Wait until the poller shows `funnel: ... -> 200` (and `vercel`), then Ctrl-C in tab A.

Pass: `edge` and `ollama` never down; the phone showed the replay with "recorded"; `funnel` back to 200
within **60 s** after Wi-Fi is on. Fail: edge or backend restarted by itself (a bug: look at
`docker ps`), or no Funnel after 120 s (then run `tailscale funnel status` and paste it).
Paste back: the poller summary and, if the Funnel was slow, `tailscale funnel status`.

#### Drill 3: sleep and wake (lid closed, on AC)

Expected: while asleep nothing is served (that is normal and is why the event Mac must not sleep); on
wake the containers, the edge, the native Ollama and the Funnel come back without a command.

Before closing the lid (also writes down what keeps the Mac awake; if "PreventSystemSleep" is listed the
lid may not put it to sleep, which the poller then shows as no gap):

```bash
pmset -g assertions | head -20
```

Tab A:

```bash
scripts/drill-poll.sh d3-sleep 900
```

1. Close the lid with the charger plugged in and no external display. Wait **5 minutes** (use a timer).
2. Open the lid, unlock the Mac. Do nothing else. Watch tab A until `edge`, `funnel`, `ollama` and
   `vercel` are all 200 again, then Ctrl-C.
3. Check the clock inside the containers did not drift and everything is healthy:

```bash
date -u; docker exec shromikai-live-backend-1 date -u
scripts/stack.sh status
scripts/ollama-agent.sh status
scripts/watch-agent.sh status
```

Pass: the poller printed a `GAP` line of about 5 minutes (so the Mac really slept); `edge` and `ollama`
back to 200 within **60 s** of unlocking, `funnel` within **120 s**; the two `date` lines differ by less
than 5 s; `status` shows `readiness: 200`, agents `loaded`. Fail: no `GAP` line (the Mac did not sleep;
the drill proves nothing, say so), a service that needs a command, or a clock difference of 5 s or more.
Paste back: the `GAP` line and summary of the poller, and the five output blocks of step 3.
Decision for you afterwards (not done here): for the event the Mac should not sleep; the two ways are
`caffeinate -dimsu` in a terminal or `sudo pmset -c sleep 0 disablesleep 1`; neither is run by this runbook.

#### Drill 4: iPhone hotspot as the only network

Expected: Tailscale reconnects over the phone's network, the Funnel is reachable, the smoke script passes.
The smoke script starts no analysis and moves only a few hundred KB; it is safe on mobile data.

1. Turn on Personal Hotspot on the iPhone. On the Mac turn Wi-Fi off, then join the hotspot (Wi-Fi menu), or
   keep Wi-Fi on and join only the hotspot. Unplug Ethernet. Confirm the only network is the hotspot:

```bash
networksetup -getairportnetwork en0
```

Tab A:

```bash
scripts/drill-poll.sh d4-hotspot 300
```

Tab B, after the poller shows `funnel: ... -> 200` (if it never does, stop after 120 s and see Fail):

```bash
scripts/stack.sh status
```
```bash
scripts/smoke-vercel.sh "$PROBE_BASE_URL"; echo "smoke exit=$?"
```

Then switch back to the normal Wi-Fi and Ctrl-C in tab A.

Pass: `funnel` 200 within **90 s** of joining the hotspot; `status` shows `readiness: 200` and the Funnel on;
every smoke check passes (`smoke exit=0`). Fail: a failed smoke line (paste it with its `x-vercel-id` and
`server=` values), or no Funnel after 120 s (then paste `tailscale funnel status` and `tailscale status | head -5`).
Paste back: the poller summary, `status` and the smoke output.

#### Results (fill in after each drill; times in seconds from the poller)

| # | Drill | Date and time | Limit | Measured | Result | Notes |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | Backend stop, preview open | | edge back within 120 s without a command | | | |
| 2 | Internet off 2 min | | Funnel back within 60 s of reconnect; edge never down | | | |
| 3 | Sleep and wake, lid closed on AC | | edge/Ollama 60 s, Funnel 120 s; clock within 5 s | | | |
| 4 | iPhone hotspot only | | Funnel within 90 s; smoke exit 0 | | | |
| 5 | Switch button in a live session | | needs mode live: owner's yes at that moment | not run | not run | covered by unit tests only |
