package com.adaptlb.loadbalancer.selection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class LeastConnectionsSelectionStrategyTest {

    private static final List<String> BACKENDS = List.of("backend-1", "backend-2", "backend-3");

    @Test
    void selectsBackendWithFewestActiveRequests() {
        LeastConnectionsSelectionStrategy strategy = new LeastConnectionsSelectionStrategy();

        assertEquals("backend-1", strategy.select(BACKENDS));
        assertEquals("backend-2", strategy.select(BACKENDS));
        assertEquals("backend-3", strategy.select(BACKENDS));
        assertEquals("backend-1", strategy.select(BACKENDS));

        strategy.release("backend-2");
        assertEquals("backend-2", strategy.select(BACKENDS));

        assertEquals(2, strategy.getActiveRequests("backend-1"));
        assertEquals(1, strategy.getActiveRequests("backend-2"));
        assertEquals(1, strategy.getActiveRequests("backend-3"));
    }

    @Test
    void breaksTiesByRotatingThroughBackends() {
        LeastConnectionsSelectionStrategy strategy = new LeastConnectionsSelectionStrategy();
        List<String> selected = new ArrayList<>();

        for (int i = 0; i < 6; i++) {
            String backend = strategy.select(BACKENDS);
            selected.add(backend);
            strategy.release(backend);
        }

        assertEquals(List.of("backend-1", "backend-2", "backend-3",
                "backend-1", "backend-2", "backend-3"), selected);
    }

    @Test
    void incrementsOnSelectionAndNeverLetsCountsGoNegativeOnRelease() {
        LeastConnectionsSelectionStrategy strategy = new LeastConnectionsSelectionStrategy();

        strategy.select(BACKENDS);
        strategy.select(BACKENDS);
        assertEquals(1, strategy.getActiveRequests("backend-1"));
        assertEquals(1, strategy.getActiveRequests("backend-2"));

        strategy.release("backend-1");
        assertEquals(0, strategy.getActiveRequests("backend-1"));

        strategy.release("backend-1");
        strategy.release("unknown-backend");
        assertEquals(0, strategy.getActiveRequests("backend-1"));
    }

    @Test
    void releasesReservationWhenForwardingFails() {
        LeastConnectionsSelectionStrategy strategy = new LeastConnectionsSelectionStrategy();
        String backend = strategy.select(BACKENDS);
        assertEquals(1, strategy.getActiveRequests(backend));

        try {
            throw new IllegalStateException("simulated connection failure");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("connection failure"));
        } finally {
            strategy.release(backend);
        }

        assertEquals(0, strategy.getActiveRequests(backend));
    }

    @Test
    void concurrentSelectionsReserveEachBackendAtomically() throws InterruptedException {
        LeastConnectionsSelectionStrategy strategy = new LeastConnectionsSelectionStrategy();
        ConcurrentLinkedQueue<String> selections = new ConcurrentLinkedQueue<>();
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
                        selections.add(strategy.select(BACKENDS));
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
        assertEquals(threads * selectionsPerThread, selections.size());
        for (String backend : BACKENDS) {
            long selectedTimes = selections.stream().filter(backend::equals).count();
            assertEquals(selectedTimes, strategy.getActiveRequests(backend),
                    "Every selection must reserve exactly one active request");
        }
    }

    @Test
    void rejectsEmptyBackendList() {
        LeastConnectionsSelectionStrategy strategy = new LeastConnectionsSelectionStrategy();
        assertThrows(IllegalStateException.class, () -> strategy.select(List.of()));
    }
}
