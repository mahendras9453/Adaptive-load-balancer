package com.adaptlb.loadbalancer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.adaptlb.loadbalancer.selection.LeastConnectionsSelectionStrategy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LeastConnectionsFailureIntegrationTest {

    private static final String CLOSED_BACKEND = "http://localhost:" + findClosedPort();

    @LocalServerPort
    private int loadBalancerPort;

    @Autowired
    private LeastConnectionsSelectionStrategy selectionStrategy;

    @DynamicPropertySource
    static void backendProperties(DynamicPropertyRegistry registry) {
        registry.add("loadbalancer.strategy", () -> "least-connections");
        for (int i = 0; i < 3; i++) {
            int index = i;
            registry.add("loadbalancer.backends[" + index + "]", () -> CLOSED_BACKEND);
        }
    }

    @Test
    void releasesActiveRequestWhenBackendConnectionFails() throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + loadBalancerPort + "/api/hello"))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(502, response.statusCode(), "An unreachable backend should produce HTTP 502");
        assertTrue(response.body().contains("Bad Gateway"),
                "The error response should clearly identify a bad gateway but was: " + response.body());
        assertEquals(0, selectionStrategy.getActiveRequests(CLOSED_BACKEND),
                "A failed forwarding must not leak an active request");
    }

    private static int findClosedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not find a free port for the failure test", exception);
        }
    }
}
