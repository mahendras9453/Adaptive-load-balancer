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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LoadBalancerFailureIntegrationTest {

    private static final int CLOSED_PORT = findClosedPort();

    @LocalServerPort
    private int loadBalancerPort;

    @DynamicPropertySource
    static void backendProperties(DynamicPropertyRegistry registry) {
        for (int i = 0; i < 3; i++) {
            int index = i;
            registry.add("loadbalancer.backends[" + index + "]", () -> "http://localhost:" + CLOSED_PORT);
        }
    }

    @Test
    void returnsBadGatewayWhenSelectedBackendIsUnreachable() throws Exception {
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
    }

    private static int findClosedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not find a free port for the failure test", exception);
        }
    }
}
