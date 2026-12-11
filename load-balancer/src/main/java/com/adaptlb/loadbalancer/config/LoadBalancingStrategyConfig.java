package com.adaptlb.loadbalancer.config;

import java.util.Locale;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.adaptlb.loadbalancer.adaptive.AdaptiveDecisionEngine;
import com.adaptlb.loadbalancer.adaptive.AdaptiveSelectionStrategy;
import com.adaptlb.loadbalancer.selection.BackendSelectionStrategy;
import com.adaptlb.loadbalancer.selection.LeastConnectionsSelectionStrategy;
import com.adaptlb.loadbalancer.selection.RoundRobinSelectionStrategy;
import com.adaptlb.loadbalancer.selection.WeightedRoundRobinSelectionStrategy;

/**
 * Creates the single selection strategy used by the load balancer.
 *
 * <p>Keeping strategy construction here avoids multiple
 * {@link BackendSelectionStrategy} beans and leaves the forwarding layer
 * unaware of which algorithm is active.</p>
 */
@Configuration
public class LoadBalancingStrategyConfig {

    public static final String ROUND_ROBIN = "round-robin";
    public static final String WEIGHTED_ROUND_ROBIN = "weighted-round-robin";
    public static final String LEAST_CONNECTIONS = "least-connections";
    public static final String ADAPTIVE = "adaptive";

    @Bean
    public BackendSelectionStrategy backendSelectionStrategy(LoadBalancerProperties properties,
                                                            AdaptiveDecisionEngine decisionEngine) {
        String strategy = properties.getStrategy();
        String normalized = strategy == null ? "" : strategy.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case ROUND_ROBIN -> new RoundRobinSelectionStrategy();
            case WEIGHTED_ROUND_ROBIN ->
                    new WeightedRoundRobinSelectionStrategy(properties.getBackendDescriptors());
            case LEAST_CONNECTIONS -> new LeastConnectionsSelectionStrategy();
            case ADAPTIVE -> new AdaptiveSelectionStrategy(decisionEngine);
            default -> throw new IllegalArgumentException(
                    "Unsupported loadbalancer.strategy '" + strategy
                            + "'. Supported values: " + ROUND_ROBIN + ", "
                            + WEIGHTED_ROUND_ROBIN + ", " + LEAST_CONNECTIONS + ", " + ADAPTIVE);
        };
    }
}
