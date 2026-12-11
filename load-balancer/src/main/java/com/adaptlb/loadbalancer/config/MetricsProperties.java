package com.adaptlb.loadbalancer.config;

/**
 * Settings for backend resource metric collection, bound from
 * {@code loadbalancer.metrics.*}.
 */
public class MetricsProperties {

    private boolean enabled = true;
    private long collectionIntervalMs = 10000;
    private long timeoutMs = 2000;
    private long staleThresholdMs = 60000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getCollectionIntervalMs() {
        return collectionIntervalMs;
    }

    public void setCollectionIntervalMs(long collectionIntervalMs) {
        this.collectionIntervalMs = collectionIntervalMs;
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(long timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public long getStaleThresholdMs() {
        return staleThresholdMs;
    }

    public void setStaleThresholdMs(long staleThresholdMs) {
        this.staleThresholdMs = staleThresholdMs;
    }

    public void validate() {
        if (collectionIntervalMs <= 0) {
            throw new IllegalArgumentException(
                    "loadbalancer.metrics.collection-interval-ms must be positive but was " + collectionIntervalMs);
        }
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException(
                    "loadbalancer.metrics.timeout-ms must be positive but was " + timeoutMs);
        }
        if (staleThresholdMs <= 0) {
            throw new IllegalArgumentException(
                    "loadbalancer.metrics.stale-threshold-ms must be positive but was " + staleThresholdMs);
        }
    }
}
