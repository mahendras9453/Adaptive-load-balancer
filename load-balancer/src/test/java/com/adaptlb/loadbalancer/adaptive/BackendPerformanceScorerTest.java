package com.adaptlb.loadbalancer.adaptive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.config.AdaptiveProperties.ScoringProperties;
import com.adaptlb.loadbalancer.metrics.BackendMetricsSnapshot;

class BackendPerformanceScorerTest {

    private static final double EPSILON = 1e-9;

    private final BackendPerformanceScorer scorer =
            new BackendPerformanceScorer(new ScoringProperties(), 60000);

    @Test
    void calculatesWeightedScoreFromAllFourMetrics() {
        BackendMetricsSnapshot snapshot = AdaptiveTestFixtures.snapshot(
                AdaptiveTestFixtures.resource(0.25, 50.0), 100, 50, 5, false, AdaptiveTestFixtures.NOW);

        BackendScore score = scorer.score(snapshot, AdaptiveTestFixtures.NOW);

        assertTrue(score.available());
        assertEquals(0.74, score.performanceScore(), EPSILON);
        assertEquals(Set.of(BackendPerformanceScorer.CPU, BackendPerformanceScorer.MEMORY,
                BackendPerformanceScorer.LATENCY, BackendPerformanceScorer.ERROR), score.usedMetrics());
        assertEffectiveTotal(score);
    }

    @Test
    void renormalizesAvailableWeightsWhenResourceMetricsAreMissing() {
        BackendMetricsSnapshot snapshot = AdaptiveTestFixtures.snapshot(
                AdaptiveTestFixtures.unavailableResource(), 100, 50, 5, false, AdaptiveTestFixtures.NOW);

        BackendScore score = scorer.score(snapshot, AdaptiveTestFixtures.NOW);

        assertTrue(score.available());
        assertEquals(0.83, score.performanceScore(), EPSILON);
        assertEquals(Set.of(BackendPerformanceScorer.LATENCY, BackendPerformanceScorer.ERROR),
                score.usedMetrics());
        assertEquals(0.6, score.effectiveWeights().get(BackendPerformanceScorer.LATENCY), EPSILON);
        assertEquals(0.4, score.effectiveWeights().get(BackendPerformanceScorer.ERROR), EPSILON);
        assertFalse(score.effectiveWeights().containsKey(BackendPerformanceScorer.CPU));
        assertEffectiveTotal(score);
    }

    @Test
    void marksScoreUnavailableWhenNoValidMetricsExist() {
        BackendMetricsSnapshot snapshot = AdaptiveTestFixtures.snapshot(
                AdaptiveTestFixtures.unavailableResource(), 0, 0, 0, false, AdaptiveTestFixtures.NOW);

        BackendScore score = scorer.score(snapshot, AdaptiveTestFixtures.NOW);

        assertFalse(score.available());
        assertNull(score.performanceScore());
        assertNotNull(score.unavailabilityReason());
        assertTrue(score.usedMetrics().isEmpty());
    }

    @Test
    void marksStaleSnapshotUnavailable() {
        BackendMetricsSnapshot snapshot = AdaptiveTestFixtures.snapshot(
                AdaptiveTestFixtures.resource(0.25, 50.0), 100, 50, 5, true, AdaptiveTestFixtures.NOW);

        BackendScore score = scorer.score(snapshot, AdaptiveTestFixtures.NOW);

        assertFalse(score.available());
        assertTrue(score.unavailabilityReason().contains("stale"));
    }

    @Test
    void ignoresStaleResourceMetricsButUsesFreshRequestMetrics() {
        Instant staleCollection = AdaptiveTestFixtures.NOW.minusSeconds(70);
        BackendMetricsSnapshot snapshot = AdaptiveTestFixtures.snapshot(
                AdaptiveTestFixtures.resource(0.0, 100.0, staleCollection),
                100, 50, 5, false, AdaptiveTestFixtures.NOW);

        BackendScore score = scorer.score(snapshot, AdaptiveTestFixtures.NOW);

        assertTrue(score.available());
        assertEquals(Set.of(BackendPerformanceScorer.LATENCY, BackendPerformanceScorer.ERROR),
                score.usedMetrics());
        assertTrue(score.normalizedScores().cpu().isEmpty());
        assertTrue(score.normalizedScores().memory().isEmpty());
        assertEquals(0.83, score.performanceScore(), EPSILON);
    }

    @Test
    void treatsCpuSentinelAsUnavailable() {
        BackendMetricsSnapshot snapshot = AdaptiveTestFixtures.snapshot(
                AdaptiveTestFixtures.resource(MetricNormalizer.CPU_UNAVAILABLE, 25.0),
                100, 50, 5, false, AdaptiveTestFixtures.NOW);

        BackendScore score = scorer.score(snapshot, AdaptiveTestFixtures.NOW);

        assertTrue(score.normalizedScores().cpu().isEmpty());
        assertTrue(score.normalizedScores().memory().isPresent());
        assertFalse(score.usedMetrics().contains(BackendPerformanceScorer.CPU));
    }

    @Test
    void doesNotInventLatencyOrErrorScoreWithoutCompletedRequests() {
        BackendMetricsSnapshot snapshot = AdaptiveTestFixtures.snapshot(
                AdaptiveTestFixtures.resource(0.5, 20.0), 0, 0, 0, false, AdaptiveTestFixtures.NOW);

        BackendScore score = scorer.score(snapshot, AdaptiveTestFixtures.NOW);

        assertTrue(score.available());
        assertEquals(Set.of(BackendPerformanceScorer.CPU, BackendPerformanceScorer.MEMORY),
                score.usedMetrics());
        assertEquals((0.3 * 0.5 + 0.2 * 0.8) / 0.5, score.performanceScore(), EPSILON);
        assertEffectiveTotal(score);
    }

    @Test
    void excludesNonFiniteAndNegativeValues() {
        BackendMetricsSnapshot snapshot = AdaptiveTestFixtures.snapshot(
                AdaptiveTestFixtures.resource(Double.NaN, Double.POSITIVE_INFINITY),
                100, Double.NaN, -1, false, AdaptiveTestFixtures.NOW);

        BackendScore score = scorer.score(snapshot, AdaptiveTestFixtures.NOW);

        assertFalse(score.available());
        assertNull(score.performanceScore());
    }

    @Test
    void nullSnapshotIsUnavailable() {
        BackendScore score = scorer.score(null, AdaptiveTestFixtures.NOW);
        assertFalse(score.available());
        assertNull(score.performanceScore());
    }

    private static void assertEffectiveTotal(BackendScore score) {
        double total = score.effectiveWeights().values().stream().mapToDouble(Double::doubleValue).sum();
        assertEquals(1.0, total, EPSILON);
    }
}
