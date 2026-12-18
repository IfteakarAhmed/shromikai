#!/usr/bin/env bash
# The watchdog of the MacBook deployment as a LaunchAgent (ADR-0037, docs/runbook.md).
#
#   scripts/watch-agent.sh [--dry-run] <command>
#
#   check       list every way a second watchdog could run (a terminal `stack.sh watch`)
#   install     copy deploy/mac/com.shromikai.watchdog.plist to ~/Library/LaunchAgents and load it
#   uninstall   unload it and remove the file
#   start|stop  load or unload it (stop keeps the file; it starts again at the next login)
#   status      is it loaded, and what do the last lines of its log say
#
# It touches no container, no model and no data. --dry-run prints the commands with "+" and runs
# none of them. Written for the bash 3.2 of macOS.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LABEL=com.shromikai.watchdog
TEMPLATE="$ROOT/deploy/mac/$LABEL.plist"
TARGET="$HOME/Library/LaunchAgents/$LABEL.plist"
LOG="$HOME/Library/Logs/shromikai-watchdog.log"
DRY=0
if [ "${1:-}" = "--dry-run" ]; then DRY=1; shift; fi
CMD="${1:-help}"
UIDN="$(id -u)"

say() { printf '%s\n' "$*"; }
die() { printf '%s\n' "$*" >&2; exit 1; }
run() { if [ "$DRY" = 1 ]; then printf '+ %s\n' "$*"; else "$@"; fi; }

cmd_check() {
  say "Run one watchdog only (one watchdog = the LaunchAgent $LABEL, not also a terminal running 'stack.sh watch')."
  if [ "$DRY" = 1 ]; then
    say "+ pgrep -fl 'stack.sh watch'; launchctl print gui/$UIDN/$LABEL"
    return 0
  fi
  pgrep -fl 'stack.sh watch' | sed 's/^/running: /' || say "running: no 'stack.sh watch' process"
}

cmd_install() {
  [ -f "$TEMPLATE" ] || die "missing $TEMPLATE"
  if [ "$DRY" = 0 ]; then
    if pgrep -f 'stack.sh watch' >/dev/null 2>&1 && ! launchctl print "gui/$UIDN/$LABEL" >/dev/null 2>&1; then
      die "a 'stack.sh watch' is already running (terminal?): stop it first, then install"
    fi
    mkdir -p "$HOME/Library/LaunchAgents" "$HOME/Library/Logs"
    sed -e "s|__ROOT__|$ROOT|g" -e "s|__HOME__|$HOME|g" "$TEMPLATE" > "$TARGET"
    plutil -lint "$TARGET" >/dev/null
  else
    say "+ sed 's|__ROOT__|$ROOT|g; s|__HOME__|\$HOME|g' $TEMPLATE > $TARGET"
  fi
  run launchctl bootstrap "gui/$UIDN" "$TARGET"
  say "installed $LABEL; it starts at every login. Check: scripts/watch-agent.sh status"
}

cmd_uninstall() {
  run launchctl bootout "gui/$UIDN/$LABEL" || true
  run rm -f "$TARGET"
}

cmd_start() { run launchctl bootstrap "gui/$UIDN" "$TARGET"; }
cmd_stop() { run launchctl bootout "gui/$UIDN/$LABEL"; }

cmd_status() {
  if [ "$DRY" = 1 ]; then
    say "+ launchctl print gui/$UIDN/$LABEL; tail -n 5 $LOG"
    return 0
  fi
  if launchctl print "gui/$UIDN/$LABEL" >/dev/null 2>&1; then say "agent: loaded"; else say "agent: not loaded"; fi
  tail -n 5 "$LOG" 2>/dev/null | sed 's/^/log: /' || say "log: none yet"
}

case "$CMD" in
  check) cmd_check ;;
  install) cmd_install ;;
  uninstall) cmd_uninstall ;;
  start) cmd_start ;;
  stop) cmd_stop ;;
  status) cmd_status ;;
  help|-h|--help) sed -n '2,13p' "$0" ;;
  *) die "usage: scripts/watch-agent.sh [--dry-run] check|install|uninstall|start|stop|status" ;;
esac
