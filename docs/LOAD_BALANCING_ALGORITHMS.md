# Load balancing algorithms

All four strategies implement `BackendSelectionStrategy` (`select(List<String>)`, default no-op `release`). The service layer always passes only currently healthy backends. Strategy selection itself is chosen at startup from `loadbalancer.strategy`; there is no runtime switch endpoint.

## 1. Round Robin

**Working principle.** Keep one rotating counter. Each request takes the next backend in configured order.

**Implementation.** `RoundRobinSelectionStrategy` holds one `AtomicInteger`. Selection is:

```text
index = floorMod(counter.getAndIncrement(), backends.size())
selected = backends[index]
```

`getAndIncrement` is atomic, so concurrent request threads never receive the same slot. `floorMod` keeps the index non-negative after integer overflow.

**Time complexity.** `O(1)` selection, `O(B)` healthy-list construction in the service layer where `B` is the configured backend count.

**Advantages.** Stateless, predictable, fair for identical backends, trivially testable.

**Disadvantages.** Blind to backend capacity, latency and errors. A slow backend receives the same share as a fast one. One failed attempt is not retried on the next backend.

**Use cases.** Homogeneous backends with uniform request cost — the usual default starting point.

## 2. Weighted Round Robin (smooth)

**Working principle.** Each backend has a positive integer weight. Selection spreads requests proportionally to weights without long bursts (Nginx smooth weighted round-robin).

**Mathematical explanation.** Current weights `c_i` start at 0. On each selection:

```text
c_i := c_i + w_i            for every healthy backend i
selected = argmax_i c_i     (first maximum wins)
c_selected := c_selected - T, where T = sum_i c_i (after the additions)
```

Example with weights `3,2,1` (`T=6`): current weights evolve `3,2,1 -> -3,4,2 -> 0,0,3 -> 3,2,-2 ...` so the sequence is 1,2,1,3,2,1 distinguished by interleaving rather than `1,1,1,2,2,3`.

**Implementation.** `WeightedRoundRobinSelectionStrategy.select` is `synchronized`. If the healthy list changes, current weights are cleared and re-seeded at 0. Unknown backends default to weight 1 via `getOrDefault(backend, 1)`. Weights come from `loadbalancer.weights[i]`; when omitted, `LoadBalancerProperties.getBackendDescriptors()` supplies weight 1 for every backend (the live Compose comparison therefore tested equal weights, not the commented 3/2/1 example).

**Time complexity.** `O(B)` per selection.

**Advantages.** Proportional sharing with smooth interleaving; deterministic; no I/O.

**Disadvantages.** Weights are static routing-share knobs, not health or latency signals. A backend can still receive its share while degraded, as long as it is marked UP.

**Use cases.** Known capacity differences across instances (for example, larger hosts given higher weights).

## 3. Least Connections

**Working principle.** Route each new request to the backend with the fewest in-flight requests.

**Implementation.** `LeastConnectionsSelectionStrategy` keeps a synchronized `activeRequests` map. Selection and reservation are one synchronized step: scan from a rotating start (`rotation++`), pick the minimum active count, increment it before returning, so concurrent callers cannot act on stale counts. Ties rotate fairly. `release()` decrements with a floor of 0 and is invoked by the service in `finally` for success, HTTP error, connection failure and timeout alike.

**Time complexity.** `O(B)` per selection; `O(1)` release.

**Advantages.** Adapts immediately to slow or hung backends, because their in-flight counts stay high. No configuration beyond backend list.

**Disadvantages.** Only knows about concurrency at the load balancer, not CPU, memory or past latency. Very short requests make counts churn quickly. Long-lived requests can pin a backend for a while.

**Use cases.** Mixed request durations where concurrency, not capacity, predicts saturation.

## 4. Adaptive Load Balancing

Adaptive is not a fifth selection primitive. It is a control loop that periodically computes per-backend weights and feeds them into smooth weighted round-robin. Selection reuses `WeightedRoundRobinSelectionStrategy` through a delegate; when snapshot weights change, the strategy builds and publishes a new delegate through a `volatile` field (double-checked locking).

### 4.1 Inputs

Per healthy backend, the engine reads the latest `BackendMetricsSnapshot`:

- process CPU load ratio from backend `/metrics` (via `BackendMetricsCollector`)
- JVM heap utilization percent from backend `/metrics`
- cumulative average forwarding latency (ms) and error-rate percent from `RequestMetrics` in the load balancer

Missing/stale resource snapshots and backends with zero completed requests cannot contribute those components. A missing component is excluded and weights are renormalized (see 4.3); it is never replaced by zero.

### 4.2 Metric normalization (`MetricNormalizer`)

Every normalized score is in `[0,1]` where higher means healthier. `clamp(x)` limits to `[0,1]`.

| Component | Formula | Invalid inputs |
|---|---|---|
| CPU | `1 - clamp(processCpuLoadRatio)` | null, `-1` sentinel, NaN/infinite, negative |
| Memory | `1 - clamp(jvmHeapUtilizationPercent / 100)` | null, NaN/infinite, negative |
| Latency | `1 - clamp(avgLatencyMs / latencyReferenceMs)` | non-finite latency/reference, reference ≤ 0, latency < 0 |
| Error | `1 - clamp(errorRatePercent / 100)` | non-finite, negative |

