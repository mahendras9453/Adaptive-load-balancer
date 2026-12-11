package com.adaptlb.backend.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Spring-managed, bounded executors used only by simulation. They are created
 * when simulation is enabled and shut down with the application context.
 */
@Configuration
@ConditionalOnProperty(name = "simulation.enabled", havingValue = "true")
public class SimulationExecutorConfig {

    @Bean(name = "simulationTaskExecutor", destroyMethod = "shutdown")
    public ThreadPoolTaskExecutor simulationTaskExecutor(SimulationProperties properties) {
        properties.validate();
        int threads = properties.getCpu().getMaxThreads();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(threads);
        executor.setMaxPoolSize(threads);
        executor.setQueueCapacity(threads * 2);
        executor.setThreadNamePrefix("simulation-cpu-");
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.setAwaitTerminationSeconds(1);
        executor.initialize();
        return executor;
    }

    @Bean(name = "simulationTaskScheduler", destroyMethod = "shutdown")
    public ThreadPoolTaskScheduler simulationTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("simulation-control-");
        scheduler.setWaitForTasksToCompleteOnShutdown(false);
        scheduler.setAwaitTerminationSeconds(1);
        scheduler.initialize();
        return scheduler;
    }
}
