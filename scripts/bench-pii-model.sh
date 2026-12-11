#!/usr/bin/env bash
# One configuration of the local PII model benchmark (no cloud call, no spend).
# usage: scripts/bench-pii-model.sh <label> <model> <server-parallel> <client-parallel> <passes> <run-dir>
# Starts a throwaway Ollama container (same image tag and model volume as docker-compose.yml) with
# OLLAMA_NUM_PARALLEL=<server-parallel>, so the cgroup memory peak belongs to this configuration
# alone, runs ./gradlew benchPii against it and removes the container again.
set -euo pipefail
label=$1 model=$2 sp=$3 cp=$4 passes=$5 rundir=$6
root=$(cd "$(dirname "$0")/.." && pwd)
name="shromikai-bench-ollama"
image=$(grep -m1 'image: ollama/ollama' "$root/docker-compose.yml" | awk '{print $2}')
docker rm -f "$name" >/dev/null 2>&1 || true
docker run -d --name "$name" -p 127.0.0.1:11435:11434 \
  -v shromikai_ollama-data:/root/.ollama \
  -e OLLAMA_NUM_PARALLEL="$sp" -e OLLAMA_KEEP_ALIVE=30m "$image" >/dev/null
trap 'docker rm -f "$name" >/dev/null 2>&1 || true' EXIT
for _ in $(seq 1 60); do docker exec "$name" ollama list >/dev/null 2>&1 && break; sleep 1; done
cd "$root/backend"
./gradlew -q benchPii -PbenchModel="$model" -PbenchLabel="$label" -PbenchOllama=http://localhost:11435 \
  -PbenchServerParallel="$sp" -PbenchClientParallel="$cp" -PbenchPasses="$passes" \
  -PbenchContainer="$name" ${BENCH_CONTRACTS:+-PbenchContracts="$BENCH_CONTRACTS"} -PbenchOut="$root/$rundir/$label.json"
