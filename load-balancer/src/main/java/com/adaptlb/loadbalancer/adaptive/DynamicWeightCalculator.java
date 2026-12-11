package com.adaptlb.loadbalancer.adaptive;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.adaptlb.loadbalancer.config.AdaptiveProperties;
import com.adaptlb.loadbalancer.config.AdaptiveProperties.WeightingProperties;

/**
 * Converts a performance score into a positive integer routing weight.
 *
 * <p>Target weight (linear stretch of the 0-1 score into the configured range):</p>
 *
 * <pre>
 * target = minimum + round(score * (maximum - minimum))
 * </pre>
 *
 * <p>A missing score falls back to {@code minimum}, so every eligible backend
 * always receives a usable positive weight; equal scores map to equal weights
 * and very small non-negative scores still stay at the minimum.</p>
 *
 * <p>The published weight is then eased toward the target instead of jumping:</p>
 *
 * <pre>
 * delta     = clamp(smoothingFactor * (target - previous),
 *                   -maxDelta, +maxDelta)
 * maxDelta  = max(1, previous * maximumChangePercent / 100)
 * newWeight = clamp(round(previous + delta), minimum, maximum)
 * </pre>
 *
 * <p>Linear scaling was chosen because it is monotonic, easy to explain and
 * preserves score ratios. Smoothing plus a relative change cap prevents a
 * single metric spike from starving a backend, while the one-unit floor for
 * {@code maxDelta} prevents small weights from being frozen by a small
 * percentage limit. Rounding always yields an integer within the configured
 * limits.</p>
 */
@Component
public class DynamicWeightCalculator {

    private final WeightingProperties properties;

    @Autowired
    public DynamicWeightCalculator(AdaptiveProperties adaptiveProperties) {
        this(adaptiveProperties.getWeighting());
    }

    public DynamicWeightCalculator(WeightingProperties properties) {
        if (properties == null) {
            throw new IllegalArgumentException("Weighting properties are required");
        }
        properties.validate();
        this.properties = properties;
    }

    public int targetWeight(Double score) {
        int minimum = properties.getMinimumWeight();
        int maximum = properties.getMaximumWeight();
        if (score == null || !Double.isFinite(score) || score < 0) {
            return minimum;
        }
        double normalized = Math.min(1.0, score);
        long weight = Math.round(minimum + normalized * (maximum - minimum));
        return clamp(weight, minimum, maximum);
    }

    public int calculateWeight(Double score, Integer previousWeight) {
        int target = targetWeight(score);
        if (previousWeight == null || previousWeight < properties.getMinimumWeight()) {
            return target;
        }

        double previous = previousWeight;
        double maxDelta = Math.max(1.0, previous * properties.getMaximumChangePercent() / 100.0);
        double delta = smoothingFactor() * (target - previous);
        delta = Math.min(maxDelta, Math.max(-maxDelta, delta));

        long rounded = Math.round(previous + delta);
        return clamp(rounded, properties.getMinimumWeight(), properties.getMaximumWeight());
    }

    private double smoothingFactor() {
        return properties.getSmoothingFactor();
    }

    private static int clamp(double value, int minimum, int maximum) {
        if (value <= minimum) {
            return minimum;
        }
        if (value >= maximum) {
            return maximum;
        }
        return (int) Math.round(value);
    }
}
