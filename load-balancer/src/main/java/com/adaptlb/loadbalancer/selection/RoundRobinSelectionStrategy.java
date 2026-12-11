package com.adaptlb.loadbalancer.selection;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thread-safe round-robin backend selection.
 *
 * <p>Successive calls return the configured backends in order:
 * backend[0], backend[1], backend[2], backend[0], ...</p>
 */
public class RoundRobinSelectionStrategy implements BackendSelectionStrategy {

    private final AtomicInteger counter = new AtomicInteger(0);

    @Override
    public String select(List<String> backends) {
        if (backends == null || backends.isEmpty()) {
            throw new IllegalStateException("No backend instances are configured");
        }

        int index = Math.floorMod(counter.getAndIncrement(), backends.size());
        return backends.get(index);
    }
}
