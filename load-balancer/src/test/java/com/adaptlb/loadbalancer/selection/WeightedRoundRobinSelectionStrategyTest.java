package com.adaptlb.loadbalancer.selection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.config.BackendDescriptor;

class WeightedRoundRobinSelectionStrategyTest {

    private static final List<String> BACKENDS = List.of("backend-1", "backend-2", "backend-3");
    private static final List<BackendDescriptor> DESCRIPTORS = List.of(
            new BackendDescriptor("backend-1", 3),
            new BackendDescriptor("backend-2", 2),
            new BackendDescriptor("backend-3", 1));

    @Test
    void distributesRequestsAccordingToConfiguredWeights() {
        WeightedRoundRobinSelectionStrategy strategy = new WeightedRoundRobinSelectionStrategy(DESCRIPTORS);
        Map<String, Integer> counts = new HashMap<>();

        for (int i = 0; i < 600; i++) {
            counts.merge(strategy.select(BACKENDS), 1, Integer::sum);
        }

        assertEquals(Map.of("backend-1", 300, "backend-2", 200, "backend-3", 100), counts);
    }

    @Test
    void producesSmoothSequenceWithoutWeightBursts() {
        WeightedRoundRobinSelectionStrategy strategy = new WeightedRoundRobinSelectionStrategy(DESCRIPTORS);

        List<String> selected = IntStream.range(0, 6)
                .mapToObj(ignored -> strategy.select(BACKENDS))
                .toList();

        assertEquals(List.of("backend-1", "backend-2", "backend-1", "backend-3", "backend-2", "backend-1"),
                selected);
    }

    @Test
    void defaultsToWeightOneForBackendWithoutConfiguredWeight() {
        WeightedRoundRobinSelectionStrategy strategy = new WeightedRoundRobinSelectionStrategy(
                List.of(new BackendDescriptor("backend-1", 3), new BackendDescriptor("backend-2", 2)));
        Map<String, Integer> counts = new HashMap<>();

        for (int i = 0; i < 600; i++) {
            counts.merge(strategy.select(BACKENDS), 1, Integer::sum);
        }

        assertEquals(Map.of("backend-1", 300, "backend-2", 200, "backend-3", 100), counts);
    }

    @Test
    void rejectsZeroAndNegativeWeights() {
        IllegalArgumentException zero = assertThrows(IllegalArgumentException.class,
                () -> new BackendDescriptor("backend-1", 0));
        IllegalArgumentException negative = assertThrows(IllegalArgumentException.class,
                () -> new BackendDescriptor("backend-1", -2));

        assertTrue(zero.getMessage().contains("positive integer"));
        assertTrue(negative.getMessage().contains("positive integer"));
    }

    @Test
    void rejectsEmptyBackendList() {
        WeightedRoundRobinSelectionStrategy strategy = new WeightedRoundRobinSelectionStrategy(DESCRIPTORS);
        assertThrows(IllegalStateException.class, () -> strategy.select(List.of()));
    }

    @Test
    void selectionIsSafeForConcurrentRequests() throws InterruptedException {
        WeightedRoundRobinSelectionStrategy strategy = new WeightedRoundRobinSelectionStrategy(DESCRIPTORS);
        Map<String, Integer> counts = new ConcurrentHashMap<>();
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
                        counts.merge(strategy.select(BACKENDS), 1, Integer::sum);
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

        assertTrue(finished, "Concurrent selections should finish in time");
        assertEquals(Map.of("backend-1", 450, "backend-2", 300, "backend-3", 150), counts);
    }
}
