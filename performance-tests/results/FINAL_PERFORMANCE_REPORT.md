# Phase 9 Final Performance Report

Generated after the full Phase 9 execution workflow on the running Docker Compose stack. All numbers below are from actual k6 runs saved in this directory; no results were extrapolated.

## 1. Execution summary

| Test | Status | Configured workload | Completed? | Requests | RPS | P95 | P99 | HTTP failures |
|---|---|---|---:|---:|---:|---:|---:|---:|
| Smoke | COMPLETE | 2 VUs, 30s | Yes | 60 | 1.976 | 16.88 ms | 26.14 ms | 0.00% |
| Load | COMPLETE | 5 -> 20 VUs, 3m30s | Yes | 3,416 | 16.216 | 11.42 ms | 22.95 ms | 0.00% |
| Stress | INCOMPLETE | 10 -> 30 -> 60 VUs, 3m15s | No (safety stop at 33.9s) | 716 | 21.063 | 14.60 ms | 28.82 ms | 0.00% |
| Spike | NOT EXECUTED | 5 -> 40 -> 5 -> 60 -> 5 VUs | No | - | - | - | - | - |
| Soak | COMPLETE | 10 VUs, 30m | Yes | 17,900 | 9.940 | 12.69 ms | 24.79 ms | 0.00% |
| Strategy comparison | COMPLETE | 10 VUs, 2m x 4 strategies | Yes (4/4 runs) | 1,190 per run | ~9.86-9.88 | see section 7 | see section 7 | 0.00% |

No k6 threshold was changed. No application code, algorithm, API contract or Docker configuration file was modified.

## 2. Resource investigation

Measured before executing the remaining tests:

| Item | Observed value |
|---|---|
| Host physical RAM | 15.7 GB total |
| Host free RAM | 1.49 GB (9.5%) |
| Windows available RAM | 1,548 MB |
| Commit charge | 31.46 GB / 34.7 GB limit (91%) |
| Memory Compression working set | 2,775 MB |
| vmmemWSL working set | 719 MB |
| Largest host processes | opencode 699 MB, Chrome 426 MB, multiple Brave processes ~1.5 GB combined, Edge WebView 264 MB, IDE 225 MB |
| Docker container RSS total | ~1.25 GiB |
| Load balancer RSS / heap | 378.7 MiB / ~35 MB heap |
| Backend RSS / heap | 241.7 + 276.1 + 239.9 MiB / ~102 MB combined heap |
| Grafana RSS | 88.2 MiB |
| Prometheus RSS | 29.8 MiB |
| k6 probe (1 VU, 15s) | 13.58 MiB RSS |
| k6 during soak (10 VUs) | 18.3-21.8 MiB RSS |

**Likely cause of the earlier memory pressure:** the host was already near its commit limit with WSL/Docker Desktop overhead, Memory Compression and several browsers/IDE processes. The application containers used only ~1.25 GiB and their JVM heaps were modest. The earlier stress run added a k6 container and 32-60 VUs while host free RAM was already near 10%, pushing free RAM to 7.9% and triggering the safety stop. This was a host-level constraint, not an application memory leak.

**Decision:** the 60-VU stress rerun and 60-VU spike were not executed because available RAM was already below the 10% guard used to stop the earlier stress test. The 10-VU comparison and soak were considered safe (same order as the already-passed load test) and were run with a hard floor of 750 MB available RAM plus container-health monitoring; the floor was never breached for two consecutive samples.

## 3. Smoke and load baselines

### Smoke (COMPLETE)

2 VUs for 30s, 60 requests at 1.976 RPS. Average 10.55 ms, median 10.05 ms, P90 13.2 ms, P95 16.88 ms, P99 26.14 ms. HTTP failures 0.00%. Checks 120/120 passed. Distribution: backend-1 20, backend-2 20, backend-3 20.

### Load (COMPLETE)

Ramping 5 -> 20 VUs over 1m, hold 2m, ramp down 30s; 3,416 requests at 16.216 RPS. Average 6.73 ms, median 5.77 ms, P90 9.49 ms, P95 11.42 ms, P99 22.95 ms, max 190.41 ms. HTTP failures 0.00%. Checks 6,832/6,832 passed. 0 interrupted iterations. Distribution: backend-1 1,138, backend-2 1,139, backend-3 1,139. All thresholds passed.

