package com.adaptlb.loadbalancer.health;

import java.net.URI;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;

/**
 * Performs individual backend health checks against the backend's existing
 * GET /health endpoint.
 *
 * <p>The checker never selects backends and never forwards traffic; it only
 * reports check outcomes to {@link BackendHealthRegistry}. Checks run on the
 * health-check thread with their own timeouts, so slow backends do not block
 * request routing.</p>
 */
@Component
public class BackendHealthChecker {

    private static final Logger log = LoggerFactory.getLogger(BackendHealthChecker.class);

    private final BackendHealthRegistry registry;
    private final LoadBalancerProperties properties;
    private final RestClient healthCheckRestClient;

    public BackendHealthChecker(BackendHealthRegistry registry,
                                LoadBalancerProperties properties,
                                RestClient healthCheckRestClient) {
        this.registry = registry;
        this.properties = properties;
        this.healthCheckRestClient = healthCheckRestClient;
    }

    public void checkAll() {
        List<String> backends = properties.getBackends();
        if (backends == null) {
            return;
        }
        for (String backend : backends) {
            checkBackend(backend);
        }
    }

    public void checkBackend(String backend) {
        if (backend == null || backend.isBlank()) {
            return;
        }
        try {
            URI uri = URI.create(backend + "/health");
            ResponseEntity<Void> response = healthCheckRestClient.get()
                    .uri(uri)
                    .retrieve()
                    .toBodilessEntity();
            if (response.getStatusCode().is2xxSuccessful()) {
                registry.recordSuccess(backend);
            } else {
                log.debug("Health check for {} returned status {}", backend, response.getStatusCode());
                registry.recordFailure(backend);
            }
        } catch (RuntimeException exception) {
            log.debug("Health check failed for {}: {}", backend, exception.getMessage());
            registry.recordFailure(backend);
        }
    }
}
