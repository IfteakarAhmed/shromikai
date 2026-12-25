#!/usr/bin/env bash
# Smoke test of the Vercel front door (ADR-0037). It starts NO analysis and renders no memo: nothing
# here can spend money or call a cloud model. It checks that the site, the static replay files and
# the rewrite to the Funnel work, and that the cookies and HSTS survive.
#
#   scripts/smoke-vercel.sh https://<vercel-url>
#   scripts/smoke-vercel.sh --list https://<vercel-url>     # print the checks, send nothing
set -uo pipefail

LIST=0
if [ "${1:-}" = "--list" ]; then LIST=1; shift; fi
# the preview URL is the first argument, or PROBE_BASE_URL from the environment
case "${1:-}" in
  https://*|http://*|ftp://*) BASE="$1"; shift ;;
  *) BASE="${PROBE_BASE_URL:-}" ;;
esac
case "$BASE" in https://*) ;; *) echo "usage: scripts/smoke-vercel.sh [--list] https://<vercel-url>   (or set PROBE_BASE_URL)" >&2; exit 1 ;; esac
BASE="${BASE%/}"
# A browser sends the page's Origin on every POST; the API refuses one that is not in CORS_ORIGINS.
# SITE_ORIGIN lets a preview deployment be checked as the public site (previews are not allowed).
ORIGIN="${SITE_ORIGIN:-$BASE}"
if [ "$LIST" = 1 ]; then
  cat <<'LIST'
1 the site and its pages answer 200 (/, /docs, /demo-user)
2 static replay files answer: /replay/meta.bn.json, /replay/memo.bn.pdf is a PDF
3 live-status through the rewrite is JSON with a boolean live and is not cached
4 meta through the rewrite reaches the backend (JSON with a name)
5 demo login with the site's Origin is accepted, and its cookie flags: HttpOnly, Secure, SameSite=Strict
6 hsts header on the API
LIST
  exit 0
fi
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
json() { python3 -I -c "import json,sys; d=json.load(open(sys.argv[1])); print(eval(sys.argv[2], {'d': d}))" "$1" "$2" 2>/dev/null; }

for page in / /docs /demo-user; do
  code=$(curl -sS -m 30 -o /dev/null -w '%{http_code}' "$BASE$page")
  if [ "$code" = 200 ]; then pass "1 GET $page 200"; else fail "1 GET $page (HTTP $code)"; fi
done

code=$(curl -sS -m 30 -o "$TMP/m.json" -w '%{http_code}' "$BASE/replay/meta.bn.json")
if [ "$code" = 200 ] && [ -n "$(json "$TMP/m.json" "d.get('name')")" ]; then pass "2 static replay files: meta.bn.json"; else fail "2 replay meta (HTTP $code)"; fi
curl -sS -m 60 -o "$TMP/memo.pdf" "$BASE/replay/memo.bn.pdf"
if [ "$(head -c 4 "$TMP/memo.pdf")" = "%PDF" ]; then pass "2 static replay files: memo.bn.pdf is a PDF"; else fail "2 replay memo is not a PDF"; fi

curl -sS -m 30 -D "$TMP/ls.h" -o "$TMP/ls.json" "$BASE/api/v1/live-status"
if [ "$(json "$TMP/ls.json" "isinstance(d['live'], bool)")" = True ]; then
  pass "3 live-status: live=$(json "$TMP/ls.json" "d['live']") reason=$(json "$TMP/ls.json" "d['reason']")"
else fail "3 live-status is not JSON with a boolean live (the front door would show the replay)"; fi
if grep -qi '^x-vercel-cache: *HIT' "$TMP/ls.h"; then fail "3 live-status was served from the CDN cache"; else pass "3 live-status not cached"; fi

code=$(curl -sS -m 30 -o "$TMP/meta.json" -w '%{http_code}' "$BASE/api/v1/meta")
if [ "$code" = 200 ] && [ -n "$(json "$TMP/meta.json" "d.get('name')")" ]; then pass "4 meta through the rewrite reaches the backend"; else fail "4 meta through the rewrite (HTTP $code)"; fi

code=$(curl -sS -m 30 -X POST -H "Origin: $ORIGIN" -D "$TMP/l.h" -o /dev/null -w '%{http_code}' "$BASE/api/v1/auth/demo/worker")
case "$code" in
  200) pass "5 sign-in with the site's Origin: HTTP 200" ;;
  403) fail "5 sign-in with the site's Origin: HTTP 403 (is $ORIGIN in CORS_ORIGINS?)" ;;
  *) fail "5 sign-in with the site's Origin: HTTP $code" ;;
esac
cookie="$(grep -i '^set-cookie:' "$TMP/l.h" | head -1)"
if printf %s "$cookie" | grep -qi 'httponly' && printf %s "$cookie" | grep -qi 'secure' && printf %s "$cookie" | grep -qi 'samesite=strict'; then
  pass "5 cookie flags: HttpOnly, Secure, SameSite=Strict"
else fail "5 cookie flags"; fi

if curl -sSI -m 30 "$BASE/api/v1/meta" | grep -qi '^strict-transport-security:'; then pass "6 hsts header on the API"; else fail "6 no hsts header"; fi

[ "$fails" -eq 0 ] && { echo "ALL CHECKS PASSED"; exit 0; } || { echo "$fails CHECK(S) FAILED"; exit 1; }
