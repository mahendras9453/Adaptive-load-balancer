# Interview preparation

70 project-specific questions with answers grounded in the actual code. Difficulty mix: basic (explains the mechanism), intermediate (compares alternatives), advanced/scenario (trade-offs and debugging). All values are from the current implementation.

## A. Project architecture

### 1. [Intermediate] Walk through one `GET /api/hello` request.
`LoadBalancerController` delegates to `LoadBalancerService.forward`. The service filters configured backends through `BackendHealthRegistry.healthyBackends`, asks the selected strategy for one backend, records request start, forwards with `BackendForwarder`, and in `finally` completes metrics and releases the reservation. The LB returns the backend status/body verbatim; only unreachable/timeout cases become a sanitized 502.

### 2. [Basic] Why split controller, service and forwarder?
The controller only maps HTTP, the service coordinates health filtering/selection/metrics, and the forwarder only speaks HTTP. That separation lets strategies change without touching forwarding and lets forwarding be tested independently. It also keeps the request path free of scheduling or metric-collection logic.

### 3. [Basic] What are the component responsibilities?
Backends serve `/api/hello`, `/health` and `/metrics`. The load balancer selects and forwards, polls `/health` for failover state and `/metrics` for resources, scores backends adaptively, and exports Prometheus series. Prometheus scrapes; Grafana visualizes. Simulation exists only on an opted-in backend process.

### 4. [Intermediate] Why put strategies behind an interface?
`BackendSelectionStrategy` has `select` plus a default no-op `release`. Round-robin and weighted need no release; least-connections does. Adaptive reuses weighted round-robin via delegation. New strategies can be added without changing `LoadBalancerService` or `BackendForwarder`, which is the main testability/benefit argument.

### 5. [Basic] How do you observe which backend served a request?
The backend body contains `instanceId` and `port`. The LB also keys metrics by backend base URL and records `instanceId` in snapshots when known. There is no production `X-Backend` header; that name appears only in test stubs. In k6, distribution was measured by parsing `instanceId` from each response.

### 6. [Intermediate] Why does Docker probe `/actuator/health` while the LB probes `/health`?
They answer different questions. Docker needs container/process liveness. The LB needs failover state, and custom `/health` reflects simulation failure mode (503) while actuator health deliberately does not. The trade-off is documented in architecture: simulated failure is invisible to Docker/Prometheus `up` but visible to routing.

### 7. [Scenario] The load balancer is a single point of failure. How would you address it?
Run multiple LB replicas behind aNow keep the same strategy beans stateless. Round-robin/WRR state is in-memory per replica, so replicas would not share counters; least-connections counts would be per-replica approximations; adaptive snapshots would be per-replica. Production hardening would add an external VIP/anycast, shared or consistent selection state, and backend-aware health so actuator status reflects pool health.

## B. Java and Spring Boot

### 8. [Basic] How is the strategy selected?
`LoadBalancingStrategyConfig` reads `loadbalancer.strategy` (trimmed/lowercased): `round-robin`, `weighted-round-robin`, `least-connections`, `adaptive`. Unknown values fail startup with the supported list. Compose sets it through `LOADBALANCER_STRATEGY`. There is no runtime switch endpoint.

### 9. [Intermediate] How does environment configuration work?
Spring Boot relaxed binding already maps environment variables to properties (for example `LOADBALANCER_BACKENDS_0`). Phase 10 made every value explicit as `${ENV:default}` in `application.properties`, preserving defaults. `SERVER_PORT` is the documented example: it overrides `server.port` in both local and Docker runs.

### 10. [Intermediate] Where are conditional beans used and why?
Simulation controller/service/executors register only with `simulation.enabled=true`; metrics collection only with `loadbalancer.metrics.enabled=true`; health checking defaults enabled. That keeps production instances free of simulation endpoints and lets disabled collectors cost nothing.

### 11. [Basic] How does `ObjectProvider<SimulationOperations>` help `BackendController`?
The backend controller needs latency/failure behavior only when simulation is enabled. `ObjectProvider.getIfAvailable(SimulationOperations::disabled)` supplies a disabled no-op otherwise, avoiding an optional dependency cycle and keeping the normal path unchanged.

### 12. [Intermediate] `fixedDelay` vs `fixedRate` for the schedulers?
Health (5s), metrics (10s) and adaptive (5s) use fixed-delay semantics via `fixedDelayString`: the next run starts after the previous finishes plus the delay. That prevents overlapping sweeps when a backend is slow. `fixedRate` would keep wall-clock cadence but can queue overdue runs.

