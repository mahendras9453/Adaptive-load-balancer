package com.adaptlb.loadbalancer;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.sun.net.httpserver.HttpServer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WeightedRoundRobinIntegrationTest {

    private static final HttpServer SERVER_1 = startBackend("server-1", 200);
    private static final HttpServer SERVER_2 = startBackend("server-2", 201);
    private static final HttpServer SERVER_3 = startBackend("server-3", 202);

    @LocalServerPort
    private int loadBalancerPort;

    @DynamicPropertySource
    static void backendProperties(DynamicPropertyRegistry registry) {
        registry.add("loadbalancer.strategy", () -> "weighted-round-robin");
        registry.add("loadbalancer.backends[0]", () -> backendUrl(SERVER_1));
        registry.add("loadbalancer.backends[1]", () -> backendUrl(SERVER_2));
        registry.add("loadbalancer.backends[2]", () -> backendUrl(SERVER_3));
        registry.add("loadbalancer.weights[0]", () -> "3");
        registry.add("loadbalancer.weights[1]", () -> "2");
        registry.add("loadbalancer.weights[2]", () -> "1");
    }

    @AfterAll
    static void stopBackends() {
        SERVER_1.stop(0);
        SERVER_2.stop(0);
        SERVER_3.stop(0);
    }

    @Test
    void distributesRequestsByConfiguredWeightsAndPreservesResponses() throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        Map<String, Integer> counts = new HashMap<>();
        Map<String, Integer> statuses = new HashMap<>();

        for (int i = 0; i < 60; i++) {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + loadBalancerPort + "/api/hello"))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            String instance = response.headers().firstValue("X-Backend").orElse("missing");
            counts.merge(instance, 1, Integer::sum);
            statuses.put(instance, response.statusCode());
            assertTrue(response.body().contains("\"instance\":\"" + instance + "\""),
                    "Body should come from the selected backend but was: " + response.body());
        }

        assertEquals(Map.of("server-1", 30, "server-2", 20, "server-3", 10), counts,
                "Requests should follow the configured 3:2:1 weight ratio");
        assertEquals(Map.of("server-1", 200, "server-2", 201, "server-3", 202), statuses,
                "The selected backend's status code should be preserved");
    }

    private static String backendUrl(HttpServer server) {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private static HttpServer startBackend(String instance, int status) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/api/hello", exchange -> {
                byte[] body = ("{\"instance\":\"" + instance + "\"}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.getResponseHeaders().add("X-Backend", instance);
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
