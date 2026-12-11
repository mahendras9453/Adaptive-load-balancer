package com.adaptlb.loadbalancer.metrics;

@FunctionalInterface
public interface RequestMetricsListener {

    void onRequestCompleted(String backend, boolean successful, long latencyNanos);
}
