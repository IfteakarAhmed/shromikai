#!/usr/bin/env bash
# One configuration of the local PII model benchmark (no cloud call, no spend).
# usage: scripts/bench-pii-model.sh <label> <model> <server-parallel> <client-parallel> <passes> <run-dir>
# Starts a throwaway Ollama container (same image tag as docker-compose.yml) with
# OLLAMA_NUM_PARALLEL=<server-parallel> and the model volume mounted READ-ONLY (it falls back to
# read-write only if Ollama will not start read-only; the mount mode is recorded), so the cgroup
# memory peak belongs to this configuration alone. Runs ./gradlew benchPii against it, writes
# <label>.json (results) and <label>.env.json (Docker VM, power, thermal, swap, OOM state) and
# removes the container again. BENCH_CONTRACTS=id,id limits the contracts (capture runs only).
set -uo pipefail
label=$1 model=$2 sp=$3 cp=$4 passes=$5 rundir=$6
root=$(cd "$(dirname "$0")/.." && pwd)
name="shromikai-bench-ollama"
image=$(grep -m1 'image: ollama/ollama' "$root/docker-compose.yml" | awk '{print $2}')
out="$root/$rundir"; mkdir -p "$out"
tmp=$(mktemp -d)
cleanup() { docker rm -f "$name" >/dev/null 2>&1 || true; kill "${sampler:-0}" >/dev/null 2>&1 || true; }
trap cleanup EXIT

start() { # $1 = ro|rw
  docker rm -f "$name" >/dev/null 2>&1 || true
  docker run -d --name "$name" -p 127.0.0.1:11435:11434 \
    -v "shromikai_ollama-data:/root/.ollama:$1" \
    -e OLLAMA_NUM_PARALLEL="$sp" -e OLLAMA_KEEP_ALIVE=30m "$image" >/dev/null
  for _ in $(seq 1 30); do
    docker exec "$name" ollama list 2>/dev/null | grep -q "${model%%:*}" && return 0; sleep 1
  done
  return 1
}
mount=ro
start ro || { mount=rw; start rw || { echo "ollama does not start" >&2; exit 2; }; }

snap() { # $1 = before|after
  {
    echo "pmset_batt=$(pmset -g batt | tr '\n' ' ' | sed 's/\t/ /g')"
    echo "pmset_therm=$(pmset -g therm 2>&1 | tr '\n' ' ')"
    echo "host_swap=$(sysctl -n vm.swapusage)"
    echo "caffeinate=$(pgrep -x caffeinate | head -1)"
    echo "load=$(sysctl -n vm.loadavg)"
    echo "host_model=$(sysctl -n hw.model) ncpu=$(sysctl -n hw.ncpu) mem=$(sysctl -n hw.memsize)"
    echo "vm_pswp=$(docker exec "$name" sh -c "grep -E '^pswp(in|out) ' /proc/vmstat | tr '\n' ' '")"
  } > "$tmp/$1.txt"
}
snap before
( while true; do
    echo "$(date +%s) $(pmset -g therm 2>&1 | grep -iE 'speed_limit|thermal' | tr '\n' ' ') | $(sysctl -n vm.swapusage)" >> "$tmp/samples.txt"
    sleep 30
  done ) & sampler=$!

cd "$root/backend"
./gradlew -q benchPii -PbenchModel="$model" -PbenchLabel="$label" -PbenchOllama=http://localhost:11435 \
  -PbenchServerParallel="$sp" -PbenchClientParallel="$cp" -PbenchPasses="$passes" \
  -PbenchContainer="$name" ${BENCH_CONTRACTS:+-PbenchContracts="$BENCH_CONTRACTS"} -PbenchOut="$out/$label.json"
rc=$?

kill "$sampler" >/dev/null 2>&1
snap after
state=$(docker inspect "$name" --format '{{.State.Status}} oomkilled={{.State.OOMKilled}} exit={{.State.ExitCode}}' 2>&1)
events=$(docker exec "$name" sh -c 'cat /sys/fs/cgroup/memory.events; echo swap_peak=$(cat /sys/fs/cgroup/memory.swap.peak 2>/dev/null); echo swap_max=$(cat /sys/fs/cgroup/memory.swap.max 2>/dev/null)' 2>&1 | tr '\n' ' ')
vm=$(docker exec "$name" sh -c 'free -b | tr -s " " | tr "\n" ";"' 2>&1)
ollama_digest=$(docker exec "$name" ollama list 2>/dev/null | awk -v m="$model" '$1==m {print $2}')
docker info --format '{{.NCPU}} {{.MemTotal}}' > "$tmp/dockerinfo.txt" 2>&1
python3 - "$tmp" "$out/$label.env.json" "$label" "$mount" "$rc" "$state" "$events" "$vm" "$ollama_digest" "$image" <<'PY'
import json, sys, pathlib
tmp, dest, label, mount, rc, state, events, vm, digest, image = sys.argv[1:]
t = pathlib.Path(tmp)
def kv(path):
    d = {}
    for line in t.joinpath(path).read_text().splitlines():
        k, _, v = line.partition("=")
        d[k] = v
    return d
ncpu, mem = t.joinpath("dockerinfo.txt").read_text().split()
samples = t.joinpath("samples.txt").read_text().splitlines() if t.joinpath("samples.txt").exists() else []
json.dump({
    "label": label, "gradleExit": int(rc), "image": image, "modelDigest": digest,
    "volumeMount": mount,
    "dockerVm": {"cpus": int(ncpu), "memTotalBytes": int(mem), "free": vm},
    "containerState": state, "cgroup": events,
    "before": kv("before.txt"), "after": kv("after.txt"),
    "samples": samples,
}, open(dest, "w"), indent=2)
PY
exit $rc
