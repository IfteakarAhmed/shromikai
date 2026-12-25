#!/usr/bin/env bash
# Rehearsal probes of the Vercel rewrite and Tailscale Funnel (ADR-0037, docs/runbook.md). They answer
# what the plan leaves open: how long may a request wait, does a stream stay open, how large may a
# body be, which header carries the real client address, is an API answer ever cached, do the cookies
# and HSTS survive. Nothing here starts an analysis or touches a model: no spend, no cloud call.
#
#   scripts/stack.sh probe on                       # the probe service behind the edge (never in the final start)
#   scripts/probe-vercel.sh https://<vercel-url>    # all steps (or: export PROBE_BASE_URL=https://<vercel-url>)
#   VERCEL_PROTECTION_BYPASS: only if Deployment Protection is on; export it silently (read -rs), never paste it
#   scripts/probe-vercel.sh https://<vercel-url> delay sse   # chosen steps: headers spoof delay sse body blob limit cache cookies
#   scripts/probe-vercel.sh --list https://<vercel-url>       # print the steps and send nothing
#   scripts/stack.sh probe off
#
# Prints PASS, FAIL or INFO per step and never prints a secret. Written for the bash 3.2 of macOS.
set -uo pipefail

LIST=0
if [ "${1:-}" = "--list" ]; then LIST=1; shift; fi
# the preview URL is the first argument, or PROBE_BASE_URL from the environment
case "${1:-}" in
  https://*|http://*|ftp://*) BASE="$1"; shift ;;
  *) BASE="${PROBE_BASE_URL:-}" ;;
esac
case "$BASE" in https://*) ;; *) echo "usage: scripts/probe-vercel.sh [--list] https://<vercel-url> [step ...]   (or set PROBE_BASE_URL)" >&2; exit 1 ;; esac
BASE="${BASE%/}"
# A browser sends the page's Origin on every POST; the API refuses one that is not in CORS_ORIGINS.
ORIGIN="${SITE_ORIGIN:-$BASE}"
STEPS="${*:-headers spoof delay sse body blob limit cache cookies}"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
# Vercel Deployment Protection bypass, only if the owner exports VERCEL_PROTECTION_BYPASS (never a
# command-line argument, so it does not show in the process list, and never printed).
if [ -n "${VERCEL_PROTECTION_BYPASS:-}" ]; then
  (umask 077; printf 'x-vercel-protection-bypass: %s\n' "$VERCEL_PROTECTION_BYPASS" > "$TMP/bypass.h")
  curl() { command curl -H "@$TMP/bypass.h" "$@"; }
fi
fails=0
pass() { printf 'PASS  %s\n' "$1"; }
fail() { printf 'FAIL  %s\n' "$1"; fails=$((fails + 1)); }
info() { printf 'INFO  %s\n' "$1"; }
json() { python3 -I -c "import json,sys; d=json.load(open(sys.argv[1])); print(eval(sys.argv[2], {'d': d}))" "$1" "$2" 2>/dev/null; }

list_steps() {
  cat <<'LIST'
headers: client-ip headers the edge receives through Vercel and the Funnel (decides CLIENT_IP_HEADER)
spoof:   spoofed client-ip headers (X-Forwarded-For, X-Real-IP, X-Vercel-Forwarded-For set by the caller): which one is overwritten
delay:   delay 100 s, delay 115 s, delay 125 s (first byte after N seconds; the answer must arrive)
sse:     sse 200 s (a stream with a tick every 5 s must stay open and deliver every tick)
body:    body 1 MB, body 4 MB, body 5 MB, body 6 MB, body 7 MB, body 8 MB, body 9 MB, body 10 MB (POST sizes; the edge accepts 11 MB; a failure names the layer that answered)
blob:    blob 12 MB (a large download arrives whole)
limit:   per-ip limit (25 quick demo logins: does a 429 appear, and after how many)
cache:   cache of an api answer (live-status twice: x-vercel-cache, age and cache-control)
cookies: cookies and hsts (refresh cookie flags, no Domain; Strict-Transport-Security on the API)
LIST
}

step_headers() {
  curl -sS -m 30 -o "$TMP/h.json" "$BASE/api/__probe/headers" \
    && info "client-ip headers: $(json "$TMP/h.json" "d['headers']")" \
    || fail "headers: no answer (is 'scripts/stack.sh probe on' running?)"
}

step_spoof() {
  curl -sS -m 30 -H 'X-Forwarded-For: 203.0.113.9' -H 'X-Real-IP: 203.0.113.9' \
    -H 'X-Vercel-Forwarded-For: 203.0.113.9' -o "$TMP/s.json" "$BASE/api/__probe/headers" \
    || { fail "spoof: no answer"; return; }
  for h in x-forwarded-for x-real-ip x-vercel-forwarded-for; do
    v="$(json "$TMP/s.json" "d['headers'].get('$h', '')")"
    case "$v" in
      *203.0.113.9*) info "spoof: $h keeps the caller's value ($v): do NOT trust it alone" ;;
      '') info "spoof: $h not present at the edge" ;;
      *) pass "spoof: $h was overwritten ($v): a candidate for CLIENT_IP_HEADER" ;;
    esac
  done
}

step_delay() {
  local s code t
  for s in 100 115 125; do
    out="$(curl -sS -m $((s + 25)) -o "$TMP/d.json" -w '%{http_code} %{time_total}' "$BASE/api/__probe/delay?s=$s" 2>&1)"
    code="${out%% *}"; t="${out##* }"
    if [ "$code" = 200 ]; then pass "delay $s s: HTTP 200 after $t s"; else fail "delay $s s: $out"; fi
  done
}

