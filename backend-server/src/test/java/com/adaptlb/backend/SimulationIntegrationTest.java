package com.adaptlb.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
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
@TestPropertySource(properties = {
        "simulation.enabled=true",
        "simulation.cpu.max-intensity-percent=80",
        "simulation.cpu.max-duration-ms=1000",
        "simulation.cpu.max-threads=2",
        "simulation.latency.max-delay-ms=400"
})
class SimulationIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @AfterEach
    void resetSimulation() {
        post("/simulation/reset");
    }

    @Test
    void statusReportsIdleStateInitially() throws Exception {
        JsonNode status = json(get("/simulation/status"));

        assertTrue(status.get("simulationEnabled").asBoolean());
        assertEquals("IDLE", status.get("state").asText());
        assertFalse(status.get("cpu").get("active").asBoolean());
        assertEquals(0, status.get("latencyMs").asLong());
        assertFalse(status.get("failureMode").asBoolean());
        assertFalse(status.has("systemProperties"));
        assertFalse(status.has("environment"));
    }

    @Test
    void cpuSimulationActivatesAndStopsAtConfiguredDuration() throws Exception {
        JsonNode active = json(post("/simulation/cpu?intensity=80&durationMs=200"));

        assertEquals("ACTIVE", active.get("state").asText());
        assertTrue(active.get("cpu").get("active").asBoolean());
        assertEquals(80, active.get("cpu").get("intensityPercent").asInt());
        assertEquals(200, active.get("cpu").get("durationMs").asLong());
        assertTrue(active.get("cpu").get("workerThreads").asInt() >= 1);
        assertTrue(active.get("cpu").get("remainingMs").asLong() > 0);

        long deadline = System.currentTimeMillis() + 3000;
        JsonNode status = active;
        while (System.currentTimeMillis() < deadline && status.get("cpu").get("active").asBoolean()) {
            Thread.sleep(25);
            status = json(get("/simulation/status"));
        }
        assertFalse(status.get("cpu").get("active").asBoolean(), "CPU workload must stop by its deadline");
        assertEquals("IDLE", status.get("state").asText());
    }

    @Test
    void invalidParametersAreRejected() {
        assertEquals(HttpStatus.BAD_REQUEST, postRaw("/simulation/cpu?intensity=81&durationMs=100").getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, postRaw("/simulation/cpu?intensity=50&durationMs=0").getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, postRaw("/simulation/cpu?intensity=-1&durationMs=100").getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, postRaw("/simulation/cpu?intensity=50&durationMs=1001").getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, postRaw("/simulation/latency?delayMs=401").getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, postRaw("/simulation/latency?delayMs=-1").getStatusCode());
    }

    @Test
    void latencyAffectsHelloOnlyAndCanBeReset() throws Exception {
        long baselineMs = elapsed("/metrics");
        assertEquals(HttpStatus.OK, postRaw("/simulation/latency?delayMs=300").getStatusCode());
        assertEquals(300, json(get("/simulation/status")).get("latencyMs").asLong());

        long helloMs = elapsed("/api/hello");
        assertTrue(helloMs >= 250, "/api/hello should be delayed, was " + helloMs + "ms");

        long healthMs = elapsed("/health");
        assertTrue(healthMs < 200, "/health must not be delayed, was " + healthMs + "ms");
        JsonNode health = json(get("/health"));
        assertEquals("UP", health.get("status").asText());

        long metricsMs = elapsed("/metrics");
        assertTrue(metricsMs < baselineMs + 150,
                "/metrics must not be delayed, was " + metricsMs + "ms (baseline " + baselineMs + "ms)");

        assertEquals(HttpStatus.OK, postRaw("/simulation/latency/reset").getStatusCode());
        assertEquals(0, json(get("/simulation/status")).get("latencyMs").asLong());
        long afterResetMs = elapsed("/api/hello");
        assertTrue(afterResetMs < 200, "/api/hello should be fast again, was " + afterResetMs + "ms");
    }

    @Test
    void failureModeMakesBackendUnavailableAndRecoveryRestoresIt() throws Exception {
        assertEquals(HttpStatus.OK, postRaw("/simulation/failure?enabled=true").getStatusCode());

        ResponseEntity<String> health = getRaw("/health");
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, health.getStatusCode());
        assertEquals("DOWN", json(health).get("status").asText());

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, getRaw("/api/hello").getStatusCode());
        assertEquals(HttpStatus.OK, getRaw("/metrics").getStatusCode(),
                "metrics must stay available so resource metrics remain observable");
        assertTrue(json(get("/simulation/status")).get("failureMode").asBoolean());

        assertEquals(HttpStatus.OK, postRaw("/simulation/failure?enabled=false").getStatusCode());
        assertEquals(HttpStatus.OK, getRaw("/health").getStatusCode());
        assertEquals("UP", json(get("/health")).get("status").asText());
        assertEquals(HttpStatus.OK, getRaw("/api/hello").getStatusCode());
        assertFalse(json(get("/simulation/status")).get("failureMode").asBoolean());
    }

    @Test
    void resetIsSafeToCallRepeatedly() throws Exception {
        post("/simulation/cpu?intensity=80&durationMs=900");
        post("/simulation/latency?delayMs=100");
        post("/simulation/failure?enabled=true");

        for (int i = 0; i < 3; i++) {
            JsonNode status = json(post("/simulation/reset"));
            assertEquals("IDLE", status.get("state").asText());
            assertFalse(status.get("cpu").get("active").asBoolean());
            assertEquals(0, status.get("latencyMs").asLong());
            assertFalse(status.get("failureMode").asBoolean());
        }
    }

    @Test
    void cpuSimulationIsObservableInExistingMetrics() throws Exception {
        JsonNode before = json(get("/metrics"));
        double baseline = cpuLoad(before);
        assertTrue(baseline >= 0.0 && baseline <= 1.0, "CPU load must be a fraction, was " + baseline);

        post("/simulation/cpu?intensity=80&durationMs=900");
        double peak = baseline;
        long deadline = System.currentTimeMillis() + 850;
        while (System.currentTimeMillis() < deadline) {
            peak = Math.max(peak, cpuLoad(json(get("/metrics"))));
            Thread.sleep(60);
        }
        post("/simulation/cpu/stop");

        assertTrue(peak >= 0.0 && peak <= 1.0);
        assertTrue(peak > 0.01, "CPU simulation should raise measurable process CPU load, peak=" + peak);
    }

    @Test
    void helloAndHealthResponsesRemainStructurallyUnchangedWhenIdle() throws Exception {
        JsonNode hello = json(get("/api/hello"));
        assertTrue(hello.get("message").asText().contains("Hello from backend instance"));
        assertNotNull(hello.get("instanceId"));
        assertNotNull(hello.get("port"));
        assertNotNull(hello.get("timestamp"));

        JsonNode health = json(get("/health"));
        assertEquals("UP", health.get("status").asText());
        assertNotNull(health.get("instanceId"));
        assertNotNull(health.get("port"));
    }

    private double cpuLoad(JsonNode metrics) {
        JsonNode value = metrics.get("cpu").get("processCpuLoad");
        assertTrue(value.isNumber(), "processCpuLoad should be numeric on this JVM");
        return value.asDouble();
    }

    private long elapsed(String path) {
        long started = System.nanoTime();
        getRaw(path);
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    private ResponseEntity<String> postRaw(String path) {
        return restTemplate.exchange(absolute(path), HttpMethod.POST, HttpEntity.EMPTY, String.class);
    }

    private ResponseEntity<String> getRaw(String path) {
        return restTemplate.getForEntity(absolute(path), String.class);
    }

    private String post(String path) {
        ResponseEntity<String> response = postRaw(path);
        assertEquals(HttpStatus.OK, response.getStatusCode(), path);
        return response.getBody();
    }

    private String get(String path) {
        ResponseEntity<String> response = getRaw(path);
        assertEquals(HttpStatus.OK, response.getStatusCode(), path);
        return response.getBody();
    }

    private JsonNode json(ResponseEntity<String> response) throws Exception {
        return objectMapper.readTree(response.getBody());
    }

    private JsonNode json(String body) throws Exception {
        return objectMapper.readTree(body);
    }

    private URI absolute(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
