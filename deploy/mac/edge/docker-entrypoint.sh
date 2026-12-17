#!/bin/sh
# The rehearsal probe routes (/api/__probe/*) are public through the Funnel while they exist, so
# they exist only when ALL of these hold (ADR-0037): EDGE_PROBE=1, the mode is not live, and
# EDGE_PROBE_UNTIL is an epoch time in the future and at most two hours away. They close themselves
# at that time (the route file is removed and nginx reloads), and a restart after it opens nothing.
# Every other start leaves the probe directory empty, so no probe route exists.
set -eu
PROBE_DIR="${PROBE_DIR:-/etc/nginx/probe}"
NGINX_BIN="${NGINX_BIN:-nginx}"
MAX_SECONDS=7200
rm -f "$PROBE_DIR"/*.conf
[ "${EDGE_PROBE:-0}" = "1" ] || exit 0
if [ "${MODE:-recorded}" = "live" ]; then
  echo "probe refused: probe routes are never open in live mode"
  exit 0
fi
until="${EDGE_PROBE_UNTIL:-}"
case "$until" in
  ''|*[!0-9]*) echo "probe refused: EDGE_PROBE_UNTIL is missing or not an epoch time"; exit 0 ;;
esac
now="$(date +%s)"
if [ "$until" -le "$now" ]; then
  echo "probe refused: the expiry has passed"
  exit 0
fi
if [ $((until - now)) -gt "$MAX_SECONDS" ]; then
  echo "probe refused: the expiry is more than two hours away"
  exit 0
fi
cat > "$PROBE_DIR/probe.conf" <<'CONF'
location /api/__probe/ {
  proxy_pass http://probe:3000;
  proxy_http_version 1.1;
  proxy_set_header Connection "";
  proxy_buffering off;
  proxy_read_timeout 300s;
}
CONF
echo "probe routes open until $until (epoch seconds)"
( sleep $((until - now)); rm -f "$PROBE_DIR/probe.conf"; "$NGINX_BIN" -s reload ) >/dev/null 2>&1 &
