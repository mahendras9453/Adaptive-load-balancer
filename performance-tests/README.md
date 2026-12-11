# Phase 9: k6 performance testing

This directory contains reusable k6 scripts for the running AdaptLB Docker Compose stack. Nothing here starts, stops or reconfigures services automatically.

## Prerequisites

- The Phase 1–8 stack is running: `docker compose ps` shows all six services up, with the three backends and the load balancer healthy.
- Docker Engine with Compose v2. The recommended runner is the `grafana/k6` image, so no host k6 installation is required.
- Optional: a native k6 installation if you prefer running k6 on the host.
- Ports 8080 (load balancer), 9090 (Prometheus) and 3000 (Grafana) are reachable.

All commands below are **Windows CMD** commands, run from the project root.

```cmd
cd /d "D:\Full Stack\AdaptLB"
set GRAFANA_ADMIN_USER=admin
set GRAFANA_ADMIN_PASSWORD=admin
```

`GRAFANA_ADMIN_*` are required by `docker-compose.yml` interpolation even when only the load balancer is recreated. Use the values you normally use locally.

### Choosing the k6 network

The Docker runner joins the Compose network so it can use the internal service name instead of a published host port:

```cmd
docker network ls | findstr adaptlb
```

The current project network is `adaptlb_default`. If your Compose project name differs, replace `adaptlb_default` in the commands below with the network shown by that command.

## Test scenarios

| Script | Purpose | Default load | Opt-in required |
|---|---|---|---|
| `scenarios/smoke.js` | Basic availability and response correctness | 2 VUs, 30s | no |
| `scenarios/load.js` | Gradual ramp-up, sustained load, ramp-down | 5 -> 20 VUs, 1m + 2m + 30s | no |
| `scenarios/stress.js` | Load beyond normal, observe degradation | 10 -> 30 -> 60 VUs, ~3.5m | `K6_OPT_IN_STRESS=1` |
| `scenarios/spike.js` | Sudden bursts and recovery | 5 -> 40 -> 5 -> 60 -> 5 VUs | `K6_OPT_IN_SPIKE=1` |
| `scenarios/soak.js` | Moderate load over a long period | 10 VUs, 30m | `K6_OPT_IN_SOAK=1` |
| `scenarios/strategy-comparison.js` | Fixed workload repeated once per strategy | 10 VUs, 2m | no |

Every script requests `GET /api/hello` through the load balancer and verifies HTTP 200 plus a JSON `instanceId`. It increments the custom `backend_requests` counter tagged by `instance` and `strategy`, which makes backend distribution measurable from the k6 summary export.

Stress, spike and soak refuse to run until their opt-in variable is set to `1`, `true` or `yes`. They are never invoked by startup or by the other scripts.

## Configuration

Every script reads these environment variables at start-up. Defaults are deliberately modest.

| Variable | Default | Meaning |
|---|---|---|
| `BASE_URL` | `http://localhost:8080` | Load balancer base URL. Use `http://load-balancer:8080` for the Docker runner. |
| `TARGET_PATH` | `/api/hello` | Path under test. Other paths skip the `instanceId` body check. |
| `STRATEGY` | `unspecified` | Label only; it is attached to k6 metrics for reporting. It does not change the running strategy. |
| `RUN_ID` | `manual` | Label for the current run. |
| `VUS` | per scenario | Starting/constant virtual users. |
| `PEAK_VUS` | 20 (load), 30 (stress) | Ramp target. |
| `MAX_VUS` | 60 (stress), 60 (spike) | Highest stress/spike level. |
| `SPIKE_VUS` | 40 | First spike level. |
| `DURATION` | 30s / 2m / 30m | Constant-load or comparison duration. |
| `RAMP_UP`, `HOLD`, `RAMP_DOWN` | per scenario | Load/stress stage durations. |
| `BASELINE`, `SPIKE_RAMP`, `SPIKE_HOLD`, `RECOVERY` | 30s / 5s / 30s / 1m | Spike stage durations. |
| `MAX_HTTP_FAILED_RATE` | 0.01 (0.10 stress, 0.05 spike) | Threshold for `http_req_failed`. |
| `MAX_P95_MS`, `MAX_P99_MS` | 1000 / 2000 (relaxed for stress and spike) | Latency thresholds in milliseconds. |
| `MIN_CHECK_RATE` | 0.99 (0.90 stress, 0.95 spike) | Threshold for the k6 `checks` rate. |