## 4. Stress test (INCOMPLETE)

Previous partial run retained as `stress-stress-001.json` / `stress-stress-001-samples.json`.

- Configured: 10 -> 30 -> 60 VUs, 2m hold at 60 VU, 3m15s total.
- Actual: stopped at 33.9s (~17% progress) when host free memory fell below 10% for two consecutive samples (10.6% -> 9.0% -> 7.9%).
- Reached 32 of 60 VUs; the 60-VU peak and 2-minute hold were never exercised.
- 716 requests at 21.063 RPS; average 6.999 ms, median 5.602 ms, P90 11.191 ms, P95 14.596 ms, P99 28.818 ms.
- HTTP failures 0.00%; checks 1,432/1,432 passed.
- 683 completed and 33 interrupted iterations; 0 dropped iterations.
- Distribution: backend-1 238, backend-2 239, backend-3 239.
- Thresholds at abort: all passing (`rate>=0.90` 100.00%, `p(95)<3000` 14.60 ms, `p(99)<5000` 28.82 ms, `rate<0.10` 0.00%). The overall run shows a failure only because k6 received the intentional termination signal.

**Status: INCOMPLETE.** Not rerun, because resource conditions remained below the existing 10% guard.

## 5. Spike test (NOT EXECUTED)

`spike.js` uses a 60-VU peak with the same order of load as the stress test. Because the host baseline available RAM was only ~1.5 GB and the earlier 60-VU-type workload triggered a safety stop, the spike test was not started. No spike metrics are reported; thresholds were not changed.

## 6. Soak test (COMPLETE)

10 VUs for 30m under the restored adaptive strategy.

| Metric | Result |
|---|---|
| Requests / RPS | 17,900 / 9.939618/s |
| Average / median | 4.99 ms / 3.60 ms |
| P90 / P95 / P99 | 9.22 ms / 12.69 ms / 24.79 ms |
| Max | 127.4 ms |
| HTTP failure rate | 0.00% (0/17,900) |
| Checks | 35,800/35,800 passed (100%) |
| VUs | 10 (min 10, max 10) |
| Iterations | 17,900 complete, 0 interrupted |
| Distribution | backend-1 5,967, backend-2 5,967, backend-3 5,966 |
| Duration | 30m00.9s |
| k6 exit | 0 (`soak ✓ [100%]`) |

Threshold status: `checks rate>=0.99` passed (100.00%), `http_req_duration p(95)<1000` passed (12.69 ms), `p(99)<2000` passed (24.79 ms), `http_req_failed rate<0.01` passed (0.00%).

Resource growth / leak check:

| Snapshot | Available RAM | Backend heap gauge | Container RSS |
|---|---:|---:|---|
| Before soak | 1,591 MB | 110.6 MB | LB 295.5 MiB, backends 245/281/244 MiB, Grafana 87.7 MiB, Prometheus 29.8 MiB |
| After soak | 2,088 MB | 73.3 MB | LB 338.7 MiB, backends 246.7/280.8/275.9 MiB, Grafana 87.0 MiB, Prometheus 30.2 MiB |

During the run, available RAM ranged 711-2,661 MB; the single 711 MB sample did not meet the two-sample stop condition. k6 RSS stayed 18.3-21.8 MiB. No memory growth trend, no error-rate increase, and no backend health changes were observed.

## 7. Four-strategy comparison (COMPLETE)

Conditions held constant: `BASE_URL=http://load-balancer:8080`, 10 VUs, 2m duration, no simulation, default weights (all backends weight 1), same target `/api/hello`, same host. The load balancer was briefly recreated between runs using the documented opt-in override `performance-tests/docker-compose.strategy.yml`; the base `docker-compose.yml` was not edited. The original adaptive configuration was restored afterwards.

