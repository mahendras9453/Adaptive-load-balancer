package com.adaptlb.loadbalancer.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.adaptive.AdaptiveDecisionEngine;
import com.adaptlb.loadbalancer.adaptive.AdaptiveDecisionSnapshot;
import com.adaptlb.loadbalancer.adaptive.BackendScore;
import com.adaptlb.loadbalancer.adaptive.NormalizedMetricScores;
import com.adaptlb.loadbalancer.config.LoadBalancerProperties;
import com.adaptlb.loadbalancer.health.BackendHealthRegistry;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class PrometheusMetricsBridgeTest {

    private SimpleMeterRegistry registry;
    private LoadBalancerProperties properties;
    private BackendMetricsRegistry metricsRegistry;
    private BackendHealthRegistry healthRegistry;
    private AdaptiveDecisionEngine decisionEngine;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        properties = new LoadBalancerProperties();
        properties.setBackends(List.of("b1", "b2"));
        metricsRegistry = new BackendMetricsRegistry(properties);
        healthRegistry = new BackendHealthRegistry(properties);
        decisionEngine = mock(AdaptiveDecisionEngine.class);
        when(decisionEngine.currentSnapshot()).thenReturn(AdaptiveDecisionSnapshot.empty(Instant.now()));

        PrometheusMetricsBridge bridge = new PrometheusMetricsBridge(
                registry, metricsRegistry, healthRegistry, decisionEngine, properties);
        bridge.register();
    }

    @Test
    void recordsEachRequestOnceWithOutcomeTagsAndPreservesJsonCounters() {
        metricsRegistry.startRequest("b1");
        metricsRegistry.completeRequest("b1", true, TimeUnit.MILLISECONDS.toNanos(25));
        metricsRegistry.startRequest("b1");
        metricsRegistry.completeRequest("b1", false, TimeUnit.MILLISECONDS.toNanos(75));

        Counter success = registry.find("adaptlb.requests")
                .tags("backend", "b1", "outcome", "success").counter();
        Counter failure = registry.find("adaptlb.requests")
                .tags("backend", "b1", "outcome", "failure").counter();
        assertNotNull(success);
        assertNotNull(failure);
        assertEquals(1.0, success.count());
        assertEquals(1.0, failure.count());

        Timer successTimer = registry.find("adaptlb.request.latency")
                .tags("backend", "b1", "outcome", "success").timer();
        Timer failureTimer = registry.find("adaptlb.request.latency")
                .tags("backend", "b1", "outcome", "failure").timer();
        assertNotNull(successTimer);
        assertNotNull(failureTimer);
        assertEquals(1, successTimer.count());
        assertEquals(1, failureTimer.count());
        assertEquals(25.0, successTimer.totalTime(TimeUnit.MILLISECONDS), 0.001);
        assertEquals(75.0, failureTimer.totalTime(TimeUnit.MILLISECONDS), 0.001);

        BackendMetricsSnapshot snapshot = metricsRegistry.snapshot("b1");
        assertEquals(2, snapshot.totalRequests());
        assertEquals(1, snapshot.successfulRequests());
        assertEquals(1, snapshot.failedRequests());
    }

    @Test
    void healthGaugeTracksRegistryTransitions() {
        Gauge up = gauge("adaptlb.backend.up", "b1");
        assertNotNull(up);
        assertEquals(1.0, up.value());

        healthRegistry.recordFailure("b1");
        healthRegistry.recordFailure("b1");
        assertEquals(1.0, up.value());
        healthRegistry.recordFailure("b1");
        assertEquals(0.0, up.value());

        healthRegistry.recordSuccess("b1");
        assertEquals(1.0, up.value());
    }

    @Test
    void adaptiveGaugesFollowLatestSnapshotAndNeverInventValues() {
        BackendScore score = new BackendScore("b1", NormalizedMetricScores.none(), 0.42,
                Set.of("cpu"), Map.of("cpu", 1.0), true, null, Instant.now());
        when(decisionEngine.currentSnapshot()).thenReturn(new AdaptiveDecisionSnapshot(
                Instant.now(), Map.of("b1", score), Map.of("b1", 7)));

        assertEquals(0.42, gauge("adaptlb.adaptive.score", "b1").value(), 1e-9);
        assertEquals(7.0, gauge("adaptlb.adaptive.dynamic.weight", "b1").value(), 1e-9);

        when(decisionEngine.currentSnapshot()).thenReturn(AdaptiveDecisionSnapshot.empty(Instant.now()));
        assertTrue(Double.isNaN(gauge("adaptlb.adaptive.score", "b1").value()));
        assertTrue(Double.isNaN(gauge("adaptlb.adaptive.dynamic.weight", "b1").value()));
    }

    @Test
    void resourceGaugesMapValidReadingsAndKeepMissingReadingsNaN() {
        metricsRegistry.recordResourceMetrics("b1", new BackendResourceMetrics(
                "b1", "i1", true, null, 0.25, 0.50, 8,
                100L, 1000L, 10.0, 5L, 200L, 2.5, Instant.now()));
        assertEquals(0.25, gauge("adaptlb.backend.process.cpu", "b1").value(), 1e-9);
        assertEquals(0.50, gauge("adaptlb.backend.system.cpu", "b1").value(), 1e-9);
        assertEquals(100.0, gauge("adaptlb.backend.jvm.heap.used.bytes", "b1").value(), 1e-9);
        assertEquals(1000.0, gauge("adaptlb.backend.jvm.heap.max.bytes", "b1").value(), 1e-9);
        assertEquals(0.10, gauge("adaptlb.backend.jvm.heap.utilization", "b1").value(), 1e-9);
        assertEquals(0.025, gauge("adaptlb.backend.jvm.nonheap.utilization", "b1").value(), 1e-9);
        assertEquals(1.0, gauge("adaptlb.backend.metrics.available", "b1").value(), 1e-9);

        metricsRegistry.recordResourceMetrics("b2", new BackendResourceMetrics(
                "b2", "i2", true, null, -1.0, -1.0, null,
                -1L, -1L, -1.0, -1L, -1L, -1.0, Instant.now()));
        assertTrue(Double.isNaN(gauge("adaptlb.backend.process.cpu", "b2").value()));
        assertTrue(Double.isNaN(gauge("adaptlb.backend.system.cpu", "b2").value()));
        assertTrue(Double.isNaN(gauge("adaptlb.backend.jvm.heap.used.bytes", "b2").value()));
        assertTrue(Double.isNaN(gauge("adaptlb.backend.jvm.heap.max.bytes", "b2").value()));
        assertTrue(Double.isNaN(gauge("adaptlb.backend.jvm.heap.utilization", "b2").value()));

        metricsRegistry.recordResourceMetrics("b2", BackendResourceMetrics.unavailable("b2", Instant.now(), "down"));
        assertTrue(Double.isNaN(gauge("adaptlb.backend.process.cpu", "b2").value()));
        assertEquals(0.0, gauge("adaptlb.backend.metrics.available", "b2").value(), 1e-9);

        assertFalse(Double.isNaN(gauge("adaptlb.active.requests", "b1").value()));
    }

    @Test
    void listenerFailureDoesNotBreakExistingRequestMetrics() {
        metricsRegistry.setRequestMetricsListener((backend, successful, latencyNanos) -> {
            throw new IllegalStateException("listener failure");
        });

        metricsRegistry.startRequest("b1");
        metricsRegistry.completeRequest("b1", true, 1000L);

        assertEquals(1, metricsRegistry.snapshot("b1").totalRequests());
        assertEquals(1, metricsRegistry.snapshot("b1").successfulRequests());
    }

    private Gauge gauge(String name, String backend) {
        return registry.find(name).tags("backend", backend).gauge();
    }
}
