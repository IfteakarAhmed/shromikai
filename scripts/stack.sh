#!/usr/bin/env bash
# One command to run the MacBook deployment of ShromikAI (ADR-0037, docs/runbook.md).
#
#   scripts/stack.sh [--dry-run] <command>
#
#   preflight      checks .env, disk (at least 10 GB free), the corpus dump, Docker, Ollama, power
#   up             preflight, then build and start db, corpus-init, gotenberg, backend and edge
#   down           stop everything; named volumes (database, models) are never deleted
#   status         containers, readiness, live-status, spend of today, Funnel, power and disk
#   mode <m>       live | recorded: edit MODE in .env and recreate the backend
#   runtime <r>    native | docker: where Ollama runs (native LaunchAgent, or the container fallback)
#   pressure       swap and memory pressure of the Mac: exit 0 ok, 1 warning, 2 alert (see below)
#   reload         recreate the backend (after changing caps in .env)
#   deploy         build the committed HEAD, restart backend and edge only, roll back if not ready
#   deploy-edge    build the committed HEAD for the edge alone and restart only the edge
#   rollback       start the previous release again
#   watch [--once] the watchdog loop the LaunchAgent runs (every 30 s)
#   probe on [min] rehearsal probes behind the edge for 30 minutes (1 to 120), recorded mode only;
#                  /api/__probe/* is PUBLIC through the Funnel meanwhile; it closes itself
#   probe off      close them now (also done by down, mode live and up in live mode)
#   logs [service] follow the logs
#
# --dry-run prints what would run (prefixed "+") and changes nothing. Written for the bash 3.2 of
# macOS. Secrets live only in .env and are never printed.
set -euo pipefail

ROOT="${STACK_ROOT:-$(cd "$(dirname "$0")/.." && pwd)}"
ENV_FILE="$ROOT/.env"
COMPOSE_FILE="$ROOT/docker-compose.prod.yml"
EDGE_URL="http://127.0.0.1:8088"
DRY=0
if [ "${1:-}" = "--dry-run" ]; then DRY=1; shift; fi
CMD="${1:-help}"
[ $# -gt 0 ] && shift

die() { printf '%s\n' "$*" >&2; exit 1; }
say() { printf '%s\n' "$*"; }

# Runs a command, or prints it with --dry-run.
run() {
  if [ "$DRY" = 1 ]; then printf '+ %s\n' "$*"; else "$@"; fi
}

# Every compose call uses the release that was started, never the "dev" tag the compose file falls
# back to (which would build or start unversioned images on reload, mode and probe). The backend's
# release is in .stack-release, the edge's in .stack-edge-release (default: the backend's).
load_release_env() {
  local rel edge=""
  if [ -z "${RELEASE:-}" ] && [ -f "$ROOT/.stack-release" ]; then
    rel="$(head -1 "$ROOT/.stack-release")"
    RELEASE="${rel%%[[:space:]]*}"
    export RELEASE
  fi
  if [ -z "${EDGE_RELEASE:-}" ]; then
    if [ -f "$ROOT/.stack-edge-release" ]; then edge="$(head -1 "$ROOT/.stack-edge-release")"; fi
    edge="${edge%%[[:space:]]*}"
    EDGE_RELEASE="${edge:-${RELEASE:-}}"
    if [ -n "$EDGE_RELEASE" ]; then export EDGE_RELEASE; fi
  fi
  return 0
}

compose() {
  load_release_env
  if [ "${STACK_NO_DOCKER:-0}" = 1 ]; then say "(docker skipped) compose $*"; return 0; fi
  if [ "$DRY" = 1 ]; then
    printf '+ %s%sdocker compose --project-directory %s -f %s %s\n' \
      "${RELEASE:+RELEASE=$RELEASE }" "${EDGE_RELEASE:+EDGE_RELEASE=$EDGE_RELEASE }" "$ROOT" "$COMPOSE_FILE" "$*"
  else
    docker compose --project-directory "$ROOT" -f "$COMPOSE_FILE" "$@"
  fi
}

notify() {
  if [ -n "${STACK_NOTIFY_LOG:-}" ]; then printf '%s\n' "$*" >> "$STACK_NOTIFY_LOG"; return 0; fi
  if [ "$DRY" = 1 ]; then say "+ notify: $*"; return 0; fi
  osascript -e "display notification \"$*\" with title \"ShromikAI\"" >/dev/null 2>&1 || true
}

# A notice at most once every 30 minutes per kind, so a standing condition does not nag every 30 s.
notify_limited() {
  local file="$ROOT/.stack-notified-$1" now last=0
  now="$(date +%s)"
  if [ -f "$file" ]; then last="$(head -1 "$file")"; fi
  case "$last" in ''|*[!0-9]*) last=0 ;; esac
  if [ $((now - last)) -ge 1800 ]; then
    notify "$2"
    if [ "$DRY" = 0 ]; then printf '%s\n' "$now" > "$file"; fi
  fi
  return 0
}

