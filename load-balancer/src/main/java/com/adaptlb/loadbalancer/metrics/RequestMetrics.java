package com.adaptlb.loadbalancer.metrics;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Aggregated request metrics for one backend.
 *
 * <p>Only counters and latency aggregates are kept; individual request records
 * are never stored, so memory use does not grow with traffic. All updates use
 * atomic variables and are safe for concurrent requests.</p>
 */
public class RequestMetrics {

    private final LongSupplier epochMillisClock;
    private final long startedAtMillis;
    private final AtomicLong totalRequests = new AtomicLong();
    private final AtomicLong successfulRequests = new AtomicLong();
    private final AtomicLong failedRequests = new AtomicLong();
    private final AtomicLong activeRequests = new AtomicLong();
    private final AtomicLong totalLatencyNanos = new AtomicLong();
    private final AtomicLong minLatencyNanos = new AtomicLong(Long.MAX_VALUE);
    private final AtomicLong maxLatencyNanos = new AtomicLong();
    private final AtomicLong lastUpdatedMillis = new AtomicLong();

    public RequestMetrics() {
        this(System::currentTimeMillis);
    }

    public RequestMetrics(LongSupplier epochMillisClock) {
        this.epochMillisClock = epochMillisClock;
        this.startedAtMillis = epochMillisClock.getAsLong();
    }

    public void start() {
        activeRequests.incrementAndGet();
        touch();
    }

    public void complete(boolean successful, long latencyNanos) {
        activeRequests.updateAndGet(active -> active > 0 ? active - 1 : 0);
        long latency = Math.max(0L, latencyNanos);

        totalRequests.incrementAndGet();
        if (successful) {
            successfulRequests.incrementAndGet();
        } else {
            failedRequests.incrementAndGet();
        }
        totalLatencyNanos.addAndGet(latency);
        minLatencyNanos.accumulateAndGet(latency, Math::min);
        maxLatencyNanos.accumulateAndGet(latency, Math::max);
        touch();
    }

    public Values snapshot(Instant now, long staleThresholdMs) {
        long total = totalRequests.get();
        long failed = failedRequests.get();
        long updated = lastUpdatedMillis.get();
        double elapsedSeconds = Math.max(1.0, (now.toEpochMilli() - startedAtMillis) / 1000.0);

        boolean stale = updated == 0 || now.toEpochMilli() - updated > staleThresholdMs;
        return new Values(
                total,
                successfulRequests.get(),
                failed,
                activeRequests.get(),
                total == 0 ? 0 : toMillis(totalLatencyNanos.get()) / total,
                total == 0 ? 0 : toMillis(minLatencyNanos.get()),
                toMillis(maxLatencyNanos.get()),
                total / elapsedSeconds,
                total == 0 ? 0 : failed * 100.0 / total,
                updated == 0 ? null : Instant.ofEpochMilli(updated),
                stale);
    }

    private void touch() {
        lastUpdatedMillis.set(epochMillisClock.getAsLong());
    }

    private static double toMillis(long nanos) {
        return nanos / 1_000_000.0;
    }

    public record Values(
            long totalRequests,
            long successfulRequests,
            long failedRequests,
            long activeRequests,
            double averageResponseTimeMs,
            double minResponseTimeMs,
            double maxResponseTimeMs,
            double requestsPerSecond,
            double errorRatePercent,
            Instant lastUpdated,
            boolean stale) {
    }
}
