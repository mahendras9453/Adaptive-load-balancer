package com.adaptlb.loadbalancer.service;

import java.util.Enumeration;
import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;
import com.adaptlb.loadbalancer.exception.BackendUnavailableException;
import com.adaptlb.loadbalancer.health.BackendHealthRegistry;
import com.adaptlb.loadbalancer.metrics.BackendMetricsRegistry;
import com.adaptlb.loadbalancer.selection.BackendSelectionStrategy;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Coordinates backend selection and request forwarding.
 *
 * <p>The controller never chooses a backend itself; it delegates here. This class
 * asks the configured {@link BackendSelectionStrategy} for the next backend and
 * then hands the request to {@link BackendForwarder}.</p>
 */
@Service
public class LoadBalancerService {

    private final LoadBalancerProperties properties;
    private final BackendSelectionStrategy selectionStrategy;
    private final BackendHealthRegistry healthRegistry;
    private final BackendMetricsRegistry metricsRegistry;
    private final BackendForwarder forwarder;

    public LoadBalancerService(LoadBalancerProperties properties,
                               BackendSelectionStrategy selectionStrategy,
                               BackendHealthRegistry healthRegistry,
                               BackendMetricsRegistry metricsRegistry,
                               BackendForwarder forwarder) {
        this.properties = properties;
        this.selectionStrategy = selectionStrategy;
        this.healthRegistry = healthRegistry;
        this.metricsRegistry = metricsRegistry;
        this.forwarder = forwarder;
    }

    public ResponseEntity<byte[]> forward(HttpServletRequest request) {
        List<String> configured = properties.getBackends();
        if (configured == null || configured.isEmpty()) {
            throw new BackendUnavailableException("(none)", null);
        }

        List<String> backends = healthRegistry.healthyBackends(configured);
        if (backends.isEmpty()) {
            throw new BackendUnavailableException("(no healthy backends)", null);
        }

        String backend = selectionStrategy.select(backends);
        String path = request.getRequestURI();
        if (request.getQueryString() != null) {
            path = path + "?" + request.getQueryString();
        }
        HttpHeaders headers = extractHeaders(request);

        long startedNanos = metricsRegistry.nowNanos();
        metricsRegistry.startRequest(backend);
        boolean successful = false;
        try {
            ResponseEntity<byte[]> response = forwarder.forward(backend, path, headers);
            successful = !response.getStatusCode().isError();
            return response;
        } finally {
            metricsRegistry.completeRequest(backend, successful, metricsRegistry.nowNanos() - startedNanos);
            selectionStrategy.release(backend);
        }
    }

    private static HttpHeaders extractHeaders(HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        Enumeration<String> names = request.getHeaderNames();
        if (names != null) {
            while (names.hasMoreElements()) {
                String name = names.nextElement();
                headers.put(name, java.util.Collections.list(request.getHeaders(name)));
            }
        }
        return headers;
    }
}
