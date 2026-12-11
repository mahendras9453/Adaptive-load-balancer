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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.adaptlb.loadbalancer.health.BackendHealthChecker;
import com.adaptlb.loadbalancer.health.BackendHealthRegistry;
import com.adaptlb.loadbalancer.health.HealthState;
import com.adaptlb.loadbalancer.selection.LeastConnectionsSelectionStrategy;
import com.sun.net.httpserver.HttpServer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LeastConnectionsHealthRecoveryIntegrationTest {

    private static final AtomicInteger STATUS_2 = new AtomicInteger(503);
    private static final HttpServer SERVER_1 = startBackend("server-1", new AtomicInteger(200));
    private static final HttpServer SERVER_2 = startBackend("server-2", STATUS_2);
    private static final HttpServer SERVER_3 = startBackend("server-3", new AtomicInteger(200));

    @LocalServerPort
    private int loadBalancerPort;

    @Autowired
    private BackendHealthRegistry healthRegistry;

    @Autowired
    private BackendHealthChecker healthChecker;

    @Autowired
    private LeastConnectionsSelectionStrategy selectionStrategy;

    @DynamicPropertySource
    static void backendProperties(DynamicPropertyRegistry registry) {
        registry.add("loadbalancer.strategy", () -> "least-connections");
        registry.add("loadbalancer.health-check.enabled", () -> "false");
        registry.add("loadbalancer.health-check.failure-threshold", () -> "1");
        registry.add("loadbalancer.backends[0]", () -> backendUrl(SERVER_1));
        registry.add("loadbalancer.backends[1]", () -> backendUrl(SERVER_2));
        registry.add("loadbalancer.backends[2]", () -> backendUrl(SERVER_3));
    }

    @AfterAll
    static void stopBackends() {
        SERVER_1.stop(0);
        SERVER_2.stop(0);
        SERVER_3.stop(0);
    }

    @Test
    void leastConnectionsExcludesThenReincludesRecoveredBackend() throws Exception {
        String url2 = backendUrl(SERVER_2);
        healthChecker.checkBackend(url2);
        assertEquals(HealthState.DOWN, healthRegistry.getState(url2));

        List<String> whileDown = sendRequests(12);
        assertFalse(whileDown.contains("server-2"));
        assertEquals(0, selectionStrategy.getActiveRequests(url2));

        STATUS_2.set(200);
        healthChecker.checkBackend(url2);
        assertEquals(HealthState.UP, healthRegistry.getState(url2));

        List<String> afterRecovery = sendRequests(12);
        assertTrue(afterRecovery.contains("server-2"));
        assertEquals(0, selectionStrategy.getActiveRequests(url2));
    }

    private List<String> sendRequests(int count) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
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

    private static String backendUrl(HttpServer server) {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private static HttpServer startBackend(String instance, AtomicInteger healthStatus) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/api/hello", exchange -> {
                byte[] body = ("{\"instance\":\"" + instance + "\"}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("X-Backend", instance);
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(body);
                }
            });
            server.createContext("/health", exchange -> {
                int status = healthStatus.get();
                byte[] body = ("{\"status\":\"" + (status == 200 ? "UP" : "DOWN") + "\"}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, body.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to start test backend " + instance, exception);
        }
    }
}
