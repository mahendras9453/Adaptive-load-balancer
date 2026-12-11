package com.adaptlb.loadbalancer.metrics;

import java.time.Instant;

/**
 * Adaptive decision information exposed for one backend in GET /metrics.
 *
 * <p>All values are additive: this record is embedded in the existing
 * per-backend snapshot and does not change or rename any previous metric
 * field. Null component scores mean that the metric was missing, invalid,
 * stale or not meaningful.</p>
 *
 * @param cpuScore           normalized CPU score (0-1, higher is better)
 * @param memoryScore        normalized JVM heap score (0-1, higher is better)
 * @param latencyScore       normalized latency score (0-1, higher is better)
 * @param errorScore         normalized error-rate score (0-1, higher is better)
 * @param performanceScore   final weighted performance score (0-1)
 * @param dynamicWeight      current routing weight derived from the score
 * @param scoreAvailable     whether a valid performance score exists
 * @param decisionAvailable  whether a weight decision exists for this backend
 * @param availabilityReason reason a score could not be calculated, or null
 * @param decisionTimestamp  timestamp of the decision snapshot, or null
 */
public record AdaptiveDecisionDetails(
        Double cpuScore,
        Double memoryScore,
        Double latencyScore,
        Double errorScore,
        Double performanceScore,
        Integer dynamicWeight,
        boolean scoreAvailable,
        boolean decisionAvailable,
        String availabilityReason,
        Instant decisionTimestamp) {

    public static AdaptiveDecisionDetails unavailable() {
        return new AdaptiveDecisionDetails(null, null, null, null, null, null,
                false, false, "no adaptive decision available", null);
    }
}
