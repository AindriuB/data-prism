package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.core.correlation.ExternalCorrelationId;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;

/**
 * Sends the optional outbound correlation header for an HTTP-interface source. An HTTP interface has no
 * channel for a per-request attribute, so the id is bound to the calling thread for the one synchronous call
 * and cleared after it; it is never ambient across calls. Any existing value of the header is removed first.
 */
final class CallScopedCorrelation implements ClientHttpRequestInterceptor {

    private final String header;
    private final ThreadLocal<ExternalCorrelationId> current = new ThreadLocal<>();

    CallScopedCorrelation(String header) {
        this.header = java.util.Objects.requireNonNull(header, "header");
    }

    void bind(ExternalCorrelationId id) {
        current.set(id);
    }

    void clear() {
        current.remove();
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        request.getHeaders().remove(header);
        ExternalCorrelationId id = current.get();
        if (id != null) {
            request.getHeaders().set(header, id.childTraceparent().orElseGet(id::value));
        }
        return execution.execute(request, body);
    }
}
