package com.adaptlb.loadbalancer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.adaptlb.loadbalancer.metrics.BackendMetricsRegistry;
import com.adaptlb.loadbalancer.metrics.BackendMetricsSnapshot;
import com.sun.net.httpserver.HttpServer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LoadBalancerMetricsIntegrationTest {

    private static final HttpServer SERVER_1 = startBackend("server-1", 200);
    private static final HttpServer SERVER_2 = startBackend("server-2", 500);
    private static final String URL_1 = backendUrl(SERVER_1);
    private static final String URL_2 = backendUrl(SERVER_2);
    private static final String URL_3 = "http://localhost:" + findClosedPort();

    @LocalServerPort
    private int loadBalancerPort;

    @Autowired
    private BackendMetricsRegistry metricsRegistry;

    @DynamicPropertySource
    static void backendProperties(DynamicPropertyRegistry registry) {
        registry.add("loadbalancer.health-check.enabled", () -> "false");
        registry.add("loadbalancer.metrics.enabled", () -> "false");
        registry.add("loadbalancer.backends[0]", () -> URL_1);
        registry.add("loadbalancer.backends[1]", () -> URL_2);
        registry.add("loadbalancer.backends[2]", () -> URL_3);
    }

    @AfterAll
    static void stopBackends() {
        SERVER_1.stop(0);
        SERVER_2.stop(0);
    }

    @Test
    void recordsSuccessHttpErrorAndConnectionFailureExactlyOnce() throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        List<Integer> statuses = new ArrayList<>();

        for (int i = 0; i < 6; i++) {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + loadBalancerPort + "/api/hello"))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            statuses.add(response.statusCode());
        }

        assertEquals(List.of(200, 500, 502, 200, 500, 502), statuses,
                "Backend HTTP statuses must be preserved; connection failures become 502");

        BackendMetricsSnapshot healthy = metricsRegistry.snapshot(URL_1);
        assertEquals(2, healthy.totalRequests());
        assertEquals(2, healthy.successfulRequests());
        assertEquals(0, healthy.failedRequests());
        assertEquals(0, healthy.activeRequests());
        assertEquals(0.0, healthy.errorRatePercent());

        BackendMetricsSnapshot httpError = metricsRegistry.snapshot(URL_2);
        assertEquals(2, httpError.totalRequests());
        assertEquals(0, httpError.successfulRequests());
        assertEquals(2, httpError.failedRequests());
        assertEquals(0, httpError.activeRequests());
        assertEquals(100.0, httpError.errorRatePercent());

        BackendMetricsSnapshot unreachable = metricsRegistry.snapshot(URL_3);
        assertEquals(2, unreachable.totalRequests());
        assertEquals(0, unreachable.successfulRequests());
        assertEquals(2, unreachable.failedRequests());
        assertEquals(0, unreachable.activeRequests());
        assertEquals(100.0, unreachable.errorRatePercent());

        for (BackendMetricsSnapshot snapshot : List.of(healthy, httpError, unreachable)) {
            assertTrue(snapshot.averageResponseTimeMs() > 0, "Latency should be measured around forwarding");
            assertTrue(snapshot.minResponseTimeMs() <= snapshot.maxResponseTimeMs());
        }

        HttpRequest metricsRequest = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + loadBalancerPort + "/metrics"))
                .GET()
                .build();
        HttpResponse<String> metricsResponse = client.send(metricsRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, metricsResponse.statusCode());
        assertTrue(metricsResponse.body().contains(URL_1));
        assertTrue(metricsResponse.body().contains("totalRequests"));
    }

    private static String backendUrl(HttpServer server) {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private static int findClosedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not find a free port", exception);
        }
    }

    private static HttpServer startBackend(String instance, int status) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/api/hello", exchange -> {
                byte[] body = ("{\"instance\":\"" + instance + "\"}").getBytes(StandardCharsets.UTF_8);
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
