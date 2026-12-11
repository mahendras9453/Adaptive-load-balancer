package com.adaptlb.loadbalancer.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;
import com.adaptlb.loadbalancer.selection.LeastConnectionsSelectionStrategy;
import com.adaptlb.loadbalancer.selection.RoundRobinSelectionStrategy;
import com.adaptlb.loadbalancer.selection.WeightedRoundRobinSelectionStrategy;

class HealthyBackendFilteringTest {

    private static final List<String> BACKENDS = List.of("backend-1", "backend-2", "backend-3");

    private static LoadBalancerProperties properties(boolean withWeights) {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setBackends(BACKENDS);
        properties.setHealthCheckFailureThreshold(1);
        if (withWeights) {
            properties.setWeights(List.of(3, 2, 1));
        }
        return properties;
    }

    @Test
    void roundRobinNeverSelectsUnhealthyBackend() {
        BackendHealthRegistry registry = new BackendHealthRegistry(properties(false));
        RoundRobinSelectionStrategy strategy = new RoundRobinSelectionStrategy();
        registry.recordFailure("backend-2");
        List<String> healthy = registry.healthyBackends(BACKENDS);

        Set<String> selected = IntStream.range(0, 12)
                .mapToObj(ignored -> strategy.select(healthy))
                .collect(Collectors.toSet());

        assertEquals(Set.of("backend-1", "backend-3"), selected);
        assertFalse(selected.contains("backend-2"));
    }

    @Test
    void weightedRoundRobinPreservesWeightsForHealthyBackends() {
        LoadBalancerProperties properties = properties(true);
        BackendHealthRegistry registry = new BackendHealthRegistry(properties);
        WeightedRoundRobinSelectionStrategy strategy =
                new WeightedRoundRobinSelectionStrategy(properties.getBackendDescriptors());
        registry.recordFailure("backend-2");
        List<String> healthy = registry.healthyBackends(BACKENDS);
        Map<String, Integer> counts = new HashMap<>();

        for (int i = 0; i < 60; i++) {
            counts.merge(strategy.select(healthy), 1, Integer::sum);
        }

        assertEquals(Map.of("backend-1", 45, "backend-3", 15), counts);
        assertFalse(counts.containsKey("backend-2"));
    }

    @Test
    void leastConnectionsNeverReservesUnhealthyBackend() {
        BackendHealthRegistry registry = new BackendHealthRegistry(properties(false));
        LeastConnectionsSelectionStrategy strategy = new LeastConnectionsSelectionStrategy();
        registry.recordFailure("backend-2");
        List<String> healthy = registry.healthyBackends(BACKENDS);
        Map<String, Integer> counts = new HashMap<>();

        for (int i = 0; i < 12; i++) {
            String selected = strategy.select(healthy);
            counts.merge(selected, 1, Integer::sum);
            strategy.release(selected);
        }

        assertFalse(counts.containsKey("backend-2"));
        assertEquals(0, strategy.getActiveRequests("backend-2"));
        assertEquals(12, counts.values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void recoveryMakesBackendEligibleForAllStrategies() {
        LoadBalancerProperties properties = properties(true);
        BackendHealthRegistry registry = new BackendHealthRegistry(properties);
        RoundRobinSelectionStrategy roundRobin = new RoundRobinSelectionStrategy();
        WeightedRoundRobinSelectionStrategy weighted =
                new WeightedRoundRobinSelectionStrategy(properties.getBackendDescriptors());
        LeastConnectionsSelectionStrategy leastConnections = new LeastConnectionsSelectionStrategy();

        registry.recordFailure("backend-2");
        List<String> unhealthy = registry.healthyBackends(BACKENDS);
        assertFalse(IntStream.range(0, 9).mapToObj(i -> roundRobin.select(unhealthy)).anyMatch("backend-2"::equals));

        registry.recordSuccess("backend-2");
        List<String> recovered = registry.healthyBackends(BACKENDS);
        assertEquals(BACKENDS, recovered);

        assertTrue(IntStream.range(0, 6).mapToObj(i -> roundRobin.select(recovered)).anyMatch("backend-2"::equals));

        Map<String, Integer> weightedCounts = new HashMap<>();
        for (int i = 0; i < 60; i++) {
            weightedCounts.merge(weighted.select(recovered), 1, Integer::sum);
        }
        assertEquals(20, weightedCounts.get("backend-2"));

        boolean leastConnectionsPickedRecovered = false;
        for (int i = 0; i < 6; i++) {
            String selected = leastConnections.select(recovered);
            leastConnectionsPickedRecovered |= "backend-2".equals(selected);
            leastConnections.release(selected);
        }
        assertTrue(leastConnectionsPickedRecovered);
    }
}
