package com.adaptlb.loadbalancer.metrics;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.adaptlb.loadbalancer.adaptive.AdaptiveDecisionEngine;
import com.adaptlb.loadbalancer.adaptive.BackendScore;
import com.adaptlb.loadbalancer.config.LoadBalancerProperties;
import com.adaptlb.loadbalancer.health.BackendHealthRegistry;
import com.adaptlb.loadbalancer.health.HealthState;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PostConstruct;

@Component
public class PrometheusMetricsBridge implements RequestMetricsListener {

    private static final String TAG_BACKEND = "backend";
    private static final String TAG_OUTCOME = "outcome";
    private static final String SUCCESS = "success";
    private static final String FAILURE = "failure";

    private final MeterRegistry meterRegistry;
    private final BackendMetricsRegistry metricsRegistry;
    private final BackendHealthRegistry healthRegistry;
    private final AdaptiveDecisionEngine decisionEngine;
    private final LoadBalancerProperties properties;
    private final ConcurrentMap<String, Counter> counters = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Timer> timers = new ConcurrentHashMap<>();
    private final List<Gauge> gauges = new ArrayList<>();
    private final List<Object> gaugeReferences = new ArrayList<>();

    @Autowired
    public PrometheusMetricsBridge(MeterRegistry meterRegistry,
                                   BackendMetricsRegistry metricsRegistry,
                                   BackendHealthRegistry healthRegistry,
                                   AdaptiveDecisionEngine decisionEngine,
                                   LoadBalancerProperties properties) {
        this.meterRegistry = meterRegistry;
        this.metricsRegistry = metricsRegistry;
        this.healthRegistry = healthRegistry;
        this.decisionEngine = decisionEngine;
        this.properties = properties;
    }

    @PostConstruct
    public void register() {
        List<String> backends = properties.getBackends();
        if (backends != null) {
            for (String backend : backends) {
                if (backend == null || backend.isBlank()) {
                    continue;
                }
                registerGauges(backend);
                counter(backend, SUCCESS);
                counter(backend, FAILURE);
                timer(backend, SUCCESS);
                timer(backend, FAILURE);
            }
        }
        metricsRegistry.setRequestMetricsListener(this);
    }

    @Override
    public void onRequestCompleted(String backend, boolean successful, long latencyNanos) {
        if (backend == null || backend.isBlank()) {
            return;
        }
        String outcome = successful ? SUCCESS : FAILURE;
        counter(backend, outcome).increment();
        timer(backend, outcome).record(Math.max(0L, latencyNanos), TimeUnit.NANOSECONDS);
    }

    private Counter counter(String backend, String outcome) {
        return counters.computeIfAbsent(key(backend, outcome), ignored -> Counter
                .builder("adaptlb.requests")
                .description("Completed forwarded requests by backend and outcome")
                .tags(TAG_BACKEND, backend, TAG_OUTCOME, outcome)
                .register(meterRegistry));
    }

    private Timer timer(String backend, String outcome) {
        return timers.computeIfAbsent(key(backend, outcome), ignored -> Timer
                .builder("adaptlb.request.latency")
                .description("Forwarded request latency by backend and outcome")
                .tags(TAG_BACKEND, backend, TAG_OUTCOME, outcome)
                .publishPercentileHistogram()
                .register(meterRegistry));
    }

    private static String key(String backend, String outcome) {
        return backend + '\u0000' + outcome;
    }

