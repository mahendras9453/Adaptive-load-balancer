package com.adaptlb.loadbalancer.adaptive;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.adaptlb.loadbalancer.config.AdaptiveProperties;
import com.adaptlb.loadbalancer.config.AdaptiveProperties.ScoringProperties;
import com.adaptlb.loadbalancer.config.LoadBalancerProperties;
import com.adaptlb.loadbalancer.metrics.BackendMetricsSnapshot;
import com.adaptlb.loadbalancer.metrics.BackendResourceMetrics;

/**
 * Calculates a backend's performance score from its latest metrics snapshot.
 *
 * <p>Scoring policy (missing metrics): only valid, fresh metrics are used. Each
 * included component's configured weight is added to a running total, and the
 * final score is the weighted average over that total:</p>
 *
 * <pre>
 * score = sum(weight_i * normalizedScore_i) / sum(weight_i)   over available i
 * </pre>
 *
 * <p>The included weights are therefore renormalized to sum to 1, which keeps
 * a backend with missing CPU data comparable with a fully measured backend.
 * If no component is available the score is explicitly unavailable; no value is
 * invented. The returned {@link BackendScore} records the normalized component
 * scores, the components used and their effective weights so the calculation is
 * fully explainable through {@code GET /metrics}.</p>
 *
 * <p>Request-derived components (latency, error rate) require at least one
 * completed request, so a backend that has never been called is not rewarded
 * with a perfect score. Resource components require a usable, non-stale
 * resource snapshot; JVM heap utilization (not OS memory) is used.</p>
 */
@Component
public class BackendPerformanceScorer {

    public static final String CPU = "cpu";
    public static final String MEMORY = "memory";
    public static final String LATENCY = "latency";
    public static final String ERROR = "error";

    private final ScoringProperties properties;
    private final long staleThresholdMs;

    @Autowired
    public BackendPerformanceScorer(AdaptiveProperties adaptiveProperties,
                                    LoadBalancerProperties loadBalancerProperties) {
        this(adaptiveProperties.getScoring(), loadBalancerProperties.getMetrics().getStaleThresholdMs());
    }

    public BackendPerformanceScorer(ScoringProperties properties, long staleThresholdMs) {
        if (properties == null) {
            throw new IllegalArgumentException("Scoring properties are required");
        }
        if (staleThresholdMs <= 0) {
            throw new IllegalArgumentException("staleThresholdMs must be positive but was " + staleThresholdMs);
        }
        this.properties = properties;
        this.staleThresholdMs = staleThresholdMs;
    }

    public BackendScore score(BackendMetricsSnapshot snapshot) {
        return score(snapshot, Instant.now());
    }

    public BackendScore score(BackendMetricsSnapshot snapshot, Instant now) {
        if (snapshot == null) {
            return BackendScore.unavailable(null, "no metrics snapshot", now);
        }
        if (snapshot.stale()) {
            return BackendScore.unavailable(snapshot.backendUrl(), "metrics snapshot is stale", now);
        }

        OptionalDouble cpu = OptionalDouble.empty();
        OptionalDouble memory = OptionalDouble.empty();
        OptionalDouble latency = OptionalDouble.empty();
        OptionalDouble error = OptionalDouble.empty();

        BackendResourceMetrics resource = snapshot.resourceMetrics();
        boolean resourceUsable = snapshot.metricsAvailable()
                && resource != null
                && resource.available()
                && resource.collectedAt() != null
                && !isStale(resource.collectedAt(), now);

        if (resourceUsable) {
            cpu = MetricNormalizer.cpuScore(resource.processCpuLoad());
            memory = MetricNormalizer.memoryScore(resource.jvmHeapUtilizationPercent());
        }

        if (snapshot.totalRequests() > 0) {
            latency = MetricNormalizer.latencyScore(
                    snapshot.averageResponseTimeMs(), properties.getLatencyReferenceMs());
            error = MetricNormalizer.errorScore(snapshot.errorRatePercent());
        }

        Map<String, Double> scores = new LinkedHashMap<>();
        add(scores, CPU, cpu);
        add(scores, MEMORY, memory);
        add(scores, LATENCY, latency);
        add(scores, ERROR, error);

        if (scores.isEmpty()) {
            return BackendScore.unavailable(snapshot.backendUrl(), "no valid metrics available", now);
        }

        Map<String, Double> contributions = new LinkedHashMap<>();
        for (String component : scores.keySet()) {
            contributions.put(component, weightFor(component));
        }
        double totalWeight = contributions.values().stream().mapToDouble(Double::doubleValue).sum();

        double weightedScore = 0;
        Map<String, Double> effectiveWeights = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : scores.entrySet()) {
            double contribution = contributions.get(entry.getKey());
            weightedScore += contribution * entry.getValue();
            effectiveWeights.put(entry.getKey(), contribution / totalWeight);
        }

        Set<String> used = new LinkedHashSet<>(scores.keySet());
        return new BackendScore(snapshot.backendUrl(),
                new NormalizedMetricScores(cpu, memory, latency, error),
                weightedScore / totalWeight, used, effectiveWeights, true, null, now);
    }

    private void add(Map<String, Double> target, String component, OptionalDouble score) {
        if (score.isPresent()) {
            target.put(component, score.getAsDouble());
        }
    }

    private double weightFor(String component) {
        return switch (component) {
            case CPU -> properties.getCpuWeight();
            case MEMORY -> properties.getMemoryWeight();
            case LATENCY -> properties.getLatencyWeight();
            case ERROR -> properties.getErrorWeight();
            default -> throw new IllegalStateException("Unknown metric component: " + component);
        };
    }

    private boolean isStale(Instant collectedAt, Instant now) {
        long ageMs = Duration.between(collectedAt, now).toMillis();
        return ageMs > staleThresholdMs;
    }
}