### 13. [Basic] What does the global exception handler return?
Only `BackendUnavailableException` is handled, mapping to 502 with `status`, `error`, sanitized `message` and `timestamp`. Detailed backend URLs are logged, not returned. Other unexpected exceptions fall through to Boot defaults, which is deliberate: this project does not invent a generic error contract.

### 14. [Advanced] How is graceful shutdown configured?
`server.shutdown` is env-configurable with default `immediate`. Set `SERVER_SHUTDOWN=graceful` plus `SHUTDOWN_PHASE_TIMEOUT=30s` to enable Tomcat graceful shutdown. Phase 10 verified the log marker in a one-off container; schedulers are daemon threads and are not force-drained by default.

## C. HTTP and networking

### 15. [Basic] Which headers are forwarded?
Forwardable request/response headers excluding hop-by-hop (`connection`, `keep-alive`, `proxy-authenticate`, `proxy-authorization`, `te`, `trailer`, `transfer-encoding`, `upgrade`) plus `host`, `content-length` and `accept-encoding`. Response `content-length` is also dropped so the container can recalculate it. This follows RFC 7230 proxy rules.

### 16. [Intermediate] Why `Redirect.NEVER`?
All three JDK clients (forwarding, health, metrics) never follow redirects. A redirect from a backend is returned/treated as a status instead of silently changing topology. It also avoids open-redirect surprises inside the LB.

### 17. [Basic] What timeouts exist and where?
Forwarding: 2000ms connect, 5000ms read. Health checks: 2000ms both. Metrics: 2000ms both. They are validated as positive at startup. Prudent interview answer: timeouts bound tail latency and prevent slow backends from occupying request threads indefinitely.

### 18. [Advanced] Why no retry or failover after selection?
The design favors explicit failure: one attempt, preserve backend error statuses, mark only via health checks. Retrying could duplicate side effects (even though current forwarding is GET-only), amplify load during outages, and hide the failing backend. The trade-off is a 502 for that request even when another backend is healthy.

### 19. [Intermediate] What are the limits of GET-only forwarding?
`BackendForwarder` always issues GET and buffers the body. POST/PUT semantics, streaming and very large responses are out of scope. The project demonstrates routing/failover for a safe read endpoint, not a general API gateway.

### 20. [Basic] How is the target URL built?
`path = requestURI + "?" + queryString` (when present), target is `backendBaseUrl + path` via `URI.create`. Query strings pass through unchanged, which is also why full URIs with query strings are sensitive in logs.

### 21. [Intermediate] Why does Compose use service DNS while local defaults use localhost?
Local dev without Docker expects backends on `localhost:8081..8083`. Compose overrides with `LOADBALANCER_BACKENDS_0..2 = http://backend-1:8081` etc., resolving through Docker DNS. The same binary works in both modes without code changes.

## D. Load-balancing algorithms

### 22. [Basic] Explain round-robin correctness under concurrency.
One `AtomicInteger` with `getAndIncrement` plus `floorMod` gives each call a unique slot without locking. Selection is O(1). The only shared cost is healthy-list construction in the service layer, O(B).

### 23. [Intermediate] Work through smooth weighted round-robin for 3/2/1.
Weights 3,2,1, total of current weights after increment is 6. Sequence is backend1, backend2, backend1, backend3, backend2, backend1 — interleaved, not bursty `1,1,1,2,2,3`. Each step adds weights, picks the maximum, then subtracts the total from the winner.

### 24. [Advanced] Why must least-connections select and increment atomically?
If two threads read the same minimum and both increment the same backend, they over-concentrate. The synchronized `select` chooses and reserves in one step; `release` runs in `finally` for every outcome, including timeouts. Without `finally`, a failed request would leak a reservation forever.

### 25. [Basic] How are least-connections ties broken?
The scan start rotates (`rotation++` with `floorMod`). The first strictly-smaller count wins, so equal counts rotate fairly rather than always preferring backend 0.

### 26. [Intermediate] What happens to weighted state when health changes?
`WeightedRoundRobinSelectionStrategy` detects `backends.equals(trackedBackends)` mismatch, clears `currentWeights`, and reseeds at 0. That is simple and correct, but a health flap resets smooth state. Adaptive rebuilds its delegate whenever snapshot weights change.

