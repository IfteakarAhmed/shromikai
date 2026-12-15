# Runbook

Operating notes for running ShromikAI on a host with the local models (Ollama, CPU only unless
stated). Health URLs and compose health checks: [health-checks.md](health-checks.md).

## Before judging or demonstrating

**Run one full analysis on a synthetic contract first, to warm the local model.** The start-up
warm-up (`LocalModelWarmup`, ADR-0034) makes readiness (`GET /actuator/health/readiness`) turn `200`
only after the models answered, but the first real request was still about 2 to 3 times slower than
later ones in every measurement on the benchmark Mac (median first pass 49 to 52 s against 15 to 24 s
later; `eval/reports/pii-warmup-first-pass-repeat.md`). So, once readiness is `200`:

1. Open the app and analyse the bundled sample contract (the "sample" button, or `POST /api/v1/analyses`
   with `"sample": true`), or any synthetic contract under `eval/contracts/synthetic/`. Wait for it to
   finish. Never use a real contract for this.
2. Only then start judging, timing or demonstrating. Timings taken on the first analysis after a start
   are not representative.

Other limits worth knowing: in `demo` and `prod` text over 5,000 characters is refused with
`text-too-long` (`shromikai.intake.max-text-characters`); the local PII call timeout is 120 s
(`shromikai.models.local-pii-timeout`); two chunks are sent at a time
(`shromikai.privacy.local-model-parallelism`). All numbers are from a CPU-only Mac, not the Azure VM.
