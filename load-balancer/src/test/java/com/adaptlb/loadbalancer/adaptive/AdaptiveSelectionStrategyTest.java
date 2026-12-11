package com.adaptlb.loadbalancer.adaptive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.adaptlb.loadbalancer.config.AdaptiveProperties.ScoringProperties;
import com.adaptlb.loadbalancer.config.AdaptiveProperties.WeightingProperties;
import com.adaptlb.loadbalancer.config.BackendDescriptor;
import com.adaptlb.loadbalancer.config.LoadBalancerProperties;
import com.adaptlb.loadbalancer.health.BackendHealthRegistry;
import com.adaptlb.loadbalancer.metrics.BackendMetricsRegistry;
import com.adaptlb.loadbalancer.selection.LeastConnectionsSelectionStrategy;
import com.adaptlb.loadbalancer.selection.RoundRobinSelectionStrategy;
import com.adaptlb.loadbalancer.selection.WeightedRoundRobinSelectionStrategy;

class AdaptiveSelectionStrategyTest {

    private static final String FIRST = "http://first";
    private static final String SECOND = "http://second";
    private static final String THIRD = "http://third";
    private static final List<String> ALL = List.of(FIRST, SECOND, THIRD);

    @Test
    void distributesSelectionsAccordingToDynamicWeights() {
        AdaptiveSelectionStrategy strategy = strategyWithWeights(Map.of(FIRST, 3, SECOND, 1));
        List<String> backends = List.of(FIRST, SECOND);
        Map<String, Integer> counts = new ConcurrentHashMap<>();

        for (int i = 0; i < 400; i++) {
            counts.merge(strategy.select(backends), 1, Integer::sum);
        }

        assertEquals(300, counts.get(FIRST));
        assertEquals(100, counts.get(SECOND));
        assertEquals(Map.of(FIRST, 3, SECOND, 1), strategy.currentWeights());
    }

    @Test
    void selectsOnlyFromTheHealthyListSuppliedByTheService() {
        AdaptiveSelectionStrategy strategy = strategyWithWeights(Map.of(FIRST, 1, SECOND, 9));
        List<String> healthy = List.of(FIRST);

        for (int i = 0; i < 50; i++) {
            assertEquals(FIRST, strategy.select(healthy));
        }
    }

    @Test
    void rejectsEmptyBackendList() {
        AdaptiveSelectionStrategy strategy = strategyWithWeights(Map.of(FIRST, 1));
        assertThrows(IllegalStateException.class, () -> strategy.select(List.of()));
        assertThrows(IllegalStateException.class, () -> strategy.select(null));
    }

    @Test
    void usesDefaultWeightWhenNoDecisionExists() {
        AdaptiveSelectionStrategy strategy = strategyWithWeights(Map.of());
        Map<String, Integer> counts = new ConcurrentHashMap<>();
        for (int i = 0; i < 100; i++) {
            counts.merge(strategy.select(List.of(FIRST, SECOND)), 1, Integer::sum);
        }
        assertEquals(50, counts.get(FIRST));
        assertEquals(50, counts.get(SECOND));
    }

    @Test
    void followsWeightChangesPublishedByTheEngine() {
        AtomicReference<Map<String, Integer>> weights =
                new AtomicReference<>(Map.of(FIRST, 3, SECOND, 1));
        AdaptiveSelectionStrategy strategy = strategyWithWeights(weights);
        List<String> backends = List.of(FIRST, SECOND);
        for (int i = 0; i < 100; i++) {
            strategy.select(backends);
        }

        weights.set(Map.of(FIRST, 1, SECOND, 3));
        Map<String, Integer> counts = new ConcurrentHashMap<>();
        for (int i = 0; i < 400; i++) {
            counts.merge(strategy.select(backends), 1, Integer::sum);
        }
        assertEquals(100, counts.get(FIRST));
        assertEquals(300, counts.get(SECOND));
    }

    @Test
    void handlesChangingBackendLists() {
        AdaptiveSelectionStrategy strategy = strategyWithWeights(Map.of(FIRST, 1, SECOND, 1, THIRD, 1));

        assertTrue(List.of(FIRST, SECOND).contains(strategy.select(List.of(FIRST, SECOND))));
        for (int i = 0; i < 50; i++) {
            String selected = strategy.select(List.of(SECOND, THIRD));
            assertTrue(List.of(SECOND, THIRD).contains(selected));
            assertFalse(FIRST.equals(selected));
        }
        for (int i = 0; i < 50; i++) {
            String selected = strategy.select(List.of(FIRST, THIRD));
            assertTrue(List.of(FIRST, THIRD).contains(selected));
        }
    }

    @Test
    void remainsThreadSafeUnderConcurrentSelection() throws Exception {
        AdaptiveSelectionStrategy strategy = strategyWithWeights(Map.of(FIRST, 3, SECOND, 1));
        int threads = 8;
        int iterations = 500;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        Map<String, Integer> counts = new ConcurrentHashMap<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();

        for (int t = 0; t < threads; t++) {
            executor.submit(() -> {
                try {
                    start.await();
                    for (int i = 0; i < iterations; i++) {
                        counts.merge(strategy.select(List.of(FIRST, SECOND)), 1, Integer::sum);
                    }
                } catch (Throwable error) {
                    failure.compareAndSet(null, error);
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS));
        executor.shutdownNow();

        assertNull(failure.get());
        assertEquals(threads * iterations * 3 / 4, counts.get(FIRST));
        assertEquals(threads * iterations / 4, counts.get(SECOND));
    }

    @Test
    void doesNotChangeBehaviourOfExistingStrategies() {
        RoundRobinSelectionStrategy roundRobin = new RoundRobinSelectionStrategy();
        assertEquals(List.of(FIRST, SECOND, THIRD),
                List.of(roundRobin.select(ALL), roundRobin.select(ALL), roundRobin.select(ALL)));

        WeightedRoundRobinSelectionStrategy weighted = new WeightedRoundRobinSelectionStrategy(
                List.of(new BackendDescriptor(FIRST, 3), new BackendDescriptor(SECOND, 1)));
        assertEquals(List.of(FIRST, FIRST, SECOND, FIRST),
                List.of(weighted.select(List.of(FIRST, SECOND)), weighted.select(List.of(FIRST, SECOND)),
                        weighted.select(List.of(FIRST, SECOND)), weighted.select(List.of(FIRST, SECOND))));

        LeastConnectionsSelectionStrategy least = new LeastConnectionsSelectionStrategy();
        assertEquals(FIRST, least.select(List.of(FIRST, SECOND)));
        assertEquals(1, least.getActiveRequests(FIRST));
        least.release(FIRST);
        assertEquals(0, least.getActiveRequests(FIRST));
    }

    private static AdaptiveSelectionStrategy strategyWithWeights(Map<String, Integer> weights) {
        return strategyWithWeights(new AtomicReference<>(weights));
    }

    private static AdaptiveSelectionStrategy strategyWithWeights(AtomicReference<Map<String, Integer>> weights) {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setBackends(ALL);
        AdaptiveDecisionEngine engine = new AdaptiveDecisionEngine(properties,
                new BackendMetricsRegistry(properties), new BackendHealthRegistry(properties),
                new BackendPerformanceScorer(new ScoringProperties(), 60000),
                new DynamicWeightCalculator(new WeightingProperties())) {
            @Override
            public AdaptiveDecisionSnapshot currentSnapshot() {
                return new AdaptiveDecisionSnapshot(Instant.now(), Map.of(), weights.get());
            }
        };
        return new AdaptiveSelectionStrategy(engine);
    }
}
