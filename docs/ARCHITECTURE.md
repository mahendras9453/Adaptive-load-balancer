# Architecture

This document describes the implementation as found in source code (August 2026 state after Phase 10). The project has two JVM services (`backend-server`, `load-balancer`) plus Prometheus, Grafana and Docker Compose.

## System architecture

```mermaid
flowchart LR
    Client["HTTP client"]
    LB["Load balancer :8080"]
    B1["backend-1 :8081"]
    B2["backend-2 :8082"]
    B3["backend-3 :8083"]
    Prom["Prometheus :9090"]
    Graf["Grafana :3000"]

    Client -->|"GET /api/hello"| LB
    LB -->|"GET forwarded request"| B1
    LB -->|"GET forwarded request"| B2
    LB -->|"GET forwarded request"| B3
    LB -->|"GET /health every 5s"| B1
    LB -->|"GET /health every 5s"| B2
    LB -->|"GET /health every 5s"| B3
    LB -->|"GET /metrics every 10s"| B1
    LB -->|"GET /metrics every 10s"| B2
    LB -->|"GET /metrics every 10s"| B3
    Prom -->|"scrape 15s"| LB
    Prom -->|"scrape 15s"| B1
    Prom -->|"scrape 15s"| B2
    Prom -->|"scrape 15s"| B3
    Graf -->|"query"| Prom
```

Note: the Grafana query edge label above is intentionally simple; Grafana reads PromQL from Prometheus, it does not scrape services directly.

## Component responsibilities

### `backend-server`

Source: `backend-server/src/main/java/com/adaptlb/backend/`

| Component | Responsibility |
|---|---|
| `BackendController` | `GET /api/hello`, `GET /health`, `GET /metrics`; returns `instanceId`/`port` identity |
| `SimulationController` | Conditional `/simulation/*` endpoints, only when `simulation.enabled=true` |
| `SimulationService` | Bounded CPU spin workload, thread-sleep latency injection and failure mode; `applyLatency` blocks the MVC thread, CPU work never runs on request threads |
| `SimulationProperties` | Simulation limits with Java hard caps |
| `SimulationExecutorConfig` | Simulation executor/scheduler beans |
| `BackendMetricsSnapshotter` | JVM heap/non-heap and OS MXBean CPU snapshot for `/metrics` |

### `load-balancer`

Source: `load-balancer/src/main/java/com/adaptlb/loadbalancer/`

| Component | Responsibility |
|---|---|
| `LoadBalancerController` | Exposes `GET /api/hello` and `GET /metrics` only |
| `LoadBalancerService` | Filters to healthy backends, selects one, records metrics, delegates forwarding, always releases |
| `BackendForwarder` | Single GET attempt via JDK `HttpClient`; no retry/failover; filters hop-by-hop headers |
| `BackendSelectionStrategy` | Strategy abstraction |
| `RoundRobinSelectionStrategy` | `AtomicInteger` counter rotation |
| `WeightedRoundRobinSelectionStrategy` | Smooth weighted round-robin (Nginx-style algorithm) |
| `LeastConnectionsSelectionStrategy` | Synchronized least-in-flight selection with rotation tie-break |
| `AdaptiveSelectionStrategy` | Reuses smooth WRR with weights from latest adaptive snapshot |
| `BackendHealthChecker` / `BackendHealthRegistry` | Periodic `/health` polling and UP/DOWN state |
| `BackendMetricsCollector` / `BackendMetricsRegistry` | Periodic `/metrics` polling; combined request + resource snapshots |
| `PrometheusMetricsBridge` | `adaptlb_*` counters, timers and gauges |
| `MetricNormalizer`, `BackendPerformanceScorer`, `DynamicWeightCalculator`, `AdaptiveDecisionEngine` | Adaptive scoring pipeline |
| `GlobalExceptionHandler` | Sanitized 502 for unreachable backends |

## Request lifecycle

```mermaid
sequenceDiagram
    participant C as Client
    participant LB as LoadBalancerController
    participant S as LoadBalancerService
    participant H as BackendHealthRegistry
    participant Sel as SelectionStrategy
    participant F as BackendForwarder
    participant B as Backend
    participant M as BackendMetricsRegistry

    C->>LB: GET /api/hello?q
    LB->>S: forward(request)
    S->>H: healthyBackends(configured)
    H-->>S: healthy list
    S->>Sel: select(healthy)
    Sel-->>S: chosen backend
    S->>M: startRequest(backend)
    S->>F: forward(backend, path+query, headers)
    F->>B: GET backend+path
    B-->>F: status + body
    F-->>S: ResponseEntity
    S->>M: completeRequest(success = !isError)
    S->>Sel: release(backend)
    S-->>LB: response
    LB-->>C: backend status/body verbatim
```

Key facts:

- Only `GET /api/hello` is mapped on the load balancer. Forwarding is generic in path, but the controller only exposes that route.
- Forwarding is a single GET attempt. There is no retry and no failover to a second backend after a failure.
- Hop-by-hop headers are not forwarded; `host`, `content-length` and `accept-encoding` are also dropped on requests. Response `content-length` is dropped so the container can recalculate it.
- `LoadBalancerService.forward` always calls `completeRequest` and `selectionStrategy.release` in `finally`.
- Success for metrics means non-error HTTP status (`!response.getStatusCode().isError()`); 4xx/5xx from a reachable backend are counted as failures but returned to the client as-is.

## Backend health-check lifecycle

