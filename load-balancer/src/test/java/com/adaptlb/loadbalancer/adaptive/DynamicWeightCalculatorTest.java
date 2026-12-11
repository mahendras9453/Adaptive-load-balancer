package com.adaptlb.loadbalancer.adaptive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.config.AdaptiveProperties.WeightingProperties;

class DynamicWeightCalculatorTest {

    private final DynamicWeightCalculator calculator = new DynamicWeightCalculator(new WeightingProperties());

    @Test
    void higherScoreProducesHigherWeight() {
        assertTrue(calculator.targetWeight(0.9) > calculator.targetWeight(0.1));
        assertEquals(9, calculator.targetWeight(0.9));
        assertEquals(2, calculator.targetWeight(0.1));
    }

    @Test
    void equalScoresProduceEqualWeights() {
        assertEquals(calculator.targetWeight(0.4), calculator.targetWeight(0.4));
        assertEquals(calculator.calculateWeight(0.4, 5), calculator.calculateWeight(0.4, 5));
    }

    @Test
    void respectsMinimumAndMaximumLimits() {
        assertEquals(1, calculator.targetWeight(0.0));
        assertEquals(10, calculator.targetWeight(1.0));
        assertEquals(10, calculator.targetWeight(1.5));
        assertEquals(1, calculator.targetWeight(-0.5));
    }

    @Test
    void missingAndZeroScoresFallBackToMinimum() {
        assertEquals(1, calculator.targetWeight(null));
        assertEquals(1, calculator.targetWeight(Double.NaN));
        assertEquals(1, calculator.targetWeight(Double.POSITIVE_INFINITY));
    }

    @Test
    void everyCalculatedWeightIsPositiveAndWithinLimits() {
        for (double score : new double[] {0, 1e-9, 0.25, 0.5, 0.75, 1}) {
            for (int previous : new int[] {1, 3, 7, 10}) {
                int weight = calculator.calculateWeight(score, previous);
                assertTrue(weight >= 1 && weight <= 10, "weight out of range: " + weight);
            }
        }
        assertEquals(6, calculator.calculateWeight(0.5, null));
    }

    @Test
    void smoothingMovesWeightPartiallyTowardTarget() {
        WeightingProperties properties = new WeightingProperties();
        properties.setMaximumChangePercent(1000);
        DynamicWeightCalculator smooth = new DynamicWeightCalculator(properties);

        assertEquals(6, smooth.calculateWeight(1.0, 2));
        assertEquals(4, smooth.calculateWeight(1.0 / 3.0, 3));
    }

    @Test
    void maximumChangePercentCapsLargeJumps() {
        assertEquals(6, calculator.calculateWeight(0.0, 8));
        assertEquals(3, calculator.calculateWeight(1.0, 2));
    }

    @Test
    void roundsToIntegerWeights() {
        assertEquals(6, calculator.targetWeight(0.5));
        assertEquals(4, new DynamicWeightCalculator(withSmoothing(0.5, 1000)).calculateWeight(1.0 / 3.0, 3));
    }

    @Test
    void rejectsInvalidConfiguration() {
        WeightingProperties negativeMinimum = new WeightingProperties();
        negativeMinimum.setMinimumWeight(0);
        assertThrows(IllegalArgumentException.class, () -> new DynamicWeightCalculator(negativeMinimum));

        WeightingProperties invertedRange = new WeightingProperties();
        invertedRange.setMaximumWeight(0);
        assertThrows(IllegalArgumentException.class, () -> new DynamicWeightCalculator(invertedRange));

        WeightingProperties zeroSmoothing = new WeightingProperties();
        zeroSmoothing.setSmoothingFactor(0);
        assertThrows(IllegalArgumentException.class, () -> new DynamicWeightCalculator(zeroSmoothing));

        WeightingProperties excessiveSmoothing = new WeightingProperties();
        excessiveSmoothing.setSmoothingFactor(1.5);
        assertThrows(IllegalArgumentException.class, () -> new DynamicWeightCalculator(excessiveSmoothing));

        WeightingProperties nanSmoothing = new WeightingProperties();
        nanSmoothing.setSmoothingFactor(Double.NaN);
        assertThrows(IllegalArgumentException.class, () -> new DynamicWeightCalculator(nanSmoothing));

        WeightingProperties negativeChange = new WeightingProperties();
        negativeChange.setMaximumChangePercent(-1);
        assertThrows(IllegalArgumentException.class, () -> new DynamicWeightCalculator(negativeChange));

        assertThrows(IllegalArgumentException.class,
                () -> new DynamicWeightCalculator((WeightingProperties) null));
    }

    private static WeightingProperties withSmoothing(double factor, double maxChangePercent) {
        WeightingProperties properties = new WeightingProperties();
        properties.setSmoothingFactor(factor);
        properties.setMaximumChangePercent(maxChangePercent);
        return properties;
    }
}