step_sse() {
  curl -sSN -m 230 -o "$TMP/sse.txt" "$BASE/api/__probe/sse?seconds=200&every=5" 2>"$TMP/sse.err"
  ticks="$(grep -c '^event: tick' "$TMP/sse.txt" 2>/dev/null || true)"
  last="$(grep '^data:' "$TMP/sse.txt" | tail -1 | sed 's/.*elapsedSeconds":\([0-9]*\).*/\1/')"
  if [ "${ticks:-0}" -ge 39 ] && [ "${last:-0}" -ge 195 ]; then pass "sse 200 s: $ticks ticks, last at $last s"
  else fail "sse 200 s: $ticks ticks, last at ${last:-?} s ($(head -c 120 "$TMP/sse.err"))"; fi
}

step_body() {
  # The size ladder bisects the boundary: set PROBE_BODY_MB="6 7" to try other sizes. Run it against the
  # Vercel URL and against the Funnel URL to see which layer refuses (the answer's server header says).
  local mb code
  for mb in ${PROBE_BODY_MB:-1 4 5 6 7 8 9 10}; do
    head -c $((mb * 1024 * 1024)) /dev/zero > "$TMP/body.bin"
    code="$(curl -sS -m 120 -X POST -H "Origin: $ORIGIN" -H 'Content-Type: application/octet-stream' --data-binary "@$TMP/body.bin" \
      -D "$TMP/body.h" -o "$TMP/size.json" -w '%{http_code}' "$BASE/api/__probe/size" 2>&1)"
    if [ "$code" = 200 ] && [ "$(json "$TMP/size.json" "d['received']")" = "$((mb * 1024 * 1024))" ]; then pass "body $mb MB: arrived whole"
    else
      server="$(grep -i '^server:' "$TMP/body.h" 2>/dev/null | head -1 | tr -d '\r' | cut -d' ' -f2-)"
      vid="$(grep -i '^x-vercel-id:' "$TMP/body.h" 2>/dev/null | head -1 | tr -d '\r' | cut -d' ' -f2-)"
      fail "body $mb MB: HTTP $code server=${server:-none} x-vercel-id=${vid:-none} answer=$(head -c 80 "$TMP/size.json" 2>/dev/null | tr -d '\n')"
    fi
  done
}

step_blob() {
  out="$(curl -sS -m 120 -o /dev/null -w '%{http_code} %{size_download}' "$BASE/api/__probe/blob?mb=12" 2>&1)"
  if [ "${out%% *}" = 200 ] && [ "${out##* }" = "$((12 * 1024 * 1024))" ]; then pass "blob 12 MB: arrived whole"; else fail "blob 12 MB: $out"; fi
}

step_limit() {
  local i code first=0
  for i in $(seq 1 25); do
    code="$(curl -sS -m 30 -X POST -H "Origin: $ORIGIN" -o /dev/null -w '%{http_code}' "$BASE/api/v1/auth/demo/worker" 2>&1)"
    if [ "$code" = 429 ] && [ "$first" = 0 ]; then first="$i"; fi
  done
  if [ "$first" != 0 ]; then info "per-ip limit: first 429 at request $first (behind Vercel this is per the address the backend sees; see headers and spoof)"
  else info "per-ip limit: no 429 in 25 requests"; fi
}

step_cache() {
  curl -sSI -m 30 "$BASE/api/v1/live-status" > "$TMP/c1.h"; sleep 2
  curl -sSI -m 30 "$BASE/api/v1/live-status" > "$TMP/c2.h"
  xv="$(grep -i '^x-vercel-cache:' "$TMP/c2.h" | tr -d '\r' | cut -d' ' -f2)"
  age="$(grep -i '^age:' "$TMP/c2.h" | tr -d '\r' | cut -d' ' -f2)"
  cc="$(grep -i '^cache-control:' "$TMP/c2.h" | tr -d '\r' | cut -d' ' -f2-)"
  if [ "$xv" = HIT ] || [ "${age:-0}" -gt 0 ] 2>/dev/null; then fail "cache of an api answer: x-vercel-cache=$xv age=$age cache-control=$cc"
  else pass "cache of an api answer: not cached (x-vercel-cache=${xv:-none} age=${age:-none} cache-control=$cc)"; fi
}

step_cookies() {
  curl -sS -m 30 -X POST -H "Origin: $ORIGIN" -D "$TMP/l.h" -o /dev/null "$BASE/api/v1/auth/demo/worker"
  cookie="$(grep -i '^set-cookie:' "$TMP/l.h" | head -1)"
  if printf %s "$cookie" | grep -qi 'httponly' && printf %s "$cookie" | grep -qi 'secure' \
     && printf %s "$cookie" | grep -qi 'samesite=strict' && ! printf %s "$cookie" | grep -qi 'domain='; then
    pass "cookies: HttpOnly, Secure, SameSite=Strict, no Domain"
  else fail "cookies: flags are not as expected"; fi
  if curl -sSI -m 30 "$BASE/api/v1/meta" | grep -qi '^strict-transport-security:'; then pass "hsts: header present on the API"
  else fail "hsts: no Strict-Transport-Security header on the API"; fi
}

if [ "$LIST" = 1 ]; then list_steps; exit 0; fi
for s in $STEPS; do
  case "$s" in
    headers|spoof|delay|sse|body|blob|limit|cache|cookies) "step_$s" ;;
    *) echo "unknown step: $s" >&2; exit 1 ;;
  esac
done
[ "$fails" -eq 0 ] && { echo "ALL PROBES PASSED"; exit 0; } || { echo "$fails PROBE(S) FAILED"; exit 1; }