| Strategy | Requests | RPS | Avg | Median | P95 | P99 | Failures | Checks | backend-1 / 2 / 3 | Available RAM during run | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|---|
| round-robin | 1,190 | 9.857 | 12.84 ms | 8.81 ms | 35.79 ms | 51.91 ms | 0.00% | 2,380/2,380 | 397 / 397 / 396 | 451-2,102 MB | PASS |
| weighted-round-robin | 1,190 | 9.876 | 11.04 ms | 8.27 ms | 26.07 ms | 51.69 ms | 0.00% | 2,380/2,380 | 397 / 397 / 396 | 1,728-2,073 MB | PASS |
| least-connections | 1,190 | 9.867 | 12.16 ms | 8.47 ms | 35.03 ms | 48.09 ms | 0.00% | 2,380/2,380 | 398 / 397 / 395 | 1,355-2,104 MB | PASS |
| adaptive | 1,190 | 9.866 | 12.08 ms | 8.63 ms | 35.29 ms | 53.40 ms | 0.00% | 2,380/2,380 | 400 / 398 / 392 | 1,404-1,817 MB | PASS |

All four runs completed with 0 interrupted iterations and all thresholds passing.

**Interpretation:** throughput was effectively identical across strategies (~9.86-9.88 RPS). Weighted round-robin showed the lowest single-run P95 (26.07 ms), while least-connections showed the lowest P99 (48.09 ms); differences in averages and tail latencies are small and based on one run per strategy, so they are not sufficient to declare any strategy superior. Adaptive did not demonstrate a latency or throughput advantage in this comparison. Weighted round-robin used default equal weights, so its distribution is expected to be even and is not a test of the commented-out 3/2/1 example configuration.

Recreating the load balancer reset its Prometheus counters; after the final restore and soak, `adaptlb_requests_total` reflected the 17,900 soak requests, which is why it does not equal the sum of all earlier runs.

## 8. Failed or incomplete tests

| Test | Reason |
|---|---|
| Stress | Safety-stopped at 33.9s by the 10% host free-memory guard; 60-VU peak and 2m hold not completed. Not rerun because resources did not improve sufficiently. |
| Spike | Not started: 60-VU spike would have faced the same memory condition that stopped stress. No data fabricated. |

## 9. Bottlenecks

- The host, not the application, was the limiting resource: high Windows commit charge, Memory Compression, WSL/Docker Desktop and several browser/IDE processes.
- k6 memory is negligible (~14-22 MiB), and backend JVM heaps stayed below ~111 MB combined during the tests.
- No application-level bottleneck was observed: failures were 0%, checks were 100%, and latency did not degrade materially across load, comparison or 30m soak.
- Recreating the load balancer for strategy comparison is a necessary workflow limitation because the strategy is startup-only; it briefly interrupts routing and resets LB-side Prometheus counters.

## 10. Limitations

- Single host with co-located containers, JVMs, Prometheus, Grafana and k6; no network saturation or multi-host deployment.
- One run per strategy; no statistical repeats, so comparison differences are indicative only.
- No simulation (CPU/latency/failure) was enabled; adaptive had no degraded backend to react to, so its decision engine had little to optimize.
- Prometheus scrapes every 15s and counters reset on load-balancer recreation; k6 samples are the precise source for latency and distribution.
- Stress and spike remain unmeasured at their configured peaks.
- Maven suites were not rerun in this final pass (no code changed); earlier results in this session were backend-server 23/23 and load-balancer 130/130 passing.

## 11. Final conclusions

Phase 9 is **PARTIALLY COMPLETE**. Smoke, load, soak and all four strategy comparison runs are complete and passing. Stress is incomplete and spike was not executed, both because of host memory constraints rather than application failures. The available evidence shows a stable, failure-free service up to the tested levels (20 VU ramp, 10 VU 30m soak, 10 VU strategy comparison), but the 60-VU stress/spike envelope and any comparative superiority of the adaptive strategy remain unproven.

## 12. Exact commands used

Windows CMD equivalents of the executed commands (Docker runner; `--out json` appended where distribution was collected):

