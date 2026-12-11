package com.adaptlb.backend.metrics;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.lang.management.OperatingSystemMXBean;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds a snapshot of the backend JVM's resource usage.
 *
 * <p>Memory values come from {@link ManagementFactory#getMemoryMXBean()} and are
 * explicitly labelled as JVM memory; they are not operating-system memory
 * figures. CPU values come from the JDK's
 * {@link com.sun.management.OperatingSystemMXBean} when that bean is available.</p>
 */
public final class BackendMetricsSnapshotter {

    private BackendMetricsSnapshotter() {
    }

    public static Map<String, Object> snapshot(String instanceId, int port) {
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        MemoryUsage nonHeap = ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage();
        OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();

        Map<String, Object> cpu = new LinkedHashMap<>();
        cpu.put("processCpuLoad", processCpuLoad(osBean));
        cpu.put("systemCpuLoad", systemCpuLoad(osBean));
        cpu.put("availableProcessors", osBean.getAvailableProcessors());

        Map<String, Object> memory = new LinkedHashMap<>();
        memory.put("jvmHeapUsedBytes", heap.getUsed());
        memory.put("jvmHeapCommittedBytes", heap.getCommitted());
        memory.put("jvmHeapMaxBytes", heap.getMax());
        memory.put("jvmHeapUtilizationPercent", utilizationPercent(heap));
        memory.put("jvmNonHeapUsedBytes", nonHeap.getUsed());
        memory.put("jvmNonHeapCommittedBytes", nonHeap.getCommitted());
        memory.put("jvmNonHeapMaxBytes", nonHeap.getMax());
        memory.put("jvmNonHeapUtilizationPercent", utilizationPercent(nonHeap));

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("instanceId", instanceId);
        response.put("port", port);
        response.put("timestamp", Instant.now().toString());
        response.put("cpu", cpu);
        response.put("memory", memory);
        return response;
    }

    private static Double processCpuLoad(OperatingSystemMXBean osBean) {
        return osBean instanceof com.sun.management.OperatingSystemMXBean extended
                ? extended.getProcessCpuLoad() : null;
    }

    private static Double systemCpuLoad(OperatingSystemMXBean osBean) {
        return osBean instanceof com.sun.management.OperatingSystemMXBean extended
                ? extended.getSystemCpuLoad() : null;
    }

    private static Double utilizationPercent(MemoryUsage usage) {
        long max = usage.getMax();
        return max > 0 ? (usage.getUsed() * 100.0) / max : null;
    }
}
