package com.adaptlb.loadbalancer.adaptive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.OptionalDouble;

import org.junit.jupiter.api.Test;

class MetricNormalizerTest {

    private static final double EPSILON = 1e-9;

    @Test
    void normalizesCpuRatio() {
        assertScore(0.75, MetricNormalizer.cpuScore(0.25));
        assertScore(1.0, MetricNormalizer.cpuScore(0.0));
        assertScore(0.0, MetricNormalizer.cpuScore(1.0));
        assertScore(0.0, MetricNormalizer.cpuScore(1.5));
    }

    @Test
    void treatsUnavailableAndInvalidCpuAsUnavailable() {
        assertTrue(MetricNormalizer.cpuScore(null).isEmpty());
        assertTrue(MetricNormalizer.cpuScore(MetricNormalizer.CPU_UNAVAILABLE).isEmpty());
        assertTrue(MetricNormalizer.cpuScore(-0.01).isEmpty());
        assertTrue(MetricNormalizer.cpuScore(Double.NaN).isEmpty());
        assertTrue(MetricNormalizer.cpuScore(Double.POSITIVE_INFINITY).isEmpty());
        assertTrue(MetricNormalizer.cpuScore(Double.NEGATIVE_INFINITY).isEmpty());
    }

    @Test
    void normalizesJvmHeapUtilizationAsPercentage() {
        assertScore(0.5, MetricNormalizer.memoryScore(50.0));
        assertScore(1.0, MetricNormalizer.memoryScore(0.0));
        assertScore(0.0, MetricNormalizer.memoryScore(100.0));
        assertScore(0.0, MetricNormalizer.memoryScore(150.0));
    }

    @Test
    void treatsInvalidHeapUtilizationAsUnavailable() {
        assertTrue(MetricNormalizer.memoryScore(null).isEmpty());
        assertTrue(MetricNormalizer.memoryScore(-1.0).isEmpty());
        assertTrue(MetricNormalizer.memoryScore(Double.NaN).isEmpty());
        assertTrue(MetricNormalizer.memoryScore(Double.POSITIVE_INFINITY).isEmpty());
    }

    @Test
    void normalizesLatencyAgainstReference() {
        assertScore(0.75, MetricNormalizer.latencyScore(50, 200));
        assertScore(1.0, MetricNormalizer.latencyScore(0, 200));
        assertScore(0.0, MetricNormalizer.latencyScore(200, 200));
        assertScore(0.0, MetricNormalizer.latencyScore(400, 200));
    }

    @Test
    void rejectsInvalidLatencyOrReference() {
        assertTrue(MetricNormalizer.latencyScore(-1, 200).isEmpty());
        assertTrue(MetricNormalizer.latencyScore(Double.NaN, 200).isEmpty());
        assertTrue(MetricNormalizer.latencyScore(Double.POSITIVE_INFINITY, 200).isEmpty());
        assertTrue(MetricNormalizer.latencyScore(50, 0).isEmpty());
        assertTrue(MetricNormalizer.latencyScore(50, -1).isEmpty());
        assertTrue(MetricNormalizer.latencyScore(50, Double.NaN).isEmpty());
        assertTrue(MetricNormalizer.latencyScore(50, Double.POSITIVE_INFINITY).isEmpty());
    }

    @Test
    void normalizesErrorRatePercentage() {
        assertScore(0.95, MetricNormalizer.errorScore(5));
        assertScore(1.0, MetricNormalizer.errorScore(0));
        assertScore(0.0, MetricNormalizer.errorScore(100));
        assertScore(0.0, MetricNormalizer.errorScore(150));
    }

    @Test
    void rejectsInvalidErrorRate() {
        assertTrue(MetricNormalizer.errorScore(-0.1).isEmpty());
        assertTrue(MetricNormalizer.errorScore(Double.NaN).isEmpty());
        assertTrue(MetricNormalizer.errorScore(Double.POSITIVE_INFINITY).isEmpty());
    }

    private static void assertScore(double expected, OptionalDouble actual) {
        assertTrue(actual.isPresent(), "Expected a usable score");
        assertEquals(expected, actual.getAsDouble(), EPSILON);
    }
}
