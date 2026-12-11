package com.adaptlb.loadbalancer.adaptive;

import java.time.Instant;

import com.adaptlb.loadbalancer.metrics.BackendMetricsSnapshot;
import com.adaptlb.loadbalancer.metrics.BackendResourceMetrics;

final class AdaptiveTestFixtures {

    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    static final String BACKEND = "http://backend-1";

    private AdaptiveTestFixtures() {
    }

    static BackendResourceMetrics resource(Double cpu, Double heapUtilizationPercent) {
        return resource(cpu, heapUtilizationPercent, NOW);
    }

    static BackendResourceMetrics resource(Double cpu, Double heapUtilizationPercent, Instant collectedAt) {
        return new BackendResourceMetrics(BACKEND, "instance-1", true, null,
                cpu, cpu, 4, 25L, 100L, heapUtilizationPercent,
                10L, -1L, null, collectedAt);
    }

    static BackendResourceMetrics unavailableResource() {
        return BackendResourceMetrics.unavailable(BACKEND, NOW, "collection failed");
    }

    static BackendMetricsSnapshot snapshot(BackendResourceMetrics resource, long requests,
                                           double averageLatencyMs, double errorRatePercent,
                                           boolean stale, Instant now) {
        boolean available = resource != null && resource.available();
        return new BackendMetricsSnapshot(BACKEND, available ? "instance-1" : null, now,
                available, stale, requests, requests - Math.round(requests * errorRatePercent / 100.0),
                Math.round(requests * errorRatePercent / 100.0), 0,
                averageLatencyMs, averageLatencyMs, averageLatencyMs, 0, errorRatePercent, resource);
    }
}
