package com.adaptlb.loadbalancer.config;

/**
 * Settings for the background health checker, bound from
 * {@code loadbalancer.health-check.*}.
 */
public class HealthCheckProperties {

    private boolean enabled = true;
    private long intervalMs = 5000;
    private long timeoutMs = 2000;
    private int failureThreshold = 3;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getIntervalMs() {
        return intervalMs;
    }

    public void setIntervalMs(long intervalMs) {
        this.intervalMs = intervalMs;
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(long timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public int getFailureThreshold() {
        return failureThreshold;
    }

    public void setFailureThreshold(int failureThreshold) {
        this.failureThreshold = failureThreshold;
    }

    public void validate() {
        if (intervalMs <= 0) {
            throw new IllegalArgumentException(
                    "loadbalancer.health-check.interval-ms must be positive but was " + intervalMs);
        }
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException(
                    "loadbalancer.health-check.timeout-ms must be positive but was " + timeoutMs);
        }
        if (failureThreshold < 1) {
            throw new IllegalArgumentException(
                    "loadbalancer.health-check.failure-threshold must be at least 1 but was " + failureThreshold);
        }
    }
}
