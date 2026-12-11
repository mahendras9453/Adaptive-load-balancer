# Production readiness guide

Status: **verified for local/Docker deployment; not certified for internet exposure**. This document describes what is implemented and verified in Phase 10, and separates that from recommendations that were deliberately not applied.

## Architecture overview

- `backend-server`: three stateless Spring Boot 3.3.5 instances (Java 17 baseline) exposing `GET /api/hello`, `GET /health`, `GET /metrics`, and Actuator `health`, `info`, `prometheus`.
- `load-balancer`: one Spring Boot instance that forwards `GET /api/hello` to a healthy backend using one of four startup-selected strategies: round-robin, weighted-round-robin, least-connections or adaptive.
- Background loops in the load balancer perform backend health checks (5s), backend resource collection (10s), and adaptive decisions (5s when adaptive is selected).
- `prometheus` scrapes all four Spring services every 15s; `grafana` provisions a Prometheus datasource and the `AdaptLB - Phase 8 Observability` dashboard.
- All six services run on one Compose network (`adaptlb_default`). Compose health conditions gate the load balancer and Prometheus on healthy backends.

## Production configuration

Configuration uses Spring Boot relaxed binding. Every value in both `application.properties` files now has an explicit `${ENV_VAR:default}` form with the original default preserved. Examples:

| Variable | Default | Applies to |
|---|---|---|
| `SERVER_PORT` | `8080` (LB), `8080` in backend properties but `8081/8082/8083` set by Compose | both |
| `BACKEND_INSTANCE_ID` | `default` | backend |
| `LOADBALANCER_BACKENDS_0..2` | `http://localhost:8081..8083` | load balancer |
| `LOADBALANCER_STRATEGY` | `round-robin` in properties, `adaptive` in Compose | load balancer |
| `LOADBALANCER_CONNECT_TIMEOUT_MS` / `LOADBALANCER_READ_TIMEOUT_MS` | `2000` / `5000` | load balancer |
| `LOADBALANCER_HEALTH_CHECK_*` | enabled, `5000`, `2000`, `3` | load balancer |
| `LOADBALANCER_METRICS_*` | enabled, `10000`, `2000`, `60000` | load balancer |
| `ADAPTIVE_*` | enabled, `5000`, scoring `0.30/0.20/0.30/0.20`, weights `1..10`, smoothing `0.5`, max change `25` | load balancer |
| `SIMULATION_*` | `false`, bounded CPU/latency limits | backend |
| `ACTUATOR_EXPOSURE` | `health,info,prometheus` | both |
| `ACTUATOR_HEALTH_DETAILS` | `never` | both |
| `LOG_LEVEL` | `INFO` for `com.adaptlb` | both |
| `SERVER_SHUTDOWN` | `immediate` | both |
| `SHUTDOWN_PHASE_TIMEOUT` | `30s` | both |
| `GRAFANA_ADMIN_USER` / `GRAFANA_ADMIN_PASSWORD` | required; no default | Grafana |

Production-oriented overrides can be supplied as environment variables without editing files. For example, `SERVER_SHUTDOWN=graceful` enables graceful shutdown; the default remains `immediate` so existing behavior is preserved.

The strategy is selected at startup. To change it without editing `docker-compose.yml`, use the opt-in override:

```cmd
set LOADBALANCER_STRATEGY=least-connections
docker compose -f docker-compose.yml -f performance-tests\docker-compose.strategy.yml up -d --force-recreate --no-deps load-balancer
docker compose up -d --force-recreate --no-deps load-balancer
```

The second command restores the documented default (`adaptive`).

## Docker deployment

Prerequisites and build commands are in `DOCKER.md`. The current workflow builds JARs with Maven, then Docker copies the prebuilt JARs:

```cmd
mvn -f backend-server\pom.xml clean verify
mvn -f load-balancer\pom.xml clean verify
docker compose up -d --build
```

Hardening implemented in Phase 10:

- Both application images run as the non-root `adaptlb` user.
- `COPY --chown=adaptlb:adaptlb` removes a redundant root-owned layer.
- `STOPSIGNAL SIGTERM` is explicit; Java remains PID 1 via exec-form `ENTRYPOINT`.
- Load-balancer health check now uses `${SERVER_PORT:-8080}`, matching the backend health check pattern.
- `.dockerignore` files keep sources and non-JAR build artifacts out of the build context.
- All Compose services set `no-new-privileges:true` and `stop_grace_period: 20s`.
- Health checks and Compose `service_healthy` conditions remain unchanged in behavior.
- Prometheus runs as `65534:65534`; Grafana credentials come from required environment variables.

Multi-stage builds were deliberately **not** introduced: the runtime images already use a JRE, the JARs are built and tested on the host, and `curl` is required inside the image for Docker health checks. Adding a Maven stage would change the reproducible build workflow without improving runtime isolation.

Resource limits were deliberately **not** added. The Phase 9 report documents host memory pressure (15.7 GB RAM, ~1.5 GB available, 91% commit); imposing hard container limits without a capacity decision would risk OOM kills and change benchmark conditions. Set `deploy.resources.limits` or `mem_limit`/`cpus` in a deployment-specific override after sizing the host.

## Security considerations

