package com.adaptlb.loadbalancer.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.adaptive.AdaptiveSelectionStrategy;
import com.adaptlb.loadbalancer.selection.BackendSelectionStrategy;
import com.adaptlb.loadbalancer.selection.LeastConnectionsSelectionStrategy;
import com.adaptlb.loadbalancer.selection.RoundRobinSelectionStrategy;
import com.adaptlb.loadbalancer.selection.WeightedRoundRobinSelectionStrategy;

class LoadBalancingStrategyConfigTest {

    private static final List<String> BACKENDS = List.of(
            "http://localhost:8081", "http://localhost:8082", "http://localhost:8083");

    private final LoadBalancingStrategyConfig config = new LoadBalancingStrategyConfig();

    @Test
    void defaultsToRoundRobin() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        assertEquals("round-robin", properties.getStrategy());
        assertInstanceOf(RoundRobinSelectionStrategy.class, config.backendSelectionStrategy(properties, null));
    }

    @Test
    void configuresRoundRobin() {
        LoadBalancerProperties properties = propertiesWithStrategy("round-robin");
        BackendSelectionStrategy strategy = config.backendSelectionStrategy(properties, null);

        assertInstanceOf(RoundRobinSelectionStrategy.class, strategy);
        assertEquals(List.of("http://localhost:8081", "http://localhost:8082", "http://localhost:8083"),
                List.of(strategy.select(BACKENDS), strategy.select(BACKENDS), strategy.select(BACKENDS)));
    }

    @Test
    void configuresWeightedRoundRobin() {
        LoadBalancerProperties properties = propertiesWithStrategy("weighted-round-robin");
        properties.setWeights(List.of(3, 2, 1));

        assertInstanceOf(WeightedRoundRobinSelectionStrategy.class, config.backendSelectionStrategy(properties, null));
    }

    @Test
    void configuresLeastConnections() {
        LoadBalancerProperties properties = propertiesWithStrategy("least-connections");

        assertInstanceOf(LeastConnectionsSelectionStrategy.class, config.backendSelectionStrategy(properties, null));
    }

    @Test
    void configuresAdaptive() {
        LoadBalancerProperties properties = propertiesWithStrategy("adaptive");

        assertInstanceOf(AdaptiveSelectionStrategy.class,
                config.backendSelectionStrategy(properties, null));
    }

    @Test
    void rejectsUnsupportedStrategyWithClearMessage() {
        LoadBalancerProperties properties = propertiesWithStrategy("random");

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> config.backendSelectionStrategy(properties, null));

        assertTrue(exception.getMessage().contains("Unsupported loadbalancer.strategy 'random'"));
        assertTrue(exception.getMessage().contains("weighted-round-robin"));
        assertTrue(exception.getMessage().contains("least-connections"));
        assertTrue(exception.getMessage().contains("adaptive"));
    }

    @Test
    void defaultsEveryBackendToWeightOne() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setBackends(BACKENDS);

        assertEquals(List.of(
                new BackendDescriptor("http://localhost:8081", 1),
                new BackendDescriptor("http://localhost:8082", 1),
                new BackendDescriptor("http://localhost:8083", 1)),
                properties.getBackendDescriptors());
    }

    @Test
    void rejectsZeroAndNegativeConfiguredWeights() {
        LoadBalancerProperties properties = propertiesWithStrategy("weighted-round-robin");
        properties.setWeights(List.of(3, 0, 1));

        IllegalArgumentException zero = assertThrows(IllegalArgumentException.class,
                properties::getBackendDescriptors);
        assertTrue(zero.getMessage().contains("positive integers"));

        properties.setWeights(List.of(3, -1, 1));
        IllegalArgumentException negative = assertThrows(IllegalArgumentException.class,
                properties::getBackendDescriptors);
        assertTrue(negative.getMessage().contains("positive integers"));
    }

    @Test
    void rejectsMismatchedWeightCount() {
        LoadBalancerProperties properties = propertiesWithStrategy("weighted-round-robin");
        properties.setWeights(List.of(3, 2));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                properties::getBackendDescriptors);

        assertTrue(exception.getMessage().contains("3 backends but 2 weights"));
    }

    private static LoadBalancerProperties propertiesWithStrategy(String strategy) {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setStrategy(strategy);
        properties.setBackends(BACKENDS);
        return properties;
    }
}
