package com.adaptlb.backend.simulation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import com.adaptlb.backend.config.SimulationProperties;

import jakarta.annotation.PreDestroy;

/**
 * Owns all Phase 7 simulation state for one backend process.
 *
 * <p>CPU workload runs on a bounded Spring-managed executor, never on an MVC
 * request thread. A one-shot scheduled task guarantees the workload stops at
 * its configured deadline even if a client never calls stop/reset. All
 * configuration changes are serialized by {@code lock}; state read by the
 * request path is held in atomics so it never blocks request threads.</p>
 */
@Service
@ConditionalOnProperty(name = "simulation.enabled", havingValue = "true")
public class SimulationService implements SimulationOperations {

    private static final long STOP_WAIT_MS = 50L;
    private static final long WORKER_DRAIN_WAIT_NANOS = TimeUnit.MILLISECONDS.toNanos(500L);

    private final SimulationProperties properties;
    private final AsyncTaskExecutor taskExecutor;
    private final TaskScheduler taskScheduler;
    private final LongSupplier clock;

    private final Object lock = new Object();
    private final AtomicBoolean cpuActive = new AtomicBoolean(false);
    private final AtomicBoolean cpuStopRequested = new AtomicBoolean(false);
    private final AtomicInteger intensityPercent = new AtomicInteger(0);
    private final AtomicLong durationMs = new AtomicLong(0L);
    private final AtomicLong startedAt = new AtomicLong(0L);
    private final AtomicLong endsAt = new AtomicLong(0L);
    private final AtomicInteger workerThreads = new AtomicInteger(0);
    private final AtomicInteger runningWorkers = new AtomicInteger(0);
    private final AtomicLong latencyMs = new AtomicLong(0L);
    private final AtomicBoolean failureMode = new AtomicBoolean(false);
    private final List<Future<?>> cpuFutures = new CopyOnWriteArrayList<>();
    private final AtomicReference<ScheduledFuture<?>> stopFuture = new AtomicReference<>();

    @Autowired
    public SimulationService(SimulationProperties properties,
                             @Qualifier("simulationTaskExecutor") AsyncTaskExecutor taskExecutor,
                             @Qualifier("simulationTaskScheduler") TaskScheduler taskScheduler) {
        this(properties, taskExecutor, taskScheduler, System::currentTimeMillis);
    }

    SimulationService(SimulationProperties properties,
                      AsyncTaskExecutor taskExecutor,
                      TaskScheduler taskScheduler,
                      LongSupplier clock) {
        this.properties = properties;
        this.taskExecutor = taskExecutor;
        this.taskScheduler = taskScheduler;
        this.clock = clock;
        properties.validate();
    }

    public SimulationStatus startCpu(int requestedIntensity, long requestedDurationMs) {
        requireEnabled();
        validateCpu(requestedIntensity, requestedDurationMs);
        synchronized (lock) {
            stopCpuInternal();
            long now = clock.getAsLong();
            intensityPercent.set(requestedIntensity);
            durationMs.set(requestedDurationMs);
            startedAt.set(now);
            endsAt.set(now + requestedDurationMs);
            workerThreads.set(workerCount(requestedIntensity));
            cpuStopRequested.set(false);
            cpuActive.set(true);

            long deadline = endsAt.get();
            for (int i = 0; i < workerThreads.get(); i++) {
                cpuFutures.add(taskExecutor.submit(() -> runCpuWorker(deadline)));
            }
            stopFuture.set(taskScheduler.schedule(this::stopCpu, Instant.ofEpochMilli(deadline)));
            return status();
        }
    }

    public SimulationStatus stopCpu() {
        requireEnabled();
        synchronized (lock) {
            stopCpuInternal();
            return status();
        }
    }

    public SimulationStatus setLatency(long requestedDelayMs) {
        requireEnabled();
        validateLatency(requestedDelayMs);
        synchronized (lock) {
            latencyMs.set(requestedDelayMs);
            return status();
        }
    }

    public SimulationStatus clearLatency() {
        requireEnabled();
        synchronized (lock) {
            latencyMs.set(0L);
            return status();
        }
    }

    public SimulationStatus setFailureMode(boolean enabled) {
        requireEnabled();
        synchronized (lock) {
            failureMode.set(enabled);
            return status();
        }
    }

    /**
     * Safe, idempotent full reset: stops CPU work, clears latency and turns
     * failure mode off. Can be called repeatedly with no side effects.
     */
    public SimulationStatus reset() {
        requireEnabled();
        synchronized (lock) {
            stopCpuInternal();
            latencyMs.set(0L);
            failureMode.set(false);
            return status();
        }
    }

