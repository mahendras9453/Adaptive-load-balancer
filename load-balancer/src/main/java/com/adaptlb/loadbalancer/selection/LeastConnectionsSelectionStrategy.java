package com.adaptlb.loadbalancer.selection;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Least active requests (least connections) backend selection.
 *
 * <p>Selection and reservation are one synchronized operation: the backend
 * with the fewest in-flight requests is chosen and its count is incremented
 * before the method returns, so concurrent callers cannot act on stale
 * counts. Ties are broken by rotating the scan start position, giving a
 * deterministic and fair order when all counts are equal.</p>
 *
 * <p>The forwarding layer calls {@link #release(String)} in a finally-style
 * lifecycle for success, HTTP error, connection failure and timeout alike.</p>
 */
public class LeastConnectionsSelectionStrategy implements BackendSelectionStrategy {

    private final Map<String, Integer> activeRequests = new HashMap<>();
    private int rotation;

    @Override
    public synchronized String select(List<String> backends) {
        if (backends == null || backends.isEmpty()) {
            throw new IllegalStateException("No backend instances are configured");
        }

        int size = backends.size();
        int start = Math.floorMod(rotation++, size);
        String selected = null;
        int lowest = Integer.MAX_VALUE;

        for (int offset = 0; offset < size; offset++) {
            String backend = backends.get((start + offset) % size);
            int active = activeRequests.getOrDefault(backend, 0);
            if (active < lowest) {
                lowest = active;
                selected = backend;
            }
        }

        activeRequests.put(selected, lowest + 1);
        return selected;
    }

    @Override
    public synchronized void release(String backend) {
        Integer active = activeRequests.get(backend);
        if (active != null) {
            activeRequests.put(backend, Math.max(0, active - 1));
        }
    }

    public synchronized int getActiveRequests(String backend) {
        return activeRequests.getOrDefault(backend, 0);
    }
}
