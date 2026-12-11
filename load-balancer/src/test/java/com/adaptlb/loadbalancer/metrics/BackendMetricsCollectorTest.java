package com.adaptlb.loadbalancer.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;
import com.sun.net.httpserver.HttpServer;

class BackendMetricsCollectorTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static BackendMetricsCollector collector(BackendMetricsRegistry registry) {
        LoadBalancerProperties properties = new LoadBalancerProperties();
        return new BackendMetricsCollector(registry, properties, RestClient.builder().build());
    }

    private String startMetricsServer(String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/metrics", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        return "http://localhost:" + server.getAddress().getPort();
    }

    @Test
    void collectsCpuAndJvmMemoryMetricsFromBackend() throws Exception {
        String url = startMetricsServer("""
                {"instanceId":"server-1","port":8081,"timestamp":"2026-01-01T00:00:00Z",
                 "cpu":{"processCpuLoad":0.25,"systemCpuLoad":0.5,"availableProcessors":8},
                 "memory":{"jvmHeapUsedBytes":100,"jvmHeapMaxBytes":200,"jvmHeapUtilizationPercent":50.0,
                           "jvmNonHeapUsedBytes":40,"jvmNonHeapMaxBytes":-1,"jvmNonHeapUtilizationPercent":null}}
                """);
        BackendMetricsRegistry registry = new BackendMetricsRegistry(new LoadBalancerProperties());

        collector(registry).collect(url);

        BackendResourceMetrics metrics = registry.snapshot(url).resourceMetrics();
        assertNotNull(metrics);
        assertTrue(metrics.available());
        assertEquals("server-1", metrics.instanceId());
        assertEquals(0.25, metrics.processCpuLoad());
        assertEquals(0.5, metrics.systemCpuLoad());
        assertEquals(8, metrics.availableProcessors());
        assertEquals(100L, metrics.jvmHeapUsedBytes());
        assertEquals(200L, metrics.jvmHeapMaxBytes());
        assertEquals(50.0, metrics.jvmHeapUtilizationPercent());
        assertEquals(40L, metrics.jvmNonHeapUsedBytes());
        assertEquals(-1L, metrics.jvmNonHeapMaxBytes());
        assertNull(metrics.jvmNonHeapUtilizationPercent());
        assertNotNull(metrics.collectedAt());
    }

    @Test
    void connectionFailureIsRecordedAsUnavailableWithoutThrowing() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        String url = "http://localhost:" + closedPort;
        BackendMetricsRegistry registry = new BackendMetricsRegistry(new LoadBalancerProperties());

        collector(registry).collect(url);

        BackendMetricsSnapshot snapshot = registry.snapshot(url);
        assertFalse(snapshot.metricsAvailable());
        assertNotNull(snapshot.resourceMetrics().error());
        assertNotNull(snapshot.lastUpdated());
    }

    @Test
    void malformedResponseIsRecordedAsUnavailable() throws Exception {
        String url = startMetricsServer("not-json");
        BackendMetricsRegistry registry = new BackendMetricsRegistry(new LoadBalancerProperties());

        collector(registry).collect(url);

        assertFalse(registry.snapshot(url).metricsAvailable());
    }
}