### 27. [Advanced] How does adaptive selection differ from static weighted?
Static weights come from configuration. Adaptive weights come from the latest immutable snapshot (scores smoothed and clamped to 1..10), and a new delegate is published only when the map changes. Selection itself remains smooth WRR; only the weight source changes.

### 28. [Intermediate] Why did weighted and round-robin look identical in Phase 9?
Compose did not configure positive unequal weights, so every backend used default weight 1. Equal-weight smooth WRR degenerates to round-robin distribution (397/397/396 in 1,190 requests). This measures the equal-weight case, not the 3/2/1 example.

### 29. [Intermediate] When would you choose each strategy?
Round-robin for homogeneous stateless reads; weighted for known capacity ratios; least-connections for variable-duration requests; adaptive when backends degrade heterogeneously and you can tolerate reaction lag. The interview point is matching the signal each algorithm can actually observe.

## E. Concurrency and thread safety

### 30. [Basic] `AtomicInteger` vs `synchronized`?
Round-robin needs only one atomic increment. Weighted state needs read-add-max-subtract as one consistent step, so it is synchronized. Least-connections needs synchronized choose-and-reserve. The choice follows the invariant each algorithm must preserve.

### 31. [Intermediate] Why synchronize the health registry?
Health checks and routing read/write the same state concurrently. Synchronized methods make state transitions and the healthy snapshot consistent without exposing mutable internals. Unknown backends default to UP in getters, but `healthyBackends` registers configured backends first.

### 32. [Advanced] How does the adaptive snapshot avoid partial reads?
`AdaptiveDecisionSnapshot` is an immutable record with `Map.copyOf` maps, published through `AtomicReference`. Readers see either the whole old snapshot or the whole new one. Previous weights for smoothing live in a `ConcurrentHashMap` and are updated only by the engine thread.

### 33. [Intermediate] How does simulation keep request threads non-blocking?
Configuration writes are serialized on a lock, while the request path reads atomics (`latencyMs`, `failureMode`). CPU work runs on a bounded executor with a scheduled stop; latency sleep is the deliberate exception and blocks one MVC thread for the configured delay.

### 34. [Basic] Why is `release` in `finally` essential?
Connection failures, timeouts and HTTP errors must free least-connections reservations and decrement active metrics. `finally` guarantees accounting matches reality even when forwarding throws.

### 35. [Intermediate] Why does `RequestMetrics` keep O(1) memory?
It keeps only totals, min/max/sum latency and timestamps in atomics. It never stores per-request records, so memory does not grow with traffic. Percentiles for Prometheus come from the Micrometer timer histogram instead.

### 36. [Scenario] A backend goes DOWN between filtering and selection. What happens?
Selection works on the snapshot list from `healthyBackends` at request start. A concurrent health transition cannot corrupt the list. If that backend is already dead, forwarding fails with 502; the next requests exclude it. This race is acceptable because health state is eventually consistent by design.

## F. Adaptive algorithm and mathematics

### 37. [Advanced] State the normalization formulas.
CPU `1-clamp(cpu)`, memory `1-clamp(heapPercent/100)`, latency `1-clamp(avgMs/referenceMs)`, error `1-clamp(errorPercent/100)`. Higher always means healthier. CPU `-1`, null, NaN, infinite and negative inputs are unavailable, never zero.

### 38. [Intermediate] How is the performance score computed with missing metrics?
Available components only: `score = sum(w_i*s_i)/sum(w_i)`. Effective weights are renormalized to sum to 1 over available components. If none are available the score is unavailable. That keeps a backend with missing CPU comparable instead of penalizing or rewarding it arbitrarily.

### 39. [Intermediate] How does a score become an integer weight?
`target = minimum + round(min(1,score)*(maximum-minimum))`, then smoothing is applied. With defaults 1..10, score 1.0 targets 10 and 0.0 targets 1. Missing score targets the minimum.

### 40. [Advanced] Work an example of smoothing.
Previous weight 5, target 10, smoothing 0.5, max-change 25%: `maxDelta=max(1,5*0.25)=1.25`, raw delta `0.5*5=2.5` clamped to 1.25, new weight `round(5+1.25)=6`. One cycle moves at most ~25%, preventing starvation from one spike.

### 41. [Intermediate] What does the latency reference do?
`latencyReferenceMs=200` maps 0ms to score 1.0 and >=200ms to 0. It is a policy knob: lowering it makes the engine stricter about latency; raising it tolerates more latency before penalizing.

