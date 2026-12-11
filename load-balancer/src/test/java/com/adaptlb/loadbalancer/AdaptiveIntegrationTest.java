package com.adaptlb.loadbalancer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.adaptlb.loadbalancer.adaptive.AdaptiveDecisionEngine;
import com.adaptlb.loadbalancer.adaptive.AdaptiveDecisionSnapshot;
import com.adaptlb.loadbalancer.adaptive.AdaptiveSelectionStrategy;
import com.adaptlb.loadbalancer.health.BackendHealthRegistry;
import com.adaptlb.loadbalancer.health.HealthState;
import com.adaptlb.loadbalancer.metrics.BackendMetricsRegistry;
import com.adaptlb.loadbalancer.metrics.BackendResourceMetrics;
import com.adaptlb.loadbalancer.selection.BackendSelectionStrategy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AdaptiveIntegrationTest {

    private static final HttpServer FAST = startBackend("fast");
    private static final HttpServer SLOW = startBackend("slow");
    private static final String FAST_URL = "http://localhost:" + FAST.getAddress().getPort();
    private static final String SLOW_URL = "http://localhost:" + SLOW.getAddress().getPort();

    @LocalServerPort
    private int loadBalancerPort;

    @Autowired
    private AdaptiveDecisionEngine engine;

    @Autowired
    private BackendMetricsRegistry metricsRegistry;

    @Autowired
    private BackendHealthRegistry healthRegistry;

    @Autowired
    private BackendSelectionStrategy selectionStrategy;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("loadbalancer.strategy", () -> "adaptive");
        registry.add("loadbalancer.backends[0]", () -> FAST_URL);
        registry.add("loadbalancer.backends[1]", () -> SLOW_URL);
        registry.add("loadbalancer.health-check.enabled", () -> "false");
        registry.add("loadbalancer.metrics.enabled", () -> "false");
        registry.add("adaptive.enabled", () -> "true");
        registry.add("adaptive.decision-interval-ms", () -> "60000");
        registry.add("adaptive.weighting.smoothing-factor", () -> "1.0");
        registry.add("adaptive.weighting.maximum-change-percent", () -> "1000");
    }

    @AfterAll
    static void stopBackends() {
        FAST.stop(0);
        SLOW.stop(0);
    }

    @Test
    @Order(1)
    void adaptiveStrategyIsSelectedThroughConfiguration() {
        assertTrue(selectionStrategy instanceof AdaptiveSelectionStrategy);
    }

    @Test
    @Order(2)
    void realMetricSnapshotsInfluenceScoresAndRouting() throws Exception {
        recordMetrics(FAST_URL, 0.0, 0.0, 1, 10, true);
        recordMetrics(SLOW_URL, 1.0, 100.0, 200, 250, false);
        engine.recalculate();
        AdaptiveDecisionSnapshot decision = engine.currentSnapshot();

        assertTrue(decision.scoreFor(FAST_URL).available());
        assertTrue(decision.scoreFor(FAST_URL).performanceScore() > 0.9);
        assertEquals(0.0, decision.scoreFor(SLOW_URL).performanceScore(), 1e-9);
        assertTrue(decision.weightFor(FAST_URL) > decision.weightFor(SLOW_URL));
        assertNotNull(decision.timestamp());

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < 40; i++) {
            String body = get(client, "/api/hello");
            counts.merge(body, 1, Integer::sum);
        }
        assertTrue(counts.getOrDefault("fast", 0) > counts.getOrDefault("slow", 0),
                "Healthy fast backend should receive more traffic: " + counts);

        JsonNode metrics = new ObjectMapper().readTree(get(client, "/metrics"));
        assertTrue(metrics.has(FAST_URL));
        assertTrue(metrics.get(FAST_URL).has("totalRequests"), "existing fields must remain");
        JsonNode fast = metrics.get(FAST_URL).get("adaptiveDecision");
        assertNotNull(fast);
        assertTrue(fast.get("scoreAvailable").asBoolean());
        assertTrue(fast.get("decisionAvailable").asBoolean());
        assertTrue(fast.get("performanceScore").asDouble() > 0.9);
        assertEquals(decision.weightFor(FAST_URL), fast.get("dynamicWeight").asInt());
        assertNotNull(fast.get("cpuScore"));
        assertNotNull(fast.get("memoryScore"));
        assertNotNull(fast.get("latencyScore"));
        assertNotNull(fast.get("errorScore"));
        assertNotNull(fast.get("decisionTimestamp"));
    }

    @Test
    @Order(3)
    void unhealthyBackendIsExcludedAndRecoveryRestoresIt() throws Exception {
        healthRegistry.recordFailure(SLOW_URL);
        healthRegistry.recordFailure(SLOW_URL);
        healthRegistry.recordFailure(SLOW_URL);
        assertEquals(HealthState.DOWN, healthRegistry.getState(SLOW_URL));
        engine.recalculate();

        assertNull(engine.currentSnapshot().weightFor(SLOW_URL));
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        for (int i = 0; i < 10; i++) {
            assertEquals("fast", get(client, "/api/hello"));
        }

        healthRegistry.recordSuccess(SLOW_URL);
        assertEquals(HealthState.UP, healthRegistry.getState(SLOW_URL));
        engine.recalculate();
        assertTrue(engine.currentSnapshot().weightFor(SLOW_URL) > 0);
        engine.recalculate();
    }

    private void recordMetrics(String backend, double cpu, double heapPercent, int requests,
                               long latencyMs, boolean successful) {
        Instant now = Instant.now();
        BackendResourceMetrics resource = new BackendResourceMetrics(backend, "instance", true, null,
                cpu, cpu, 4, 1L, 10L, heapPercent, 1L, -1L, null, now);
        metricsRegistry.recordResourceMetrics(backend, resource);
        for (int i = 0; i < requests; i++) {
            metricsRegistry.completeRequest(backend, successful, Duration.ofMillis(latencyMs).toNanos());
        }
    }

    private String get(HttpClient client, String path) throws Exception {
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder().uri(URI.create("http://localhost:" + loadBalancerPort + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return response.body();
    }

    private static HttpServer startBackend(String name) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/api/hello", exchange -> respond(exchange, name));
            server.createContext("/health", exchange -> respond(exchange, "ok"));
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to start backend " + name, exception);
        }
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}
