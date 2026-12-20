#!/usr/bin/env bash
# Rehearsal drills (docs/runbook.md "Drill day"): watches the paths to the stack and prints a line
# whenever an answer changes, a gap (the Mac slept) and, at the end, how long each path was down.
# It only reads: GET live-status through the edge, through the Funnel, optionally through the
# Vercel preview (PROBE_BASE_URL), and the version of the native Ollama. It starts no analysis and
# cannot spend money or call a cloud model.
#
#   scripts/drill-poll.sh <label> [seconds]      default 900 s; stop earlier with Ctrl-C
#   scripts/drill-poll.sh --list                 print what is watched, send nothing
#
# The log goes to ~/Library/Logs/shromikai-drill-<label>.log as well. Written for bash 3.2.
set -uo pipefail

FUNNEL="${FUNNEL_URL:-https://shromikai.tail1d4248.ts.net}"
EDGE="${EDGE_URL:-http://127.0.0.1:8088}"
OLLAMA="${OLLAMA_PROBE_URL:-http://127.0.0.1:11434}"
VERCEL="${PROBE_BASE_URL:-}"

NAMES=(edge funnel ollama)
URLS=("$EDGE/api/v1/live-status" "$FUNNEL/api/v1/live-status" "$OLLAMA/api/version")
if [ -n "$VERCEL" ]; then NAMES+=(vercel); URLS+=("${VERCEL%/}/api/v1/live-status"); fi

if [ "${1:-}" = "--list" ]; then
  i=0
  while [ "$i" -lt "${#NAMES[@]}" ]; do printf '%s  GET %s\n' "${NAMES[$i]}" "${URLS[$i]}"; i=$((i + 1)); done
  exit 0
fi
LABEL="${1:-}"
[ -n "$LABEL" ] || { echo "usage: scripts/drill-poll.sh <label> [seconds]   |   --list" >&2; exit 1; }
SECONDS_TOTAL="${2:-900}"
LOG="$HOME/Library/Logs/shromikai-drill-$LABEL.log"
mkdir -p "$HOME/Library/Logs"
: > "$LOG"

out() { printf '%s\n' "$*" | tee -a "$LOG"; }

n="${#NAMES[@]}"
last=(); bad_since=(); down_total=(); first_ok_after=(); ever_bad=()
i=0; while [ "$i" -lt "$n" ]; do last+=(""); bad_since+=(0); down_total+=(0); first_ok_after+=(""); ever_bad+=(0); i=$((i + 1)); done

start="$(date +%s)"
prev="$start"
out "drill $LABEL: watching ${NAMES[*]} every 2 s for up to $SECONDS_TOTAL s (Ctrl-C ends it)"
summary() {
  out "--- summary $LABEL (down = time between the first non-200 and the next 200)"
  i=0
  while [ "$i" -lt "$n" ]; do
    if [ "${ever_bad[$i]}" = 1 ]; then
      out "${NAMES[$i]}: total down ${down_total[$i]} s; last recovery at +${first_ok_after[$i]} s since start"
    else
      out "${NAMES[$i]}: never down while watched"
    fi
    i=$((i + 1))
  done
  out "log: $LOG"
}
trap 'summary; exit 0' INT TERM

while :; do
  now="$(date +%s)"
  [ $((now - start)) -lt "$SECONDS_TOTAL" ] || break
  if [ $((now - prev)) -gt 10 ]; then
    out "$(date +%H:%M:%S) GAP of $((now - prev)) s in this script: the Mac was asleep or suspended"
  fi
  prev="$now"
  i=0
  while [ "$i" -lt "$n" ]; do
    code="$(curl -s -o /dev/null -m 4 -w '%{http_code}' "${URLS[$i]}" 2>/dev/null)"
    [ -n "$code" ] || code=000
    if [ "$code" != "${last[$i]}" ]; then
      out "$(date +%H:%M:%S) +$((now - start))s ${NAMES[$i]}: ${last[$i]:-start} -> $code"
      if [ "$code" != 200 ] && [ "${bad_since[$i]}" = 0 ]; then bad_since[$i]="$now"; ever_bad[$i]=1; fi
      if [ "$code" = 200 ] && [ "${bad_since[$i]}" != 0 ]; then
        down_total[$i]=$(( ${down_total[$i]} + now - ${bad_since[$i]} ))
        bad_since[$i]=0
        first_ok_after[$i]=$((now - start))
      fi
      last[$i]="$code"
    fi
    i=$((i + 1))
  done
  sleep 2
done
summary
