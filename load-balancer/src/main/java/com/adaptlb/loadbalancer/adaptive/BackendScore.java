package com.adaptlb.loadbalancer.adaptive;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * Immutable explanation of how one backend's performance score was derived.
 *
 * <p>{@code effectiveWeights} are the configured scoring weights renormalized
 * over only the available components, so an inspection of this record is enough
 * to reproduce {@code performanceScore} exactly.</p>
 *
 * @param backendUrl            backend base URL
 * @param normalizedScores      normalized component scores (empty when unavailable)
 * @param performanceScore      weighted score in 0-1, or null when unavailable
 * @param usedMetrics           component names included in the weighted average
 * @param effectiveWeights      renormalized weight per included component
 * @param available             whether a score could be calculated
 * @param unavailabilityReason  why no score was calculated, or null
 * @param evaluatedAt           time at which the score was calculated
 */
public record BackendScore(
        String backendUrl,
        NormalizedMetricScores normalizedScores,
        Double performanceScore,
        Set<String> usedMetrics,
        Map<String, Double> effectiveWeights,
        boolean available,
        String unavailabilityReason,
        Instant evaluatedAt) {

    public BackendScore {
        usedMetrics = usedMetrics == null ? Set.of() : Set.copyOf(usedMetrics);
        effectiveWeights = effectiveWeights == null ? Map.of() : Map.copyOf(effectiveWeights);
        normalizedScores = normalizedScores == null ? NormalizedMetricScores.none() : normalizedScores;
    }

    public static BackendScore unavailable(String backendUrl, String reason, Instant evaluatedAt) {
        return new BackendScore(backendUrl, NormalizedMetricScores.none(), null,
                Set.of(), Map.of(), false, reason, evaluatedAt);
    }
}
