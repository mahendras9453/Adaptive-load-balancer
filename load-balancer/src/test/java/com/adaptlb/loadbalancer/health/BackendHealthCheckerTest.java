package com.adaptlb.loadbalancer.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;
import com.sun.net.httpserver.HttpServer;

class BackendHealthCheckerTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static LoadBalancerProperties properties(List<String> backends, int threshold, long timeoutMs) {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        properties.setBackends(backends);
        properties.setHealthCheckFailureThreshold(threshold);
        properties.setHealthCheckTimeoutMs(timeoutMs);
        return properties;
    }

    private static RestClient clientWithTimeout(long timeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        return RestClient.builder().requestFactory(factory).build();
    }

    private String startHealthServer(AtomicInteger status, long delayMs) throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/health", exchange -> {
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), body.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        return "http://localhost:" + server.getAddress().getPort();
    }

    @Test
    void successfulHealthCheckKeepsBackendUp() throws Exception {
        String url = startHealthServer(new AtomicInteger(200), 0);
        LoadBalancerProperties properties = properties(List.of(url), 1, 500);
        BackendHealthRegistry registry = new BackendHealthRegistry(properties);
        BackendHealthChecker checker = new BackendHealthChecker(registry, properties, clientWithTimeout(500));

        checker.checkBackend(url);

        assertEquals(HealthState.UP, registry.getState(url));
        assertEquals(0, registry.getConsecutiveFailures(url));
    }

    @Test
    void unsuccessfulHealthResponseMarksBackendDown() throws Exception {
        String url = startHealthServer(new AtomicInteger(503), 0);
        LoadBalancerProperties properties = properties(List.of(url), 1, 500);
        BackendHealthRegistry registry = new BackendHealthRegistry(properties);
        BackendHealthChecker checker = new BackendHealthChecker(registry, properties, clientWithTimeout(500));

        checker.checkBackend(url);

        assertEquals(HealthState.DOWN, registry.getState(url));
    }

    @Test
    void connectionFailureMarksBackendDownWithoutThrowing() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        String url = "http://localhost:" + closedPort;
        LoadBalancerProperties properties = properties(List.of(url), 1, 200);
        BackendHealthRegistry registry = new BackendHealthRegistry(properties);
        BackendHealthChecker checker = new BackendHealthChecker(registry, properties, clientWithTimeout(200));

        assertDoesNotThrow(() -> checker.checkBackend(url));
        assertEquals(HealthState.DOWN, registry.getState(url));
    }

    @Test
    void healthCheckTimeoutIsHandledSafely() throws Exception {
        String url = startHealthServer(new AtomicInteger(200), 600);
        LoadBalancerProperties properties = properties(List.of(url), 1, 100);
        BackendHealthRegistry registry = new BackendHealthRegistry(properties);
        BackendHealthChecker checker = new BackendHealthChecker(registry, properties, clientWithTimeout(100));

        assertDoesNotThrow(() -> checker.checkBackend(url));
        assertEquals(HealthState.DOWN, registry.getState(url));
    }

    @Test
    void checkAllChecksEveryConfiguredBackend() throws Exception {
        String url = startHealthServer(new AtomicInteger(200), 0);
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        String unreachable = "http://localhost:" + closedPort;
        LoadBalancerProperties properties = properties(List.of(url, unreachable), 1, 200);
        BackendHealthRegistry registry = new BackendHealthRegistry(properties);
        BackendHealthChecker checker = new BackendHealthChecker(registry, properties, clientWithTimeout(200));

        checker.checkAll();

        assertEquals(HealthState.UP, registry.getState(url));
        assertEquals(HealthState.DOWN, registry.getState(unreachable));
    }
}
