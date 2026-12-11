package com.adaptlb.loadbalancer.metrics;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;

/**
 * Periodically collects resource metrics from each backend's GET /metrics
 * endpoint and stores the latest snapshot in {@link BackendMetricsRegistry}.
 *
 * <p>This component is independent of the health checker; it never affects
 * backend selection or health state.</p>
 */
@Component
@ConditionalOnProperty(name = "loadbalancer.metrics.enabled", havingValue = "true", matchIfMissing = true)
public class BackendMetricsCollector {

    private static final Logger log = LoggerFactory.getLogger(BackendMetricsCollector.class);

    private final BackendMetricsRegistry registry;
    private final LoadBalancerProperties properties;
    private final RestClient metricsRestClient;

    public BackendMetricsCollector(BackendMetricsRegistry registry,
                                   LoadBalancerProperties properties,
                                   RestClient metricsRestClient) {
        this.registry = registry;
        this.properties = properties;
        this.metricsRestClient = metricsRestClient;
    }

    @Scheduled(scheduler = "metricsTaskScheduler",
            initialDelayString = "${loadbalancer.metrics.collection-interval-ms:10000}",
            fixedDelayString = "${loadbalancer.metrics.collection-interval-ms:10000}")
    public void collectAll() {
        if (properties.getBackends() == null) {
            return;
        }
        for (String backend : properties.getBackends()) {
            collect(backend);
        }
    }

    @SuppressWarnings("unchecked")
    public void collect(String backend) {
        if (backend == null || backend.isBlank()) {
            return;
        }
        try {
            Map<String, Object> body = metricsRestClient.get()
                    .uri(URI.create(backend + "/metrics"))
                    .retrieve()
                    .body(Map.class);
            if (body == null) {
                throw new IllegalStateException("empty metrics response");
            }

            Object rawCpu = body.get("cpu");
            Object rawMemory = body.get("memory");
            Map<String, Object> cpu = rawCpu instanceof Map<?, ?> ? (Map<String, Object>) rawCpu : Map.of();
            Map<String, Object> memory = rawMemory instanceof Map<?, ?> ? (Map<String, Object>) rawMemory : Map.of();

            Object instanceId = body.get("instanceId");
            registry.recordResourceMetrics(backend, new BackendResourceMetrics(
                    backend,
                    instanceId == null ? null : instanceId.toString(),
                    true,
                    null,
                    asDouble(cpu.get("processCpuLoad")),
                    asDouble(cpu.get("systemCpuLoad")),
                    asInt(cpu.get("availableProcessors")),
                    asLong(memory.get("jvmHeapUsedBytes")),
                    asLong(memory.get("jvmHeapMaxBytes")),
                    asDouble(memory.get("jvmHeapUtilizationPercent")),
                    asLong(memory.get("jvmNonHeapUsedBytes")),
                    asLong(memory.get("jvmNonHeapMaxBytes")),
                    asDouble(memory.get("jvmNonHeapUtilizationPercent")),
                    Instant.now()));
        } catch (Exception exception) {
            log.debug("Could not collect metrics from {}: {}", backend, exception.getMessage());
            registry.recordResourceMetrics(
                    backend, BackendResourceMetrics.unavailable(backend, Instant.now(), exception.getMessage()));
        }
    }

    private static Double asDouble(Object value) {
        return value instanceof Number number ? number.doubleValue() : null;
    }

    private static Long asLong(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    private static Integer asInt(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }
}
