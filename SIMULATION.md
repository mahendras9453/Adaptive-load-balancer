# Phase 7: Dynamic Traffic & Fault Simulation

Simulation is implemented in **backend-server** only. The load balancer is unchanged: it observes simulated behaviour through the same `/health`, `/metrics` and `/api/hello` endpoints used in Phases 1–6.

## Safety model

- Simulation is **disabled by default** (`simulation.enabled=false`). Control endpoints do not exist on an instance unless it is started with `--simulation.enabled=true`.
- Simulation state is **per backend process**. Starting/resetting simulation on one instance never affects another instance.
- All parameters are validated and bounded by hard caps (see below).
- CPU workload runs on a bounded, Spring-managed executor, never on an MVC request thread. A scheduled task stops it at its deadline even if no client calls stop/reset.
- Artificial latency is applied **only to `GET /api/hello`**. `GET /health` and `GET /metrics` are intentionally unaffected.
- Failure mode makes `/health` and `/api/hello` return HTTP 503 so the existing health checker detects the backend; `/metrics` keeps responding so resource metrics remain observable.
- The status endpoint reports only simulation state and configuration — no hostnames, environment variables, system properties, file paths or thread dumps.

## Configuration (backend-server `application.properties`)

| Property | Default | Hard cap | Meaning |
|---|---:|---:|---|
| `simulation.enabled` | `false` | — | Enables simulation endpoints on this instance |
| `simulation.cpu.max-intensity-percent` | `100` | `100` | Upper bound for requested intensity |
| `simulation.cpu.max-duration-ms` | `30000` | `300000` | Upper bound for workload duration |
| `simulation.cpu.max-threads` | `4` | `16` | Max concurrent busy worker threads |
| `simulation.latency.max-delay-ms` | `2000` | `10000` | Upper bound for artificial delay |

Example: `java -jar backend-server.jar --server.port=8081 --backend.instance-id=backend-1 --simulation.enabled=true`

## Endpoints

All simulation endpoints are on the backend instance (e.g. `http://localhost:8081`), not on the load balancer.

| Method | Path | Parameters | Effect |
|---|---|---|---|
| GET | `/simulation/status` | — | Current simulation state and configuration |
| POST | `/simulation/cpu` | `intensity` (1–configured max, default `50`), `durationMs` (1–configured max, default `5000`) | Starts bounded CPU workload |
| POST | `/simulation/cpu/stop` | — | Stops CPU workload immediately |
| POST | `/simulation/latency` | `delayMs` (0–configured max, default `100`) | Sets delay applied to `/api/hello` |
| POST | `/simulation/latency/reset` | — | Clears delay |
| POST | `/simulation/failure` | `enabled` (`true`/`false`, default `true`) | Enables/disables failure mode |
| POST | `/simulation/reset` | — | Stops CPU, clears latency, disables failure mode; idempotent |

Invalid parameters return `400 Bad Request` with `{"error":"..."}`. When simulation is disabled, these paths return `404`.

CPU "intensity" controls the number of busy workers as `ceil(maxThreads × intensity / 100)`, with a minimum of one worker, each spinning until `durationMs` elapses. Workers are capped at `simulation.cpu.max-threads`, so CPU load is bounded by that setting.

### Status shape

```json
{
  "simulationEnabled": true,
  "state": "ACTIVE",
  "cpu": {
    "active": true,
    "intensityPercent": 80,
    "durationMs": 5000,
    "elapsedMs": 1234,
    "remainingMs": 3766,
    "workerThreads": 3,
    "startedAt": "2026-12-08T13:20:00.000Z"
  },
  "latencyMs": 0,
  "failureMode": false
}
```

`state` is `IDLE` when nothing is simulated, `ACTIVE` when any simulation is in effect, and `DISABLED` if the feature is off (the endpoint is then absent).

## Example testing sequence

Start one backend with simulation enabled (and the load balancer pointed at it):

```bash
java -jar backend-server.jar --server.port=8081 --backend.instance-id=backend-1 --simulation.enabled=true
```

```bash
BASE=http://localhost:8081

# 1. Confirm idle state
curl -s "$BASE/simulation/status"

# 2. CPU load for 5 seconds at 80% intensity, then observe /metrics
curl -s -X POST "$BASE/simulation/cpu?intensity=80&durationMs=5000"
curl -s "$BASE/metrics" | grep processCpuLoad
curl -s -X POST "$BASE/simulation/cpu/stop"

# 3. Add 250ms delay to hello traffic only
curl -s -X POST "$BASE/simulation/latency?delayMs=250"
time curl -s "$BASE/api/hello"      # delayed
time curl -s "$BASE/health"         # not delayed
curl -s -X POST "$BASE/simulation/latency/reset"

# 4. Make this backend unavailable; health checker marks it DOWN after its failure threshold
curl -s -X POST "$BASE/simulation/failure?enabled=true"
curl -s -i "$BASE/health"           # 503 DOWN
curl -s -i "$BASE/api/hello"        # 503

# 5. Recover without restart; next successful health check marks it UP and routing resumes
curl -s -X POST "$BASE/simulation/failure?enabled=false"
curl -s -i "$BASE/health"           # 200 UP

# 6. Full reset (safe to repeat)
curl -s -X POST "$BASE/simulation/reset"
curl -s "$BASE/simulation/status"
```

With `loadbalancer.strategy=adaptive`, keep traffic flowing while CPU/latency simulation is active; once fresh metrics are collected, the adaptive engine lowers that backend's weight. No scoring formula or health-check algorithm was changed.

## Verification against existing behaviour

- `SimulationServiceTest` — activation, auto-stop, validation, limits, reset idempotency, concurrency.
- `SimulationIntegrationTest` — real HTTP status/control endpoints, health/latency/metrics effects, CPU metric observation.
- `SimulationDisabledTest` — endpoints absent and production responses unchanged when disabled.
- `SimulationCompatibilityIntegrationTest` (load-balancer) — existing health checker detects simulated failure and rejoins after recovery; existing request metrics measure artificial latency; existing adaptive engine lowers weights for degraded metrics.
- All pre-existing backend-server (3) and load-balancer (121) tests remain green.

## Known limitations

- `processCpuLoad` depends on the JDK's `com.sun.management.OperatingSystemMXBean`; CPU effects are only numerically observable where that bean is supported.
- Artificial latency intentionally blocks an MVC request thread for the bounded duration of `/api/hello` requests. Keep `delayMs` below the load balancer's read timeout.
- CPU intensity is an approximation based on bounded busy threads, not an exact percentage of host CPU.
- Metric averages are cumulative over the backend's lifetime, so previous traffic dilutes a short latency spike; max latency and adaptive scores reflect the change sooner.
