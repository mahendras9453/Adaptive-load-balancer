# AdaptLB Docker Compose guide (Phase 8)

## Prerequisites

- JDK 17 or newer (project targets Java 17).
- Apache Maven 3.9+.
- Docker Engine 24+ with the Compose v2 plugin (`docker compose`).
- Free host ports: 8080, 8081, 8082, 8083, 9090, 3000.

## Build before Docker

The Dockerfiles copy the **already packaged JARs** from each module's `target/` directory. Build both modules first:

```bash
mvn -f backend-server/pom.xml clean package
mvn -f load-balancer/pom.xml clean package
```

On Windows PowerShell:

```powershell
mvn -f backend-server\pom.xml clean package
mvn -f load-balancer\pom.xml clean package
```

Expected artifacts:

- `backend-server/target/backend-server-0.0.1-SNAPSHOT.jar`
- `load-balancer/target/load-balancer-0.0.1-SNAPSHOT.jar`

Running the full test suite before packaging is recommended:

```bash
mvn -f backend-server/pom.xml clean verify
mvn -f load-balancer/pom.xml clean verify
```

## Credentials

Grafana credentials are required from the environment; no password is stored in the repository.

Bash:

```bash
export GRAFANA_ADMIN_USER=admin
export GRAFANA_ADMIN_PASSWORD='choose-a-local-password'
```

PowerShell:

```powershell
$env:GRAFANA_ADMIN_USER = 'admin'
$env:GRAFANA_ADMIN_PASSWORD = 'choose-a-local-password'
```

Alternatively, create a local `.env` file (do not commit it):

```text
GRAFANA_ADMIN_USER=admin
GRAFANA_ADMIN_PASSWORD=choose-a-local-password
```

## Start and stop

From the repository root:

```bash
docker compose config
docker compose up -d --build
docker compose logs -f load-balancer
docker compose down
```

To remove persisted monitoring data as well:

```bash
docker compose down -v
```

## Services and URLs

| Service | Host URL | Container port | Notes |
|---|---|---|---|
| load-balancer | http://localhost:8080 | 8080 | Adaptive strategy, JSON `/metrics`, `/actuator/prometheus` |
| backend-1 | http://localhost:8081 | 8081 | `backend.instance-id=backend-1`, simulation disabled |
| backend-2 | http://localhost:8082 | 8082 | `backend.instance-id=backend-2`, simulation disabled |
| backend-3 | http://localhost:8083 | 8083 | `backend.instance-id=backend-3`, simulation disabled |
| Prometheus | http://localhost:9090 | 9090 | Scrapes all four Spring services every 15s |
| Grafana | http://localhost:3000 | 3000 | Provisioned Prometheus datasource and AdaptLB dashboard |

Useful endpoints:

- Load balancer: `GET /api/hello`, `GET /metrics`, `GET /actuator/health`, `GET /actuator/prometheus`
- Backends: `GET /api/hello`, `GET /metrics`, `GET /health`, `GET /actuator/health`, `GET /actuator/prometheus`

Internally the load balancer uses service DNS: `http://backend-1:8081`, `http://backend-2:8082`, `http://backend-3:8083`. Simulation is disabled by default on every backend. To enable it temporarily on one backend, set `SIMULATION_ENABLED=true` for that service and recreate it, then revert.

## Prometheus scrape configuration

`prometheus/prometheus.yml` defines:

- job `load-balancer` → `load-balancer:8080/actuator/prometheus`
- job `adaptlb-backends` → `backend-1:8081`, `backend-2:8082`, `backend-3:8083`, all using `/actuator/prometheus`
- global `scrape_interval: 15s`

Prometheus data is stored in the named volume `prometheus-data`. Grafana data is stored in `grafana-data`.

## Grafana dashboard

The `AdaptLB - Phase 8 Observability` dashboard is provisioned automatically from `grafana/dashboards/adaptlb.json`. It uses the provisioned datasource UID `prometheus`.

Panels and PromQL:

| Panel | PromQL |
|---|---|
| Request rate | `sum(rate(adaptlb_requests_total[1m]))` and `sum by (backend) (rate(adaptlb_requests_total[1m]))` |
| P95 / P99 latency | `histogram_quantile(0.95, sum by (le, backend) (rate(adaptlb_request_latency_seconds_bucket[5m])))` (and `0.99`) |
| Total success / failure | `sum by (outcome) (adaptlb_requests_total)` |
| Active requests | `sum by (backend) (adaptlb_active_requests)` |
| Backend UP/DOWN | `adaptlb_backend_up` |
| CPU | `adaptlb_backend_process_cpu > -1`, `adaptlb_backend_system_cpu > -1` |
| Memory | `adaptlb_backend_jvm_heap_utilization > -1`, `adaptlb_backend_jvm_nonheap_utilization > -1`, `adaptlb_backend_jvm_heap_used_bytes > -1` |
| Adaptive score | `adaptlb_adaptive_score > -1` |
| Dynamic weight | `adaptlb_adaptive_dynamic_weight > -1` |

The `> -1` comparisons intentionally drop series whose value is `NaN`. `NaN` means the reading was unavailable or invalid; it is never replaced with zero.

## Troubleshooting

- **`COPY failed: no such file` / image build cannot find a JAR:** run the Maven build commands above before `docker compose up --build`.
- **Port already allocated:** stop other processes using 8080-8083, 9090 or 3000, or change the host side of the port mapping in `docker-compose.yml`.
- **Backend containers never become healthy:** check `docker compose logs backend-1`; the health check uses `curl` against `/actuator/health` inside the container.
- **Load balancer starts before backends are ready:** Compose waits for the backend health checks. Inspect `docker compose ps` and `docker compose logs load-balancer`.
- **Prometheus target is DOWN:** confirm the target name/DNS and `/actuator/prometheus` are reachable from the Prometheus container: `docker compose exec prometheus wget -qO- http://backend-1:8081/actuator/prometheus`.
- **Grafana shows no data:** verify the Prometheus datasource UID is `prometheus` and that Prometheus targets are UP at http://localhost:9090/targets.
- **Empty CPU/memory panels:** backend resource collection uses `GET /metrics` on each backend; allow one collection interval (10s) and remember that unavailable readings are exported as `NaN` and filtered by the dashboard queries.
- **No admin login:** confirm `GRAFANA_ADMIN_USER` and `GRAFANA_ADMIN_PASSWORD` are set in the environment or local `.env` before starting Grafana.
- **Unexpected simulation behavior:** confirm `SIMULATION_ENABLED=false` on the backend you are testing; simulation endpoints are only registered when enabled.