```cmd
cd /d "D:\Full Stack\AdaptLB"
set GRAFANA_ADMIN_USER=admin
set GRAFANA_ADMIN_PASSWORD=admin
set BASE_URL=http://load-balancer:8080

REM Smoke
set STRATEGY=adaptive & set RUN_ID=001
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=%STRATEGY% -e RUN_ID=%RUN_ID% -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/smoke.js --summary-export=results/smoke-%RUN_ID%.json --out json=results/smoke-%RUN_ID%-samples.json

REM Load
set STRATEGY=adaptive & set RUN_ID=load-001 & set VUS=5 & set PEAK_VUS=20 & set RAMP_UP=1m & set HOLD=2m & set RAMP_DOWN=30s
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=%STRATEGY% -e RUN_ID=%RUN_ID% -e VUS=%VUS% -e PEAK_VUS=%PEAK_VUS% -e RAMP_UP=%RAMP_UP% -e HOLD=%HOLD% -e RAMP_DOWN=%RAMP_DOWN% -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/load.js --summary-export=results/load-%RUN_ID%.json --out json=results/load-%RUN_ID%-samples.json

REM Stress (previous run; safety-stopped, not repeated)
set RUN_ID=stress-001 & set K6_OPT_IN_STRESS=1 & set VUS=10 & set PEAK_VUS=30 & set MAX_VUS=60 & set HOLD=2m
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=adaptive -e RUN_ID=%RUN_ID% -e VUS=%VUS% -e PEAK_VUS=%PEAK_VUS% -e MAX_VUS=%MAX_VUS% -e HOLD=%HOLD% -e K6_OPT_IN_STRESS=1 -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/stress.js --summary-export=results/stress-%RUN_ID%.json --out json=results/stress-%RUN_ID%-samples.json

REM Soak
set RUN_ID=soak-001 & set K6_OPT_IN_SOAK=1 & set VUS=10 & set DURATION=30m
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=adaptive -e RUN_ID=%RUN_ID% -e VUS=%VUS% -e DURATION=%DURATION% -e K6_OPT_IN_SOAK=1 -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/soak.js --summary-export=results/soak-%RUN_ID%.json --out json=results/soak-%RUN_ID%-samples.json

REM Strategy comparison (repeat with round-robin, weighted-round-robin, least-connections, adaptive)
set LOADBALANCER_STRATEGY=round-robin
docker compose -f docker-compose.yml -f performance-tests\docker-compose.strategy.yml up -d --force-recreate --no-deps load-balancer
set RUN_ID=compare-round-robin-001 & set VUS=10 & set DURATION=2m & set STRATEGY=round-robin
docker run --rm --network adaptlb_default -e BASE_URL=%BASE_URL% -e STRATEGY=%STRATEGY% -e RUN_ID=%RUN_ID% -e VUS=%VUS% -e DURATION=%DURATION% -v "%CD%\performance-tests:/scripts" -w /scripts grafana/k6 run scenarios/strategy-comparison.js --summary-export=results/comparison-%RUN_ID%.json --out json=results/comparison-%RUN_ID%-samples.json

REM Restore original configuration
docker compose up -d --force-recreate --no-deps load-balancer
```

The README contains the full `-e` flag list; the shorter forms above show the settings actually used.

## 13. Files created or modified

Created in `performance-tests\results\` (previous results preserved):

- `FINAL_PERFORMANCE_REPORT.md` (this report)
- `comparison-compare-round-robin-001.json`, `comparison-compare-round-robin-001-samples.json`
- `comparison-compare-weighted-round-robin-001.json`, `comparison-compare-weighted-round-robin-001-samples.json`
- `comparison-compare-least-connections-001.json`, `comparison-compare-least-connections-001-samples.json`
- `comparison-compare-adaptive-001.json`, `comparison-compare-adaptive-001-samples.json`
- `soak-soak-001.json`, `soak-soak-001-samples.json`, `soak-soak-001-console.log`

No existing files were deleted or edited. README was not changed because the existing documentation already describes these commands accurately.

## 14. Final verification

- All six original containers running; backend-1/2/3 and load balancer healthy.
- `GET /api/hello` returns HTTP 200 with a valid `instanceId`; `/actuator/health` returns `UP`.
- Prometheus accessible with all four targets `up=1`; Grafana `/api/health` returns HTTP 200 (v11.6.0).
- `LOADBALANCER_STRATEGY=adaptive` restored via the base Compose file.
- No k6 containers or test processes remain.
