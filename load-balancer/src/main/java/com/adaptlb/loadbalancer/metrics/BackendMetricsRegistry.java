package com.adaptlb.loadbalancer.metrics;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;

/**
 * Stores and exposes the latest metrics for each configured backend.
 *
 * <p>Request metrics are updated by the forwarding path; resource metrics are
 * refreshed by a separate collector. Missing or stale data produces a safe
 * snapshot with zero counters rather than an exception.</p>
 */
@Component
public class BackendMetricsRegistry {

    private static final Logger log = LoggerFactory.getLogger(BackendMetricsRegistry.class);
    private static final RequestMetricsListener NO_OP_LISTENER = (backend, successful, latencyNanos) -> { };

    private volatile RequestMetricsListener listener = NO_OP_LISTENER;

    private final LoadBalancerProperties properties;
    private final LongSupplier nanoClock;
    private final LongSupplier epochMillisClock;
    private final ConcurrentHashMap<String, RequestMetrics> requestMetrics = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, BackendResourceMetrics> resourceMetrics = new ConcurrentHashMap<>();

    @Autowired
    public BackendMetricsRegistry(LoadBalancerProperties properties) {
        this(properties, System::nanoTime, System::currentTimeMillis);
    }

    public BackendMetricsRegistry(LoadBalancerProperties properties,
                                  LongSupplier nanoClock,
                                  LongSupplier epochMillisClock) {
        this.properties = properties;
        this.nanoClock = nanoClock;
        this.epochMillisClock = epochMillisClock;
    }

    public long nowNanos() {
        return nanoClock.getAsLong();
    }

    public void setRequestMetricsListener(RequestMetricsListener listener) {
        this.listener = listener == null ? NO_OP_LISTENER : listener;
    }

    public void startRequest(String backend) {
        requestMetrics.computeIfAbsent(backend, ignored -> new RequestMetrics(epochMillisClock)).start();
    }

    public void completeRequest(String backend, boolean successful, long latencyNanos) {
        requestMetrics.computeIfAbsent(backend, ignored -> new RequestMetrics(epochMillisClock))
                .complete(successful, latencyNanos);
        try {
            listener.onRequestCompleted(backend, successful, latencyNanos);
        } catch (RuntimeException failure) {
            log.debug("Request metrics listener failed for {}: {}", backend, failure.getMessage());
        }
    }

    public void recordResourceMetrics(String backend, BackendResourceMetrics metrics) {
        resourceMetrics.put(backend, metrics);
    }

    public BackendMetricsSnapshot snapshot(String backend) {
        return snapshot(backend, Instant.now());
    }

    public BackendMetricsSnapshot snapshot(String backend, Instant now) {
        RequestMetrics.Values values = null;
        RequestMetrics metrics = requestMetrics.get(backend);
        if (metrics != null) {
            values = metrics.snapshot(now, properties.getMetrics().getStaleThresholdMs());
        }
        BackendResourceMetrics resource = resourceMetrics.get(backend);

        Instant requestUpdated = values == null ? null : values.lastUpdated();
        Instant resourceUpdated = resource == null ? null : resource.collectedAt();
        Instant lastUpdated = newest(requestUpdated, resourceUpdated);
        boolean stale = lastUpdated == null
                || now.toEpochMilli() - lastUpdated.toEpochMilli() > properties.getMetrics().getStaleThresholdMs();

        return new BackendMetricsSnapshot(
                backend,
                resource == null ? null : resource.instanceId(),
                lastUpdated,
                resource != null && resource.available(),
                stale,
                values == null ? 0 : values.totalRequests(),
                values == null ? 0 : values.successfulRequests(),
                values == null ? 0 : values.failedRequests(),
                values == null ? 0 : values.activeRequests(),
                values == null ? 0 : values.averageResponseTimeMs(),
                values == null ? 0 : values.minResponseTimeMs(),
                values == null ? 0 : values.maxResponseTimeMs(),
                values == null ? 0 : values.requestsPerSecond(),
                values == null ? 0 : values.errorRatePercent(),
                resource);
    }

    public Map<String, BackendMetricsSnapshot> snapshotAll() {
        Instant now = Instant.now();
        Map<String, BackendMetricsSnapshot> snapshots = new LinkedHashMap<>();
        List<String> configured = properties.getBackends();
        if (configured != null) {
            for (String backend : configured) {
                snapshots.put(backend, snapshot(backend, now));
            }
        }
        for (String backend : requestMetrics.keySet()) {
            snapshots.putIfAbsent(backend, snapshot(backend, now));
        }
        for (String backend : resourceMetrics.keySet()) {
            snapshots.putIfAbsent(backend, snapshot(backend, now));
        }
        return snapshots;
    }

    private static Instant newest(Instant first, Instant second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return first.isAfter(second) ? first : second;
    }
}
