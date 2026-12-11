package com.adaptlb.loadbalancer.selection;

import java.util.List;

/**
 * Selects one backend from the configured list.
 *
 * <p>Kept as a separate abstraction so additional strategies (least connections,
 * weighted round robin, adaptive) can be added in later phases without touching
 * the HTTP forwarding layer.</p>
 */
public interface BackendSelectionStrategy {

    /**
     * @param backends the configured backend base URLs, in configuration order
     * @return the selected backend base URL
     */
    String select(List<String> backends);

    /**
     * Notifies the strategy that a request it selected has completed. This is
     * always called by the forwarding layer, including after connection
     * failures and timeouts, so strategies tracking in-flight requests can
     * release their reservation. Strategies without such state keep the no-op
     * default.
     *
     * @param backend the backend base URL previously returned by {@link #select(List)}
     */
    default void release(String backend) {
    }
}
