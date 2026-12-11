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
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.adaptlb.loadbalancer.selection.LeastConnectionsSelectionStrategy;
import com.sun.net.httpserver.HttpServer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LeastConnectionsIntegrationTest {

    private static final HttpServer SERVER_1 = startBackend("server-1", 200);
    private static final HttpServer SERVER_2 = startBackend("server-2", 201);
    private static final HttpServer SERVER_3 = startBackend("server-3", 202);

    @LocalServerPort
    private int loadBalancerPort;

    @Autowired
    private LeastConnectionsSelectionStrategy selectionStrategy;

    @DynamicPropertySource
    static void backendProperties(DynamicPropertyRegistry registry) {
        registry.add("loadbalancer.strategy", () -> "least-connections");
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
    void selectsLeastBusyBackendAndReleasesActiveRequestsAfterForwarding() throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        List<String> instances = new ArrayList<>();
        List<Integer> statuses = new ArrayList<>();

        for (int i = 0; i < 6; i++) {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + loadBalancerPort + "/api/hello"))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            String instance = response.headers().firstValue("X-Backend").orElse("missing");
            instances.add(instance);
            statuses.add(response.statusCode());
            assertTrue(response.body().contains("\"instance\":\"" + instance + "\""),
                    "Body should come from the selected backend but was: " + response.body());
        }

        assertEquals(List.of("server-1", "server-2", "server-3", "server-1", "server-2", "server-3"),
                instances, "Equal active counts should be broken by rotating tie-breaking");
        assertEquals(List.of(200, 201, 202, 200, 201, 202), statuses,
                "The selected backend's status code should be preserved");
        assertEquals(0, selectionStrategy.getActiveRequests(backendUrl(SERVER_1)));
        assertEquals(0, selectionStrategy.getActiveRequests(backendUrl(SERVER_2)));
        assertEquals(0, selectionStrategy.getActiveRequests(backendUrl(SERVER_3)));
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
