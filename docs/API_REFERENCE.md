# API reference

Base URLs in Docker Compose: load balancer `http://localhost:8080`, backends `http://localhost:8081`, `:8082`, `:8083`. Internally the load balancer uses service DNS `http://backend-1:8081`, `http://backend-2:8082`, `http://backend-3:8083`.

No request bodies are accepted by any endpoint in this project. All request parameters are query parameters.

## Load balancer

### `GET /api/hello`

Forwards to one healthy backend. Query string and forwardable headers are passed through; hop-by-hop headers plus `host`, `content-length` and `accept-encoding` are dropped. The backend status and body are returned verbatim.

| Field | Description |
|---|---|
| Status | Backend status (usually 200) or 502 |
| Success body | Backend JSON, see below |

On failure (no configured backends, no healthy backends, connection failure or timeout) the response is 502:

```json
{
  "status": 502,
  "error": "Bad Gateway",
  "message": "Upstream backend is unavailable",
  "timestamp": "2026-12-09T17:15:54.158926528Z"
}
```

The internal backend URL is logged server-side only and is not returned.

```cmd
curl -s http://localhost:8080/api/hello
```

### `GET /metrics`

Returns one entry per configured backend (keys are backend base URLs), combining request metrics, the latest collected resource metrics, and an additive adaptive decision object.

| Field | Type | Meaning |
|---|---|---|
| `backendUrl` | string | configured backend base URL |
| `instanceId` | string/null | identity reported by the backend, when known |
| `lastUpdated` | ISO instant/null | newest known update time |
| `metricsAvailable` | boolean | last resource collection succeeded |
| `stale` | boolean | newest data older than `loadbalancer.metrics.stale-threshold-ms` |
| `totalRequests` / `successfulRequests` / `failedRequests` | long | completed forwarded requests by outcome |
| `activeRequests` | long | in-flight reservations |
| `averageResponseTimeMs` / `minResponseTimeMs` / `maxResponseTimeMs` | double | forwarding latency aggregates (ms) |
| `requestsPerSecond` | double | completed requests / elapsed seconds since metrics start |
| `errorRatePercent` | double | failed / completed × 100 |
| `resourceMetrics` | object/null | last `BackendResourceMetrics` (below) |
| `adaptiveDecision` | object | additive details (below), always present in this endpoint |

`resourceMetrics` fields: `backendUrl`, `instanceId`, `available`, `error`, `processCpuLoad`, `systemCpuLoad`, `availableProcessors`, `jvmHeapUsedBytes`, `jvmHeapMaxBytes`, `jvmHeapUtilizationPercent`, `jvmNonHeapUsedBytes`, `jvmNonHeapMaxBytes`, `jvmNonHeapUtilizationPercent`, `collectedAt`.

`adaptiveDecision` fields: `cpuScore`, `memoryScore`, `latencyScore`, `errorScore`, `performanceScore` (all 0-1 or null), `dynamicWeight` (integer/null), `scoreAvailable`, `decisionAvailable` (booleans), `availabilityReason` (string/null), `decisionTimestamp` (instant/null). Null means missing, invalid, stale or not meaningful — never zero-filled.

```cmd
curl -s http://localhost:8080/metrics
```

### Actuator (load balancer)

| Method | URL | Status | Meaning |
|---|---|---|---|
| GET | `/actuator/health` | 200 `{"status":"UP"}` | Application health only; backend state is not included |
| GET | `/actuator/info` | 200 | Empty info payload (no contributors configured) |
| GET | `/actuator/prometheus` | 200 | Prometheus text exposition, including custom `adaptlb_*` series |

```cmd
curl -s http://localhost:8080/actuator/health
curl -s http://localhost:8080/actuator/prometheus
```

## Backend server

### `GET /api/hello`

Normal response (200):

```json
{
  "message": "Hello from backend instance",
  "instanceId": "backend-1",
  "port": 8081,
  "timestamp": "2026-12-09T17:15:54.158926528Z"
}
```

In simulation failure mode: 503 with `{"status":"DOWN","message":"backend simulation failure mode is enabled","instanceId":"...","timestamp":"..."}`.

