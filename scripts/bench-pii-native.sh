#!/usr/bin/env bash
# One configuration of the local PII benchmark against a NATIVE Ollama on the Mac (Metal GPU), the
# counterpart of scripts/bench-pii-model.sh (Docker container, CPU). ADR-0037. No cloud call, no spend.
#
# The owner starts the native server on its own port first, with the parallelism to measure:
#   OLLAMA_HOST=127.0.0.1:11436 OLLAMA_NUM_PARALLEL=2 OLLAMA_KEEP_ALIVE=30m ollama serve
# usage: scripts/bench-pii-native.sh <label> <model> <server-parallel> <client-parallel> <passes> <run-dir>
#        scripts/bench-pii-native.sh --check          (only checks the prerequisites)
# Writes <run-dir>/<label>.json (results, the same format as the Docker runs) and
# <label>.env.json (host, power, thermal, swap and the native process memory and GPU use sampled
# every 5 s), so ./gradlew benchPiiReport reads both configurations alike.
set -uo pipefail
PORT="${BENCH_PORT:-11436}"   # 11436 was the test-only port of the 17 Dec runs; the real server is 11434
URL="http://127.0.0.1:$PORT"
root=$(cd "$(dirname "$0")/.." && pwd)

free_gb=$(df -k "$root" | awk 'NR==2{print int($4/1048576)}')
check() {
  curl -fs -m 3 "$URL/api/version" >/dev/null || { echo "no Ollama answers on $URL (start it as in the header of this script)" >&2; return 1; }
  [ "$free_gb" -ge 10 ] || { echo "only $free_gb GB free; at least 10 GB must stay free" >&2; return 1; }
  [ "$(curl -s "$URL/api/tags" | grep -c 'qwen2.5:7b-instruct')" -ge 1 ] || { echo "qwen2.5:7b-instruct is not pulled" >&2; return 1; }
  pmset -g batt | grep -q "AC Power" || echo "warning: on battery power; plug in for a fair measurement" >&2
  return 0
}
if [ "${1:-}" = "--check" ]; then check && echo "ready: Ollama $(curl -s "$URL/api/version"), ${free_gb} GB free"; exit $?; fi

label=${1:?label} model=${2:?model} sp=${3:?server-parallel} cp=${4:?client-parallel} passes=${5:?passes} rundir=${6:?run-dir}
check || exit 2
out="$root/$rundir"; mkdir -p "$out"
tmp=$(mktemp -d)
cleanup() { kill "${sampler:-0}" >/dev/null 2>&1 || true; rm -rf "$tmp"; }
trap cleanup EXIT

snap() { # $1 = before|after
  {
    echo "pmset_batt=$(pmset -g batt | tr '\n' ' ' | sed 's/\t/ /g')"
    echo "pmset_therm=$(pmset -g therm 2>&1 | tr '\n' ' ')"
    echo "host_swap=$(sysctl -n vm.swapusage)"
    echo "caffeinate=$(pgrep -x caffeinate | head -1)"
    echo "load=$(sysctl -n vm.loadavg)"
    echo "host_model=$(sysctl -n hw.model) ncpu=$(sysctl -n hw.ncpu) mem=$(sysctl -n hw.memsize)"
    echo "vm_pswp=pswpin $(vm_stat | awk '/Swapins/{print $2}') pswpout $(vm_stat | awk '/Swapouts/{print $2}')"
  } > "$tmp/$1.txt"
}
snap before
# Process memory (sum of the resident sets of every ollama process) and what Ollama says about the
# model: size and size_vram, which shows whether the GPU holds it.
( while true; do
    rss=$(ps -axo rss=,comm= | awk '/[o]llama/ {s += $1} END {print s * 1024}')
    ps_json=$(curl -s -m 2 "$URL/api/ps" | tr -d '\n' | sed 's/"digest":"[^"]*",//g')
    echo "$(date +%s) rss=$rss ps=$ps_json | $(pmset -g therm 2>&1 | grep -iE 'speed_limit|thermal' | tr '\n' ' ') | $(sysctl -n vm.swapusage)" >> "$tmp/samples.txt"
    sleep 5
  done ) & sampler=$!

cd "$root/backend"
./gradlew -q benchPii -PbenchModel="$model" -PbenchLabel="$label" -PbenchOllama="$URL" \
  -PbenchServerParallel="$sp" -PbenchClientParallel="$cp" -PbenchPasses="$passes" \
  ${BENCH_CONTRACTS:+-PbenchContracts="$BENCH_CONTRACTS"} -PbenchOut="$out/$label.json"
rc=$?

kill "$sampler" >/dev/null 2>&1
snap after
# Swap is released slowly: record it again after settling (BENCH_SETTLE_SECONDS, default 120) with the
# model still loaded and nothing running, so the report can tell growth from what stays.
sleep "${BENCH_SETTLE_SECONDS:-120}"
snap afterSettled
version=$(curl -s "$URL/api/version")
digest=$(curl -s "$URL/api/tags" | python3 -I -c "import json,sys; print(next((m['digest'][:12] for m in json.load(sys.stdin)['models'] if m['name']=='$model'), ''))")
python3 - "$tmp" "$out/$label.env.json" "$label" "$rc" "$version" "$digest" <<'PY'
import json, re, sys, pathlib
tmp, dest, label, rc, version, digest = sys.argv[1:]
t = pathlib.Path(tmp)
def kv(path):
    d = {}
    for line in t.joinpath(path).read_text().splitlines():
        k, _, v = line.partition("=")
        d[k] = v
    return d
samples = t.joinpath("samples.txt").read_text().splitlines() if t.joinpath("samples.txt").exists() else []
rss = [int(m.group(1)) for s in samples for m in [re.search(r"rss=(\d+)", s)] if m]
vram = [int(m.group(1)) for s in samples for m in [re.search(r'"size_vram":(\d+)', s)] if m]
size = [int(m.group(1)) for s in samples for m in [re.search(r'"size":(\d+)', s)] if m]
before = kv("before.txt")
mem = int(re.search(r"mem=(\d+)", before["host_model"]).group(1))
ncpu = int(re.search(r"ncpu=(\d+)", before["host_model"]).group(1))
json.dump({
    "label": label, "gradleExit": int(rc), "image": "native Ollama " + version, "modelDigest": digest,
    "volumeMount": "native",
    "dockerVm": {"cpus": ncpu, "memTotalBytes": mem, "free": "native process on the host"},
    "containerState": "native process",
    "cgroup": "native: peakRssBytes=%d maxModelSizeBytes=%d maxModelVramBytes=%d (size_vram 0 means the CPU holds the model)"
              % (max(rss or [0]), max(size or [0]), max(vram or [0])),
    "before": before, "after": kv("after.txt"), "afterSettled": kv("afterSettled.txt"), "samples": samples,
}, open(dest, "w"), indent=2)
PY
exit $rc
