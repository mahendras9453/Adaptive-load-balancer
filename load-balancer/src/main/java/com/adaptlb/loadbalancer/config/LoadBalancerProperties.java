package com.adaptlb.loadbalancer.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "loadbalancer")
public class LoadBalancerProperties {

    private List<String> backends = new ArrayList<>();
    private List<Integer> weights = new ArrayList<>();
    private String strategy = "round-robin";
    private long connectTimeoutMs = 2000;
    private long readTimeoutMs = 5000;
    private final HealthCheckProperties healthCheck = new HealthCheckProperties();
    private final MetricsProperties metrics = new MetricsProperties();

    public List<String> getBackends() {
        return backends;
    }

    public void setBackends(List<String> backends) {
        this.backends = backends;
    }

    public List<Integer> getWeights() {
        return weights;
    }

    public void setWeights(List<Integer> weights) {
        this.weights = weights;
    }

    public String getStrategy() {
        return strategy;
    }

    public void setStrategy(String strategy) {
        this.strategy = strategy;
    }

    /**
     * Pairs each configured backend with its weight. When no weights are
     * configured, every backend uses the backward-compatible default of 1.
     *
     * @return validated backend descriptors in configuration order
     * @throws IllegalArgumentException if weights are missing, non-positive or
     *                                  do not match the backend count
     */
    public List<BackendDescriptor> getBackendDescriptors() {
        List<String> urls = backends == null ? List.of() : backends;
        if (weights == null || weights.isEmpty()) {
            return urls.stream().map(url -> new BackendDescriptor(url, 1)).toList();
        }
        if (weights.size() != urls.size()) {
            throw new IllegalArgumentException(
                    "loadbalancer.weights must contain exactly one positive integer per backend: "
                            + urls.size() + " backends but " + weights.size() + " weights");
        }

        List<BackendDescriptor> descriptors = new ArrayList<>(urls.size());
        for (int i = 0; i < urls.size(); i++) {
            Integer weight = weights.get(i);
            if (weight == null || weight <= 0) {
                throw new IllegalArgumentException(
                        "Invalid weight for backend " + urls.get(i) + ": " + weight
                                + ". Weights must be positive integers.");
            }
            descriptors.add(new BackendDescriptor(urls.get(i), weight));
        }
        return List.copyOf(descriptors);
    }

    public long getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(long connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public long getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(long readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public HealthCheckProperties getHealthCheck() {
        return healthCheck;
    }

    public MetricsProperties getMetrics() {
        return metrics;
    }

    public boolean isHealthCheckEnabled() {
        return healthCheck.isEnabled();
    }

    public void setHealthCheckEnabled(boolean enabled) {
        healthCheck.setEnabled(enabled);
    }

    public long getHealthCheckIntervalMs() {
        return healthCheck.getIntervalMs();
    }

    public void setHealthCheckIntervalMs(long intervalMs) {
        healthCheck.setIntervalMs(intervalMs);
    }

    public long getHealthCheckTimeoutMs() {
        return healthCheck.getTimeoutMs();
    }

    public void setHealthCheckTimeoutMs(long timeoutMs) {
        healthCheck.setTimeoutMs(timeoutMs);
    }

    public int getHealthCheckFailureThreshold() {
        return healthCheck.getFailureThreshold();
    }

    public void setHealthCheckFailureThreshold(int failureThreshold) {
        healthCheck.setFailureThreshold(failureThreshold);
    }

    /**
     * Validates health-check settings at startup so invalid values fail clearly
     * instead of silently disabling monitoring.
     *
     * @throws IllegalArgumentException if any value is out of range
     */
    public void validate() {
        if (connectTimeoutMs <= 0) {
            throw new IllegalArgumentException("loadbalancer.connect-timeout-ms must be positive");
        }
        if (readTimeoutMs <= 0) {
            throw new IllegalArgumentException("loadbalancer.read-timeout-ms must be positive");
        }
        healthCheck.validate();
        metrics.validate();
    }
}
