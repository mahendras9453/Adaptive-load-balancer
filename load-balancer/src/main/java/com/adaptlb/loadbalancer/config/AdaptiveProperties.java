package com.adaptlb.loadbalancer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import jakarta.annotation.PostConstruct;

/**
 * Settings for the Phase 6 adaptive decision engine, bound from
 * {@code adaptive.*}.
 *
 * <p>The strategy itself is still selected with {@code loadbalancer.strategy=adaptive}.
 * Keeping these settings under their own prefix makes the scoring and weighting
 * policy independent of the strategy switch and allows the engine to be
 * configured and validated even while another strategy is active.</p>
 *
 * <p>Validation runs after binding (see {@link #validate()}), so an invalid
 * configuration fails application startup with an explicit property name.</p>
 */
@ConfigurationProperties(prefix = "adaptive")
public class AdaptiveProperties {

    /** Tolerance used when checking that the scoring weights add up to 1.0. */
    public static final double WEIGHT_SUM_TOLERANCE = 1e-6;

    private boolean enabled = true;
    private final ScoringProperties scoring = new ScoringProperties();
    private final WeightingProperties weighting = new WeightingProperties();
    private long decisionIntervalMs = 5000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public ScoringProperties getScoring() {
        return scoring;
    }

    public WeightingProperties getWeighting() {
        return weighting;
    }

    public long getDecisionIntervalMs() {
        return decisionIntervalMs;
    }

    public void setDecisionIntervalMs(long decisionIntervalMs) {
        this.decisionIntervalMs = decisionIntervalMs;
    }

    @PostConstruct
    public void validate() {
        scoring.validate();
        weighting.validate();
        if (!Double.isFinite(decisionIntervalMs) || decisionIntervalMs <= 0) {
            throw new IllegalArgumentException(
                    "adaptive.decision-interval-ms must be positive but was " + decisionIntervalMs);
        }
    }

    /**
     * Weights used to blend the four normalized metric scores.
     *
     * <p>All four values must be finite and non-negative and must total 1.0
     * (within {@link AdaptiveProperties#WEIGHT_SUM_TOLERANCE}).</p>
     */
    public static class ScoringProperties {

        private double cpuWeight = 0.30;
        private double memoryWeight = 0.20;
        private double latencyWeight = 0.30;
        private double errorWeight = 0.20;
        private double latencyReferenceMs = 200;

        public double getCpuWeight() {
            return cpuWeight;
        }

        public void setCpuWeight(double cpuWeight) {
            this.cpuWeight = cpuWeight;
        }

        public double getMemoryWeight() {
            return memoryWeight;
        }

        public void setMemoryWeight(double memoryWeight) {
            this.memoryWeight = memoryWeight;
        }

        public double getLatencyWeight() {
            return latencyWeight;
        }

        public void setLatencyWeight(double latencyWeight) {
            this.latencyWeight = latencyWeight;
        }

        public double getErrorWeight() {
            return errorWeight;
        }

        public void setErrorWeight(double errorWeight) {
            this.errorWeight = errorWeight;
        }

        public double getLatencyReferenceMs() {
            return latencyReferenceMs;
        }

        public void setLatencyReferenceMs(double latencyReferenceMs) {
            this.latencyReferenceMs = latencyReferenceMs;
        }

        public void validate() {
            requireWeight("cpu-weight", cpuWeight);
            requireWeight("memory-weight", memoryWeight);
            requireWeight("latency-weight", latencyWeight);
            requireWeight("error-weight", errorWeight);

            double total = cpuWeight + memoryWeight + latencyWeight + errorWeight;
            if (!Double.isFinite(total) || Math.abs(total - 1.0) > AdaptiveProperties.WEIGHT_SUM_TOLERANCE) {
                throw new IllegalArgumentException(
                        "adaptive.scoring weights must total 1.0 (tolerance "
                                + AdaptiveProperties.WEIGHT_SUM_TOLERANCE + ") but were " + total);
            }
            if (!Double.isFinite(latencyReferenceMs) || latencyReferenceMs <= 0) {
                throw new IllegalArgumentException("adaptive.scoring.latency-reference-ms must be positive and finite"
                        + " but was " + latencyReferenceMs);
            }
        }

        private static void requireWeight(String name, double value) {
            if (!Double.isFinite(value) || value < 0) {
                throw new IllegalArgumentException(
                        "adaptive.scoring." + name + " must be finite and non-negative but was " + value);
            }
        }
    }

    /**
     * Limits and smoothing applied when converting a performance score into a
     * positive integer routing weight.
     */
    public static class WeightingProperties {

        private int minimumWeight = 1;
        private int maximumWeight = 10;
        private double smoothingFactor = 0.5;
        private double maximumChangePercent = 25;

        public int getMinimumWeight() {
            return minimumWeight;
        }

        public void setMinimumWeight(int minimumWeight) {
            this.minimumWeight = minimumWeight;
        }

        public int getMaximumWeight() {
            return maximumWeight;
        }

        public void setMaximumWeight(int maximumWeight) {
            this.maximumWeight = maximumWeight;
        }

        public double getSmoothingFactor() {
            return smoothingFactor;
        }

        public void setSmoothingFactor(double smoothingFactor) {
            this.smoothingFactor = smoothingFactor;
        }

        public double getMaximumChangePercent() {
            return maximumChangePercent;
        }

        public void setMaximumChangePercent(double maximumChangePercent) {
            this.maximumChangePercent = maximumChangePercent;
        }

        public void validate() {
            if (minimumWeight < 1) {
                throw new IllegalArgumentException(
                        "adaptive.weighting.minimum-weight must be at least 1 but was " + minimumWeight);
            }
            if (maximumWeight < minimumWeight) {
                throw new IllegalArgumentException("adaptive.weighting.maximum-weight ("
                        + maximumWeight + ") must be greater than or equal to minimum-weight ("
                        + minimumWeight + ")");
            }
            if (!Double.isFinite(smoothingFactor) || smoothingFactor <= 0 || smoothingFactor > 1) {
                throw new IllegalArgumentException(
                        "adaptive.weighting.smoothing-factor must be in (0, 1] but was " + smoothingFactor);
            }
            if (!Double.isFinite(maximumChangePercent) || maximumChangePercent < 0) {
                throw new IllegalArgumentException(
                        "adaptive.weighting.maximum-change-percent must be finite and non-negative but was "
                                + maximumChangePercent);
            }
        }
    }
}
