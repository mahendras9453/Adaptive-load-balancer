package com.adaptlb.backend.simulation;

import java.time.Instant;

/**
 * Immutable view of a backend's simulation state. Contains only simulation
 * configuration and state; no host, network, environment or system details.
 */
public record SimulationStatus(boolean simulationEnabled,
                               String state,
                               CpuStatus cpu,
                               long latencyMs,
                               boolean failureMode) {

    public record CpuStatus(boolean active,
                            int intensityPercent,
                            long durationMs,
                            long elapsedMs,
                            long remainingMs,
                            int workerThreads,
                            String startedAt) {
    }
}
