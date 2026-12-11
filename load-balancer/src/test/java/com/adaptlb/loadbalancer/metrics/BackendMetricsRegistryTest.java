package com.adaptlb.loadbalancer.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;

class BackendMetricsRegistryTest {

    private static final String BACKEND = "http://localhost:8081";

    private static LoadBalancerProperties properties(List<String> backends) {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setBackends(backends);
        properties.getMetrics().setStaleThresholdMs(60_000);
        return properties;
    }

    private static BackendResourceMetrics resource(String instanceId, Instant collectedAt) {
        return new BackendResourceMetrics(BACKEND, instanceId, true, null,
                0.25, 0.5, 8, 100L, 200L, 50.0, 40L, -1L, null, collectedAt);
    }

    @Test
    void missingBackendReturnsZeroedNonCrashingSnapshot() {
        BackendMetricsRegistry registry = new BackendMetricsRegistry(properties(List.of(BACKEND)));

        BackendMetricsSnapshot snapshot = registry.snapshot("http://localhost:9999");

        assertEquals(0, snapshot.totalRequests());
        assertEquals(0, snapshot.activeRequests());
        assertEquals(0.0, snapshot.errorRatePercent());
        assertFalse(snapshot.metricsAvailable());
        assertTrue(snapshot.stale());
        assertNull(snapshot.instanceId());
        assertNull(snapshot.lastUpdated());
        assertNull(snapshot.resourceMetrics());
    }

    @Test
    void recordsRequestAndResourceMetricsWithIdentityAndTimestamp() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        BackendMetricsRegistry registry = new BackendMetricsRegistry(properties(List.of(BACKEND)),
                () -> 0L, clock::get);
        Instant collectedAt = Instant.ofEpochMilli(clock.get());

        registry.startRequest(BACKEND);
        registry.completeRequest(BACKEND, true, 3_000_000L);
        registry.recordResourceMetrics(BACKEND, resource("server-1", collectedAt));

        BackendMetricsSnapshot snapshot = registry.snapshot(BACKEND, collectedAt);
        assertEquals(1, snapshot.totalRequests());
        assertEquals(1, snapshot.successfulRequests());
        assertEquals(0, snapshot.failedRequests());
        assertEquals(0, snapshot.activeRequests());
        assertEquals(3.0, snapshot.averageResponseTimeMs());
        assertEquals("server-1", snapshot.instanceId());
        assertTrue(snapshot.metricsAvailable());
        assertEquals(collectedAt, snapshot.lastUpdated());
        assertFalse(snapshot.stale());
    }

    @Test
    void detectsStaleMetricsWithoutFailing() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        BackendMetricsRegistry registry = new BackendMetricsRegistry(properties(List.of(BACKEND)),
                () -> 0L, clock::get);
        Instant collectedAt = Instant.ofEpochMilli(clock.get());
        registry.recordResourceMetrics(BACKEND, resource("server-1", collectedAt));

        assertFalse(registry.snapshot(BACKEND, collectedAt).stale());

        Instant later = collectedAt.plusMillis(61_000);
        BackendMetricsSnapshot stale = registry.snapshot(BACKEND, later);
        assertTrue(stale.stale());
        assertEquals("server-1", stale.instanceId());
    }

    @Test
    void snapshotAllIncludesEveryConfiguredBackend() {
        List<String> backends = List.of(BACKEND, "http://localhost:8082", "http://localhost:8083");
        BackendMetricsRegistry registry = new BackendMetricsRegistry(properties(backends));

        assertEquals(List.of(BACKEND, "http://localhost:8082", "http://localhost:8083"),
                List.copyOf(registry.snapshotAll().keySet()));
    }
}
