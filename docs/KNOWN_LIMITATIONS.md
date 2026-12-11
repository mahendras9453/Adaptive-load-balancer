# Known limitations

This document separates what is implemented from what is not. Nothing here is presented as production-ready unless it was implemented and verified.

## Implemented (verified)

- Round-robin, weighted round-robin, least-connections and adaptive selection.
- Forwarding with connect/read timeouts, header filtering, sanitized 502 handling and `finally`-based metric/release accounting.
- Health-check exclusion and automatic recovery.
- Background resource collection, adaptive decisions every 5s, Prometheus export and Grafana dashboard.
- Bounded, disabled-by-default simulation with executor cleanup.
- Opt-in graceful shutdown (`SERVER_SHUTDOWN=graceful`), verified in a one-off container.
- Docker non-root users, health checks, `no-new-privileges:true`, ignore files and Compose readiness gates.

## Not implemented / limitations

### Authentication and exposure

- Actuator, Prometheus and Grafana HTTP endpoints have no application authentication or TLS. Actuator exposure is restricted to `health,info,prometheus`, but `info` and `prometheus` are reachable on the published service ports.
- Bind monitoring ports to loopback or place them behind an authenticated reverse proxy before exposing the host.
- Prometheus `--web.enable-lifecycle` allows reload/delete APIs without authentication; keep port 9090 internal.

### Monitoring gaps

- No Prometheus `rule_files`, alert rules or Alertmanager service are configured. There are no alerts for `up == 0`, backend DOWN, high error rate, CPU/memory saturation or stale metrics.
- No `--storage.tsdb.retention.time` is set, so retention uses Prometheus defaults.
- Scrape targets are static container names/ports. Changing `SERVER_PORT` without updating `prometheus.yml` silently desynchronizes scraping.
- Grafana dashboard has no templating variables, no Prometheus `up` panel, and a 10s refresh while scraping is 15s.
- HTTP server request metrics are intentionally disabled on the load balancer (`management.metrics.web.server.request.autotime.enabled=false` plus a meter filter). Runtime coverage comes from custom `adaptlb_*` series.

### Application behavior

- Load balancer `/actuator/health` reports application `UP` even when every backend is DOWN. Backend state is visible via `adaptlb_backend_up` and `/metrics`, not via Docker/actuator health.
- Custom backend `/health` reflects simulation failure mode only when simulation is enabled. With simulation disabled it is a constant UP, so non-simulation degradation can be invisible to failover.
- There is no retry or second-backend failover within one request. A failed selected backend yields 502 even if another backend is healthy.
- `BackendForwarder.readBody` reads the full response into memory with no size cap; a very large backend response can increase heap pressure.
- `URI.create` failures in `BackendForwarder` are not converted to a sanitized 502.
- Weighted round-robin in Compose uses default weight 1 for every backend; the commented 3/2/1 example in `application.properties` is not active.
- Adaptive decisions depend on cumulative averages and 5s/10s loops, so reactions lag by seconds and short spikes are diluted.

### Simulation

- Simulation control endpoints are unauthenticated and should only be enabled on a disposable test instance.
- Latency simulation blocks an MVC request thread; keep `delayMs` well below the 5s forwarding read timeout.
- CPU intensity is an approximation based on bounded busy workers, not an exact host CPU percentage.

### Docker and runtime

- No CPU/memory/pid limits are configured in Compose. Add deployment-specific limits only after host sizing; Phase 9 host memory pressure makes arbitrary limits risky.
- No multi-stage build: JARs are built on the host and copied in. `curl` remains in images for Docker health checks.
- Base images use moving tags (for example `eclipse-temurin:17-jre-jammy`) rather than digests; pin digests for immutable deployments.
- Published host ports bind on all interfaces. Production overrides should restrict 9090/3000 (and ideally application admin paths) to trusted networks.

### Dependencies

- Spring Boot is pinned to 3.3.5 and Java to 17 via BOM-managed dependencies. An advisory/OWASP review is required before internet-facing use; no vulnerability status is claimed here.

### Performance testing

- Stress (60 VU peak + 2m hold) was safety-stopped after 33.9s and is **INCOMPLETE**.
- Spike (60 VU peak) was **not executed**.
- Smoke, load, soak and the four-strategy comparison are complete; see `performance-tests/results/FINAL_PERFORMANCE_REPORT.md`. No strategy superiority is claimed.

## Future improvements (not implemented)

- Authenticated, possibly separate management port with Spring Security.
- Prometheus alert rules + Alertmanager, retention policy and `up` panel.
- Backend-aware load-balancer health indicator.
- Optional failover/retry with circuit breaking (requires explicit architecture decision and safeguards).
- Response-body size limits and URI-error handling in the forwarder.
- Pinned image digests, resource limits and multi-stage builds with offline/CI Maven.
- Dependency scanning and Spring Boot upgrade.
