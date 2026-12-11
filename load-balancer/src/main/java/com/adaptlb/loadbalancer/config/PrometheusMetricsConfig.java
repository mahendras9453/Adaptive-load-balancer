package com.adaptlb.loadbalancer.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.micrometer.core.instrument.config.MeterFilter;

@Configuration
public class PrometheusMetricsConfig {

    @Bean
    public MeterFilter denyAutomaticHttpServerRequestMetrics() {
        return MeterFilter.denyNameStartsWith("http.server.requests");
    }
}