### 42. [Advanced] Why cap latency/error normalization with clamp?
Without clamp, a backend above the reference would go negative and drag the weighted average below zero, breaking the 0..1 score contract. Clamp keeps components comparable and bounds influence to the configured component weight.

### 43. [Intermediate] Why integer weights 1..10 with smoothing?
Smooth WRR needs positive integers. The range bounds influence (max/min ratio 10) while smoothing plus the 25% cap prevents oscillation. The `max(1,...)` delta floor avoids freezing small weights.

### 44. [Scenario] Phase 9 showed adaptive P95 35.29ms vs weighted 26.07ms. What do you conclude?
Almost nothing about superiority: one 2m run per strategy, identical healthy backends, no simulation, equal default weights, single host. RPS was ~9.86 for all, failures 0%. The honest conclusion is no measured advantage in that workload; repeated runs and degraded-backend scenarios would be needed.

## G. Health checking and fault tolerance

### 45. [Basic] How long until a failing backend is excluded?
Checks run every 5s; DOWN requires 3 consecutive failures, so roughly 10-15s depending on timing. One success returns it to UP immediately. That hysteresis avoids flapping on a single dropped probe.

### 46. [Intermediate] How does recovery work?
DOWN backends are still in `checkAll()`. A 2xx response calls `recordSuccess`, resets failures and logs the transition at INFO. The next request's healthy list includes it again. No restart or manual intervention is needed.

### 47. [Basic] What happens when all backends are DOWN?
`healthyBackends` is empty, the service throws `BackendUnavailableException("(no healthy backends)")`, and the client receives a sanitized 502. The LB actuator health still reports UP, so operators must watch `adaptlb_backend_up` or `/metrics`.

### 48. [Advanced] Distinguish forwarding failure from health DOWN.
A forwarding timeout/connection error returns 502 for that request but does not directly mark the backend DOWN. Only consecutive `/health` failures change routing state. This separation avoids one transient network error evicting a backend, at the cost of possibly retrying a sick backend until probes catch up.

### 49. [Scenario] One backend becomes very slow but still returns 200 on `/health`. How do strategies react?
Round-robin/WRR keep sending their share. Least-connections steers away immediately because in-flight counts stay high. Adaptive reacts within seconds as average latency rises and weights fall. Health state alone will not exclude it while `/health` stays 2xx.

### 50. [Intermediate] How does simulation failure mode interact with routing?
`/health` and `/api/hello` return 503, `/metrics` still works. The health checker marks the backend DOWN after 3 failures, routing excludes it, and disabling failure mode recovers it on the next successful check. Docker actuator health remains UP throughout, which is intentional test semantics.

### 51. [Advanced] What is the main production health-check limitation?
Without simulation, custom `/health` is effectively constant UP because it only reflects `isFailureMode`. Real degradation (thread exhaustion, downstream dependency failure) is not represented. A production indicator should check actual dependencies while keeping probe semantics explicit.

## H. Metrics and monitoring

### 52. [Basic] What is the difference between `/metrics` and `/actuator/prometheus`?
Backend `/metrics` is the LB's collection input (JVM snapshot JSON). LB `/metrics` is the combined operational view plus adaptive decisions. Actuator `/prometheus` is the scrape exposition with `adaptlb_*` series. Same word, three different contracts.

### 53. [Intermediate] Why export unavailable gauges as `NaN`?
Zero is a real measurement. `NaN` means unknown, and dashboard PromQL filters with `> -1`. Substituting zero would fake perfect CPU/heap values when collection failed and could mislead adaptive scoring consumers.

### 54. [Basic] Which `adaptlb_*` series matter most?
`adaptlb_requests_total` by backend/outcome for throughput/errors, `adaptlb_request_latency_seconds_bucket` for p95/p99, `adaptlb_backend_up`, `adaptlb_active_requests`, CPU/heap gauges, `adaptlb_adaptive_score` and `adaptlb_adaptive_dynamic_weight`.

### 55. [Intermediate] Why is `http.server.requests` disabled?
The LB denies that meter name and disables auto-time to avoid URI-tag cardinality on the proxy endpoints. The custom timer already records forwarded latency by backend/outcome, which is the operationally useful dimension here.

### 56. [Advanced] How does staleness affect adaptive scoring?
Resource components require a fresh, non-stale snapshot (60s default); stale snapshots score unavailable. Request components require at least one completed request. The scorer renormalizes over what remains, so stale resource data reduces inputs rather than poisoning the score.

