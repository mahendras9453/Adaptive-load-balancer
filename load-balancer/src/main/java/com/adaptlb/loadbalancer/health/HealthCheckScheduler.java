package com.adaptlb.loadbalancer.health;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs background health checks at the configured interval. Registered only
 * when health checking is enabled; DOWN backends are checked as well so they
 * can recover automatically.
 */
@Component
@ConditionalOnProperty(name = "loadbalancer.health-check.enabled", havingValue = "true", matchIfMissing = true)
public class HealthCheckScheduler {

    private final BackendHealthChecker checker;

    public HealthCheckScheduler(BackendHealthChecker checker) {
        this.checker = checker;
    }

    @Scheduled(initialDelayString = "${loadbalancer.health-check.interval-ms:5000}",
            fixedDelayString = "${loadbalancer.health-check.interval-ms:5000}")
    public void checkBackends() {
        checker.checkAll();
    }
}
