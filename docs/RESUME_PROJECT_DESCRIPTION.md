# Resume project description

## Project title

Adaptive Load Balancer with Health-Aware Routing, Fault Simulation and Observability (Spring Boot / Docker / Prometheus / Grafana)

## Short description

A multi-module Java 17 / Spring Boot 3.3.5 system with three stateless backend instances behind a load balancer implementing round-robin, weighted round-robin, least-connections and a metric-driven adaptive strategy. The load balancer performs periodic health checks, collects JVM resource metrics, computes per-backend performance scores, publishes smoothed dynamic weights, and exports Prometheus metrics visualized in Grafana. Docker Compose provides one-command deployment; k6 provides smoke, load, stress (partial), spike (not executed), soak and strategy-comparison results.

## Technical stack

Java 17, Spring Boot 3.3.5, Spring Web (`RestClient`, JDK HttpClient), Spring Actuator, Micrometer/Prometheus, Maven, Docker Compose, Prometheus, Grafana, k6, PowerShell/CMD.

## Architecture highlights

- Stateless HTTP forwarding with header filtering, connect/read timeouts and sanitized 502 handling.
- Thread-safe selection strategies behind a common interface; adaptive reuses smooth WRR through a delegate.
- Health registry with UP/DOWN hysteresis (3 failures → DOWN, 1 success → UP) and automatic recovery.
- Metrics pipeline: request aggregates in `RequestMetrics`, resource polling every 10s, adaptive scoring every 5s, immutable decision snapshots.
- Bounded, disabled-by-default fault simulation (CPU, latency, failure mode) with executor cleanup.

## Key engineering features

- Four routing algorithms with exact, explainable formulas and centralized configuration via environment-backed properties.
- Failure containment: per-backend health-check isolation, `finally`-based accounting/release, sanitized error responses, no hidden retries.
- Observability: custom `adaptlb_*` Prometheus series, `/metrics` JSON with adaptive explanations, provisioned Grafana dashboard.
- Reliability testing: 23 backend-server and 130 load-balancer Maven tests, Docker health-gated startup, graceful-shutdown option.

## Actual benchmark results

All figures are from saved k6 runs in `performance-tests/results/FINAL_PERFORMANCE_REPORT.md`; no extrapolated or fabricated numbers.

| Test | Result |
|---|---|
| Smoke | 60 requests, 1.98 RPS, p95 16.88 ms, p99 26.14 ms, 0% failures |
| Load (5→20 VUs) | 3,416 requests, 16.22 RPS, avg 6.73 ms, p95 11.42 ms, p99 22.95 ms, 0% failures |
| Stress | INCOMPLETE — safety-stopped at 33.9s, 716 requests, 21.06 RPS, p95 14.60 ms; 60-VU peak not reached |
| Spike | NOT EXECUTED — 60-VU peak withheld due to host memory constraints |
| Soak (10 VUs, 30m) | 17,900 requests, 9.94 RPS, avg 4.99 ms, p95 12.69 ms, p99 24.79 ms, 0% failures, no memory growth trend |
| Strategy comparison (10 VUs, 2m each) | All 1,190 requests, ~9.86-9.88 RPS, 0% failures; RR p95 35.79 ms, WRR p95 26.07 ms, LC p95 35.03 ms, adaptive p95 35.29 ms. No strategy superiority claimed from single runs. |

## Three concise resume bullets

- Built a Spring Boot load balancer supporting round-robin, smooth weighted round-robin, least-connections and metric-driven adaptive routing across three Dockerized backends, with health-based exclusion/recovery in 23 + 130 passing Maven tests.
- Implemented a metrics pipeline (request latency/error aggregates, JVM resource polling, normalized 0-1 scoring and smoothed dynamic weights) with Prometheus `adaptlb_*` series and a provisioned Grafana dashboard.
- Validated with k6: load test 3,416 requests at 16.22 RPS (p95 11.42 ms, 0% failures) and 30-minute soak at 10 VUs (17,900 requests, p95 12.69 ms, 0% failures); 60-VU stress/spike explicitly marked incomplete due to host memory limits.

## 60-second project explanation

I built an adaptive load balancer in Java and Spring Boot. Three backend containers serve a simple hello endpoint. The load balancer health-checks each backend every five seconds, excludes failures after three consecutive misses, and routes `GET /api/hello` using one of four strategies: round-robin, smooth weighted round-robin, least-connections, or adaptive. Adaptive collects CPU, heap, latency and error metrics, normalizes them to 0-1 scores, blends them with weights 0.3/0.2/0.3/0.2, converts the score to a 1-10 routing weight with smoothing and a 25% change cap, then feeds those weights into smooth weighted round-robin. Everything runs in Docker Compose with Prometheus scraping every fifteen seconds and Grafana visualizing request rate, latency, backend health and adaptive weights. I tested it with Maven unit/integration tests and k6: the load test reached about sixteen requests per second at twenty virtual users with zero failures, and a thirty-minute soak stayed stable. The sixty-VU stress peak was not completed because the test host ran out of memory headroom, so I documented it as incomplete rather than claiming a result.

## 3-minute project explanation

The system has two Spring Boot modules. The backend is intentionally small: it returns identity (`instanceId`, port), a custom `/health` used for failover, and a `/metrics` JVM snapshot. The interesting engineering is in the load balancer. Each request is filtered to currently UP backends, selected by the configured strategy, timed, forwarded with a single JDK HttpClient GET, and always released in a finally block so least-connections reservations and metrics cannot leak.

Round-robin uses an atomic counter. Weighted uses smooth weighted round-robin: add weights, pick the maximum, subtract the total. Least-connections atomically chooses and reserves the backend with fewest in-flight requests, breaking ties by rotating the scan start. Adaptive is a control loop rather than a new selector: every ten seconds the collector polls backend `/metrics`; request latency and error rate are already aggregated on the forwarding path; every five seconds, if adaptive is selected, the engine normalizes CPU, heap, latency and errors to 0-1 health scores, renormalizes missing components, computes a weighted score, maps it linearly to a 1-10 target weight, smooths movement with a 0.5 factor and 25% cap, and atomically publishes an immutable snapshot. Selection then delegates to smooth weighted round-robin with those weights.

Reliability comes from separation of concerns. Health failures have hysteresis (three misses to go DOWN, one success to recover), forwarding failures return sanitized 502s without retry, and metrics failures export NaN instead of fake zeros. Simulation is a controlled test feature: disabled by default, bounded executors, CPU/latency/failure injection only on an opted-in instance, and cleaned up on shutdown.

Observability uses Prometheus scraping all services every fifteen seconds. Custom `adaptlb_*` counters, histograms and gauges expose per-backend throughput, latency, health, CPU, heap, scores and dynamic weights; Grafana visualizes them.

For validation, Maven runs 23 backend and 130 load-balancer tests. k6 smoke passed; the ramped load test completed 3,416 requests at 16.22 RPS with p95 11.42ms and zero failures; the thirty-minute soak completed 17,900 requests with zero failures and no memory growth. The strategy comparison ran all four algorithms at identical 10-VU/2-minute conditions — throughput was effectively identical (~9.86 RPS), weighted had the lowest single-run p95 and least-connections the lowest p99, so I do not claim adaptive superiority. Stress reached only 32 of 60 VUs before the host ran out of memory headroom and was safety-stopped, and spike was not run. That honesty about limits is part of the project: production still needs authentication, alerts, retention, resource limits and completed sixty-VU testing.
