# Adaptive Load Balancer

A multi-module Java 17 / Spring Boot 3.3.5 project implementing health-aware HTTP load balancing with four selectable strategies, fault simulation, Prometheus metrics and Grafana dashboards. Three identical backend instances sit behind one load balancer; Docker Compose starts the full stack with health-gated ordering.

## Features

- Round-robin, smooth weighted round-robin, least-connections and adaptive (metric-driven dynamic weights).
- Health-check exclusion and automatic recovery (3 failures → DOWN, 1 success → UP).
- Request latency/error accounting, JVM resource collection, adaptive scoring with explainable `/metrics` output.
- Prometheus `adaptlb_*` series and a provisioned Grafana dashboard.
- Bounded, disabled-by-default simulation (CPU, latency, failure mode) on opted-in instances only.
- Docker hardening: non-root users, health checks, `no-new-privileges`, CAS-safe forwarding with timeouts and sanitized 502 responses.
- k6 smoke/load/soak/strategy-comparison testing with saved JSON evidence.

## Architecture overview

See [Architecture](docs/ARCHITECTURE.md) for component responsibilities, request/health/metrics/adaptive lifecycles, failure handling and Mermaid diagrams. Algorithm details and formulas are in [Load balancing algorithms](docs/LOAD_BALANCING_ALGORITHMS.md).

## Technology stack

Java 17, Spring Boot 3.3.5, Spring Web (`RestClient`/JDK HttpClient), Spring Actuator, Micrometer/Prometheus, Maven 3.9+, Docker Engine 24+ with Compose v2, Prometheus, Grafana, k6.

## Quick start (Windows CMD)

```cmd
cd /d "D:\Full Stack\AdaptLB"
set GRAFANA_ADMIN_USER=admin
set GRAFANA_ADMIN_PASSWORD=your-local-password
mvn -f backend-server\pom.xml clean verify
mvn -f load-balancer\pom.xml clean verify
docker compose up -d --build
docker compose ps
curl -s http://localhost:8080/api/hello
```

URLs: load balancer http://localhost:8080, backends http://localhost:8081-8083, Prometheus http://localhost:9090, Grafana http://localhost:3000.

Stop with `docker compose down` (add `-v` to remove monitoring volumes).

## Docker deployment

See [Deployment](docs/DEPLOYMENT.md) for prerequisites, environment variables, local development, Prometheus/Grafana access, health verification, shutdown and troubleshooting. `DOCKER.md` remains the original Phase 8 guide.

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Load balancing algorithms](docs/LOAD_BALANCING_ALGORITHMS.md)
- [API reference](docs/API_REFERENCE.md)
- [Deployment](docs/DEPLOYMENT.md)
- [Known limitations](docs/KNOWN_LIMITATIONS.md)
- [Production readiness](docs/PRODUCTION_READINESS.md)
- [Simulation](SIMULATION.md)
- [Performance tests](performance-tests/README.md)
- [Final performance report](performance-tests/results/FINAL_PERFORMANCE_REPORT.md)
- [Interview preparation](docs/INTERVIEW_PREPARATION.md)
- [Resume project description](docs/RESUME_PROJECT_DESCRIPTION.md)

## Testing

```cmd
mvn -f backend-server\pom.xml clean verify
mvn -f load-balancer\pom.xml clean verify
```

k6 commands for smoke, load, stress, spike, soak and strategy comparison are documented in [performance-tests/README.md](performance-tests/README.md).

## Performance summary

Actual Phase 9 results (single-host Docker Desktop measurement; see the final report for full tables):

- Smoke: 60 requests, p95 16.88 ms, 0% failures — passed.
- Load (5→20 VUs): 3,416 requests at 16.22 RPS, p95 11.42 ms, p99 22.95 ms, 0% failures — passed.
- Soak (10 VUs, 30m): 17,900 requests at 9.94 RPS, p95 12.69 ms, p99 24.79 ms, 0% failures — passed, no memory-growth trend.
- Strategy comparison (10 VUs, 2m each): all strategies ~9.86 RPS with 0% failures; no superiority claimed from single runs.
- Stress: incomplete (safety-stopped at 33.9s, 32 of 60 VUs). Spike: not executed. See [Known limitations](docs/KNOWN_LIMITATIONS.md).

## Known limitations

Monitoring endpoints lack authentication; no alerting/Alertmanager or retention policy is configured; Docker resource limits are not applied; Spring Boot 3.3.5 needs advisory review; stress/spike at 60 VUs remain incomplete. Details in [Known limitations](docs/KNOWN_LIMITATIONS.md) and [Production readiness](docs/PRODUCTION_READINESS.md).
