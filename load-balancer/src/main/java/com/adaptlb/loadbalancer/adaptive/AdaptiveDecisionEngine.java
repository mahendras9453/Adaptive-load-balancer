package com.adaptlb.loadbalancer.adaptive;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;
import com.adaptlb.loadbalancer.health.BackendHealthRegistry;
import com.adaptlb.loadbalancer.metrics.BackendMetricsRegistry;

import jakarta.annotation.PostConstruct;

/**
 * Periodically turns the latest metric snapshots into an immutable set of
 * adaptive routing decisions.
 *
 * <p>The engine performs no I/O of its own: it reads the existing metrics
 * registry and health registry, scores the metrics, converts scores to smoothed
 * weights and atomically publishes an {@link AdaptiveDecisionSnapshot}. The
 * request path only reads that snapshot through {@link #currentSnapshot()}, so
 * scheduling never blocks request threads.</p>
 *
 * <p>A failed calculation leaves the previous snapshot in place. Only healthy
 * backends are included in the published decisions.</p>
 */
@Component
public class AdaptiveDecisionEngine {

    private static final Logger LOG = LoggerFactory.getLogger(AdaptiveDecisionEngine.class);

    private final LoadBalancerProperties loadBalancerProperties;
    private final BackendMetricsRegistry metricsRegistry;
    private final BackendHealthRegistry healthRegistry;
    private final BackendPerformanceScorer scorer;
    private final DynamicWeightCalculator weightCalculator;
    private final Supplier<Instant> clock;
    private final AtomicReference<AdaptiveDecisionSnapshot> current =
            new AtomicReference<>(AdaptiveDecisionSnapshot.empty(Instant.now()));
    private final ConcurrentHashMap<String, Integer> previousWeights = new ConcurrentHashMap<>();

    @Autowired
    public AdaptiveDecisionEngine(LoadBalancerProperties loadBalancerProperties,
                                  BackendMetricsRegistry metricsRegistry,
                                  BackendHealthRegistry healthRegistry,
                                  BackendPerformanceScorer scorer,
                                  DynamicWeightCalculator weightCalculator) {
        this(loadBalancerProperties, metricsRegistry, healthRegistry, scorer, weightCalculator, Instant::now);
    }

    public AdaptiveDecisionEngine(LoadBalancerProperties loadBalancerProperties,
                                  BackendMetricsRegistry metricsRegistry,
                                  BackendHealthRegistry healthRegistry,
                                  BackendPerformanceScorer scorer,
                                  DynamicWeightCalculator weightCalculator,
                                  Supplier<Instant> clock) {
        this.loadBalancerProperties = loadBalancerProperties;
        this.metricsRegistry = metricsRegistry;
        this.healthRegistry = healthRegistry;
        this.scorer = scorer;
        this.weightCalculator = weightCalculator;
        this.clock = clock;
    }

    @PostConstruct
    public void initialize() {
        recalculate();
    }

    public AdaptiveDecisionSnapshot currentSnapshot() {
        return current.get();
    }

    /**
     * Recalculates and publishes a new decision snapshot. Called by the
     * dedicated scheduler and by tests; no request thread calls this method.
     * Any failure is logged and the previous snapshot is retained.
     */
    public void recalculate() {
        try {
            List<String> configured = loadBalancerProperties.getBackends();
            List<String> healthy = healthRegistry.healthyBackends(
                    configured == null ? List.of() : configured);
            Instant now = clock.get();

            Map<String, BackendScore> scores = new LinkedHashMap<>();
            Map<String, Integer> weights = new LinkedHashMap<>();
            for (String backend : healthy) {
                BackendScore score = scorer.score(metricsRegistry.snapshot(backend, now), now);
                scores.put(backend, score);
                weights.put(backend, weightCalculator.calculateWeight(
                        score.performanceScore(), previousWeights.get(backend)));
            }

            previousWeights.keySet().retainAll(healthy);
            Map<String, Integer> previous = new LinkedHashMap<>(previousWeights);
            healthy.forEach(backend -> previousWeights.put(backend, weights.get(backend)));

            AdaptiveDecisionSnapshot updated = new AdaptiveDecisionSnapshot(now, scores, weights);
            current.set(updated);
            logChanges(previous, weights);
        } catch (RuntimeException failure) {
            LOG.warn("Adaptive decision recalculation failed; keeping the previous decision snapshot", failure);
        }
    }

    private static void logChanges(Map<String, Integer> previous, Map<String, Integer> updated) {
        List<String> changes = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : updated.entrySet()) {
            Integer before = previous.get(entry.getKey());
            if (!entry.getValue().equals(before)) {
                changes.add(entry.getKey() + ": " + before + " -> " + entry.getValue());
            }
        }
        previous.keySet().stream()
                .filter(backend -> !updated.containsKey(backend))
                .forEach(backend -> changes.add(backend + ": removed"));
        if (!changes.isEmpty()) {
            LOG.info("Adaptive routing weights updated: {}", String.join(", ", changes));
        }
    }
}
