package com.adaptlb.loadbalancer.controller;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalDouble;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.adaptlb.loadbalancer.adaptive.AdaptiveDecisionEngine;
import com.adaptlb.loadbalancer.adaptive.AdaptiveDecisionSnapshot;
import com.adaptlb.loadbalancer.adaptive.BackendScore;
import com.adaptlb.loadbalancer.adaptive.NormalizedMetricScores;
import com.adaptlb.loadbalancer.metrics.AdaptiveDecisionDetails;
import com.adaptlb.loadbalancer.metrics.BackendMetricsRegistry;
import com.adaptlb.loadbalancer.metrics.BackendMetricsSnapshot;
import com.adaptlb.loadbalancer.service.LoadBalancerService;

import jakarta.servlet.http.HttpServletRequest;

@RestController
public class LoadBalancerController {

    private final LoadBalancerService loadBalancerService;
    private final BackendMetricsRegistry metricsRegistry;
    private final AdaptiveDecisionEngine decisionEngine;

    public LoadBalancerController(LoadBalancerService loadBalancerService,
                                  BackendMetricsRegistry metricsRegistry,
                                  AdaptiveDecisionEngine decisionEngine) {
        this.loadBalancerService = loadBalancerService;
        this.metricsRegistry = metricsRegistry;
        this.decisionEngine = decisionEngine;
    }

    @GetMapping("/api/hello")
    public ResponseEntity<byte[]> hello(HttpServletRequest request) {
        return loadBalancerService.forward(request);
    }

    /**
     * Existing metric fields are unchanged; an additive {@code adaptiveDecision}
     * object is attached to each backend entry.
     */
    @GetMapping("/metrics")
    public Map<String, BackendMetricsSnapshot> metrics() {
        AdaptiveDecisionSnapshot decision = decisionEngine.currentSnapshot();
        Map<String, BackendMetricsSnapshot> enriched = new LinkedHashMap<>();
        metricsRegistry.snapshotAll().forEach((backend, snapshot) ->
                enriched.put(backend, snapshot.withAdaptiveDecision(details(decision, backend))));
        return enriched;
    }

    private static AdaptiveDecisionDetails details(AdaptiveDecisionSnapshot decision, String backend) {
        BackendScore score = decision.scoreFor(backend);
        Integer weight = decision.weightFor(backend);
        NormalizedMetricScores normalized = score == null
                ? NormalizedMetricScores.none() : score.normalizedScores();

        return new AdaptiveDecisionDetails(
                value(normalized.cpu()),
                value(normalized.memory()),
                value(normalized.latency()),
                value(normalized.error()),
                score == null ? null : score.performanceScore(),
                weight,
                score != null && score.available(),
                weight != null,
                score == null ? "no adaptive decision available for this backend" : score.unavailabilityReason(),
                weight == null && score == null ? null : decision.timestamp());
    }

    private static Double value(OptionalDouble score) {
        return score.isPresent() ? score.getAsDouble() : null;
    }
}