Thresholds above are starting points chosen around the application's 2000 ms connect and 5000 ms read timeouts. Adjust them from measurements rather than weakening them to hide failures. A threshold breach makes k6 exit non-zero.

## Running a test with Docker (recommended)

Replace `smoke.js` with the scenario you want. The summary export is written to `performance-tests\results\` on the host through the bind mount.

A Docker container does not inherit CMD environment variables. The commands below pass every supported setting explicitly with `-e`; an unset CMD variable becomes an empty value and the script uses its documented default. Do not remove the `-e` flags.

```cmd
set BASE_URL=http://load-balancer:8080
set STRATEGY=adaptive
set RUN_ID=smoke-001
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=%STRATEGY% -e RUN_ID=%RUN_ID% -e TARGET_PATH=%TARGET_PATH% -e VUS=%VUS% -e PEAK_VUS=%PEAK_VUS% -e MAX_VUS=%MAX_VUS% -e SPIKE_VUS=%SPIKE_VUS% -e DURATION=%DURATION% -e RAMP_UP=%RAMP_UP% -e HOLD=%HOLD% -e RAMP_DOWN=%RAMP_DOWN% -e BASELINE=%BASELINE% -e SPIKE_RAMP=%SPIKE_RAMP% -e SPIKE_HOLD=%SPIKE_HOLD% -e RECOVERY=%RECOVERY% -e MAX_HTTP_FAILED_RATE=%MAX_HTTP_FAILED_RATE% -e MAX_P95_MS=%MAX_P95_MS% -e MAX_P99_MS=%MAX_P99_MS% -e MIN_CHECK_RATE=%MIN_CHECK_RATE% -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/smoke.js --summary-export=results/smoke-%RUN_ID%.json --out json=results/smoke-%RUN_ID%-samples.json
```

### Exact commands per scenario

Smoke:

```cmd
set BASE_URL=http://load-balancer:8080
set STRATEGY=adaptive
set RUN_ID=smoke-001
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=%STRATEGY% -e RUN_ID=%RUN_ID% -e TARGET_PATH=%TARGET_PATH% -e VUS=%VUS% -e PEAK_VUS=%PEAK_VUS% -e MAX_VUS=%MAX_VUS% -e SPIKE_VUS=%SPIKE_VUS% -e DURATION=%DURATION% -e RAMP_UP=%RAMP_UP% -e HOLD=%HOLD% -e RAMP_DOWN=%RAMP_DOWN% -e BASELINE=%BASELINE% -e SPIKE_RAMP=%SPIKE_RAMP% -e SPIKE_HOLD=%SPIKE_HOLD% -e RECOVERY=%RECOVERY% -e MAX_HTTP_FAILED_RATE=%MAX_HTTP_FAILED_RATE% -e MAX_P95_MS=%MAX_P95_MS% -e MAX_P99_MS=%MAX_P99_MS% -e MIN_CHECK_RATE=%MIN_CHECK_RATE% -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/smoke.js --summary-export=results/smoke-%RUN_ID%.json --out json=results/smoke-%RUN_ID%-samples.json
```

Load:

```cmd
set BASE_URL=http://load-balancer:8080
set STRATEGY=adaptive
set RUN_ID=load-001
set VUS=5
set PEAK_VUS=20
set RAMP_UP=1m
set HOLD=2m
set RAMP_DOWN=30s
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=%STRATEGY% -e RUN_ID=%RUN_ID% -e TARGET_PATH=%TARGET_PATH% -e VUS=%VUS% -e PEAK_VUS=%PEAK_VUS% -e MAX_VUS=%MAX_VUS% -e SPIKE_VUS=%SPIKE_VUS% -e DURATION=%DURATION% -e RAMP_UP=%RAMP_UP% -e HOLD=%HOLD% -e RAMP_DOWN=%RAMP_DOWN% -e BASELINE=%BASELINE% -e SPIKE_RAMP=%SPIKE_RAMP% -e SPIKE_HOLD=%SPIKE_HOLD% -e RECOVERY=%RECOVERY% -e MAX_HTTP_FAILED_RATE=%MAX_HTTP_FAILED_RATE% -e MAX_P95_MS=%MAX_P95_MS% -e MAX_P99_MS=%MAX_P99_MS% -e MIN_CHECK_RATE=%MIN_CHECK_RATE% -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/load.js --summary-export=results/load-%RUN_ID%.json
```

Stress (opt-in):

```cmd
set BASE_URL=http://load-balancer:8080
set STRATEGY=adaptive
set RUN_ID=stress-001
set K6_OPT_IN_STRESS=1
set VUS=10
set PEAK_VUS=30
set MAX_VUS=60
set HOLD=2m
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=%STRATEGY% -e RUN_ID=%RUN_ID% -e TARGET_PATH=%TARGET_PATH% -e VUS=%VUS% -e PEAK_VUS=%PEAK_VUS% -e MAX_VUS=%MAX_VUS% -e SPIKE_VUS=%SPIKE_VUS% -e DURATION=%DURATION% -e RAMP_UP=%RAMP_UP% -e HOLD=%HOLD% -e RAMP_DOWN=%RAMP_DOWN% -e BASELINE=%BASELINE% -e SPIKE_RAMP=%SPIKE_RAMP% -e SPIKE_HOLD=%SPIKE_HOLD% -e RECOVERY=%RECOVERY% -e MAX_HTTP_FAILED_RATE=%MAX_HTTP_FAILED_RATE% -e MAX_P95_MS=%MAX_P95_MS% -e MAX_P99_MS=%MAX_P99_MS% -e MIN_CHECK_RATE=%MIN_CHECK_RATE% -e K6_OPT_IN_STRESS=%K6_OPT_IN_STRESS% -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/stress.js --summary-export=results/stress-%RUN_ID%.json
set K6_OPT_IN_STRESS=
```

Spike (opt-in):

```cmd
set BASE_URL=http://load-balancer:8080
set STRATEGY=adaptive
set RUN_ID=spike-001
set K6_OPT_IN_SPIKE=1
set VUS=5
set SPIKE_VUS=40
set MAX_VUS=60
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=%STRATEGY% -e RUN_ID=%RUN_ID% -e TARGET_PATH=%TARGET_PATH% -e VUS=%VUS% -e PEAK_VUS=%PEAK_VUS% -e MAX_VUS=%MAX_VUS% -e SPIKE_VUS=%SPIKE_VUS% -e DURATION=%DURATION% -e RAMP_UP=%RAMP_UP% -e HOLD=%HOLD% -e RAMP_DOWN=%RAMP_DOWN% -e BASELINE=%BASELINE% -e SPIKE_RAMP=%SPIKE_RAMP% -e SPIKE_HOLD=%SPIKE_HOLD% -e RECOVERY=%RECOVERY% -e MAX_HTTP_FAILED_RATE=%MAX_HTTP_FAILED_RATE% -e MAX_P95_MS=%MAX_P95_MS% -e MAX_P99_MS=%MAX_P99_MS% -e MIN_CHECK_RATE=%MIN_CHECK_RATE% -e K6_OPT_IN_SPIKE=%K6_OPT_IN_SPIKE% -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/spike.js --summary-export=results/spike-%RUN_ID%.json
set K6_OPT_IN_SPIKE=
```

Soak (opt-in):

```cmd
set BASE_URL=http://load-balancer:8080
set STRATEGY=adaptive
set RUN_ID=soak-001
set K6_OPT_IN_SOAK=1
set VUS=10
set DURATION=30m
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=%STRATEGY% -e RUN_ID=%RUN_ID% -e TARGET_PATH=%TARGET_PATH% -e VUS=%VUS% -e PEAK_VUS=%PEAK_VUS% -e MAX_VUS=%MAX_VUS% -e SPIKE_VUS=%SPIKE_VUS% -e DURATION=%DURATION% -e RAMP_UP=%RAMP_UP% -e HOLD=%HOLD% -e RAMP_DOWN=%RAMP_DOWN% -e BASELINE=%BASELINE% -e SPIKE_RAMP=%SPIKE_RAMP% -e SPIKE_HOLD=%SPIKE_HOLD% -e RECOVERY=%RECOVERY% -e MAX_HTTP_FAILED_RATE=%MAX_HTTP_FAILED_RATE% -e MAX_P95_MS=%MAX_P95_MS% -e MAX_P99_MS=%MAX_P99_MS% -e MIN_CHECK_RATE=%MIN_CHECK_RATE% -e K6_OPT_IN_SOAK=%K6_OPT_IN_SOAK% -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/soak.js --summary-export=results/soak-%RUN_ID%.json
set K6_OPT_IN_SOAK=
```

For a native k6 installation, use the published port and Windows paths:

```cmd
set BASE_URL=http://localhost:8080
set STRATEGY=adaptive
set RUN_ID=smoke-native-001
k6 run --summary-export=results\smoke-%RUN_ID%.json scenarios\smoke.js
```

## Controlled strategy comparison

The strategy is a startup property (`LOADBALANCER_STRATEGY`) of the load balancer. There is no admin endpoint to change it at runtime, so each run needs a brief load-balancer recreate. `docker-compose.strategy.yml` is an opt-in override that changes only that one environment variable; the base `docker-compose.yml` is untouched and still defaults to `adaptive`.

Repeat these steps for `round-robin`, `weighted-round-robin`, `least-connections` and `adaptive`. Keep `VUS`, `DURATION`, target path, host conditions and simulation state identical. Allow the load balancer to become healthy and let traffic run for at least one metric collection interval (10s) before measuring.

```cmd
set LOADBALANCER_STRATEGY=round-robin
docker compose -f docker-compose.yml -f performance-tests\docker-compose.strategy.yml up -d --force-recreate --no-deps load-balancer
docker compose ps load-balancer
set BASE_URL=http://load-balancer:8080
set STRATEGY=round-robin
set RUN_ID=compare-round-robin-001
set VUS=10
set DURATION=2m
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=%STRATEGY% -e RUN_ID=%RUN_ID% -e TARGET_PATH=%TARGET_PATH% -e VUS=%VUS% -e PEAK_VUS=%PEAK_VUS% -e MAX_VUS=%MAX_VUS% -e SPIKE_VUS=%SPIKE_VUS% -e DURATION=%DURATION% -e RAMP_UP=%RAMP_UP% -e HOLD=%HOLD% -e RAMP_DOWN=%RAMP_DOWN% -e BASELINE=%BASELINE% -e SPIKE_RAMP=%SPIKE_RAMP% -e SPIKE_HOLD=%SPIKE_HOLD% -e RECOVERY=%RECOVERY% -e MAX_HTTP_FAILED_RATE=%MAX_HTTP_FAILED_RATE% -e MAX_P95_MS=%MAX_P95_MS% -e MAX_P99_MS=%MAX_P99_MS% -e MIN_CHECK_RATE=%MIN_CHECK_RATE% -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/strategy-comparison.js --summary-export=results/comparison-%RUN_ID%.json --out json=results/comparison-%RUN_ID%-samples.json
```

Change `set LOADBALANCER_STRATEGY=...` and `set STRATEGY=...` together for each remaining strategy and use a fresh `RUN_ID`. Restore the original deployment afterwards:

```cmd
docker compose up -d --force-recreate --no-deps load-balancer
docker compose ps load-balancer
```

Weights for `weighted-round-robin` are not configured in `docker-compose.yml`, so every backend uses its default weight of 1. Any comparison of that strategy is therefore against effectively equal weights, not the commented-out 3/2/1 example in `application.properties`.

Fill `strategy-comparison-template.md` from the exports. Do not claim Adaptive is faster unless its measured p95/p99 and RPS support that conclusion across repeated rounds.

## Metrics to collect and interpret

The k6 console summary and the `--summary-export` JSON contain:

- `http_reqs` count and rate: total requests and requests per second.
- `http_req_duration` with `avg`, `min`, `med`, `p(90)`, `p(95)`, `p(99)`: response time in milliseconds. All scripts request `p(90)`, `p(95)` and `p(99)` explicitly.
- `http_req_failed` rate: HTTP failure rate.
- `checks` rate: passed/failed checks (status 200 and valid `instanceId`).
- `vus`: virtual users over time.
- `iteration_duration`: time per full iteration, including `sleep(1)`.
- `backend_requests{instance:...,strategy:...}`: request distribution by backend.
- `dropped_iterations`: iterations skipped when VUs could not start.

`--summary-export` stores aggregate metrics only. To measure distribution, append `--out json=results\<run>-samples.json` to any k6 command. Each `backend_requests` point in that file has `data.tags.instance` and `data.tags.strategy`; count the points per instance. For example, from PowerShell in this directory:

```powershell
$p = Get-Content results\smoke-001-samples.json | ForEach-Object { $_ | ConvertFrom-Json } | Where-Object { $_.metric -eq 'backend_requests' -and $_.type -eq 'Point' }
$p | Group-Object { $_.data.tags.instance } | Select-Object Name, Count
```

## Correlating with Prometheus and Grafana

Open Grafana at `http://localhost:3000` and use the provisioned `AdaptLB - Phase 8 Observability` dashboard. Useful PromQL from the LB's `/actuator/prometheus` series:

```text
sum(rate(adaptlb_requests_total[1m]))
sum by (backend) (rate(adaptlb_requests_total[1m]))
histogram_quantile(0.95, sum by (le, backend) (rate(adaptlb_request_latency_seconds_bucket[5m])))
histogram_quantile(0.99, sum by (le, backend) (rate(adaptlb_request_latency_seconds_bucket[5m])))
sum by (outcome) (adaptlb_requests_total)
sum by (backend) (adaptlb_active_requests)
adaptlb_adaptive_dynamic_weight > -1
```

The load balancer deliberately suppresses `http.server.requests`, so use `adaptlb_*` metrics rather than `http_server_requests_*`. Prometheus scrapes every 15s, while k6 records every request; expect the two views to differ in resolution, not necessarily in direction.

Quick health checks after a run:

```cmd
curl "http://localhost:8080/api/hello"
curl "http://localhost:8080/actuator/health"
curl "http://localhost:9090/api/v1/query?query=up"
curl -I http://localhost:3000/api/health
docker compose ps
```

## Verification commands for Phase 9

```cmd
mvn -f backend-server\pom.xml clean verify
mvn -f load-balancer\pom.xml clean verify
mvn -f backend-server\pom.xml clean package -DskipTests
mvn -f load-balancer\pom.xml clean package -DskipTests
```

Rebuild images only if the packaged JARs changed:

```cmd
docker compose up -d --build
```

## Limitations

- All containers, the JVMs and k6 share one host; results are not a measurement of network-constrained or multi-host performance.
- Backend `/metrics` counters are cumulative over process lifetime, which dilutes short changes; restart backends for a clean comparison if needed.
- Adaptive weights change every 5s during a run, so short runs may not reach steady state.
- Simulation endpoints are disabled in the current Compose deployment. Enabling them changes behaviour and must be undone between comparison runs.
- A `k6` non-zero exit means a threshold was breached; inspect the export before concluding the application is broken.
- Results files are ignored by `results\.gitignore` so benchmark output is not committed accidentally.
