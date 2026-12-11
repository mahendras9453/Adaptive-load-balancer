package com.adaptlb.loadbalancer.adaptive;

import java.time.Instant;
import java.util.Map;

/**
 * Immutable, atomically published result of one adaptive decision cycle.
 *
 * <p>Only healthy backends are present in the maps. Both maps are copied at
 * construction, so a reader holding a snapshot never observes later updates.</p>
 *
 * @param timestamp time at which the decision was calculated
 * @param scores    performance score explanation per healthy backend
 * @param weights   positive integer routing weight per healthy backend
 */
public record AdaptiveDecisionSnapshot(
        Instant timestamp,
        Map<String, BackendScore> scores,
        Map<String, Integer> weights) {

    public AdaptiveDecisionSnapshot {
        scores = Map.copyOf(scores);
        weights = Map.copyOf(weights);
    }

    public static AdaptiveDecisionSnapshot empty(Instant timestamp) {
        return new AdaptiveDecisionSnapshot(timestamp, Map.of(), Map.of());
    }

    public BackendScore scoreFor(String backend) {
        return scores.get(backend);
    }

    public Integer weightFor(String backend) {
        return weights.get(backend);
    }
}
