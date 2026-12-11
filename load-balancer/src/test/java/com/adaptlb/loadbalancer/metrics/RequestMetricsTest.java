package com.adaptlb.loadbalancer.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.metrics.RequestMetrics.Values;

class RequestMetricsTest {

    private static final long THRESHOLD_MS = 60_000;

    private static Instant now(AtomicLong clock) {
        return Instant.ofEpochMilli(clock.get());
    }

    @Test
    void countsSuccessfulRequestAndLatency() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        RequestMetrics metrics = new RequestMetrics(clock::get);

        metrics.start();
        metrics.complete(true, 5_000_000L);

        Values values = metrics.snapshot(now(clock), THRESHOLD_MS);
        assertEquals(1, values.totalRequests());
        assertEquals(1, values.successfulRequests());
        assertEquals(0, values.failedRequests());
        assertEquals(0, values.activeRequests());
        assertEquals(5.0, values.averageResponseTimeMs());
        assertEquals(5.0, values.minResponseTimeMs());
        assertEquals(5.0, values.maxResponseTimeMs());
        assertEquals(0.0, values.errorRatePercent());
        assertTrue(values.requestsPerSecond() > 0);
    }

    @Test
    void countsFailedRequestExactlyOnce() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        RequestMetrics metrics = new RequestMetrics(clock::get);

        metrics.start();
        metrics.complete(false, 2_000_000L);

        Values values = metrics.snapshot(now(clock), THRESHOLD_MS);
        assertEquals(1, values.totalRequests());
        assertEquals(0, values.successfulRequests());
        assertEquals(1, values.failedRequests());
        assertEquals(100.0, values.errorRatePercent());
    }

    @Test
    void activeRequestsNeverGoNegative() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        RequestMetrics metrics = new RequestMetrics(clock::get);

        metrics.start();
        metrics.start();
        metrics.complete(true, 1_000_000L);
        metrics.complete(true, 1_000_000L);
        metrics.complete(true, 1_000_000L);

        assertEquals(0, metrics.snapshot(now(clock), THRESHOLD_MS).activeRequests());
        assertEquals(3, metrics.snapshot(now(clock), THRESHOLD_MS).totalRequests());
    }

    @Test
    void computesAverageMinimumAndMaximumLatency() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        RequestMetrics metrics = new RequestMetrics(clock::get);

        metrics.start();
        metrics.complete(true, 2_000_000L);
        metrics.start();
        metrics.complete(true, 4_000_000L);
        metrics.start();
        metrics.complete(true, 6_000_000L);

        Values values = metrics.snapshot(now(clock), THRESHOLD_MS);
        assertEquals(4.0, values.averageResponseTimeMs());
        assertEquals(2.0, values.minResponseTimeMs());
        assertEquals(6.0, values.maxResponseTimeMs());
    }

    @Test
    void calculatesRequestsPerSecondOverElapsedTime() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        RequestMetrics metrics = new RequestMetrics(clock::get);

        for (int i = 0; i < 4; i++) {
            metrics.start();
            metrics.complete(true, 1_000_000L);
        }
        clock.addAndGet(2_000L);

        assertEquals(2.0, metrics.snapshot(now(clock), THRESHOLD_MS).requestsPerSecond());
    }

    @Test
    void reportsStaleWhenNoRequestWasRecordedRecently() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        RequestMetrics metrics = new RequestMetrics(clock::get);

        metrics.start();
        metrics.complete(true, 1_000_000L);
        clock.addAndGet(61_000L);

        assertTrue(metrics.snapshot(now(clock), THRESHOLD_MS).stale());
    }

    @Test
    void concurrentUpdatesAreCountedOnceEach() throws InterruptedException {
        AtomicLong clock = new AtomicLong(1_000_000L);
        RequestMetrics metrics = new RequestMetrics(clock::get);
        AtomicReference<Throwable> error = new AtomicReference<>();
        int threads = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                try {
                    start.await();
                    for (int j = 0; j < 100; j++) {
                        metrics.start();
                        metrics.complete(true, 1_000_000L);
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

        assertTrue(finished);
        assertEquals(null, error.get());
        Values values = metrics.snapshot(now(clock), THRESHOLD_MS);
        assertEquals(800, values.totalRequests());
        assertEquals(800, values.successfulRequests());
        assertEquals(0, values.failedRequests());
        assertEquals(0, values.activeRequests());
    }
}
