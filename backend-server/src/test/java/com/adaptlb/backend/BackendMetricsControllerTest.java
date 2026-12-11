package com.adaptlb.backend;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;

import com.adaptlb.backend.controller.BackendController;

@WebMvcTest(BackendController.class)
class BackendMetricsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void metricsEndpointExposesIdentityCpuAndJvmMemory() throws Exception {
        mockMvc.perform(get("/metrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instanceId").exists())
                .andExpect(jsonPath("$.port").exists())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.cpu.processCpuLoad").exists())
                .andExpect(jsonPath("$.cpu.systemCpuLoad").exists())
                .andExpect(jsonPath("$.cpu.availableProcessors").isNumber())
                .andExpect(jsonPath("$.memory.jvmHeapUsedBytes").isNumber())
                .andExpect(jsonPath("$.memory.jvmHeapMaxBytes").isNumber())
                .andExpect(jsonPath("$.memory.jvmHeapUtilizationPercent").isNumber())
                .andExpect(jsonPath("$.memory.jvmNonHeapUsedBytes").isNumber())
                .andExpect(jsonPath("$.memory.jvmNonHeapMaxBytes").isNumber())
                .andExpect(jsonPath("$.memory.systemMemoryTotalBytes").doesNotExist());
    }
}
