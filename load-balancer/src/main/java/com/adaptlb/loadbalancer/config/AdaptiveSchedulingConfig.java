package com.adaptlb.loadbalancer.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Dedicated scheduler for adaptive decisions so recalculation cannot delay
 * health checks, metric collection or request routing.
 */
@Configuration
public class AdaptiveSchedulingConfig {

    @Bean
    public ThreadPoolTaskScheduler adaptiveTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("adaptive-");
        scheduler.setDaemon(true);
        scheduler.initialize();
        return scheduler;
    }
}