    @Override
    public void applyLatency() {
        long delay = latencyMs.get();
        if (delay <= 0L) {
            return;
        }
        try {
            Thread.sleep(delay);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isFailureMode() {
        return properties.isEnabled() && failureMode.get();
    }

    public SimulationStatus status() {
        boolean active = cpuActive.get();
        long now = clock.getAsLong();
        long start = startedAt.get();
        long end = endsAt.get();
        long elapsed = active && start > 0L ? Math.max(0L, now - start) : 0L;
        long remaining = active && end > now ? end - now : 0L;

        SimulationStatus.CpuStatus cpu = new SimulationStatus.CpuStatus(
                active,
                intensityPercent.get(),
                durationMs.get(),
                elapsed,
                remaining,
                workerThreads.get(),
                start > 0L ? Instant.ofEpochMilli(start).toString() : null);

        String state = !properties.isEnabled() ? "DISABLED"
                : active || latencyMs.get() > 0L || failureMode.get() ? "ACTIVE" : "IDLE";
        return new SimulationStatus(properties.isEnabled(), state, cpu, latencyMs.get(), failureMode.get());
    }

    @PreDestroy
    public void cleanup() {
        synchronized (lock) {
            stopCpuInternal();
            latencyMs.set(0L);
            failureMode.set(false);
        }
    }

    private void runCpuWorker(long deadline) {
        runningWorkers.incrementAndGet();
        try {
            while (cpuActive.get() && !cpuStopRequested.get()
                    && !Thread.currentThread().isInterrupted()
                    && clock.getAsLong() < deadline) {
                Thread.onSpinWait();
            }
        } finally {
            runningWorkers.decrementAndGet();
        }
    }

    private void stopCpuInternal() {
        cpuActive.set(false);
        cpuStopRequested.set(true);

        List<Future<?>> running = new ArrayList<>(cpuFutures);
        cpuFutures.clear();
        for (Future<?> future : running) {
            future.cancel(true);
        }
        if (taskExecutor instanceof ThreadPoolTaskExecutor threadPoolTaskExecutor) {
            ThreadPoolExecutor executor = threadPoolTaskExecutor.getThreadPoolExecutor();
            if (executor != null) {
                executor.purge();
            }
        }
        ScheduledFuture<?> scheduled = stopFuture.getAndSet(null);
        if (scheduled != null) {
            scheduled.cancel(false);
        }
        for (Future<?> future : running) {
            try {
                future.get(STOP_WAIT_MS, TimeUnit.MILLISECONDS);
            } catch (CancellationException | ExecutionException | TimeoutException ignored) {
                // Cancellation is expected; the shared flags stop further work.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        long drainDeadline = System.nanoTime() + WORKER_DRAIN_WAIT_NANOS;
        while (runningWorkers.get() > 0 && System.nanoTime() < drainDeadline) {
            LockSupport.parkNanos(100_000L);
        }

        cpuStopRequested.set(false);
        intensityPercent.set(0);
        durationMs.set(0L);
        startedAt.set(0L);
        endsAt.set(0L);
        workerThreads.set(0);
    }

    private int workerCount(int requestedIntensity) {
        int maxThreads = properties.getCpu().getMaxThreads();
        int workers = (int) Math.ceil(maxThreads * (requestedIntensity / 100.0));
        return Math.max(1, Math.min(maxThreads, workers));
    }

    private void validateCpu(int requestedIntensity, long requestedDurationMs) {
        int maxIntensity = properties.getCpu().getMaxIntensityPercent();
        long maxDuration = properties.getCpu().getMaxDurationMs();
        if (requestedIntensity < 1 || requestedIntensity > maxIntensity) {
            throw new IllegalArgumentException(
                    "intensity must be in [1, " + maxIntensity + "]");
        }
        if (requestedDurationMs < 1 || requestedDurationMs > maxDuration) {
            throw new IllegalArgumentException(
                    "durationMs must be in [1, " + maxDuration + "]");
        }
    }

    private void validateLatency(long requestedDelayMs) {
        long maxDelay = properties.getLatency().getMaxDelayMs();
        if (requestedDelayMs < 0 || requestedDelayMs > maxDelay) {
            throw new IllegalArgumentException("delayMs must be in [0, " + maxDelay + "]");
        }
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw new IllegalStateException("Simulation features are disabled");
        }
    }
}
