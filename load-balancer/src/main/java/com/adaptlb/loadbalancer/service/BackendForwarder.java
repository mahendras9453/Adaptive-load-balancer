package com.adaptlb.loadbalancer.service;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.adaptlb.loadbalancer.exception.BackendUnavailableException;

/**
 * Forwards a single request to a given backend using Spring's {@link RestClient}.
 *
 * <p>This component only knows how to talk HTTP; it does not decide which backend
 * to use. That keeps selection and forwarding independently testable and lets new
 * selection strategies be introduced without changing this class.</p>
 */
@Component
public class BackendForwarder {

    private static final Logger log = LoggerFactory.getLogger(BackendForwarder.class);

    /**
     * Headers that are connection-specific and must not be forwarded by a proxy.
     * @see <a href="https://datatracker.ietf.org/doc/html/rfc7230#section-6.1">RFC 7230</a>
     */
    private static final Set<String> HOP_BY_HOP_HEADERS = Set.of(
            "connection",
            "keep-alive",
            "proxy-authenticate",
            "proxy-authorization",
            "te",
            "trailer",
            "transfer-encoding",
            "upgrade");

    private final RestClient restClient;

    public BackendForwarder(RestClient loadBalancerRestClient) {
        this.restClient = loadBalancerRestClient;
    }

    public ResponseEntity<byte[]> forward(String backendBaseUrl, String path, HttpHeaders incomingHeaders) {
        URI target = URI.create(backendBaseUrl + path);
        log.info("Forwarding request to {}", target);

        try {
            return restClient.get()
                    .uri(target)
                    .headers(headers -> copyRequestHeaders(incomingHeaders, headers))
                    .exchange((request, response) -> {
                        byte[] body = readBody(response.getBody());
                        HttpHeaders responseHeaders = filterResponseHeaders(response.getHeaders());

                        return ResponseEntity.status(response.getStatusCode())
                                .headers(responseHeaders)
                                .body(body);
                    });
        } catch (RestClientException exception) {
            throw new BackendUnavailableException(backendBaseUrl, exception);
        }
    }

    private static byte[] readBody(InputStream body) throws IOException {
        return body == null ? new byte[0] : body.readAllBytes();
    }

    private static void copyRequestHeaders(HttpHeaders source, HttpHeaders target) {
        source.forEach((name, values) -> {
            if (isForwardable(name)) {
                target.put(name, values);
            }
        });
    }

    private static HttpHeaders filterResponseHeaders(HttpHeaders source) {
        HttpHeaders target = new HttpHeaders();
        source.forEach((name, values) -> {
            if (isForwardable(name) && !"content-length".equalsIgnoreCase(name)) {
                target.put(name, values);
            }
        });
        return target;
    }

    private static boolean isForwardable(String headerName) {
        String normalized = headerName.toLowerCase(Locale.ROOT);
        if (HOP_BY_HOP_HEADERS.contains(normalized)) {
            return false;
        }
        return !"host".equals(normalized)
                && !"content-length".equals(normalized)
                && !"accept-encoding".equals(normalized);
    }
}