Defaults: scoring weights CPU 0.30, memory 0.20, latency 0.30, error 0.20; `latencyReferenceMs = 200`. Validation requires finite non-negative weights summing to 1.0 within `1e-6`.

### 4.3 Performance scoring (`BackendPerformanceScorer`)

Only available components participate. With configured weights `w_i` and normalized scores `s_i`:

```text
score = sum(w_i * s_i) / sum(w_i)     over available i
```

Effective weights returned in `BackendScore` are `w_i / sum(w_i)` over available components, so explanations in `GET /metrics` show the renormalization. If no component is available, the score is unavailable with a reason. Cumulative latency/error averages require at least one completed request.

### 4.4 Dynamic weight calculation (`DynamicWeightCalculator`)

Target weight linearly stretches the score into the configured integer range:

```text
target = minimumWeight + round(min(1, score) * (maximumWeight - minimumWeight))
```

Defaults: minimum `1`, maximum `10`, so score 1.0 → 10, score 0.0 → 1. Missing/invalid scores target the minimum.

The published weight is smoothed toward the target. With previous weight `p` and target `t`:

```text
maxDelta = max(1, p * maximumChangePercent / 100)
delta    = clamp(smoothingFactor * (t - p), -maxDelta, +maxDelta)
newWeight = clamp(round(p + delta), minimumWeight, maximumWeight)
```

Defaults: smoothing `0.5`, maximum change `25%` per cycle. The `max(1, ...)` floor prevents small weights from freezing. If there is no usable previous weight, the target is published directly.

### 4.5 Decision scheduling and snapshots

- `AdaptiveDecisionScheduler` runs every `adaptive.decision-interval-ms` (default 5s, fixed-delay) on the dedicated `adaptiveTaskScheduler` (pool size 1). It is `@ConditionalOnProperty(adaptive.enabled=true)` and a no-op unless the selected strategy is `adaptive`.
- `AdaptiveDecisionEngine.recalculate()` runs `@PostConstruct` once, then on schedule. It scores only healthy backends, retains previous weights for smoothing, publishes an immutable `AdaptiveDecisionSnapshot` through `AtomicReference`, and logs changes. A `RuntimeException` keeps the previous snapshot.
- Request threads never recalculate; they only read the current snapshot. `GET /metrics` enriches each backend snapshot with normalized scores, performance score, weight, availability and timestamp.

### 4.6 Selection

`AdaptiveSelectionStrategy.select` reads `currentWeights()` from the snapshot, rebuilds the smooth-WRR delegate when the map changes, and delegates. Backends missing from the snapshot fall back to weight 1. Unhealthy backends cannot be selected because the service passes only the healthy list.

### 4.7 Configuration parameters

| Property | Default | Meaning |
|---|---:|---|
| `adaptive.enabled` | `true` | Enables scheduler bean |
| `adaptive.decision-interval-ms` | `5000` | Recalculation period |
| `adaptive.scoring.cpu-weight` | `0.30` | CPU component weight |
| `adaptive.scoring.memory-weight` | `0.20` | Memory component weight |
| `adaptive.scoring.latency-weight` | `0.30` | Latency component weight |
| `adaptive.scoring.error-weight` | `0.20` | Error component weight |
| `adaptive.scoring.latency-reference-ms` | `200` | Latency that normalizes to 0 |
| `adaptive.weighting.minimum-weight` | `1` | Lowest published weight |
| `adaptive.weighting.maximum-weight` | `10` | Highest published weight |
| `adaptive.weighting.smoothing-factor` | `0.5` | Easing toward target |
| `adaptive.weighting.maximum-change-percent` | `25` | Max relative change per cycle |

### 4.8 Complexity

Scoring and weight calculation are `O(B)` per decision cycle; selection adds the smooth-WRR `O(B)` step. The engine holds only one snapshot and one previous-weight map.

### 4.9 Why adaptive does not guarantee superiority

- The comparison workload had three healthy, identical backends and no simulation, so all scores were similar and weights stayed near-equal; there was little heterogeneity to exploit.
- Metrics are sampled and cumulative: latency/error averages are lifetime aggregates, so short spikes are diluted until they accumulate.
- Decisions lag traffic by up to one 5s cycle plus one 10s metrics-collection cycle; a fast spike can finish before weights react.
- Normalization is linear and reference-based; it does not model request cost, backend specialization, queueing inside the backend, or host contention outside the JVM.
- Single-run differences in Phase 9 (adaptive P95 35.29 ms vs weighted 26.07 ms, least-connections 35.03 ms, round-robin 35.79 ms; all ~9.86 RPS, 0% failures) are within run-to-run noise for a single-host measurement.
- Adaptive adds moving parts (collector, registry, scorer, scheduler, snapshot) that can be stale or unavailable; the design falls back to minimum weight rather than failing, which is safe but not automatically faster.

**Advantages.** Reacts to measured CPU, heap, latency and error signals without operator-tuned weights; explains itself through `/metrics`; degrades gracefully when metrics are missing.

**Disadvantages.** Delayed, indirect control; needs meaningful heterogeneity to matter; more configuration and observability surface to reason about.

**Use cases.** Heterogeneous or degrading backends where latency/error/resource signals are predictive and some reaction lag is acceptable.
