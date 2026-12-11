# Health checks and readiness

The backend has three health URLs (Spring Boot Actuator, no login needed). Use the right one for
each purpose: a container platform that restarts on a failing liveness check must never be pointed
at readiness (ADR-0034).

| Purpose | URL | Answers | Profiles |
| --- | --- | --- | --- |
| **Liveness**: is the process up? | `GET /actuator/health` | `200` while the application runs. Does not include the local models. | all |
| **Readiness**: can it take an analysis? | `GET /actuator/health/readiness` | `503` (`OUT_OF_SERVICE`) while the local models load, `200` (`UP`) once `pii-extract` on qwen2.5:7b-instruct and bge-m3 both answered, `503` (`DOWN`, `warm-up-failed`) if they never did (12 attempts, 10 s apart). | `demo` and `prod` without `fake-models`; in other profiles the path answers `404` |
| Dependencies (database, Ollama pulled models) | `GET /actuator/health/dependencies` | `db` and `ollama` components. | not `fake-models` for `ollama` |

## Why a separate readiness URL

After a start the local model is not in memory. On a CPU-only host (the benchmark Mac, 8 vCPUs in a
Docker VM) the first load of qwen2.5:7b-instruct took 80 to 145 s, longer than a request may wait.
The application therefore sends one tiny request to each local model as soon as it is ready
(`LocalModelWarmup`) and keeps both loaded (`keep_alive` `-1m`). While that runs, liveness stays
`200` so nothing restarts the application, and readiness stays `503` so no analysis is sent to it.
On the benchmark Mac the warm-up took 40 to 41 s (one attempt, `eval/reports/pii-timeout-followup.md`); the cold-load time on the Azure VM is not measured.

## Docker Compose snippet for the deployment

Not applied to `docker-compose.yml` (the development file has no backend health check); copy it into
the production compose file together with `SPRING_PROFILES_ACTIVE=prod` (or `demo`).

```yaml
backend:
  environment:
    SPRING_PROFILES_ACTIVE: prod
  healthcheck:
    test: ["CMD-SHELL", "curl -fsS http://localhost:8080/actuator/health/readiness || exit 1"]
    interval: 10s
    timeout: 5s
    retries: 60        # about 10 minutes for the models to load on a slow host
    start_period: 60s  # failures in this window do not count
```

A service that must wait for the backend (for example the reverse proxy) uses
`depends_on: { backend: { condition: service_healthy } }`. If the backend image has no `curl`,
use `wget -qO- http://localhost:8080/actuator/health/readiness` (the image is `eclipse-temurin:21-jre`,
Ubuntu based; check with `docker run --rm --entrypoint sh <image> -c 'command -v curl wget'`). A
reverse proxy that forwards only `/actuator/health` (as `deploy/hf/nginx.conf.template` does) needs the
same prefix match for `/actuator/health/readiness` if the readiness URL must be reachable from outside;
keep it internal when possible.

The `ollama` service check (`ollama list`) only shows that the server runs, not that a model is
loaded; readiness of the backend is the check that covers the models.

## Uptime probes

The external uptime probe of NFR-04 should use liveness (`/actuator/health`). Readiness is for the
start-up order and for a load balancer that should not send traffic to a host still loading models.
