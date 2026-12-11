package com.adaptlb.loadbalancer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.adaptlb.loadbalancer.adaptive.AdaptiveDecisionEngine;
import com.adaptlb.loadbalancer.health.BackendHealthRegistry;
import com.adaptlb.loadbalancer.health.HealthState;
import com.adaptlb.loadbalancer.metrics.BackendMetricsRegistry;
import com.adaptlb.loadbalancer.metrics.BackendResourceMetrics;
import com.sun.net.httpserver.HttpServer;

/**
 * Verifies Phase 7 simulation signals are observed by the unchanged Phase 1-6
 * load balancer: simulated unavailability is detected through GET /health,
 * simulated delay is measured by the existing request metrics, and degraded
 * metrics lower adaptive weights once fresh metrics are available.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SimulationCompatibilityIntegrationTest {

    private static final AtomicInteger STATUS_A = new AtomicInteger(200);
    private static final AtomicInteger STATUS_B = new AtomicInteger(200);
    private static final AtomicInteger DELAY_A = new AtomicInteger(0);
    private static final AtomicInteger DELAY_B = new AtomicInteger(0);
    private static final HttpServer SERVER_A = startBackend("A", STATUS_A, DELAY_A);
    private static final HttpServer SERVER_B = startBackend("B", STATUS_B, DELAY_B);
    private static final String URL_A = "http://localhost:" + SERVER_A.getAddress().getPort();
    private static final String URL_B = "http://localhost:" + SERVER_B.getAddress().getPort();

    @LocalServerPort
    private int loadBalancerPort;

    @Autowired
    private BackendHealthRegistry healthRegistry;

    @Autowired
    private BackendMetricsRegistry metricsRegistry;

    @Autowired
    private AdaptiveDecisionEngine decisionEngine;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("loadbalancer.strategy", () -> "round-robin");
        registry.add("loadbalancer.backends[0]", () -> URL_A);
        registry.add("loadbalancer.backends[1]", () -> URL_B);
        registry.add("loadbalancer.health-check.enabled", () -> "true");
        registry.add("loadbalancer.health-check.interval-ms", () -> "100");
        registry.add("loadbalancer.health-check.timeout-ms", () -> "500");
        registry.add("loadbalancer.health-check.failure-threshold", () -> "2");
        registry.add("loadbalancer.metrics.enabled", () -> "false");
        registry.add("adaptive.enabled", () -> "true");
        registry.add("adaptive.decision-interval-ms", () -> "60000");
        registry.add("adaptive.weighting.smoothing-factor", () -> "1.0");
        registry.add("adaptive.weighting.maximum-change-percent", () -> "1000");
    }

    @AfterAll
    static void stopBackends() {
        SERVER_A.stop(0);
        SERVER_B.stop(0);
    }

    @BeforeEach
    void resetBackendSimulation() throws Exception {
        STATUS_A.set(200);
        STATUS_B.set(200);
        DELAY_A.set(0);
        DELAY_B.set(0);
        awaitState(URL_A, HealthState.UP);
        awaitState(URL_B, HealthState.UP);
    }

    @Test
    void simulatedFailureIsDetectedAndRecoveryRejoinsRouting() throws Exception {
        STATUS_B.set(503);
        awaitState(URL_B, HealthState.DOWN);

        List<String> whileDown = sendRequests(6);
        assertFalse(whileDown.contains("B"));
        assertEquals(6, whileDown.size());

        STATUS_B.set(200);
        awaitState(URL_B, HealthState.UP);

        List<String> afterRecovery = sendRequests(6);
        assertTrue(afterRecovery.contains("B"));
    }

    @Test
    void simulatedLatencyIsMeasuredByExistingRequestMetrics() throws Exception {
        double before = metricsRegistry.snapshot(URL_A).averageResponseTimeMs();
        DELAY_A.set(200);
        sendRequests(4);
        var after = metricsRegistry.snapshot(URL_A);

        assertTrue(after.maxResponseTimeMs() >= 180,
                "artificial delay should be visible in measured max latency, was " + after.maxResponseTimeMs());
        assertTrue(after.averageResponseTimeMs() > before,
                "artificial delay should raise measured average latency: " + before + " -> "
                        + after.averageResponseTimeMs());
        assertTrue(metricsRegistry.snapshot(URL_B).maxResponseTimeMs() < 180);

        DELAY_A.set(0);
    }

    @Test
    void degradedFreshMetricsLowerAdaptiveWeight() throws Exception {
        recordMetrics(URL_A, 0.9, 300.0, 10.0);
        recordMetrics(URL_B, 0.1, 10.0, 0.0);
        decisionEngine.recalculate();

        Integer weightA = decisionEngine.currentSnapshot().weightFor(URL_A);
        Integer weightB = decisionEngine.currentSnapshot().weightFor(URL_B);
        assertTrue(weightA != null && weightB != null);
        assertTrue(weightB > weightA, "degraded backend should receive a lower weight: " + weightA + " vs " + weightB);
    }

    private void recordMetrics(String backend, double cpu, double latencyMs, double errorRate) {
        Instant now = Instant.now();
        metricsRegistry.recordResourceMetrics(backend, new BackendResourceMetrics(
                backend, "simulated", true, null, cpu, cpu, 4,
                100L, 1000L, 10.0, 10L, -1L, 10.0, now));
        for (int i = 0; i < 10; i++) {
            boolean successful = i >= (int) (errorRate / 10.0);
            metricsRegistry.completeRequest(backend, successful, Duration.ofMillis((long) latencyMs).toNanos());
        }
    }

    private void awaitState(String backend, HealthState expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline && healthRegistry.getState(backend) != expected) {
            Thread.sleep(25);
        }
        assertEquals(expected, healthRegistry.getState(backend));
    }

    private List<String> sendRequests(int count) throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        List<String> instances = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + loadBalancerPort + "/api/hello"))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            instances.add(response.headers().firstValue("X-Backend").orElse("missing"));
        }
        return instances;
    }

    private static HttpServer startBackend(String name, AtomicInteger status, AtomicInteger delay) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/api/hello", exchange -> {
                int code = status.get();
                if (code == 200) {
                    int wait = delay.get();
                    if (wait > 0) {
                        try {
                            Thread.sleep(wait);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }
                byte[] body = ("{\"instance\":\"" + name + "\"}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("X-Backend", name);
                exchange.sendResponseHeaders(code, body.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(body);
                }
            });
            server.createContext("/health", exchange -> {
                int code = status.get();
                byte[] body = ("{\"status\":\"" + (code == 200 ? "UP" : "DOWN") + "\"}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(code, body.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to start simulated backend " + name, exception);
        }
    }
}