- Actuator exposure is restricted to `health,info,prometheus`; `env`, `beans`, `heapdump`, `threaddump` and similar endpoints are not exposed. `management.endpoint.health.show-details=never` is explicit.
- No CORS configuration exists, so Spring's default same-origin-only behavior applies.
- No secrets are committed. Grafana credentials are required from the environment; `docker inspect` still exposes environment variables, so use a secrets manager or Docker secrets for real deployments.
- `no-new-privileges:true` is set on every service; containers are non-root where images allow it.
- 502 responses no longer echo internal backend URLs. Details remain in server-side logs.
- Health-check logging and simulation endpoints are unchanged functionally; production backends return 404 for `/simulation/*` because simulation is disabled by default.
- Outstanding gap: monitoring ports 9090/3000 and actuator endpoints are published without authentication or TLS. Bind them to loopback or place them behind an authenticated reverse proxy before exposing the host beyond a trusted network. Prometheus `--web.enable-lifecycle` should only be reachable internally.
- Dependency versions are pinned to Spring Boot 3.3.5 via the BOM. A current advisory/OWASP scan is recommended before internet-facing deployment; no specific CVE is asserted here.

## Reliability mechanisms

- Forwarding uses 2s connect and 5s read timeouts; health checks use 2s; metrics collection uses 2s. All are validated at startup, including positive checks for connect/read timeouts.
- unhealthy backends are excluded from selection and continue to be health-checked; a single successful check returns them to service. No retry or automatic failover was added.
- `BackendForwarder` records completion/release in `finally`, so reservations and metrics are released on errors.
- Health checks catch `RuntimeException` per backend, so a malformed backend URL cannot abort the rest of a sweep.
- Metrics collection and adaptive recalculation already catch their own failures and preserve previous state.
- Simulation executors are bounded, conditional on `SIMULATION_ENABLED=true`, and cleaned up via `@PreDestroy`.
- Graceful shutdown is available via `SERVER_SHUTDOWN=graceful`; verified in a one-off container. The default remains `immediate`.

## Health checks

- Application containers: `curl -fsS http://localhost:<port>/actuator/health`, 10s interval, 3s timeout, 30s start period, 5 retries.
- Custom `GET /health` on each backend is the **load balancer's failover probe** and reflects simulation failure mode. It is distinct from `/actuator/health`, which is the Docker health check and intentionally does not report simulated failure.
- Load balancer `/actuator/health` reports `UP` based on the application itself; backend availability is visible through `adaptlb_backend_up` and the JSON `/metrics` endpoint rather than through the load balancer's actuator status.

## Monitoring

- Prometheus scrapes `load-balancer:8080`, `backend-1:8081`, `backend-2:8082` and `backend-3:8083` every 15s using `/actuator/prometheus`.
- The load balancer exports `adaptlb_requests_total`, `adaptlb_request_latency_seconds_*`, `adaptlb_active_requests`, `adaptlb_backend_up`, backend CPU/memory gauges, and adaptive score/weight gauges. Unavailable values are `NaN`, never zero.
- Grafana uses the provisioned datasource UID `prometheus` and dashboard `AdaptLB - Phase 8 Observability`.
- PromQL examples:

```text
sum(rate(adaptlb_requests_total[1m]))
sum by (backend) (rate(adaptlb_requests_total[1m]))
histogram_quantile(0.95, sum by (le, backend) (rate(adaptlb_request_latency_seconds_bucket[5m])))
sum by (outcome) (adaptlb_requests_total)
adaptlb_backend_up
adaptlb_adaptive_dynamic_weight > -1
```

## Known limitations

- No alert rules, Alertmanager, scrape retention configuration or long-term storage are configured.
- Prometheus targets are static; changing a backend `SERVER_PORT` requires updating `prometheus.yml` or using service discovery.
- `/actuator/health` has no backend-aware `HealthIndicator`; Docker will not mark the load balancer unhealthy merely because all backends are down.
- HTTP server request metrics are intentionally disabled on the load balancer to avoid URI cardinality; use `adaptlb_*` metrics instead.
- Simulation latency blocks an MVC request thread; keep configured delay below the 5s forwarding read timeout.
- Phase 9 stress and spike tests at 60 VUs were not completed because of host memory constraints; no 60-VU production claim is made.
- The adaptive strategy showed no measured advantage in the single-run Phase 9 comparison.

## Verification performed in Phase 10

- `mvn -f backend-server\pom.xml clean verify`: 23 tests passed, JAR built.
- `mvn -f load-balancer\pom.xml clean verify`: 130 tests passed, JAR built.
- `docker compose up -d --build`: all six services started; three backends and load balancer healthy.
- Routing verified for all four strategies with a 30-request check each; adaptive restored afterwards.
- `/api/hello`, `/metrics`, `/actuator/health` and `/actuator/prometheus` returned 200; Prometheus targets all `up=1`; Grafana health returned 200.
- Production backends returned 404 for `/simulation/status`; a one-off simulation-enabled container exercised status/latency/failure/reset successfully.
- Graceful shutdown log marker observed when stopping a one-off container with `SERVER_SHUTDOWN=graceful`.
- No k6 or one-off test containers remained after verification.
