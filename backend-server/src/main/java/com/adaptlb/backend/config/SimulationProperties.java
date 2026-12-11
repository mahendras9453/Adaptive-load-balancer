package com.adaptlb.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Bounded configuration for the optional Phase 7 simulation features.
 *
 * <p>Simulation is disabled by default. All limits are hard-capped so that a
 * misconfigured value cannot turn a test into an unbounded CPU or memory load.</p>
 */
@Component
@ConfigurationProperties(prefix = "simulation")
public class SimulationProperties {

    public static final int HARD_MAX_INTENSITY_PERCENT = 100;
    public static final long HARD_MAX_DURATION_MS = 300_000L;
    public static final int HARD_MAX_THREADS = 16;
    public static final long HARD_MAX_LATENCY_MS = 10_000L;

    private boolean enabled = false;
    private final Cpu cpu = new Cpu();
    private final Latency latency = new Latency();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Cpu getCpu() {
        return cpu;
    }

    public Latency getLatency() {
        return latency;
    }

    public void validate() {
        cpu.validate();
        latency.validate();
    }

    public static class Cpu {

        private int maxIntensityPercent = 100;
        private long maxDurationMs = 30_000L;
        private int maxThreads = 4;

        public int getMaxIntensityPercent() {
            return maxIntensityPercent;
        }

        public void setMaxIntensityPercent(int maxIntensityPercent) {
            this.maxIntensityPercent = maxIntensityPercent;
        }

        public long getMaxDurationMs() {
            return maxDurationMs;
        }

        public void setMaxDurationMs(long maxDurationMs) {
            this.maxDurationMs = maxDurationMs;
        }

        public int getMaxThreads() {
            return maxThreads;
        }

        public void setMaxThreads(int maxThreads) {
            this.maxThreads = maxThreads;
        }

        private void validate() {
            if (maxIntensityPercent <= 0 || maxIntensityPercent > HARD_MAX_INTENSITY_PERCENT) {
                throw new IllegalStateException(
                        "simulation.cpu.max-intensity-percent must be in [1, "
                                + HARD_MAX_INTENSITY_PERCENT + "]");
            }
            if (maxDurationMs <= 0 || maxDurationMs > HARD_MAX_DURATION_MS) {
                throw new IllegalStateException(
                        "simulation.cpu.max-duration-ms must be in [1, " + HARD_MAX_DURATION_MS + "]");
            }
            if (maxThreads <= 0 || maxThreads > HARD_MAX_THREADS) {
                throw new IllegalStateException(
                        "simulation.cpu.max-threads must be in [1, " + HARD_MAX_THREADS + "]");
            }
        }
    }

    public static class Latency {

        private long maxDelayMs = 2_000L;

        public long getMaxDelayMs() {
            return maxDelayMs;
        }

        public void setMaxDelayMs(long maxDelayMs) {
            this.maxDelayMs = maxDelayMs;
        }

        private void validate() {
            if (maxDelayMs < 0 || maxDelayMs > HARD_MAX_LATENCY_MS) {
                throw new IllegalStateException(
                        "simulation.latency.max-delay-ms must be in [0, " + HARD_MAX_LATENCY_MS + "]");
            }
        }
    }
}
