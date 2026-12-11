package com.adaptlb.loadbalancer.selection;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.adaptlb.loadbalancer.config.BackendDescriptor;

/**
 * Smooth weighted round-robin backend selection.
 *
 * <p>Every backend starts with a current weight of zero. On each request the
 * current weight of every backend is increased by its configured weight, the
 * backend with the highest current weight is selected, and that backend's
 * current weight is reduced by the sum of all current weights. This spreads
 * selections according to the weight ratio without long bursts of the same
 * backend.</p>
 *
 * <p>All mutable state is guarded by the monitor of this instance so
 * concurrent requests see a consistent scheduling step.</p>
 */
public class WeightedRoundRobinSelectionStrategy implements BackendSelectionStrategy {

    private final Map<String, Integer> weightsByBackend;
    private final Map<String, Long> currentWeights = new HashMap<>();
    private List<String> trackedBackends = List.of();

    public WeightedRoundRobinSelectionStrategy(List<BackendDescriptor> descriptors) {
        if (descriptors == null || descriptors.isEmpty()) {
            throw new IllegalArgumentException("At least one backend with a weight is required");
        }

        Map<String, Integer> weights = new HashMap<>();
        for (BackendDescriptor descriptor : descriptors) {
            if (descriptor == null || descriptor.weight() <= 0) {
                throw new IllegalArgumentException(
                        "Backend weight must be a positive integer but was " + descriptor);
            }
            weights.put(descriptor.url(), descriptor.weight());
        }
        this.weightsByBackend = Map.copyOf(weights);
    }

    @Override
    public synchronized String select(List<String> backends) {
        if (backends == null || backends.isEmpty()) {
            throw new IllegalStateException("No backend instances are configured");
        }

        if (!backends.equals(trackedBackends)) {
            currentWeights.clear();
            for (String backend : backends) {
                currentWeights.put(backend, 0L);
            }
            trackedBackends = new ArrayList<>(backends);
        }

        long total = 0;
        String selected = null;
        long highest = Long.MIN_VALUE;
        for (String backend : backends) {
            long current = currentWeights.get(backend) + weightsByBackend.getOrDefault(backend, 1);
            currentWeights.put(backend, current);
            total += current;
            if (current > highest) {
                highest = current;
                selected = backend;
            }
        }

        currentWeights.put(selected, currentWeights.get(selected) - total);
        return selected;
    }
}