    private void registerGauges(String backend) {
        gauge("adaptlb.active.requests", backend,
                () -> metricsRegistry.snapshot(backend).activeRequests(),
                "In-flight requests currently reserved for this backend");
        gauge("adaptlb.backend.up", backend,
                () -> healthRegistry.getState(backend) == HealthState.UP ? 1 : 0,
                "Backend health state: 1 UP, 0 DOWN");
        gauge("adaptlb.backend.metrics.available", backend,
                () -> metricsRegistry.snapshot(backend).metricsAvailable() ? 1 : 0,
                "Whether the last backend resource metric collection succeeded");
        gauge("adaptlb.backend.metrics.stale", backend,
                () -> metricsRegistry.snapshot(backend).stale() ? 1 : 0,
                "Whether the newest backend metric data is stale");
        gauge("adaptlb.backend.process.cpu", backend,
                () -> ratio(resource(backend, BackendResourceMetrics::processCpuLoad)),
                "Backend JVM process CPU load ratio, NaN when unavailable");
        gauge("adaptlb.backend.system.cpu", backend,
                () -> ratio(resource(backend, BackendResourceMetrics::systemCpuLoad)),
                "Backend host CPU load ratio, NaN when unavailable");
        gauge("adaptlb.backend.jvm.heap.used.bytes", backend,
                () -> bytes(resource(backend, BackendResourceMetrics::jvmHeapUsedBytes)),
                "Backend JVM heap used bytes, NaN when unavailable");
        gauge("adaptlb.backend.jvm.heap.max.bytes", backend,
                () -> bytes(resource(backend, BackendResourceMetrics::jvmHeapMaxBytes)),
                "Backend JVM heap maximum bytes, NaN when unavailable");
        gauge("adaptlb.backend.jvm.heap.utilization", backend,
                () -> utilization(resource(backend, BackendResourceMetrics::jvmHeapUtilizationPercent)),
                "Backend JVM heap utilization ratio, NaN when unavailable");
        gauge("adaptlb.backend.jvm.nonheap.used.bytes", backend,
                () -> bytes(resource(backend, BackendResourceMetrics::jvmNonHeapUsedBytes)),
                "Backend JVM non-heap used bytes, NaN when unavailable");
        gauge("adaptlb.backend.jvm.nonheap.max.bytes", backend,
                () -> bytes(resource(backend, BackendResourceMetrics::jvmNonHeapMaxBytes)),
                "Backend JVM non-heap maximum bytes, NaN when unavailable");
        gauge("adaptlb.backend.jvm.nonheap.utilization", backend,
                () -> utilization(resource(backend, BackendResourceMetrics::jvmNonHeapUtilizationPercent)),
                "Backend JVM non-heap utilization ratio, NaN when unavailable");
        gauge("adaptlb.adaptive.score", backend,
                () -> {
                    BackendScore score = decisionEngine.currentSnapshot().scoreFor(backend);
                    if (score == null || !score.available() || score.performanceScore() == null) {
                        return Double.NaN;
                    }
                    return finite(score.performanceScore());
                },
                "Latest adaptive performance score, NaN when unavailable");
        gauge("adaptlb.adaptive.dynamic.weight", backend,
                () -> {
                    Integer weight = decisionEngine.currentSnapshot().weightFor(backend);
                    return weight == null ? Double.NaN : weight.doubleValue();
                },
                "Latest adaptive routing weight, NaN when unavailable");
    }

    private void gauge(String name, String backend, Supplier<Number> supplier, String description) {
        gaugeReferences.add(supplier);
        gauges.add(Gauge.builder(name, supplier, value -> {
            Number number = value.get();
            return number == null ? Double.NaN : number.doubleValue();
        }).tags(TAG_BACKEND, backend).description(description).register(meterRegistry));
    }

    private <T> T resource(String backend, java.util.function.Function<BackendResourceMetrics, T> extractor) {
        BackendResourceMetrics resource = metricsRegistry.snapshot(backend).resourceMetrics();
        return resource == null ? null : extractor.apply(resource);
    }

    private static double ratio(Double value) {
        return value == null || !Double.isFinite(value) || value < 0 ? Double.NaN : value;
    }

    private static double bytes(Long value) {
        return value == null || value < 0 ? Double.NaN : value.doubleValue();
    }

    private static double utilization(Double percent) {
        return percent == null || !Double.isFinite(percent) || percent < 0 ? Double.NaN : percent / 100.0;
    }

    private static double finite(Double value) {
        return value == null || !Double.isFinite(value) ? Double.NaN : value;
    }
}
