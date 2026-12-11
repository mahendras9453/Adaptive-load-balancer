package com.adaptlb.loadbalancer.adaptive;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.adaptlb.loadbalancer.config.BackendDescriptor;
import com.adaptlb.loadbalancer.selection.BackendSelectionStrategy;
import com.adaptlb.loadbalancer.selection.WeightedRoundRobinSelectionStrategy;

/**
 * Adaptive strategy: selects from the healthy backends supplied by the service
 * layer using the weights in the latest {@link AdaptiveDecisionSnapshot}.
 *
 * <p>The smooth weighted round-robin implementation is reused through a
 * delegate rather than reimplemented. When the published weights change, a new
 * delegate is built and published through a volatile field; the delegate's own
 * monitor keeps each scheduling step atomic. Backends without a decision (for
 * example because decisions are disabled) fall back to weight 1, exactly as the
 * existing weighted strategy does.</p>
 *
 * <p>No metric collection, health checking or network call happens here, and
 * unhealthy backends can never be selected because the service only passes the
 * healthy list.</p>
 */
public class AdaptiveSelectionStrategy implements BackendSelectionStrategy {

    private final AdaptiveDecisionEngine engine;
    private volatile WeightedRoundRobinSelectionStrategy delegate;
    private volatile Map<String, Integer> activeWeights = Map.of();

    public AdaptiveSelectionStrategy(AdaptiveDecisionEngine engine) {
        this.engine = engine;
    }

    @Override
    public String select(List<String> backends) {
        if (backends == null || backends.isEmpty()) {
            throw new IllegalStateException("No backend instances are configured");
        }

        Map<String, Integer> weights = currentWeights();
        if (delegate == null || !weights.equals(activeWeights)) {
            synchronized (this) {
                if (delegate == null || !weights.equals(activeWeights)) {
                    List<BackendDescriptor> descriptors = new ArrayList<>(backends.size());
                    for (String backend : backends) {
                        descriptors.add(new BackendDescriptor(
                                backend, weights.getOrDefault(backend, 1)));
                    }
                    delegate = new WeightedRoundRobinSelectionStrategy(descriptors);
                    activeWeights = weights;
                }
            }
        }
        return delegate.select(backends);
    }

    /** @return the weight map currently driving selection (immutable) */
    public Map<String, Integer> currentWeights() {
        return engine == null ? Map.of() : engine.currentSnapshot().weights();
    }
}
