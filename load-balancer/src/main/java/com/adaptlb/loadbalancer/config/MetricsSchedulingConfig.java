package com.adaptlb.loadbalancer.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Dedicated scheduler for metric collection so slow metric endpoints cannot
 * delay health checks or request routing.
 */
@Configuration
public class MetricsSchedulingConfig {

    @Bean
    @Primary
    public ThreadPoolTaskScheduler metricsTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("metrics-");
        scheduler.setDaemon(true);
        scheduler.initialize();
        return scheduler;
    }
}
