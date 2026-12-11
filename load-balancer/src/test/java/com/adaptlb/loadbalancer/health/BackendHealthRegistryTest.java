package com.adaptlb.loadbalancer.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;

class BackendHealthRegistryTest {

    private static final List<String> BACKENDS = List.of("backend-1", "backend-2", "backend-3");

    private static LoadBalancerProperties properties(int threshold) {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setBackends(BACKENDS);
        properties.setHealthCheckFailureThreshold(threshold);
        return properties;
    }

    @Test
    void allConfiguredBackendsAreInitiallyHealthy() {
        BackendHealthRegistry registry = new BackendHealthRegistry(properties(2));

        for (String backend : BACKENDS) {
            assertEquals(HealthState.UP, registry.getState(backend));
            assertEquals(0, registry.getConsecutiveFailures(backend));
        }
        assertEquals(BACKENDS, registry.healthyBackends(BACKENDS));
    }

    @Test
    void marksBackendDownOnlyAfterConfiguredFailureThreshold() {
        BackendHealthRegistry registry = new BackendHealthRegistry(properties(3));

        registry.recordFailure("backend-2");
        assertEquals(HealthState.UP, registry.getState("backend-2"));
        assertEquals(1, registry.getConsecutiveFailures("backend-2"));

        registry.recordFailure("backend-2");
        assertEquals(HealthState.UP, registry.getState("backend-2"));

        registry.recordFailure("backend-2");
        assertEquals(HealthState.DOWN, registry.getState("backend-2"));
        assertFalse(registry.healthyBackends(BACKENDS).contains("backend-2"));
    }

    @Test
    void successResetsFailuresAndRestoresBackendToUp() {
        BackendHealthRegistry registry = new BackendHealthRegistry(properties(2));

        registry.recordFailure("backend-1");
        registry.recordFailure("backend-1");
        assertEquals(HealthState.DOWN, registry.getState("backend-1"));

        registry.recordSuccess("backend-1");
        assertEquals(HealthState.UP, registry.getState("backend-1"));
        assertEquals(0, registry.getConsecutiveFailures("backend-1"));
        assertTrue(registry.healthyBackends(BACKENDS).contains("backend-1"));
    }

    @Test
    void healthyBackendsPreservesConfigurationOrder() {
        BackendHealthRegistry registry = new BackendHealthRegistry(properties(1));
        registry.recordFailure("backend-1");

        assertEquals(List.of("backend-2", "backend-3"), registry.healthyBackends(BACKENDS));
    }

    @Test
    void simultaneousHealthChecksAndRoutingAreThreadSafe() throws InterruptedException {
        BackendHealthRegistry registry = new BackendHealthRegistry(properties(50));
        AtomicReference<Throwable> error = new AtomicReference<>();
        int threads = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            final int worker = i;
            executor.submit(() -> {
                try {
                    start.await();
                    for (int j = 0; j < 200; j++) {
                        if (worker % 2 == 0) {
                            registry.recordFailure("backend-1");
                        } else {
                            registry.healthyBackends(BACKENDS);
                        }
                    }
                } catch (Throwable throwable) {
                    error.compareAndSet(null, throwable);
                } finally {
                    done.countDown();
                }
            });
        }

        start.countDown();
        boolean finished = done.await(10, TimeUnit.SECONDS);
        executor.shutdownNow();

        assertTrue(finished, "Concurrent health checks and routing should finish in time");
        assertEquals(null, error.get(), "No thread-safety error should occur");
        assertEquals(HealthState.DOWN, registry.getState("backend-1"));
        assertEquals(800, registry.getConsecutiveFailures("backend-1"));
        assertFalse(registry.healthyBackends(BACKENDS).contains("backend-1"));
    }
}
