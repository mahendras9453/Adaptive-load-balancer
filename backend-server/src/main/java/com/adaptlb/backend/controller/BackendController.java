package com.adaptlb.backend.controller;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.adaptlb.backend.metrics.BackendMetricsSnapshotter;
import com.adaptlb.backend.simulation.SimulationOperations;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class BackendController {

    private final int port;
    private final String instanceId;
    private final SimulationOperations simulation;

    public BackendController(@Value("${server.port}") int port,
                             @Value("${backend.instance-id:default}") String instanceId,
                             ObjectProvider<SimulationOperations> simulation) {
        this.port = port;
        this.instanceId = instanceId;
        this.simulation = simulation.getIfAvailable(SimulationOperations::disabled);
    }

    @GetMapping("/api/hello")
    public ResponseEntity<Map<String, Object>> hello() {
        if (simulation.isFailureMode()) {
            Map<String, Object> failed = new LinkedHashMap<>();
            failed.put("status", "DOWN");
            failed.put("message", "backend simulation failure mode is enabled");
            failed.put("instanceId", instanceId);
            failed.put("timestamp", Instant.now().toString());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(failed);
        }

        simulation.applyLatency();

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("message", "Hello from backend instance");
        response.put("instanceId", instanceId);
        response.put("port", port);
        response.put("timestamp", Instant.now().toString());
        return ResponseEntity.ok(response);
    }

    @GetMapping("/metrics")
    public Map<String, Object> metrics() {
        return BackendMetricsSnapshotter.snapshot(instanceId, port);
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        boolean down = simulation.isFailureMode();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", down ? "DOWN" : "UP");
        response.put("instanceId", instanceId);
        response.put("port", port);
        response.put("timestamp", Instant.now().toString());
        return ResponseEntity.status(down ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.OK).body(response);
    }
}
