package com.adaptlb.loadbalancer.adaptive;

import java.util.OptionalDouble;

/**
 * Normalized scores for one backend. An empty value means the metric was
 * missing, invalid, stale or not meaningful and must be excluded from scoring.
 *
 * @param cpu    normalized CPU score (higher is better)
 * @param memory normalized JVM heap score (higher is better)
 * @param latency normalized latency score (higher is better)
 * @param error  normalized error-rate score (higher is better)
 */
public record NormalizedMetricScores(
        OptionalDouble cpu,
        OptionalDouble memory,
        OptionalDouble latency,
        OptionalDouble error) {

    public static NormalizedMetricScores none() {
        return new NormalizedMetricScores(
                OptionalDouble.empty(), OptionalDouble.empty(),
                OptionalDouble.empty(), OptionalDouble.empty());
    }
}
