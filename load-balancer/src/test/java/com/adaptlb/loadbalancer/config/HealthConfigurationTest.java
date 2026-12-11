package com.adaptlb.loadbalancer.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HealthConfigurationTest {

    @Test
    void providesSensibleDefaults() {
        LoadBalancerProperties properties = new LoadBalancerProperties();

        assertTrue(properties.isHealthCheckEnabled());
        assertEquals(5000L, properties.getHealthCheckIntervalMs());
        assertEquals(2000L, properties.getHealthCheckTimeoutMs());
        assertEquals(3, properties.getHealthCheckFailureThreshold());
        properties.validate();
    }

    @Test
    void acceptsValidCustomValuesAndDisabledMode() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setHealthCheckEnabled(false);
        properties.setHealthCheckIntervalMs(100);
        properties.setHealthCheckTimeoutMs(250);
        properties.setHealthCheckFailureThreshold(1);

        assertFalse(properties.isHealthCheckEnabled());
        properties.validate();
    }

    @Test
    void rejectsNonPositiveInterval() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setHealthCheckIntervalMs(0);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, properties::validate);
        assertTrue(exception.getMessage().contains("interval-ms"));
    }

    @Test
    void rejectsNonPositiveTimeout() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setHealthCheckTimeoutMs(-1);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, properties::validate);
        assertTrue(exception.getMessage().contains("timeout-ms"));
    }

    @Test
    void rejectsZeroFailureThreshold() {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setHealthCheckFailureThreshold(0);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, properties::validate);
        assertTrue(exception.getMessage().contains("failure-threshold"));
    }
}
