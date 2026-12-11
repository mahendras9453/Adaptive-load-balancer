package com.adaptlb.loadbalancer.metrics;

import java.time.Instant;

/**
 * Combined request and resource metrics snapshot for one backend.
 *
 * @param backendUrl            configured backend base URL
 * @param instanceId            identity reported by the backend, when available
 * @param lastUpdated           newest known update time, or null when nothing is known
 * @param metricsAvailable      whether backend-side resource metrics were collected
 * @param stale                 whether the newest known data is older than the configured threshold
 * @param totalRequests         completed requests sent to this backend
 * @param successfulRequests    requests with a response status below 400
 * @param failedRequests        requests with a 4xx/5xx response or a connection failure/timeout
 * @param activeRequests        in-flight requests currently reserved for this backend
 * @param averageResponseTimeMs mean forwarding latency in milliseconds
 * @param minResponseTimeMs     minimum forwarding latency in milliseconds
 * @param maxResponseTimeMs     maximum forwarding latency in milliseconds
 * @param requestsPerSecond     completed requests divided by elapsed seconds since metrics started
 * @param errorRatePercent      failed requests as a percentage of completed requests
 * @param resourceMetrics       last collected JVM resource metrics, or null if none
 * @param adaptiveDecision      adaptive scoring/weighting details, or null when adaptive is inactive
 */
public record BackendMetricsSnapshot(
        String backendUrl,
        String instanceId,
        Instant lastUpdated,
        boolean metricsAvailable,
        boolean stale,
        long totalRequests,
        long successfulRequests,
        long failedRequests,
        long activeRequests,
        double averageResponseTimeMs,
        double minResponseTimeMs,
        double maxResponseTimeMs,
        double requestsPerSecond,
        double errorRatePercent,
        BackendResourceMetrics resourceMetrics,
        AdaptiveDecisionDetails adaptiveDecision) {

    /**
     * Backward-compatible constructor for callers that do not supply adaptive
     * details (the metrics registry produces snapshots without them).
     */
    public BackendMetricsSnapshot(
            String backendUrl,
            String instanceId,
            Instant lastUpdated,
            boolean metricsAvailable,
            boolean stale,
            long totalRequests,
            long successfulRequests,
            long failedRequests,
            long activeRequests,
            double averageResponseTimeMs,
            double minResponseTimeMs,
            double maxResponseTimeMs,
            double requestsPerSecond,
            double errorRatePercent,
            BackendResourceMetrics resourceMetrics) {
        this(backendUrl, instanceId, lastUpdated, metricsAvailable, stale, totalRequests,
                successfulRequests, failedRequests, activeRequests, averageResponseTimeMs,
                minResponseTimeMs, maxResponseTimeMs, requestsPerSecond, errorRatePercent,
                resourceMetrics, null);
    }

    /** @return a copy with adaptive decision details attached */
    public BackendMetricsSnapshot withAdaptiveDecision(AdaptiveDecisionDetails details) {
        return new BackendMetricsSnapshot(backendUrl, instanceId, lastUpdated, metricsAvailable,
                stale, totalRequests, successfulRequests, failedRequests, activeRequests,
                averageResponseTimeMs, minResponseTimeMs, maxResponseTimeMs, requestsPerSecond,
                errorRatePercent, resourceMetrics, details);
    }
}
