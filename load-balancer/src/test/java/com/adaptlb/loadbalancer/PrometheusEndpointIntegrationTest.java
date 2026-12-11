package com.adaptlb.loadbalancer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.adaptlb.loadbalancer.adaptive.AdaptiveDecisionEngine;
import com.adaptlb.loadbalancer.health.BackendHealthRegistry;
import com.sun.net.httpserver.HttpServer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PrometheusEndpointIntegrationTest {

    private static final HttpServer SERVER = startBackend();
    private static final String BACKEND_URL = "http://localhost:" + SERVER.getAddress().getPort();

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private BackendHealthRegistry healthRegistry;

    @Autowired
    private AdaptiveDecisionEngine decisionEngine;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("management.defaults.metrics.export.enabled", () -> "true");
        registry.add("management.metrics.export.prometheus.enabled", () -> "true");
        registry.add("loadbalancer.health-check.enabled", () -> "false");
        registry.add("loadbalancer.metrics.enabled", () -> "false");
        registry.add("loadbalancer.health-check.failure-threshold", () -> "1");
        registry.add("loadbalancer.backends[0]", () -> BACKEND_URL);
        registry.add("loadbalancer.backends[1]", () -> BACKEND_URL);
        registry.add("loadbalancer.backends[2]", () -> BACKEND_URL);
    }

    @AfterAll
    static void stopBackend() {
        SERVER.stop(0);
    }

    @Test
    void exposesCustomMetricsFiltersAutoHttpMetricsAndKeepsJsonAndRoutingIntact() {
        for (int i = 0; i < 2; i++) {
            assertEquals(HttpStatus.OK, restTemplate.getForEntity(url("/api/hello"), String.class).getStatusCode());
        }
        decisionEngine.recalculate();

        String scrape = restTemplate.getForObject(url("/actuator/prometheus"), String.class);
        assertNotNull(scrape);
        assertTrue(scrape.contains("adaptlb_requests_total"));
        assertTrue(scrape.contains("outcome=\"success\"} 2.0"), scrape);
        assertTrue(scrape.contains("adaptlb_request_latency_seconds_bucket"));
        assertTrue(scrape.contains("adaptlb_backend_up{backend=\"" + BACKEND_URL + "\"} 1.0"), scrape);
        assertTrue(scrape.contains("adaptlb_adaptive_score{backend=\"" + BACKEND_URL + "\"}"), scrape);
        assertTrue(scrape.contains("adaptlb_adaptive_dynamic_weight{backend=\"" + BACKEND_URL + "\"}"), scrape);
        assertTrue(scrape.contains("adaptlb_backend_process_cpu"), scrape);
        assertFalse(scrape.contains("http_server_requests_seconds"), scrape);

        String json = restTemplate.getForObject(url("/metrics"), String.class);
        assertNotNull(json);
        assertTrue(json.contains("totalRequests"), json);
        assertTrue(json.contains("adaptiveDecision"), json);

        healthRegistry.recordFailure(BACKEND_URL);
        String down = restTemplate.getForObject(url("/actuator/prometheus"), String.class);
        assertTrue(down.contains("adaptlb_backend_up{backend=\"" + BACKEND_URL + "\"} 0.0"), down);
        assertEquals(HttpStatus.BAD_GATEWAY,
                restTemplate.getForEntity(url("/api/hello"), String.class).getStatusCode());

        healthRegistry.recordSuccess(BACKEND_URL);
        String up = restTemplate.getForObject(url("/actuator/prometheus"), String.class);
        assertTrue(up.contains("adaptlb_backend_up{backend=\"" + BACKEND_URL + "\"} 1.0"), up);
        assertEquals(HttpStatus.OK, restTemplate.getForEntity(url("/api/hello"), String.class).getStatusCode());
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private static HttpServer startBackend() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/api/hello", exchange -> {
                byte[] body = "{\"instance\":\"fake\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to start fake backend", exception);
        }
    }
}
