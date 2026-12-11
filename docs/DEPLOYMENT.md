# Deployment

## Prerequisites

- JDK 17 or newer (project compiles to Java 17; Spring Boot 3.3.5).
- Apache Maven 3.9 or newer.
- Docker Engine 24+ with Compose v2 (`docker compose`).
- Free host ports: 8080, 8081, 8082, 8083, 9090, 3000.
- PowerShell, bash or Windows CMD. Commands below are Windows CMD unless stated otherwise.

## Build

Both Dockerfiles copy a prebuilt JAR, so build before Docker:

```cmd
cd /d "D:\Full Stack\AdaptLB"
set GRAFANA_ADMIN_USER=admin
set GRAFANA_ADMIN_PASSWORD=admin
mvn -f backend-server\pom.xml clean verify
mvn -f load-balancer\pom.xml clean verify
mvn -f backend-server\pom.xml clean package -DskipTests
mvn -f load-balancer\pom.xml clean package -DskipTests
```

Artifacts: `backend-server\target\backend-server-0.0.1-SNAPSHOT.jar`, `load-balancer\target\load-balancer-0.0.1-SNAPSHOT.jar`. Full verification is `clean verify`; `package` alone skips tests via `-DskipTests` and is only for rebuilding JARs after tests pass.

## Credentials

Grafana credentials are required from the environment; `docker-compose.yml` fails interpolation if they are missing. Set them once per shell, or create a local `.env` (never commit it):

```cmd
set GRAFANA_ADMIN_USER=admin
set GRAFANA_ADMIN_PASSWORD=your-local-password
```

## Docker Compose deployment

```cmd
docker compose config
docker compose up -d --build
docker compose ps
docker compose logs -f load-balancer
```

Services and URLs:

| Service | Host URL | Notes |
|---|---|---|
| load-balancer | http://localhost:8080 | Adaptive by default in Compose; `GET /api/hello`, `/metrics`, `/actuator/*` |
| backend-1 | http://localhost:8081 | `backend.instance-id=backend-1` |
| backend-2 | http://localhost:8082 | `backend.instance-id=backend-2` |
| backend-3 | http://localhost:8083 | `backend.instance-id=backend-3` |
| Prometheus | http://localhost:9090 | Scrapes every 15s; targets at `/targets` |
| Grafana | http://localhost:3000 | Dashboard `AdaptLB - Phase 8 Observability` |

Health verification:

```cmd
curl -s http://localhost:8080/api/hello
curl -s http://localhost:8080/actuator/health
curl -s http://localhost:8081/health
curl -s "http://localhost:9090/api/v1/query?query=up"
```

(Use `curl.exe` on Windows if `curl` is aliased.)

Shutdown:

```cmd
docker compose down
REM Remove persisted Prometheus/Grafana data as well:
docker compose down -v
```

## Local development (no Docker)

Backend:

```cmd
java -jar backend-server\target\backend-server-0.0.1-SNAPSHOT.jar --server.port=8081 --backend.instance-id=backend-1
java -jar backend-server\target\backend-server-0.0.1-SNAPSHOT.jar --server.port=8082 --backend.instance-id=backend-2
java -jar backend-server\target\backend-server-0.0.1-SNAPSHOT.jar --server.port=8083 --backend.instance-id=backend-3
```

Load balancer (defaults expect backends on localhost):

```cmd
java -jar load-balancer\target\load-balancer-0.0.1-SNAPSHOT.jar --loadbalancer.strategy=round-robin
```

Simulation-enabled test instance (separate port, for example):

```cmd
java -jar backend-server\target\backend-server-0.0.1-SNAPSHOT.jar --server.port=8084 --backend.instance-id=sim-check --simulation.enabled=true
```

## Environment variables

Every property now has a `${ENV:default}` form with its current default preserved. Most important:

| Variable | Default | Consumed by |
|---|---|---|
| `SERVER_PORT` | 8080 (properties) / set per service in Compose | both |
| `BACKEND_INSTANCE_ID` | `default` | backend |
| `SPRING_APPLICATION_NAME` | `load-balancer` / `backend-server` | both |
| `LOADBALANCER_BACKENDS_0..2` | `http://localhost:8081..8083` | load balancer |
| `LOADBALANCER_STRATEGY` | `round-robin` (properties), `adaptive` (Compose) | load balancer |
| `LOADBALANCER_CONNECT_TIMEOUT_MS`, `LOADBALANCER_READ_TIMEOUT_MS` | `2000`, `5000` | load balancer |
| `LOADBALANCER_HEALTH_CHECK_ENABLED/INTERVAL_MS/TIMEOUT_MS/FAILURE_THRESHOLD` | `true/5000/2000/3` | load balancer |
| `LOADBALANCER_METRICS_ENABLED/COLLECTION_INTERVAL_MS/TIMEOUT_MS/STALE_THRESHOLD_MS` | `true/10000/2000/60000` | load balancer |
| `ADAPTIVE_ENABLED`, `ADAPTIVE_DECISION_INTERVAL_MS` | `true`, `5000` | load balancer |
| `ADAPTIVE_SCORING_*`, `ADAPTIVE_WEIGHTING_*` | see `LOAD_BALANCING_ALGORITHMS.md` | load balancer |
| `SIMULATION_ENABLED`, `SIMULATION_CPU_*`, `SIMULATION_LATENCY_MAX_DELAY_MS` | `false`, bounded limits | backend |
| `ACTUATOR_EXPOSURE`, `ACTUATOR_HEALTH_DETAILS` | `health,info,prometheus`, `never` | both |
| `LOG_LEVEL` | `INFO` | both |
| `SERVER_SHUTDOWN`, `SHUTDOWN_PHASE_TIMEOUT` | `immediate`, `30s` | both |
| `GRAFANA_ADMIN_USER`, `GRAFANA_ADMIN_PASSWORD` | required | Grafana |

Strategy switching without editing Compose uses the opt-in override `performance-tests/docker-compose.strategy.yml`:

```cmd
set LOADBALANCER_STRATEGY=least-connections
docker compose -f docker-compose.yml -f performance-tests\docker-compose.strategy.yml up -d --force-recreate --no-deps load-balancer
REM Restore:
docker compose up -d --force-recreate --no-deps load-balancer
```

## Prometheus and Grafana access

- Prometheus: `http://localhost:9090/targets`, `http://localhost:9090/graph`.
- Grafana: `http://localhost:3000`, sign in with your `GRAFANA_ADMIN_*` values; datasource UID `prometheus`.
- No alerts are configured; see [KNOWN_LIMITATIONS.md](KNOWN_LIMITATIONS.md).

## Troubleshooting

| Symptom | Likely cause / fix |
|---|---|
| `COPY failed: no such file` | Run the Maven build commands first; Dockerfiles copy `target/*.jar`. |
| Port already allocated | Stop the process using 8080-8083, 9090 or 3000, or remap host ports in `docker-compose.yml`. |
| Backend unhealthy | Check `docker compose logs backend-1`; the in-image health check uses `/actuator/health` on `${SERVER_PORT:-8081}`. |
| Load balancer never starts | Compose waits for `service_healthy`; inspect `docker compose ps`. |
| Prometheus target DOWN | Confirm DNS/target from container: `docker compose exec prometheus wget -qO- http://backend-1:8081/actuator/prometheus`. |
| Grafana shows no data | Verify datasource at `http://localhost:3000/datasources` (UID `prometheus`) and Prometheus targets UP. Allow 15s for first scrape. |
| Empty CPU/memory panels | Backend collection happens via the load balancer every 10s; unavailable readings are `NaN` and intentionally filtered by PromQL `> -1`. |
| No admin login | Set `GRAFANA_ADMIN_USER` and `GRAFANA_ADMIN_PASSWORD` in the shell or `.env` before `docker compose up`. |
| Unexpected simulation behavior | Simulation defaults to off in Compose (`SIMULATION_ENABLED=false` per service). Shell export alone is ignored because Compose hardcodes `false`; use an override or a one-off container with `SIMULATION_ENABLED=true`. |

## Performance tests

k6 scripts live in `performance-tests/`. Exact documented commands are in `performance-tests/README.md`; actual results are in `performance-tests/results/FINAL_PERFORMANCE_REPORT.md`. Stress/spike at 60 VUs remain incomplete (see [KNOWN_LIMITATIONS.md](KNOWN_LIMITATIONS.md)).
