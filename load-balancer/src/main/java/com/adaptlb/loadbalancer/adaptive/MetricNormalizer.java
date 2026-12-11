package com.adaptlb.loadbalancer.adaptive;

import java.util.OptionalDouble;

/**
 * Converts raw backend metric values into comparable 0-1 scores where a
 * higher value always means a healthier backend.
 *
 * <p>Normalization rules:</p>
 * <ul>
 *   <li>CPU: {@code 1 - clamp(cpuLoadRatio, 0, 1)}</li>
 *   <li>Memory: {@code 1 - clamp(jvmHeapUtilizationPercent / 100, 0, 1)}</li>
 *   <li>Latency: {@code 1 - clamp(averageLatencyMs / latencyReferenceMs, 0, 1)}</li>
 *   <li>Errors: {@code 1 - clamp(errorRatePercent / 100, 0, 1)}</li>
 * </ul>
 *
 * <p>CPU load of {@code -1} is the MXBean sentinel for "not available" and is
 * treated as unavailable, never as a good score. Null, negative, NaN and
 * infinite values are also unavailable. An empty {@link OptionalDouble} always
 * means "do not use this metric"; it is never silently replaced by zero.</p>
 *
 * <p>Only JVM heap utilization is used for the memory score; operating-system
 * memory and non-heap metrics are deliberately not mixed into it.</p>
 */
public final class MetricNormalizer {

    /** Sentinel returned by OperatingSystemMXBean when CPU load cannot be sampled. */
    public static final double CPU_UNAVAILABLE = -1.0;

    private MetricNormalizer() {
    }

    /**
     * @param cpuLoadRatio process/system CPU load ratio (0-1, or -1 when unavailable)
     * @return the normalized CPU score, or empty when the value is unusable
     */
    public static OptionalDouble cpuScore(Double cpuLoadRatio) {
        if (cpuLoadRatio == null || cpuLoadRatio == CPU_UNAVAILABLE) {
            return OptionalDouble.empty();
        }
        return utilizationScore(cpuLoadRatio);
    }

    /**
     * @param heapUtilizationPercent JVM heap used / JVM heap max, as a percentage
     * @return the normalized JVM heap score, or empty when the value is unusable
     */
    public static OptionalDouble memoryScore(Double heapUtilizationPercent) {
        if (heapUtilizationPercent == null) {
            return OptionalDouble.empty();
        }
        return utilizationScore(heapUtilizationPercent / 100.0);
    }

    /**
     * @param averageLatencyMs   measured average response latency in milliseconds
     * @param latencyReferenceMs configured latency that maps to a score of zero
     * @return the normalized latency score, or empty when either value is unusable
     */
    public static OptionalDouble latencyScore(double averageLatencyMs, double latencyReferenceMs) {
        if (!Double.isFinite(latencyReferenceMs) || latencyReferenceMs <= 0
                || !Double.isFinite(averageLatencyMs) || averageLatencyMs < 0) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(1.0 - clamp(averageLatencyMs / latencyReferenceMs));
    }

    /**
     * @param errorRatePercent failed requests as a percentage of completed requests
     * @return the normalized error score, or empty when the value is unusable
     */
    public static OptionalDouble errorScore(double errorRatePercent) {
        if (!Double.isFinite(errorRatePercent) || errorRatePercent < 0) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(1.0 - clamp(errorRatePercent / 100.0));
    }

    private static OptionalDouble utilizationScore(double utilization) {
        if (!Double.isFinite(utilization) || utilization < 0) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(1.0 - clamp(utilization));
    }

    private static double clamp(double ratio) {
        if (ratio <= 0) {
            return 0;
        }
        if (ratio >= 1) {
            return 1;
        }
        return ratio;
    }
}
