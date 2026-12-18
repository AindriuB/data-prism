package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.core.correlation.ExternalCorrelationId;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;

/**
 * Sends the outbound correlation header for one call of an HTTP-interface source. An HTTP interface has no
 * channel for a per-request attribute, so the adapter builds a client for the call that carries this fixed id:
 * nothing is shared between calls. Any existing value of the header is removed first.
 */
final class FixedCorrelationInterceptor implements ClientHttpRequestInterceptor {

    private final String header;
    private final ExternalCorrelationId id;

    FixedCorrelationInterceptor(String header, ExternalCorrelationId id) {
        this.header = java.util.Objects.requireNonNull(header, "header");
        this.id = java.util.Objects.requireNonNull(id, "id");
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        request.getHeaders().remove(header);
        request.getHeaders().set(header, id.childTraceparent().orElseGet(id::value));
        return execution.execute(request, body);
    }
}
