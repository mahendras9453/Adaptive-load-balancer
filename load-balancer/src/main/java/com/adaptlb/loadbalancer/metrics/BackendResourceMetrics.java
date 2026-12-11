package com.adaptlb.loadbalancer.metrics;

import java.time.Instant;

/**
 * Last resource metrics collected from a backend's GET /metrics endpoint.
 *
 * @param backendUrl                   configured backend base URL
 * @param instanceId                   backend identity reported by the backend
 * @param available                    whether a usable response was collected
 * @param error                        collection error, if any
 * @param processCpuLoad               backend JVM process CPU load ratio (0-1, or -1 if unavailable)
 * @param systemCpuLoad                host CPU load ratio (0-1, or -1 if unavailable)
 * @param availableProcessors          processors visible to the backend JVM
 * @param jvmHeapUsedBytes             JVM heap currently used
 * @param jvmHeapMaxBytes              JVM heap maximum
 * @param jvmHeapUtilizationPercent    heap used / heap max, when a maximum exists
 * @param jvmNonHeapUsedBytes          JVM non-heap currently used
 * @param jvmNonHeapMaxBytes           JVM non-heap maximum, when defined
 * @param jvmNonHeapUtilizationPercent non-heap used / max, when a maximum exists
 * @param collectedAt                  time of collection
 */
public record BackendResourceMetrics(
        String backendUrl,
        String instanceId,
        boolean available,
        String error,
        Double processCpuLoad,
        Double systemCpuLoad,
        Integer availableProcessors,
        Long jvmHeapUsedBytes,
        Long jvmHeapMaxBytes,
        Double jvmHeapUtilizationPercent,
        Long jvmNonHeapUsedBytes,
        Long jvmNonHeapMaxBytes,
        Double jvmNonHeapUtilizationPercent,
        Instant collectedAt) {

    public static BackendResourceMetrics unavailable(String backendUrl, Instant collectedAt, String error) {
        return new BackendResourceMetrics(backendUrl, null, false, error,
                null, null, null, null, null, null, null, null, null, collectedAt);
    }
}
