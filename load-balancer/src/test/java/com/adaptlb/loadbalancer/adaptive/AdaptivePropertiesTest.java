package com.adaptlb.loadbalancer.adaptive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.config.AdaptiveProperties;

class AdaptivePropertiesTest {

    @Test
    void exposesDocumentedDefaults() {
        AdaptiveProperties properties = new AdaptiveProperties();

        assertTrue(properties.isEnabled());
        assertEquals(5000, properties.getDecisionIntervalMs());
        assertEquals(0.30, properties.getScoring().getCpuWeight());
        assertEquals(0.20, properties.getScoring().getMemoryWeight());
        assertEquals(0.30, properties.getScoring().getLatencyWeight());
        assertEquals(0.20, properties.getScoring().getErrorWeight());
        assertEquals(200, properties.getScoring().getLatencyReferenceMs());
        assertEquals(1, properties.getWeighting().getMinimumWeight());
        assertEquals(10, properties.getWeighting().getMaximumWeight());
        assertEquals(0.5, properties.getWeighting().getSmoothingFactor());
        assertEquals(25, properties.getWeighting().getMaximumChangePercent());
        assertDoesNotThrow(properties::validate);
    }

    @Test
    void acceptsCustomWeightsThatTotalOne() {
        AdaptiveProperties properties = new AdaptiveProperties();
        properties.getScoring().setCpuWeight(0.4);
        properties.getScoring().setMemoryWeight(0.1);
        properties.getScoring().setLatencyWeight(0.4);
        properties.getScoring().setErrorWeight(0.1);
        assertDoesNotThrow(properties::validate);
    }

    @Test
    void rejectsNegativeNonFiniteAndMismatchedScoringWeights() {
        assertInvalid("scoring.cpu-weight", p -> p.getScoring().setCpuWeight(-0.1));
        assertInvalid("scoring.memory-weight", p -> p.getScoring().setMemoryWeight(Double.NaN));
        assertInvalid("scoring.latency-weight", p -> p.getScoring().setLatencyWeight(Double.POSITIVE_INFINITY));
        assertInvalid("scoring.error-weight", p -> p.getScoring().setErrorWeight(-1));

        AdaptiveProperties total = new AdaptiveProperties();
        total.getScoring().setCpuWeight(0.5);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, total::validate);
        assertTrue(exception.getMessage().contains("total 1.0"));
    }

    @Test
    void rejectsInvalidLatencyReference() {
        assertInvalid("scoring.latency-reference-ms", p -> p.getScoring().setLatencyReferenceMs(0));
        assertInvalid("scoring.latency-reference-ms", p -> p.getScoring().setLatencyReferenceMs(Double.NaN));
    }

    @Test
    void rejectsInvalidWeightingConfiguration() {
        assertInvalid("weighting.minimum-weight", p -> p.getWeighting().setMinimumWeight(0));
        assertInvalid("weighting.maximum-weight", p -> p.getWeighting().setMaximumWeight(0));
        assertInvalid("weighting.smoothing-factor", p -> p.getWeighting().setSmoothingFactor(0));
        assertInvalid("weighting.smoothing-factor", p -> p.getWeighting().setSmoothingFactor(Double.NaN));
        assertInvalid("weighting.maximum-change-percent", p -> p.getWeighting().setMaximumChangePercent(-5));
    }

    @Test
    void rejectsInvalidDecisionInterval() {
        assertInvalid("decision-interval-ms", p -> p.setDecisionIntervalMs(0));
        assertInvalid("decision-interval-ms", p -> p.setDecisionIntervalMs(-1));
    }

    private static void assertInvalid(String propertyName, java.util.function.Consumer<AdaptiveProperties> change) {
        AdaptiveProperties properties = new AdaptiveProperties();
        change.accept(properties);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, properties::validate);
        assertTrue(exception.getMessage().contains("adaptive." + propertyName),
                "Error should name the invalid property: " + exception.getMessage());
    }
}
