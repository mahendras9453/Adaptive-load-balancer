package com.adaptlb.loadbalancer.config;

/**
 * A configured backend instance with its base URL and selection weight.
 *
 * @param url    backend base URL, e.g. {@code http://localhost:8081}
 * @param weight positive integer selection weight (defaults to 1 when omitted)
 */
public record BackendDescriptor(String url, int weight) {

    public BackendDescriptor {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("Backend URL must not be blank");
        }
        if (weight <= 0) {
            throw new IllegalArgumentException(
                    "Backend weight must be a positive integer but was " + weight + " for " + url);
        }
    }
}
