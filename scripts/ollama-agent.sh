#!/usr/bin/env bash
# The one launch method of the native Ollama of the MacBook deployment (ADR-0037, docs/runbook.md).
#
#   scripts/ollama-agent.sh [--dry-run] <command>
#
#   check       list every way a second Ollama server could start (Ollama.app, brew services, a terminal)
#   install     copy deploy/mac/com.shromikai.ollama.plist to ~/Library/LaunchAgents and load it
#   uninstall   unload it and remove the file
#   start|stop  load or unload it (stop keeps the file; it starts again at the next login)
#   status      is it loaded, and does 127.0.0.1:11434 answer
#
# It never touches models (no pull, no rm) and never deletes data. --dry-run prints the commands
# with "+" and runs none of them. Written for the bash 3.2 of macOS.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LABEL=com.shromikai.ollama
TEMPLATE="$ROOT/deploy/mac/$LABEL.plist"
TARGET="$HOME/Library/LaunchAgents/$LABEL.plist"
PORT=11434
DRY=0
if [ "${1:-}" = "--dry-run" ]; then DRY=1; shift; fi
CMD="${1:-help}"
UIDN="$(id -u)"

say() { printf '%s\n' "$*"; }
die() { printf '%s\n' "$*" >&2; exit 1; }
run() { if [ "$DRY" = 1 ]; then printf '+ %s\n' "$*"; else "$@"; fi; }

cmd_check() {
  say "Ways a second Ollama server could start (only the LaunchAgent $LABEL should):"
  say "1. Ollama.app (/Applications/Ollama.app): opening it starts its own server on $PORT."
  say "   Its login item must be off: System Settings > General > Login Items & Extensions > Ollama."
  say "   Do not open the app while the agent runs."
  say "2. brew services: must say 'none' for ollama (stop it with: brew services stop ollama)."
  say "3. A terminal running 'ollama serve' (also launchd's own children when the agent is loaded)."
  if [ "$DRY" = 1 ]; then
    say "+ ls -ld /Applications/Ollama.app; brew services list; pgrep -fl 'ollama serve'; lsof -nP -iTCP:$PORT -sTCP:LISTEN"
    return 0
  fi
  ls -ld /Applications/Ollama.app 2>/dev/null | sed 's/^/found: /' || true
  command -v ollama | sed 's/^/ollama on PATH: /' || true
  brew services list 2>/dev/null | grep -i ollama | sed 's/^/brew services: /' || say "brew services: no ollama entry"
  pgrep -fl 'ollama serve' | sed 's/^/running: /' || say "running: no 'ollama serve' process"
  lsof -nP -iTCP:$PORT -sTCP:LISTEN 2>/dev/null | sed 's/^/listening on port: /' || say "nothing listens on port $PORT"
}

cmd_install() {
  [ -f "$TEMPLATE" ] || die "missing $TEMPLATE"
  if [ "$DRY" = 0 ]; then
    [ -x /opt/homebrew/bin/ollama ] || die "/opt/homebrew/bin/ollama is not installed (brew install ollama)"
    if lsof -nP -iTCP:$PORT -sTCP:LISTEN >/dev/null 2>&1 \
       && ! launchctl print "gui/$UIDN/$LABEL" >/dev/null 2>&1; then
      die "something else already listens on port $PORT: run 'scripts/ollama-agent.sh check' and stop it first"
    fi
    mkdir -p "$HOME/Library/LaunchAgents" "$HOME/Library/Logs"
    sed "s|__HOME__|$HOME|g" "$TEMPLATE" > "$TARGET"
    plutil -lint "$TARGET" >/dev/null
  else
    say "+ sed 's|__HOME__|\$HOME|g' $TEMPLATE > $TARGET"
  fi
  run launchctl bootstrap "gui/$UIDN" "$TARGET"
  say "installed $LABEL; it starts at every login. Check: scripts/ollama-agent.sh status"
}

cmd_uninstall() {
  run launchctl bootout "gui/$UIDN/$LABEL" || true
  run rm -f "$TARGET"
}

cmd_start() { run launchctl bootstrap "gui/$UIDN" "$TARGET"; }
cmd_stop() { run launchctl bootout "gui/$UIDN/$LABEL"; }

cmd_status() {
  if [ "$DRY" = 1 ]; then
    say "+ launchctl print gui/$UIDN/$LABEL; curl http://127.0.0.1:$PORT/api/version"
    return 0
  fi
  if launchctl print "gui/$UIDN/$LABEL" >/dev/null 2>&1; then say "agent: loaded"; else say "agent: not loaded"; fi
  curl -fs -m 3 "http://127.0.0.1:$PORT/api/version" | sed 's/^/server: /' || say "server: no answer on port $PORT"
  curl -fs -m 3 "http://127.0.0.1:$PORT/api/tags" | grep -o '"name":"[^"]*"' | sed 's/^/model: /' || true
}

case "$CMD" in
  check) cmd_check ;;
  install) cmd_install ;;
  uninstall) cmd_uninstall ;;
  start) cmd_start ;;
  stop) cmd_stop ;;
  status) cmd_status ;;
  help|-h|--help) sed -n '2,14p' "$0" ;;
  *) die "usage: scripts/ollama-agent.sh [--dry-run] check|install|uninstall|start|stop|status" ;;
esac