on_battery() {
  if [ -n "${STACK_SIMULATE_BATTERY:-}" ]; then [ "$STACK_SIMULATE_BATTERY" = 1 ]; return; fi
  pmset -g batt 2>/dev/null | grep -q "Battery Power"
}

env_get() {
  [ -f "$ENV_FILE" ] || return 0
  { grep -E "^$1=" "$ENV_FILE" || true; } | tail -1 | cut -d= -f2-
}

# Replaces (or appends) one NAME=value line; every other line, and the file mode, stay as they are.
set_env() {
  local tmp
  tmp="$(mktemp)"
  awk -v n="$1" -v v="$2" 'BEGIN { d = 0 } index($0, n "=") == 1 { print n "=" v; d = 1; next } { print } END { if (!d) print n "=" v }' \
    "$ENV_FILE" > "$tmp"
  cat "$tmp" > "$ENV_FILE"
  rm -f "$tmp"
}

current_mode() {
  local m
  m="$(env_get MODE)"
  printf '%s' "${m:-recorded}"
}

free_gb() {
  if [ -n "${STACK_FREE_GB:-}" ]; then printf '%s' "$STACK_FREE_GB"; return; fi
  df -k "$ROOT" | awk 'NR == 2 { print int($4 / 1048576) }'
}

preflight() {
  [ -f "$ENV_FILE" ] || die ".env is missing: copy deploy/mac.env.example to .env and fill it in"
  local n
  for n in DB_PASSWORD JWT_SECRET DEMO_PASSWORD CORS_ORIGINS; do
    [ -n "$(env_get "$n")" ] || die "$n is not set in .env"
  done
  if [ "$(current_mode)" = live ]; then
    for n in ANTHROPIC_API_KEY SHROMIKAI_BUDGET_DAILYUSD SHROMIKAI_BUDGET_PERANALYSISUSD; do
      [ -n "$(env_get "$n")" ] || die "MODE=live needs $n in .env"
    done
  fi
  local free min="${STACK_MIN_FREE_GB:-10}"
  free="$(free_gb)"
  [ "$free" -ge "$min" ] || die "only $free GB free on this disk; at least 10 GB must stay free"
  local dump
  dump="$(env_get CORPUS_DUMP)"
  dump="${dump:-./deploy/corpus.dump}"
  case "$dump" in /*) ;; *) dump="$ROOT/$dump" ;; esac
  [ -s "$dump" ] || die "the corpus archive $dump is missing: run scripts/export-corpus.sh deploy/corpus.dump"
  if [ "$DRY" = 1 ]; then say "+ docker info"; return 0; fi
  [ "${STACK_SKIP_HOST_CHECKS:-0}" = 1 ] && return 0
  docker info >/dev/null 2>&1 || die "Docker is not running: start Docker Desktop"
  if ! curl -fs -m 3 http://127.0.0.1:11434/api/version >/dev/null 2>&1 \
     && [ "$(env_get OLLAMA_URL)" != "http://ollama:11434" ]; then
    say "warning: no Ollama answers on 127.0.0.1:11434 (start the native app, or use the docker-ollama profile)" >&2
  fi
  if pmset -g batt 2>/dev/null | grep -q "Battery Power"; then
    say "warning: the Mac is on battery power; plug it in for the event" >&2
  fi
}

# The HTTP status that says "ready" for the current mode, or a simulated one in tests.
ready_code() {
  if [ -n "${STACK_SIMULATE_READY:-}" ]; then
    if [ "$STACK_SIMULATE_READY" = ok ]; then printf 200; else printf 503; fi
    return
  fi
  if [ "$DRY" = 1 ]; then printf 200; return; fi   # a dry run assumes the services answer
  local path=/actuator/health/readiness
  [ "$(current_mode)" = recorded ] && path=/api/v1/meta
  curl -s -o /dev/null -w '%{http_code}' -m 5 "$EDGE_URL$path" 2>/dev/null || printf 000
}

wait_ready() {
  local limit="${1:-900}" waited=0
  if [ "$DRY" = 1 ] || [ -n "${STACK_SIMULATE_READY:-}" ]; then
    [ "$DRY" = 1 ] && say "+ wait up to ${limit}s for readiness"
    [ "$(ready_code)" = 200 ]
    return
  fi
  while [ "$waited" -lt "$limit" ]; do
    [ "$(ready_code)" = 200 ] && return 0
    sleep 5
    waited=$((waited + 5))
  done
  return 1
}

release_sha() { git -C "$ROOT" rev-parse --short HEAD 2>/dev/null || printf dev; }

# The spend caps in force: recorded mode has none (costs are replayed, no key is in the process).
cap_line() {
  if [ "$(current_mode)" = recorded ]; then
    say "daily cap: none in recorded mode (costs are replayed from recordings; no cloud call is possible)"
  else
    say "daily cap: US\$$(env_get SHROMIKAI_BUDGET_DAILYUSD)    per analysis: US\$$(env_get SHROMIKAI_BUDGET_PERANALYSISUSD)"
  fi
}

# --- rehearsal probes: time-boxed, recorded mode only, flagged in status --------------------------
epoch_time() { date -r "$1" +%H:%M 2>/dev/null || date -d "@$1" +%H:%M 2>/dev/null || printf '%s' "$1"; }

probe_flag() {
  local on until now
  on="$(env_get EDGE_PROBE)"
  until="$(env_get EDGE_PROBE_UNTIL)"
  now="$(date +%s)"
  if [ "$on" != 1 ]; then say "probe: off"; return 0; fi
  case "$until" in
    ''|*[!0-9]*) say "probe: EXPIRED (no valid expiry): the edge keeps it closed; run: scripts/stack.sh probe off"; return 0 ;;
  esac
  if [ "$until" -le "$now" ]; then
    say "probe: EXPIRED at $(epoch_time "$until"): the edge has closed it; run: scripts/stack.sh probe off"
  else
    say "probe: ON until $(epoch_time "$until") ($(( (until - now + 59) / 60 )) min left): /api/__probe/* is PUBLIC through the Funnel; close it with: scripts/stack.sh probe off"
  fi
}

# Closes the probe if it is flagged on in .env (used before live mode, on up, on down and by the watchdog).
close_probe_if_set() {
  if [ "$(env_get EDGE_PROBE)" = 1 ]; then
    cmd_probe off
    say "probe closed"
  fi
}

cmd_up() {
  preflight
  if [ "$DRY" = 0 ]; then rm -f "$ROOT/.stack-stopped"; fi
  # a probe flag left in .env never survives a start in live mode or past its expiry
  if [ "$(env_get EDGE_PROBE)" = 1 ]; then
    if [ "$(current_mode)" = live ] || [ "$(env_get EDGE_PROBE_UNTIL)" -le "$(date +%s)" ] 2>/dev/null; then
      set_env EDGE_PROBE 0
      set_env EDGE_PROBE_UNTIL ""
      say "probe closed"
    fi
  fi
  RELEASE="$(release_sha)"
  EDGE_RELEASE="$RELEASE"
  export RELEASE EDGE_RELEASE
  compose up -d --build db corpus-init gotenberg backend edge
  wait_ready 900 || die "the backend did not become ready in 15 minutes; see: scripts/stack.sh logs backend"
  if [ "$DRY" = 0 ]; then
    printf '%s\n' "$RELEASE" > "$ROOT/.stack-release"
    printf '%s\n' "$RELEASE" > "$ROOT/.stack-edge-release"
  fi
  say "ShromikAI is up in mode $(current_mode) (release $RELEASE)"
}

cmd_down() {
  if [ "$DRY" = 0 ]; then : > "$ROOT/.stack-stopped"; fi
  if [ "$DRY" = 0 ] && [ -f "$ENV_FILE" ] && [ "$(env_get EDGE_PROBE)" = 1 ]; then
    set_env EDGE_PROBE 0
    set_env EDGE_PROBE_UNTIL ""
  fi
  # every profile, or a container Ollama (profile docker-ollama) would keep running; no volume is removed
  compose --profile '*' down
}

cmd_mode() {
  local target="${1:-}"
  case "$target" in live|recorded) ;; *) die "usage: stack.sh mode live|recorded" ;; esac
  [ -f "$ENV_FILE" ] || die ".env is missing"
  if [ "$target" = live ]; then close_probe_if_set; fi
  if [ "$DRY" = 1 ]; then
    say "+ set MODE=$target in .env (only that line)"
  else
    set_env MODE "$target"
  fi
  if [ "$target" = live ]; then
    local n
    for n in ANTHROPIC_API_KEY SHROMIKAI_BUDGET_DAILYUSD SHROMIKAI_BUDGET_PERANALYSISUSD; do
      [ -n "$(env_get "$n")" ] || die "MODE=live needs $n in .env"
    done
  fi
  compose up -d backend
  wait_ready 900 || die "the backend did not become ready after the mode change"
  say "mode is now $target"
}

# Swap and memory pressure of the Mac (ADR-0037). Thresholds, chosen from the benchmark of 17 Dec 2026
# (the run that slowed down ended with 9.7 GB of swap) and to be revisited after the 24 Dec soak:
#   swap used     WARN at 4096 MiB or more, ALERT at 8192 MiB or more
#   memory pressure  the system's own level: normal OK, warning WARN (2), critical ALERT (4)
SWAP_WARN_MB="${STACK_SWAP_WARN_MB:-4096}"
SWAP_ALERT_MB="${STACK_SWAP_ALERT_MB:-8192}"

swap_used_mb() {
  if [ -n "${STACK_SIMULATE_SWAP_MB:-}" ]; then printf '%s' "$STACK_SIMULATE_SWAP_MB"; return; fi
  sysctl -n vm.swapusage 2>/dev/null | awk '{ for (i = 1; i <= NF; i++) if ($i == "used") { v = $(i + 2); sub(/M$/, "", v); print int(v) } }'
}

pressure_level() {
  if [ -n "${STACK_SIMULATE_PRESSURE_LEVEL:-}" ]; then printf '%s' "$STACK_SIMULATE_PRESSURE_LEVEL"; return; fi
  sysctl -n kern.memorystatus_vm_pressure_level 2>/dev/null || printf 1
}

# Prints both readings with OK/WARN/ALERT; returns 0, 1 (a warning) or 2 (an alert).
host_pressure() {
  local swap level worst=0 verdict name
  swap="$(swap_used_mb)"
  swap="${swap:-0}"
  verdict=OK
  if [ "$swap" -ge "$SWAP_ALERT_MB" ]; then verdict=ALERT; worst=2
  elif [ "$swap" -ge "$SWAP_WARN_MB" ]; then verdict=WARN; worst=1; fi
  say "swap used: $swap MiB $verdict (warn from $SWAP_WARN_MB, alert from $SWAP_ALERT_MB)"
  level="$(pressure_level)"
  case "$level" in
    4) name=critical; verdict=ALERT; [ "$worst" -lt 2 ] && worst=2 ;;
    2) name=warning; verdict=WARN; [ "$worst" -lt 1 ] && worst=1 ;;
    *) name=normal; verdict=OK ;;
  esac
  say "memory pressure: $name $verdict"
  if [ "$DRY" = 0 ] && command -v memory_pressure >/dev/null 2>&1 && [ -z "${STACK_SIMULATE_PRESSURE_LEVEL:-}" ]; then
    memory_pressure 2>/dev/null | grep -E 'free percentage' | sed 's/^/  /' || true
  fi
  return "$worst"
}

cmd_pressure() {
  if [ "$DRY" = 1 ]; then
    say "+ sysctl vm.swapusage kern.memorystatus_vm_pressure_level; memory_pressure"
    return 0
  fi
  host_pressure
}

# Where Ollama runs: the native LaunchAgent (default, ADR-0037) or the container of the docker-ollama
# profile (tested fallback). Only OLLAMA_URL and COMPOSE_PROFILES change in .env.
cmd_runtime() {
  local target="${1:-}"
  case "$target" in native|docker) ;; *) die "usage: stack.sh runtime native|docker" ;; esac
  [ -f "$ENV_FILE" ] || die ".env is missing"
  local url profiles
  if [ "$target" = docker ]; then url="http://ollama:11434"; profiles="docker-ollama"
  else url="http://host.docker.internal:11434"; profiles=""; fi
  if [ "$DRY" = 1 ]; then
    say "+ set OLLAMA_URL=$url in .env (only that line)"
    say "+ set COMPOSE_PROFILES=$profiles in .env (only that line)"
  else
    set_env OLLAMA_URL "$url"
    set_env COMPOSE_PROFILES "$profiles"
  fi
  if [ "$target" = docker ]; then
    say "Docker runtime: first stop the native server: scripts/ollama-agent.sh stop"
    say "Set Docker Desktop memory to 12 GiB (Settings > Resources) before starting: the container holds"
    say "qwen2.5:7b-instruct and bge-m3 (kernel peak of 11.2 GiB measured). The first start pulls both"
    say "models (about 6 GB) into the volume of this project."
    compose --profile docker-ollama up -d db gotenberg ollama ollama-init
  else
    say "Native runtime: make sure the LaunchAgent runs: scripts/ollama-agent.sh status"
    say "Docker Desktop memory can go back to 4 GiB (the stack without Ollama measured 1.93 GiB)."
    compose --profile docker-ollama rm -sf ollama ollama-init
  fi
  compose up -d --force-recreate backend
  wait_ready 900 || die "the backend did not become ready after the runtime change"
  say "runtime is now $target"
}

cmd_reload() {
  compose up -d --force-recreate backend
  wait_ready 900 || die "the backend did not become ready after the reload"
}

cmd_deploy() {
  preflight
  [ -z "$(git -C "$ROOT" status --porcelain)" ] \
    || die "the working tree has uncommitted changes; commit first (a deploy builds a commit)"
  local sha prev
  sha="$(release_sha)"
  prev="$(cat "$ROOT/.stack-release" 2>/dev/null || true)"
  prev="${prev%%[[:space:]]*}"
  RELEASE="$sha"
  EDGE_RELEASE="$sha"
  export RELEASE EDGE_RELEASE
  compose build backend edge
  compose up -d --no-deps backend edge
  if ! wait_ready 600; then
    say "readiness failed; rolling back to ${prev:-nothing (first release)}"
    if [ -n "$prev" ]; then
      RELEASE="$prev"
      EDGE_RELEASE="$prev"
      compose up -d --no-deps backend edge
    fi
    exit 1
  fi
  if [ "$DRY" = 0 ]; then
    printf '%s\n' "$sha" > "$ROOT/.stack-release"
    printf '%s\n' "$sha" > "$ROOT/.stack-edge-release"
  fi
  say "deployed release $sha (previous: ${prev:-none})"
}

# Only the edge: build the committed HEAD for it and restart it; the backend keeps running.
cmd_deploy_edge() {
  [ -z "$(git -C "$ROOT" status --porcelain)" ] \
    || die "the working tree has uncommitted changes; commit first (a deploy builds a commit)"
  local sha
  sha="$(release_sha)"
  EDGE_RELEASE="$sha"
  export EDGE_RELEASE
  compose build edge
  compose up -d --no-deps edge
  if [ "$DRY" = 0 ] && [ "${STACK_NO_DOCKER:-0}" != 1 ]; then
    local waited=0
    until [ "$(curl -s -o /dev/null -w '%{http_code}' -m 3 "$EDGE_URL/edge-health" 2>/dev/null)" = 200 ]; do
      [ "$waited" -lt 60 ] || die "the edge did not answer after 60 s"
      sleep 2
      waited=$((waited + 2))
    done
  fi
  if [ "$DRY" = 0 ]; then printf '%s\n' "$sha" > "$ROOT/.stack-edge-release"; fi
  say "edge release $sha (backend release: ${RELEASE:-unknown})"
}

cmd_rollback() {
  local prev
  prev="$(cat "$ROOT/.stack-release" 2>/dev/null || true)"
  [ -n "$prev" ] || die "no previous release is recorded"
  RELEASE="${prev%%[[:space:]]*}"
  EDGE_RELEASE="$RELEASE"
  export RELEASE EDGE_RELEASE
  compose up -d --no-deps backend edge
  wait_ready 600 || die "the backend did not become ready after the rollback"
}

cmd_status() {
  compose ps
  probe_flag
  cap_line
  if [ "$DRY" = 1 ]; then
    say "+ curl $EDGE_URL/actuator/health/readiness"
    say "+ curl $EDGE_URL/api/v1/live-status"
    say "+ tailscale funnel status"
    say "+ pmset -g batt; df -h"
    say "+ memory_pressure; sysctl vm.swapusage kern.memorystatus_vm_pressure_level"
    return 0
  fi
  say "mode: $(current_mode)    readiness: $(ready_code)"
  say "live-status: $(curl -s -m 5 "$EDGE_URL/api/v1/live-status" 2>/dev/null || printf unreachable)"
  local db spent
  db=shromikai
  [ "$(current_mode)" = recorded ] && db=shromikai_recorded
  spent="$(compose exec -T db psql -U shromikai -d "$db" -At \
    -c "select coalesce(sum(cost_usd_micros), 0) / 1000000.0 from daily_spend where day = (now() at time zone 'Asia/Dhaka')::date" 2>/dev/null || printf '?')"
  if [ "$(current_mode)" = recorded ]; then
    say "replayed cost today (US\$, database $db): $spent    (bookkeeping of the replay, not spend)"
  else
    say "spent today (US\$, database $db): $spent"
  fi
  local ts
  ts="$(command -v tailscale || true)"
  [ -n "$ts" ] || ts=/Applications/Tailscale.app/Contents/MacOS/Tailscale
  "$ts" funnel status 2>&1 | head -5 || true
  pmset -g batt 2>/dev/null | head -2 || true
  say "disk free: $(free_gb) GB"
  host_pressure || true
}

# One look of the watchdog: restart what failed, warn, and after 15 minutes without readiness in
# live mode fall back to recorded mode (the browser already shows the labelled replay meanwhile).
watch_once() {
  local code now since flag="$ROOT/.stack-notready-since" busy
  now="$(date +%s)"
  if [ -f "$ROOT/.stack-stopped" ]; then
    say "watch: the stack is stopped on purpose (stack.sh up starts it again)"
    return 0
  fi
  if [ -f "$ROOT/.stack-busy" ]; then
    busy="$(head -1 "$ROOT/.stack-busy")"
    case "$busy" in ''|*[!0-9]*) busy=0 ;; esac
    if [ $((now - busy)) -lt 1200 ]; then
      say "watch: an operation is running, leaving it alone"
      return 0
    fi
  fi
  code="$(ready_code)"
  if [ "$code" = 200 ]; then
    rm -f "$flag"
  else
    [ -f "$flag" ] || printf '%s\n' "$now" > "$flag"
    since="$(cat "$flag")"
    if [ $((now - since)) -ge 900 ] && [ "$(current_mode)" = live ]; then
      case ",$(env_get COMPOSE_PROFILES)," in
        *,docker-ollama,*)
          say "not ready for 15 minutes: switching to mode recorded"
          notify "Live mode was not ready for 15 minutes; switched to the recorded replay"
          (cmd_mode recorded) || true ;;
        *)
          # recorded mode replays only with CPU embeddings (the container Ollama); with the native
          # Ollama it would answer not-recorded, so the mode stays and the browser shows the replay
          say "not ready for 15 minutes: the browser shows the recorded replay; mode stays live"
          notify "Live mode was not ready for 15 minutes; the front door shows the recorded replay" ;;
      esac
      rm -f "$flag"
    else
      compose up -d db gotenberg backend edge || true
    fi
  fi
  if [ "$(env_get EDGE_PROBE)" = 1 ] && [ "$(env_get EDGE_PROBE_UNTIL)" -le "$(date +%s)" ] 2>/dev/null; then
    cmd_probe off
  fi
  if [ "$DRY" = 0 ] && [ "${STACK_SKIP_HOST_CHECKS:-0}" != 1 ]; then
    if on_battery; then notify_limited battery "The Mac is on battery power"; fi
    if [ "$(free_gb)" -lt 10 ]; then notify_limited disk "Less than 10 GB of disk is free"; fi
  fi
  return 0
}

cmd_watch() {
  if [ "${1:-}" = "--once" ]; then watch_once; return 0; fi
  while true; do
    watch_once
    sleep 30
  done
}

cmd_probe() {
  case "${1:-}" in
    on)
      local minutes="${2:-30}" until
      case "$minutes" in ''|*[!0-9]*) die "usage: stack.sh probe on [minutes 1-120]" ;; esac
      [ "$minutes" -ge 1 ] && [ "$minutes" -le 120 ] || die "usage: stack.sh probe on [minutes 1-120]"
      [ "$(current_mode)" != live ] || die "the probe is refused in live mode: switch first (stack.sh mode recorded); its routes would be public next to the real API"
      until=$(( $(date +%s) + minutes * 60 ))
      if [ "$DRY" = 1 ]; then
        say "+ set EDGE_PROBE=1 and EDGE_PROBE_UNTIL=<now+$((minutes * 60)) s> in .env (only those lines)"
      else
        set_env EDGE_PROBE 1
        set_env EDGE_PROBE_UNTIL "$until"
      fi
      compose --profile probe up -d probe edge
      say "probe on for $minutes minutes: /api/__probe/* is PUBLIC through the Funnel until $(epoch_time "$until"); it closes itself, or run: scripts/stack.sh probe off" ;;
    off)
      if [ "$DRY" = 1 ]; then
        say "+ set EDGE_PROBE=0 and an empty EDGE_PROBE_UNTIL in .env (only those lines)"
      else
        set_env EDGE_PROBE 0
        set_env EDGE_PROBE_UNTIL ""
      fi
      compose up -d edge
      compose --profile probe rm -sf probe ;;
    *) die "usage: stack.sh probe on [minutes 1-120] | off" ;;
  esac
}

# A command that changes the stack marks itself busy, so the watchdog leaves it alone meanwhile.
case "$CMD" in
  up|down|deploy|deploy-edge|reload|mode|runtime|rollback|probe)
    if [ "$DRY" = 0 ]; then
      date +%s > "$ROOT/.stack-busy"
      trap 'rm -f "$ROOT/.stack-busy"' EXIT
    fi ;;
esac

case "$CMD" in
  preflight) preflight ;;
  up) cmd_up ;;
  down) cmd_down ;;
  status) cmd_status ;;
  mode) cmd_mode "$@" ;;
  runtime) cmd_runtime "$@" ;;
  pressure) cmd_pressure ;;
  reload) cmd_reload ;;
  deploy) cmd_deploy ;;
  deploy-edge) cmd_deploy_edge ;;
  rollback) cmd_rollback ;;
  watch) cmd_watch "$@" ;;
  probe) cmd_probe "$@" ;;
  logs) compose logs -f --tail 100 "$@" ;;
  help|-h|--help) sed -n '2,40p' "$0" ;;
  *) die "unknown command: $CMD (try: stack.sh help)" ;;
esac
