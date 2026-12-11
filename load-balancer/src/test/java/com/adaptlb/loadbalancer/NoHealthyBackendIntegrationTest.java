package com.adaptlb.loadbalancer;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.adaptlb.loadbalancer.health.BackendHealthRegistry;
import com.adaptlb.loadbalancer.health.HealthCheckScheduler;
import com.sun.net.httpserver.HttpServer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NoHealthyBackendIntegrationTest {

    private static final HttpServer SERVER = startBackend();
    private static final String BACKEND_URL = "http://localhost:" + SERVER.getAddress().getPort();

    @LocalServerPort
    private int loadBalancerPort;

    @Autowired
    private BackendHealthRegistry healthRegistry;

    @Autowired
    private ObjectProvider<HealthCheckScheduler> scheduler;

    @DynamicPropertySource
    static void backendProperties(DynamicPropertyRegistry registry) {
        registry.add("loadbalancer.health-check.enabled", () -> "false");
        registry.add("loadbalancer.health-check.failure-threshold", () -> "1");
        for (int i = 0; i < 3; i++) {
            int index = i;
            registry.add("loadbalancer.backends[" + index + "]", () -> BACKEND_URL);
        }
    }

    @AfterAll
    static void stopBackend() {
        SERVER.stop(0);
    }

    @Test
    void returns502WhenAllBackendsAreUnhealthyAndRecoversWhenOneIsHealthy() throws Exception {
        assertNull(scheduler.getIfAvailable(), "Background scheduler must be disabled when health checking is off");

        healthRegistry.recordFailure(BACKEND_URL);
        HttpResponse<String> unavailable = get();
        assertEquals(502, unavailable.statusCode());
        assertTrue(unavailable.body().contains("Bad Gateway"));

        healthRegistry.recordSuccess(BACKEND_URL);
        HttpResponse<String> recovered = get();
        assertEquals(200, recovered.statusCode());
        assertTrue(recovered.body().contains("\"instance\":\"server-1\""));
    }

    private HttpResponse<String> get() throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + loadBalancerPort + "/api/hello"))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpServer startBackend() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/api/hello", exchange -> {
                byte[] body = "{\"instance\":\"server-1\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("X-Backend", "server-1");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(body);
                }
            });
            server.createContext("/health", exchange -> {
                byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to start test backend", exception);
        }
    }
}
