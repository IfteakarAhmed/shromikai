#!/bin/sh
# Starts the rehearsal probes only when the compose profile "probe" asks for them (EDGE_PROBE=1).
# Every other start leaves /etc/nginx/probe empty, so no probe route exists (ADR-0037).
set -eu
rm -f /etc/nginx/probe/*.conf
if [ "${EDGE_PROBE:-0}" = "1" ]; then
  cat > /etc/nginx/probe/probe.conf <<'CONF'
location /api/__probe/ {
  proxy_pass http://probe:3000;
  proxy_http_version 1.1;
  proxy_set_header Connection "";
  proxy_buffering off;
  proxy_read_timeout 300s;
}
CONF
fi
