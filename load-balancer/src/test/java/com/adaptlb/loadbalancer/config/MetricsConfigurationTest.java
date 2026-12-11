package com.adaptlb.loadbalancer.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MetricsConfigurationTest {

    @Test
    void providesSensibleDefaults() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        MetricsProperties metrics = properties.getMetrics();

        assertTrue(metrics.isEnabled());
        assertEquals(10000L, metrics.getCollectionIntervalMs());
        assertEquals(2000L, metrics.getTimeoutMs());
        assertEquals(60000L, metrics.getStaleThresholdMs());
        properties.validate();
    }

    @Test
    void metricsValidationDoesNotDependOnHealthCheckValues() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.getHealthCheck().setEnabled(false);
        properties.getMetrics().setCollectionIntervalMs(250);
        properties.validate();
    }

    @Test
    void rejectsInvalidCollectionInterval() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.getMetrics().setCollectionIntervalMs(0);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, properties::validate);
        assertTrue(exception.getMessage().contains("collection-interval-ms"));
    }

    @Test
    void rejectsInvalidTimeout() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.getMetrics().setTimeoutMs(-1);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, properties::validate);
        assertTrue(exception.getMessage().contains("timeout-ms"));
    }

    @Test
    void rejectsInvalidStaleThreshold() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.getMetrics().setStaleThresholdMs(0);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, properties::validate);
        assertTrue(exception.getMessage().contains("stale-threshold-ms"));
    }
}
