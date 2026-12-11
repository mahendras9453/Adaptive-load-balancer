package com.adaptlb.loadbalancer.selection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class RoundRobinSelectionStrategyTest {

    private static final List<String> BACKENDS = List.of(
            "http://localhost:8081",
            "http://localhost:8082",
            "http://localhost:8083");

    @Test
    void selectsBackendsInRoundRobinOrder() {
        RoundRobinSelectionStrategy strategy = new RoundRobinSelectionStrategy();

        List<String> selected = IntStream.range(0, 6)
                .mapToObj(ignored -> strategy.select(BACKENDS))
                .toList();

        assertEquals(List.of(
                "http://localhost:8081",
                "http://localhost:8082",
                "http://localhost:8083",
                "http://localhost:8081",
                "http://localhost:8082",
                "http://localhost:8083"), selected);
    }

    @Test
    void selectionIsSafeForConcurrentRequests() throws InterruptedException {
        RoundRobinSelectionStrategy strategy = new RoundRobinSelectionStrategy();
        Map<String, AtomicInteger> counts = new ConcurrentHashMap<>();
        int threads = 9;
        int selectionsPerThread = 100;

        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                try {
                    start.await();
                    for (int j = 0; j < selectionsPerThread; j++) {
                        String backend = strategy.select(BACKENDS);
                        counts.computeIfAbsent(backend, ignored -> new AtomicInteger()).incrementAndGet();
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }

        start.countDown();
        boolean finished = done.await(10, TimeUnit.SECONDS);
        executor.shutdownNow();

        assertEquals(true, finished, "Concurrent selections should finish in time");
        int expectedPerBackend = (threads * selectionsPerThread) / BACKENDS.size();
        BACKENDS.forEach(backend ->
                assertEquals(expectedPerBackend, counts.get(backend).get(),
                        "Each backend should receive an equal share"));
    }

    @Test
    void rejectsEmptyBackendList() {
        RoundRobinSelectionStrategy strategy = new RoundRobinSelectionStrategy();
        assertThrows(IllegalStateException.class, () -> strategy.select(List.of()));
    }
}