### 57. [Scenario] Grafana CPU panels are empty but Prometheus targets are UP. Debug.
Check whether the LB is collecting backend `/metrics` (10s interval, 2s timeout). Empty means gauges are `NaN` and filtered, not necessarily down. Verify LB logs, backend `/metrics` directly, and `adaptlb_backend_metrics_available` / `adaptlb_backend_metrics_stale`. Prometheus `up=1` only proves scrape reachability.

## I. Docker and deployment

### 58. [Basic] How does Compose ordering work?
Backends start and must become healthy before the LB starts (`service_healthy`); Prometheus waits for healthy LB and backends; Grafana depends on Prometheus. Named volumes persist Prometheus/Grafana data across restarts unless removed with `down -v`.

### 59. [Intermediate] Why `COPY --chown` and `STOPSIGNAL`?
`COPY --chown` avoids an extra root-owned layer from a separate `chown` step. Explicit `STOPSIGNAL SIGTERM` documents the expected shutdown signal; exec-form Java PID 1 then receives it directly without a shell wrapper.

### 60. [Advanced] Why no multi-stage build or resource limits?
The images already use a JRE and need `curl` for health checks; JARs are built/tested on the host for reproducibility. Hard limits were not added because Phase 9 host sizing showed memory pressure and limits should follow capacity measurements, not guesses.

### 61. [Intermediate] How were backend health-check ports fixed?
The backend Dockerfile uses `${SERVER_PORT:-8081}` in shell-form CMD, and Phase 10 made the LB use `${SERVER_PORT:-8080}`. The original bug hardcoded 8081 for all backends, breaking 8082/8083 health. Defaults preserve previous Compose behavior.

### 62. [Scenario] Grafana will not start. What do you check first?
Environment interpolation: `GRAFANA_ADMIN_USER` and `GRAFANA_ADMIN_PASSWORD` are required with no defaults. Also check port 3000 allocation and `docker compose logs grafana`. Values are never committed.

### 63. [Basic] How is strategy changed safely for a test?
Set `LOADBALANCER_STRATEGY`, recreate only the LB with the strategy override file, wait for healthy, run the measurement, then recreate with base Compose to restore adaptive. The override is opt-in and the base file remains the source of truth.

## J. Performance testing and trade-offs

### 64. [Intermediate] How do you interpret p50/p95/p99 vs average?
Average can hide tail pain. Median shows typical latency; p95/p99 show the slow requests users remember. Phase 9 load had average 6.73ms but p99 22.95ms and max 190.41ms — the tail is the reliability story.

### 65. [Advanced] Why were stress and spike incomplete?
Stress stopped at 33.9s (32 of 60 VUs) when host free RAM fell below 10% twice. Spike uses the same 60-VU peak. The host had 1.5GB available and 91% commit from WSL/browsers/IDE, while app containers used ~1.25GiB and k6 ~20MiB. The correct action was to stop and mark incomplete, not lower thresholds.

### 66. [Intermediate] What did soak prove?
At 10 VUs for 30m: 17,900 requests, 9.94 RPS, 0% failures, p95 12.69ms, stable container RSS and lower heap gauge at the end (73MB vs 111MB). That supports short-term stability at low load; it does not prove behavior at 60 VUs or over days.

### 67. [Scenario] Load test shows high p99 but low average. Debug path?
Check per-backend latency/error in `/metrics`, Prometheus histograms by backend, health transitions, host CPU/memory, and whether one backend dominates tail latency. Then correlate with k6 samples by `instanceId`. Averages alone cannot localize the problem.

### 68. [Scenario] All requests return 502 after a deploy. Debug path?
First check `docker compose ps` health and LB logs. If backends are DOWN, probe `/health` directly and check configured URLs/ports. If backends are UP, check forwarding timeouts and container DNS. Remember actuator health can be UP while routing has no healthy backends.

### 69. [Advanced] What would you change before claiming production readiness?
Authenticated management/monitoring, alerting, retention, backend-aware health, response-size limits, digest pinning, resource sizing, dependency scanning, and completed stress/spike testing on a properly sized host. None of those should be claimed from the current evidence.

### 70. [Intermediate] Summarize the project's main trade-off in one minute.
The LB optimizes for explainability and safe failure over raw gateway features: single-attempt forwarding, explicit health states, additive metrics and bounded simulation. That makes behavior predictable and testable, at the cost of no failover retry, per-replica in-memory strategy state, and a more involved adaptive pipeline than a static balancer.
