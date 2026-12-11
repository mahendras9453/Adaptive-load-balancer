package com.adaptlb.backend.controller;

import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.adaptlb.backend.simulation.SimulationService;
import com.adaptlb.backend.simulation.SimulationStatus;

/**
 * Simulation control plane. Only registered when {@code simulation.enabled=true}
 * on this specific backend instance, so production instances expose no
 * simulation endpoints at all.
 */
@RestController
@RequestMapping("/simulation")
@ConditionalOnProperty(name = "simulation.enabled", havingValue = "true")
public class SimulationController {

    private final SimulationService simulation;

    public SimulationController(SimulationService simulation) {
        this.simulation = simulation;
    }

    @GetMapping("/status")
    public SimulationStatus status() {
        return simulation.status();
    }

    @PostMapping("/cpu")
    public SimulationStatus startCpu(
            @RequestParam(name = "intensity", defaultValue = "50") int intensity,
            @RequestParam(name = "durationMs", defaultValue = "5000") long durationMs) {
        return simulation.startCpu(intensity, durationMs);
    }

    @PostMapping("/cpu/stop")
    public SimulationStatus stopCpu() {
        return simulation.stopCpu();
    }

    @PostMapping("/latency")
    public SimulationStatus setLatency(
            @RequestParam(name = "delayMs", defaultValue = "100") long delayMs) {
        return simulation.setLatency(delayMs);
    }

    @PostMapping("/latency/reset")
    public SimulationStatus clearLatency() {
        return simulation.clearLatency();
    }

    @PostMapping("/failure")
    public SimulationStatus setFailure(
            @RequestParam(name = "enabled", defaultValue = "true") boolean enabled) {
        return simulation.setFailureMode(enabled);
    }

    @PostMapping("/reset")
    public SimulationStatus reset() {
        return simulation.reset();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> invalidParameter(IllegalArgumentException exception) {
        return Map.of("error", exception.getMessage());
    }
}
