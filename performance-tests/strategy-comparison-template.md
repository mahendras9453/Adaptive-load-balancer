# Strategy comparison report template

Fill this in only from k6 summary exports and Prometheus observations actually collected.
Do not copy numbers from another strategy or from a previous run.

## Test conditions (record once per comparison round)

| Item | Value |
|---|---|
| Date / run IDs | |
| k6 version | |
| Host CPU / RAM | |
| Docker Engine version | |
| k6 location | Compose network (`adaptlb_default`) / host |
| Target URL | `http://load-balancer:8080/api/hello` |
| Strategy under test | |
| `VUS` / `DURATION` | |
| Warm-up before measurement | |
| Simulation enabled on any backend? | |
| Other host load | |

## k6 results

| Strategy | Total requests | RPS | Avg ms | Median ms | P90 ms | P95 ms | P99 ms | HTTP failure rate | Checks passed | VUs | Duration | backend-1 / backend-2 / backend-3 requests |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| round-robin | | | | | | | | | | | | |
| weighted-round-robin | | | | | | | | | | | | |
| least-connections | | | | | | | | | | | | |
| adaptive | | | | | | | | | | | | |

## Prometheus correlation (per strategy)

| Strategy | `sum(rate(adaptlb_requests_total[1m]))` | `adaptlb_requests_total` by `outcome` | P95 by `backend` | Adaptive dynamic weights | Notes |
|---|---:|---:|---:|---:|---|
| round-robin | | | | n/a | |
| weighted-round-robin | | | | n/a | |
| least-connections | | | | n/a | |
| adaptive | | | | | |

## Interpretation rules

- A strategy may be described as "faster" only when its p95/p99 latency is consistently lower and its RPS is not lower than the alternatives under the same load.
- A single run is indicative only. Repeat the round at least three times before drawing conclusions.
- Distribution alone is not correctness: weighted strategies are expected to be uneven.
- Adaptive weights change during a run, so a short run may not reach a steady state.

## Limitations / unresolved issues

- All services share one host, so container, JVM and k6 contend for the same CPU and memory.
- The load balancer uses a single forwarding call with connect/read timeouts of 2000/5000 ms; no retries are performed.
- Backend `/metrics` averages are cumulative over the process lifetime, which dilutes short changes.
- Prometheus scrapes every 15s, so its series are coarser than k6 samples.
- No network saturation, packet loss or multi-host deployment was simulated.
- Report only measured values; leave cells blank and explain why if a measurement is missing.
