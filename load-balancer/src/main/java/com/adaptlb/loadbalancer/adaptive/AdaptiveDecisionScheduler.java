package com.adaptlb.loadbalancer.adaptive;

import java.util.Locale;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.adaptlb.loadbalancer.config.LoadBalancerProperties;
import com.adaptlb.loadbalancer.config.LoadBalancingStrategyConfig;

/**
 * Recalculates adaptive decisions on the dedicated adaptive scheduler.
 *
 * <p>The task is a no-op unless {@code loadbalancer.strategy=adaptive}, so
 * applications using the other strategies pay no recurring cost. Failures are
 * contained by {@link AdaptiveDecisionEngine#recalculate()}, which retains the
 * last good snapshot.</p>
 */
@Component
@ConditionalOnProperty(name = "adaptive.enabled", havingValue = "true", matchIfMissing = true)
public class AdaptiveDecisionScheduler {

    private final AdaptiveDecisionEngine engine;
    private final LoadBalancerProperties properties;

    public AdaptiveDecisionScheduler(AdaptiveDecisionEngine engine, LoadBalancerProperties properties) {
        this.engine = engine;
        this.properties = properties;
    }

    @Scheduled(scheduler = "adaptiveTaskScheduler",
            initialDelayString = "${adaptive.decision-interval-ms:5000}",
            fixedDelayString = "${adaptive.decision-interval-ms:5000}")
    public void recalculate() {
        String strategy = properties.getStrategy();
        String normalized = strategy == null ? "" : strategy.trim().toLowerCase(Locale.ROOT);
        if (LoadBalancingStrategyConfig.ADAPTIVE.equals(normalized)) {
            engine.recalculate();
        }
    }
}
