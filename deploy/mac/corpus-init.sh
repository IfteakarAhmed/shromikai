#!/bin/sh
# One-shot job (compose service corpus-init, ADR-0037). Restores the public statute corpus into the
# live database when it is empty, then copies it into the recorded-mode database "shromikai_recorded",
# so recorded rehearsals keep their own spend ledger and accounts. Idempotent. The dump holds public
# statute text only (scripts/export-corpus.sh); no user, token, audit or analysis row.
set -eu
HOST=db
USER_NAME=shromikai
PSQL="psql -q -h $HOST -U $USER_NAME -v ON_ERROR_STOP=1"

[ -s /corpus.dump ] || { echo "corpus.dump is missing: run scripts/export-corpus.sh and set CORPUS_DUMP" >&2; exit 1; }

$PSQL -d shromikai -c "create extension if not exists vector" -c "create extension if not exists citext" >/dev/null
LOADED=0
if [ "$($PSQL -At -d shromikai -c "select to_regclass('public.law_act') is not null")" = "t" ]; then
  LOADED="$($PSQL -At -d shromikai -c "select count(*) from law_act")"
fi
if [ "$LOADED" = "0" ]; then
  echo "restoring the statute corpus (public statute text only)"
  pg_restore -h $HOST -U $USER_NAME -d shromikai --no-owner --no-acl --no-comments --exit-on-error /corpus.dump
fi
echo "corpus ready: $($PSQL -At -d shromikai -c "select count(*) from law_section") sections"

if [ "$($PSQL -At -d postgres -c "select count(*) from pg_database where datname='shromikai_recorded'")" = "0" ]; then
  # A template copy needs no other connection to the source database; the backend is not up yet.
  $PSQL -d postgres -c "create database shromikai_recorded template shromikai"
  echo "created shromikai_recorded"
fi
