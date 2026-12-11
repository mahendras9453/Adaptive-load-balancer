package com.adaptlb.loadbalancer.exception;

/**
 * Raised when the selected backend cannot be reached or does not respond in time.
 */
public class BackendUnavailableException extends RuntimeException {

    private final String backendBaseUrl;

    public BackendUnavailableException(String backendBaseUrl, Throwable cause) {
        super("Backend is unreachable or timed out: " + backendBaseUrl, cause);
        this.backendBaseUrl = backendBaseUrl;
    }

    public String getBackendBaseUrl() {
        return backendBaseUrl;
    }
}
