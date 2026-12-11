package com.adaptlb.backend.simulation;

/**
 * The narrow simulation surface used by the production endpoints.
 *
 * <p>The real {@link SimulationService} is only present when simulation is
 * explicitly enabled. A disabled no-op implementation keeps the existing
 * production endpoints byte-for-byte unchanged when simulation is inactive.</p>
 */
public interface SimulationOperations {

    void applyLatency();

    boolean isFailureMode();

    static SimulationOperations disabled() {
        return Disabled.INSTANCE;
    }

    enum Disabled implements SimulationOperations {
        INSTANCE;

        @Override
        public void applyLatency() {
        }

        @Override
        public boolean isFailureMode() {
            return false;
        }
    }
}
