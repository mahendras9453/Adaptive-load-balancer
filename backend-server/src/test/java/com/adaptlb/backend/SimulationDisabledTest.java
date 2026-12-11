package com.adaptlb.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "simulation.enabled=false")
class SimulationDisabledTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void simulationEndpointsAreAbsentWhenDisabled() {
        String base = "http://localhost:" + port;
        assertEquals(HttpStatus.NOT_FOUND,
                restTemplate.getForEntity(base + "/simulation/status", String.class).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND,
                restTemplate.exchange(base + "/simulation/reset", HttpMethod.POST,
                        HttpEntity.EMPTY, String.class).getStatusCode());
    }

    @Test
    void productionEndpointsBehaveExactlyAsBeforeWhenDisabled() throws Exception {
        String base = "http://localhost:" + port;
        JsonNode hello = objectMapper.readTree(restTemplate.getForEntity(base + "/api/hello", String.class).getBody());
        assertEquals("Hello from backend instance", hello.get("message").asText());

        JsonNode health = objectMapper.readTree(restTemplate.getForEntity(base + "/health", String.class).getBody());
        assertEquals("UP", health.get("status").asText());
        assertEquals(HttpStatus.OK, restTemplate.getForEntity(base + "/health", String.class).getStatusCode());

        JsonNode metrics = objectMapper.readTree(restTemplate.getForEntity(base + "/metrics", String.class).getBody());
        assertEquals("default", metrics.get("instanceId").asText());

        ResponseEntity<String> failure = restTemplate.exchange(base + "/simulation/failure?enabled=true",
                HttpMethod.POST, HttpEntity.EMPTY, String.class);
        assertEquals(HttpStatus.NOT_FOUND, failure.getStatusCode());
        assertFalse(objectMapper.readTree(restTemplate.getForEntity(base + "/health", String.class).getBody())
                .get("status").asText().equals("DOWN"));
    }
}