```mermaid
sequenceDiagram
    participant T as Health timer
    participant C as BackendHealthChecker
    participant B as Backend GET /health
    participant R as BackendHealthRegistry
    participant S as LoadBalancerService

    loop every 5s (if enabled)
        T->>C: checkAll()
        C->>B: GET {backend}/health (2s timeout)
        alt 2xx
            B-->>C: 200 UP
            C->>R: recordSuccess
            R->>R: failures=0, state=UP
        else non-2xx or RuntimeException
            B-->>C: non-2xx / exception
            C->>R: recordFailure
            R->>R: failures++; if >= threshold(3) state=DOWN
        end
    end
    S->>R: healthyBackends(configured)
    R-->>S: only UP backends in configured order
```

- Default failure threshold is 3 consecutive failures at a 5s interval, so a backend needs ~15s of failures to be marked DOWN, but one success restores it immediately.
- DOWN backends continue to be checked.
- The health checker catches `RuntimeException`, so one malformed backend does not abort the whole sweep.

## Metrics collection lifecycle

Two data paths feed `BackendMetricsRegistry`:

1. **Request metrics** (synchronous, on the forwarding path): `startRequest`/`completeRequest` update atomic counters, min/max/average latency, RPS and error rate in `RequestMetrics`. Latency is measured with `System.nanoTime` around forwarding.
2. **Resource metrics** (background, every 10s): `BackendMetricsCollector` performs `GET {backend}/metrics` with a 2s timeout, stores a `BackendResourceMetrics` snapshot, or stores `unavailable(...)` on any exception.

`snapshot()` merges both and marks data stale if the newest update is older than 60s (default). `PrometheusMetricsBridge` converts snapshots and request completions into `adaptlb_*` series; unavailable gauge values are exported as `NaN`, never zero.

## Adaptive decision lifecycle

```mermaid
sequenceDiagram
    participant Col as BackendMetricsCollector
    participant Reg as BackendMetricsRegistry
    participant Sch as AdaptiveDecisionScheduler
    participant Eng as AdaptiveDecisionEngine
    participant Sco as BackendPerformanceScorer
    participant W as DynamicWeightCalculator
    participant Snap as AtomicReference Snapshot
    participant Sel as AdaptiveSelectionStrategy

    Col->>Reg: GET /metrics every 10s, store snapshot
    Sch->>Eng: recalculate every 5s (adaptive strategy only)
    Eng->>Reg: snapshot per healthy backend
    Eng->>Sco: normalized scores (cpu/memory/latency/error)
    Sco-->>Eng: performance score 0..1 (or unavailable)
    Eng->>W: previous weight + score
    W-->>Eng: smoothed, clamped integer weight
    Eng->>Snap: set(immutable snapshot)
    Sel->>Snap: currentWeights()
    Sel->>Sel: rebuild smooth-WRR delegate if weights changed
    Sel-->>Sel: select next backend
```

Exact formulas, thresholds and edge cases are in [LOAD_BALANCING_ALGORITHMS.md](LOAD_BALANCING_ALGORITHMS.md).

## Failure handling

```mermaid
sequenceDiagram
    participant C as Client
    participant LB as LoadBalancer
    participant B as Selected backend
    participant H as HealthRegistry

    C->>LB: GET /api/hello
    LB->>H: healthy list empty?
    alt no healthy backends
        LB-->>C: 502 Bad Gateway (sanitized body)
    else backend chosen
        LB->>B: GET request
        alt connection error / timeout
            B-->>LB: RestClientException (no response)
            LB-->>C: 502 Bad Gateway
            Note over LB: forwarding failure does not mark backend DOWN; health checker decides
        else backend responds with error status
            B-->>LB: 4xx/5xx body
            LB-->>C: backend status/body preserved
            Note over LB: counted as failed request in metrics
        end
    end
    Note over LB,C: no retry, no second-backend failover in the same request
```

Additional rules:

- Configured-but-unhealthy backends are excluded before selection.
- If no backend is configured, the same sanitized 502 is returned.
- The 502 body contains `status`, `error`, `message` and `timestamp`; it does not contain internal backend URLs.
- `URI.create` failures in `BackendForwarder` are outside the `RestClientException` catch and surface as a 500; this is a known limitation, not hidden behavior.

## Docker deployment architecture

| Service | Container name | Host port | Container port | Notes |
|---|---|---:|---:|---|
| backend-1 | `adaptlb-backend-1` | 8081 | 8081 | `SERVER_PORT=8081`, instance `backend-1` |
| backend-2 | `adaptlb-backend-2` | 8082 | 8082 | `SERVER_PORT=8082`, instance `backend-2` |
| backend-3 | `adaptlb-backend-3` | 8083 | 8083 | `SERVER_PORT=8083`, instance `backend-3` |
| load-balancer | `adaptlb-load-balancer` | 8080 | 8080 | Adaptive by default in Compose |
| prometheus | `adaptlb-prometheus` | 9090 | 9090 | Scrapes all Spring services, data volume `prometheus-data` |
| grafana | `adaptlb-grafana` | 3000 | 3000 | Provisioned datasource/dashboard, data volume `grafana-data` |

Compose starts backends first and waits for `service_healthy`; the load balancer also depends on healthy backends, Prometheus depends on healthy load balancer and backends, and Grafana depends on Prometheus. All services use `restart: unless-stopped`, `no-new-privileges:true` and a 20s stop grace period. See [DEPLOYMENT.md](DEPLOYMENT.md) for commands and [PRODUCTION_READINESS.md](PRODUCTION_READINESS.md) for hardening rationale.
