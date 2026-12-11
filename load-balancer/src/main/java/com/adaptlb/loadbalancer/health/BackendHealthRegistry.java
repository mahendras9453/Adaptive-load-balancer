package com.adaptlb.loadbalancer.health;

import java.net.URI;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;

/**
 * Thread-safe registry of backend health states.
 *
 * <p>All backends are UP when first registered. A backend is marked DOWN only
 * after the configured number of consecutive failed health checks, and a single
 * successful check restores it to UP. Every method is synchronized so health
 * checks and request routing can safely run at the same time.</p>
 */
@Component
public class BackendHealthRegistry {

    private static final Logger log = LoggerFactory.getLogger(BackendHealthRegistry.class);

    private final LoadBalancerProperties properties;
    private final Map<String, BackendHealth> states = new HashMap<>();

    public BackendHealthRegistry(LoadBalancerProperties properties) {
        this.properties = properties;
        register(properties.getBackends());
    }

    public synchronized void register(Collection<String> backends) {
        if (backends == null) {
            return;
        }
        for (String backend : backends) {
            if (backend != null) {
                states.computeIfAbsent(backend, ignored -> new BackendHealth());
            }
        }
    }

    /**
     * Returns a snapshot of configured backends that are currently UP, in
     * configuration order.
     */
    public synchronized List<String> healthyBackends(Collection<String> configured) {
        register(configured);
        if (configured == null) {
            return List.of();
        }
        return configured.stream()
                .filter(backend -> backend != null && states.get(backend).state == HealthState.UP)
                .toList();
    }

    public synchronized void recordSuccess(String backend) {
        if (backend == null) {
            return;
        }
        BackendHealth health = states.computeIfAbsent(backend, ignored -> new BackendHealth());
        boolean wasDown = health.state == HealthState.DOWN;
        health.consecutiveFailures = 0;
        health.state = HealthState.UP;
        if (wasDown) {
            log.info("Backend {} is UP again after a successful health check", backend);
        }
    }

    public synchronized void recordFailure(String backend) {
        if (backend == null) {
            return;
        }
        BackendHealth health = states.computeIfAbsent(backend, ignored -> new BackendHealth());
        health.consecutiveFailures++;
        if (health.state == HealthState.UP
                && health.consecutiveFailures >= properties.getHealthCheckFailureThreshold()) {
            health.state = HealthState.DOWN;
            log.warn("Backend {} marked DOWN after {} consecutive failed health checks",
                    backend, health.consecutiveFailures);
        }
    }

    public synchronized HealthState getState(String backend) {
        BackendHealth health = states.get(backend);
        return health == null ? HealthState.UP : health.state;
    }

    public synchronized int getConsecutiveFailures(String backend) {
        BackendHealth health = states.get(backend);
        return health == null ? 0 : health.consecutiveFailures;
    }

    private static final class BackendHealth {
        private HealthState state = HealthState.UP;
        private int consecutiveFailures;
    }
}
