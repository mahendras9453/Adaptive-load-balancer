package com.adaptlb.backend.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import com.adaptlb.backend.config.SimulationProperties;

class SimulationServiceTest {

    private SimulationProperties properties;
    private ThreadPoolTaskExecutor executor;
    private ThreadPoolTaskScheduler scheduler;
    private SimulationService service;

    @BeforeEach
    void setUp() {
        properties = new SimulationProperties();
        properties.setEnabled(true);
        properties.getCpu().setMaxIntensityPercent(80);
        properties.getCpu().setMaxDurationMs(400L);
        properties.getCpu().setMaxThreads(2);
        properties.getLatency().setMaxDelayMs(120L);

        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(4);
        executor.setThreadNamePrefix("test-simulation-cpu-");
        executor.initialize();

        scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("test-simulation-control-");
        scheduler.initialize();

        service = new SimulationService(properties, executor, scheduler, System::currentTimeMillis);
    }

    @AfterEach
    void tearDown() {
        service.cleanup();
        executor.shutdown();
        scheduler.shutdown();
    }

    @Test
    void cpuActivationIsBoundedAndResetStopsIt() {
        SimulationStatus started = service.startCpu(80, 300);

        assertTrue(started.simulationEnabled());
        assertEquals("ACTIVE", started.state());
        assertTrue(started.cpu().active());
        assertEquals(80, started.cpu().intensityPercent());
        assertEquals(300L, started.cpu().durationMs());
        assertTrue(started.cpu().workerThreads() >= 1 && started.cpu().workerThreads() <= 2);
        assertNotNull(started.cpu().startedAt());

        SimulationStatus stopped = service.stopCpu();
        assertFalse(stopped.cpu().active());
        assertEquals("IDLE", stopped.state());
        assertEquals(0, stopped.cpu().intensityPercent());
        assertEquals(0, stopped.cpu().workerThreads());
    }

    @Test
    void cpuWorkloadStopsAutomaticallyAtDeadline() throws Exception {
        service.startCpu(80, 120);
        assertTrue(service.status().cpu().active());
        awaitIdle();
        assertFalse(service.status().cpu().active());
    }

    @Test
    void latencyCanBeSetClearedAndApplied() {
        assertEquals(0L, service.status().latencyMs());

        service.setLatency(60);
        assertEquals(60L, service.status().latencyMs());
        assertEquals("ACTIVE", service.status().state());

        long started = System.nanoTime();
        service.applyLatency();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertTrue(elapsedMs >= 50, "latency should delay the caller, was " + elapsedMs + "ms");

        service.clearLatency();
        assertEquals(0L, service.status().latencyMs());
        assertEquals("IDLE", service.status().state());
    }

    @Test
    void failureModeCanBeToggledWithoutRestart() {
        assertFalse(service.isFailureMode());
        service.setFailureMode(true);
        assertTrue(service.isFailureMode());
        assertTrue(service.status().failureMode());
        service.setFailureMode(false);
        assertFalse(service.isFailureMode());
        assertFalse(service.status().failureMode());
    }

    @Test
    void resetIsIdempotentAndClearsEverySimulation() {
        service.startCpu(50, 300);
        service.setLatency(40);
        service.setFailureMode(true);

        SimulationStatus first = service.reset();
        assertEquals("IDLE", first.state());
        assertFalse(first.cpu().active());
        assertEquals(0L, first.latencyMs());
        assertFalse(first.failureMode());

        SimulationStatus second = service.reset();
        assertEquals(first, second);
    }

    @Test
    void cpuParametersAreValidatedAgainstConfiguredLimits() {
        assertThrows(IllegalArgumentException.class, () -> service.startCpu(0, 100));
        assertThrows(IllegalArgumentException.class, () -> service.startCpu(-1, 100));
        assertThrows(IllegalArgumentException.class, () -> service.startCpu(81, 100));
        assertThrows(IllegalArgumentException.class, () -> service.startCpu(50, 0));
        assertThrows(IllegalArgumentException.class, () -> service.startCpu(50, -1));
        assertThrows(IllegalArgumentException.class, () -> service.startCpu(50, 401));
        assertEquals("IDLE", service.status().state());
    }

    @Test
    void latencyParametersAreValidatedAgainstConfiguredLimits() {
        assertThrows(IllegalArgumentException.class, () -> service.setLatency(-1));
        assertThrows(IllegalArgumentException.class, () -> service.setLatency(121));
        assertEquals(0L, service.status().latencyMs());
        service.setLatency(120);
        assertEquals(120L, service.status().latencyMs());
    }

    @Test
    void configuredLimitsAreHardCapped() {
        properties.getCpu().setMaxDurationMs(SimulationProperties.HARD_MAX_DURATION_MS + 1);
        assertThrows(IllegalStateException.class, () -> new SimulationService(
                properties, executor, scheduler, System::currentTimeMillis));
    }

    @Test
    void disabledOperationsAreNoOps() {
        SimulationOperations disabled = SimulationOperations.disabled();
        disabled.applyLatency();
        assertFalse(disabled.isFailureMode());
    }

    @Test
    void concurrentConfigurationChangesRemainConsistent() throws Exception {
        int threads = 6;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicReference<Throwable> failure = new AtomicReference<>();

        List<Thread> workers = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int index = t;
            Thread worker = new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < 10; i++) {
                        switch ((index + i) % 5) {
                            case 0 -> service.startCpu(50, 200);
                            case 1 -> service.stopCpu();
                            case 2 -> service.setLatency(10);
                            case 3 -> service.setFailureMode(i % 2 == 0);
                            default -> service.reset();
                        }
                    }
                } catch (Throwable throwable) {
                    failure.compareAndSet(null, throwable);
                } finally {
                    done.countDown();
                }
            });
            workers.add(worker);
            worker.start();
        }
        start.countDown();
        assertTrue(done.await(15, TimeUnit.SECONDS), "concurrent configuration should finish");
        for (Thread worker : workers) {
            worker.join(1000);
        }

        assertNull(failure.get(), "no concurrent update should fail: " + failure.get());
        SimulationStatus reset = service.reset();
        assertEquals("IDLE", reset.state());
        assertFalse(reset.cpu().active());
        assertEquals(0L, reset.latencyMs());
        assertFalse(reset.failureMode());

        SimulationStatus afterReset = service.startCpu(50, 120);
        assertTrue(afterReset.cpu().active(), "executor must still be usable after concurrent updates");
        awaitIdle();
    }

    private void awaitIdle() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline && service.status().cpu().active()) {
            Thread.sleep(20);
        }
        assertFalse(service.status().cpu().active(), "CPU simulation must stop by its deadline");
    }
}