With simulated latency enabled, this endpoint sleeps for the configured delay before responding. `/health` and `/metrics` are not delayed.

```cmd
curl -s http://localhost:8081/api/hello
```

### `GET /health`

This is the load balancer's failover probe. In normal operation it returns 200:

```json
{"status":"UP","instanceId":"backend-1","port":8081,"timestamp":"..."}
```

In simulation failure mode it returns 503 with `status":"DOWN"`.

```cmd
curl -s http://localhost:8081/health
```

### `GET /metrics`

Returns the backend JVM snapshot collected by the load balancer:

```json
{
  "instanceId": "backend-1",
  "port": 8081,
  "timestamp": "...",
  "cpu": {
    "processCpuLoad": 0.12,
    "systemCpuLoad": 0.34,
    "availableProcessors": 8
  },
  "memory": {
    "jvmHeapUsedBytes": 28932760,
    "jvmHeapCommittedBytes": 67108864,
    "jvmHeapMaxBytes": 2147483648,
    "jvmHeapUtilizationPercent": 1.35,
    "jvmNonHeapUsedBytes": 12345678,
    "jvmNonHeapCommittedBytes": 16777216,
    "jvmNonHeapMaxBytes": -1,
    "jvmNonHeapUtilizationPercent": null
  }
}
```

CPU values come from `com.sun.management.OperatingSystemMXBean` when available; the JDK sentinel `-1` means unavailable.

```cmd
curl -s http://localhost:8081/metrics
```

### Actuator (backend)

Same exposure as the load balancer: `GET /actuator/health` (200 with `{"status":"UP"}` even in simulation failure mode), `GET /actuator/info`, `GET /actuator/prometheus`.

```cmd
curl -s http://localhost:8081/actuator/health
```

## Simulation endpoints (conditional)

These endpoints exist **only** on an instance started with `simulation.enabled=true` (for example `SIMULATION_ENABLED=true`). On production Compose instances they return 404 and must not be assumed available. State is per process.

Common response (`SimulationStatus`):

```json
{
  "simulationEnabled": true,
  "state": "IDLE",
  "cpu": {
    "active": false,
    "intensityPercent": 0,
    "durationMs": 0,
    "elapsedMs": 0,
    "remainingMs": 0,
    "workerThreads": 0,
    "startedAt": null
  },
  "latencyMs": 0,
  "failureMode": false
}
```

`state` is `IDLE`, `ACTIVE` or `DISABLED`.

| Method | URL | Parameters | Effect |
|---|---|---|---|
| GET | `/simulation/status` | — | Current state |
| POST | `/simulation/cpu` | `intensity` (default 50), `durationMs` (default 5000) | Start bounded CPU workload |
| POST | `/simulation/cpu/stop` | — | Stop CPU workload |
| POST | `/simulation/latency` | `delayMs` (default 100) | Delay `/api/hello` only |
| POST | `/simulation/latency/reset` | — | Clear latency |
| POST | `/simulation/failure` | `enabled` (default true) | Enable/disable failure mode |
| POST | `/simulation/reset` | — | Stop CPU, clear latency, disable failure mode |

Validation (defaults from `application.properties`): intensity 1-100, durationMs 1-30000, latency 0-2000; hard caps are 100, 300000 and 10000 respectively. Invalid values return 400 with `{"error":"..."}`. CPU workers = `ceil(maxThreads × intensity / 100)`, minimum 1, capped at `simulation.cpu.max-threads` (default 4). CPU work stops automatically at its deadline even without an explicit stop call.

Examples (against an instance with simulation enabled):

```cmd
curl -s http://localhost:8081/simulation/status
curl -s -X POST "http://localhost:8081/simulation/latency?delayMs=250"
curl -s -X POST "http://localhost:8081/simulation/cpu?intensity=80&durationMs=5000"
curl -s -X POST http://localhost:8081/simulation/reset
```

## Status-code summary

| Situation | Status |
|---|---:|
| Successful hello/metrics/health | 200 |
| Backend simulation failure mode (`/api/hello`, `/health`) | 503 |
| Invalid simulation parameter | 400 |
| No healthy backend, connection failure or forwarding timeout | 502 |
| Unmapped path (including simulation on a disabled instance) | 404 |
