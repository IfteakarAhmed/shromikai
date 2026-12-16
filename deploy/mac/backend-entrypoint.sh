#!/usr/bin/env bash
# Starts the backend of the MacBook deployment (ADR-0037) in one of two modes and refuses to start a
# unsafe one. Secrets arrive as environment variables from the git-ignored .env and are never echoed.
#
#   MODE=recorded  profiles demo,fake-models,local-embeddings; every API key is removed from the
#                  process; its own database (shromikai_recorded), so its recorded spend never
#                  counts against the live daily cap. Needs no key and cannot spend.
#   MODE=live      profile demo with the real models; needs ANTHROPIC_API_KEY, the caps and the
#                  secrets. GEMINI_* is always removed: Gemini is evaluation only.
#
# DRY_RUN=1 prints the resulting settings (names and non-secret values) and exits without starting
# Java; the tests use it.
set -euo pipefail

die() { printf '{"msg":"%s","level":"ERROR"}\n' "$*" >&2; exit 1; }
log() { printf '{"msg":"%s"}\n' "$*"; }

MODE="${MODE:-recorded}"
case "$MODE" in live|recorded) ;; *) die "MODE must be live or recorded" ;; esac

[ -n "${JWT_SECRET:-}" ] || die "JWT_SECRET is not set"
[ "$(printf %s "$JWT_SECRET" | wc -c | tr -d ' ')" -ge 32 ] || die "JWT_SECRET must have at least 32 bytes"
[ -n "${DEMO_PASSWORD:-}" ] || die "DEMO_PASSWORD is not set"
[ "${#DEMO_PASSWORD}" -ge 12 ] || die "DEMO_PASSWORD must have at least 12 characters"
[ -n "${DB_PASSWORD:-}" ] || die "DB_PASSWORD is not set"
[ -n "${CORS_ORIGINS:-}" ] || die "CORS_ORIGINS is not set"

# Gemini is evaluation only: whatever the environment holds, the process never sees it.
unset GEMINI_API_KEY GEMINI_MODEL GEMINI_JUDGE_MODEL GEMINI_PRICE_IN GEMINI_PRICE_OUT \
      GEMINI_DATA_POLICY GEMINI_RPM GEMINI_RPD GEMINI_THINKING_LEVEL

if [ "$MODE" = "live" ]; then
  [ -n "${ANTHROPIC_API_KEY:-}" ] || die "MODE=live needs ANTHROPIC_API_KEY"
  [ -n "${SHROMIKAI_BUDGET_DAILYUSD:-}" ] || die "MODE=live needs SHROMIKAI_BUDGET_DAILYUSD"
  [ -n "${SHROMIKAI_BUDGET_PERANALYSISUSD:-}" ] || die "MODE=live needs SHROMIKAI_BUDGET_PERANALYSISUSD"
  export SPRING_PROFILES_ACTIVE="demo"
  export DB_URL="jdbc:postgresql://db:5432/shromikai"
else
  # Recorded answers are priced at their original cost; with no key nothing can be spent, and the
  # recorded database is separate from the live one, so the daily cap of the live ledger is untouched.
  unset ANTHROPIC_API_KEY
  export SPRING_PROFILES_ACTIVE="demo,fake-models,local-embeddings"
  export SHROMIKAI_FAKE_MODELS_DEFAULT_CASE="syn-en-02-worker"
  export SHROMIKAI_BUDGET_DAILYUSD=1000000
  export DB_URL="jdbc:postgresql://db:5432/shromikai_recorded"
fi
export DB_USER=shromikai
export SERVER_ADDRESS=0.0.0.0
# The local PII model call timeout and the text limit are pinned by the deployment (ADR-0034, 0037).
export SHROMIKAI_MODELS_LOCALPIITIMEOUT="${SHROMIKAI_MODELS_LOCALPIITIMEOUT:-120s}"
export SHROMIKAI_INTAKE_MAXTEXTCHARACTERS="${SHROMIKAI_INTAKE_MAXTEXTCHARACTERS:-5000}"
export SHROMIKAI_AUTH_HSTS="${SHROMIKAI_AUTH_HSTS:-true}"
export SHROMIKAI_API_CLIENTIPHEADER="${CLIENT_IP_HEADER:-}"

if [ "${DRY_RUN:-0}" = "1" ]; then
  # Names and non-secret values only; a secret is reported as set or unset.
  for name in MODE SPRING_PROFILES_ACTIVE DB_URL SHROMIKAI_BUDGET_DAILYUSD SHROMIKAI_BUDGET_PERANALYSISUSD \
      SHROMIKAI_MODELS_LOCALPIITIMEOUT SHROMIKAI_INTAKE_MAXTEXTCHARACTERS SHROMIKAI_AUTH_HSTS \
      SHROMIKAI_PRIVACY_MAXCONCURRENTREDACTIONS SHROMIKAI_ANALYSIS_MAXRUNNING SHROMIKAI_API_CLIENTIPHEADER \
      OLLAMA_URL CORS_ORIGINS; do
    printf '%s=%s\n' "$name" "${!name:-}"
  done
  for name in ANTHROPIC_API_KEY GEMINI_API_KEY GEMINI_MODEL JWT_SECRET DEMO_PASSWORD DB_PASSWORD; do
    if [ -n "${!name:-}" ]; then printf '%s=<set>\n' "$name"; else printf '%s=<unset>\n' "$name"; fi
  done
  exit 0
fi

log "starting ShromikAI backend in mode $MODE"
# No heap dump (memory may hold contract text, R-02); the demo fixtures are on the class path.
exec java -Xms256m -Xmx1g -XX:-HeapDumpOnOutOfMemoryError -XX:+ExitOnOutOfMemoryError \
  -Dfile.encoding=UTF-8 -Dloader.path=/app/demo-fixtures \
  -cp app.jar org.springframework.boot.loader.launch.PropertiesLauncher
