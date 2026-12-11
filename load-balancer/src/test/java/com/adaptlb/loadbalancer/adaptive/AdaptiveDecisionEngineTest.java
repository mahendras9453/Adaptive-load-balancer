package com.adaptlb.loadbalancer.adaptive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.config.AdaptiveProperties;
import com.adaptlb.loadbalancer.config.AdaptiveProperties.ScoringProperties;
import com.adaptlb.loadbalancer.config.AdaptiveProperties.WeightingProperties;
import com.adaptlb.loadbalancer.config.LoadBalancerProperties;
import com.adaptlb.loadbalancer.health.BackendHealthRegistry;
import com.adaptlb.loadbalancer.metrics.BackendMetricsRegistry;
import com.adaptlb.loadbalancer.metrics.BackendMetricsSnapshot;
import com.adaptlb.loadbalancer.metrics.BackendResourceMetrics;

class AdaptiveDecisionEngineTest {

    private static final String FIRST = "http://first";
    private static final String SECOND = "http://second";
    private static final Instant NOW = AdaptiveTestFixtures.NOW;

    private final LoadBalancerProperties loadBalancerProperties = properties();
    private final AtomicLong epochMillis = new AtomicLong(NOW.toEpochMilli());
    private final BackendMetricsRegistry metricsRegistry =
            new BackendMetricsRegistry(loadBalancerProperties, () -> 0L, epochMillis::get);
    private final BackendHealthRegistry healthRegistry = new BackendHealthRegistry(loadBalancerProperties);
    private final BackendPerformanceScorer scorer = new BackendPerformanceScorer(new ScoringProperties(), 60000);
    private final DynamicWeightCalculator calculator = new DynamicWeightCalculator(new WeightingProperties());

    @Test
    void realMetricSnapshotsFeedScoresAndWeights() {
        recordRequest(FIRST, true, 1);
        recordRequest(SECOND, false, 1, 250);
        recordResource(FIRST, 0.0, 0.0);
        recordResource(SECOND, 1.0, 100.0);

        AdaptiveDecisionEngine engine = engine(() -> NOW);
        engine.recalculate();
        AdaptiveDecisionSnapshot snapshot = engine.currentSnapshot();

        assertEquals(NOW, snapshot.timestamp());
        assertTrue(snapshot.scoreFor(FIRST).available());
        assertEquals(1.0, snapshot.scoreFor(FIRST).performanceScore(), 1e-9);
        assertEquals(10, snapshot.weightFor(FIRST));
        assertEquals(0.0, snapshot.scoreFor(SECOND).performanceScore(), 1e-9);
        assertEquals(1, snapshot.weightFor(SECOND));
    }

    @Test
    void excludesUnhealthyBackendsCompletely() {
        recordRequest(FIRST, true, 1);
        recordResource(FIRST, 0.0, 0.0);
        recordRequest(SECOND, true, 1);
        recordResource(SECOND, 0.0, 0.0);
        healthRegistry.recordFailure(SECOND);
        healthRegistry.recordFailure(SECOND);
        healthRegistry.recordFailure(SECOND);

        AdaptiveDecisionEngine engine = engine(() -> NOW);
        engine.recalculate();
        AdaptiveDecisionSnapshot snapshot = engine.currentSnapshot();

        assertEquals(List.of(FIRST), List.copyOf(snapshot.weights().keySet()));
        assertEquals(List.of(FIRST), List.copyOf(snapshot.scores().keySet()));
    }

    @Test
    void keepsPreviousSnapshotWhenCalculationFails() {
        recordRequest(FIRST, true, 1);
        recordResource(FIRST, 0.0, 0.0);
        AtomicBoolean fail = new AtomicBoolean(false);
        BackendPerformanceScorer flaky = new BackendPerformanceScorer(new ScoringProperties(), 60000) {
            @Override
            public BackendScore score(BackendMetricsSnapshot snapshot, Instant now) {
                if (fail.get()) {
                    throw new IllegalStateException("scorer failure");
                }
                return super.score(snapshot, now);
            }
        };
        AdaptiveDecisionEngine engine = new AdaptiveDecisionEngine(loadBalancerProperties, metricsRegistry,
                healthRegistry, flaky, calculator, () -> NOW);

        engine.recalculate();
        AdaptiveDecisionSnapshot before = engine.currentSnapshot();
        fail.set(true);
        engine.recalculate();

        assertSame(before, engine.currentSnapshot());
        assertEquals(10, before.weightFor(FIRST));
    }

    @Test
    void publishesNewImmutableSnapshotAndSmoothesChanges() {
        recordRequest(FIRST, true, 1);
        recordResource(FIRST, 0.0, 0.0);
        AdaptiveDecisionEngine engine = engine(() -> NOW);

        engine.recalculate();
        AdaptiveDecisionSnapshot first = engine.currentSnapshot();
        assertEquals(10, first.weightFor(FIRST));

        recordResource(FIRST, 1.0, 100.0);
        engine.recalculate();
        AdaptiveDecisionSnapshot second = engine.currentSnapshot();

        assertNotSame(first, second);
        assertEquals(10, first.weightFor(FIRST), "old snapshot must stay immutable");
        assertEquals(8, second.weightFor(FIRST), "weight must be smoothed and capped at 25% change");
    }

    @Test
    void emptyConfigurationProducesEmptyDecisionWithoutFailure() {
        LoadBalancerProperties empty = new LoadBalancerProperties();
        BackendMetricsRegistry registry = new BackendMetricsRegistry(empty, () -> 0L, epochMillis::get);
        AdaptiveDecisionEngine engine = new AdaptiveDecisionEngine(empty, registry,
                new BackendHealthRegistry(empty), scorer, calculator, () -> NOW);

        engine.recalculate();

        assertTrue(engine.currentSnapshot().weights().isEmpty());
        assertFalse(engine.currentSnapshot().scores().containsKey(FIRST));
    }

    private AdaptiveDecisionEngine engine(Supplier<Instant> clock) {
        return new AdaptiveDecisionEngine(loadBalancerProperties, metricsRegistry, healthRegistry,
                scorer, calculator, clock);
    }

    private void recordRequest(String backend, boolean successful, int count) {
        recordRequest(backend, successful, count, 0);
    }

    private void recordRequest(String backend, boolean successful, int count, long latencyMillis) {
        for (int i = 0; i < count; i++) {
            metricsRegistry.completeRequest(backend, successful, Duration.ofMillis(latencyMillis).toNanos());
        }
    }

    private void recordResource(String backend, double cpu, double heapPercent) {
        BackendResourceMetrics resource = new BackendResourceMetrics(backend, "instance", true, null,
                cpu, cpu, 4, 1L, 10L, heapPercent, 1L, -1L, null, NOW);
        metricsRegistry.recordResourceMetrics(backend, resource);
    }

    private static LoadBalancerProperties properties() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setBackends(List.of(FIRST, SECOND));
        return properties;
    }
}
