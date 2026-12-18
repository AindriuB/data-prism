package io.github.aindriub.dataprism.connectors.rest.declared;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;

/** A transport for the startup probe: it records nothing, sends nothing and answers 204 with no body. */
final class ProbeTransport implements ClientHttpRequestFactory {

    @Override
    public ClientHttpRequest createRequest(URI uri, HttpMethod method) {
        return new ClientHttpRequest() {
            private final HttpHeaders headers = new HttpHeaders();
            private final java.util.Map<String, Object> attributes = new java.util.HashMap<>();
            private final ByteArrayOutputStream body = new ByteArrayOutputStream();

            @Override
            public ClientHttpResponse execute() {
                return new ClientHttpResponse() {
                    @Override
                    public HttpStatusCode getStatusCode() {
                        return HttpStatus.NO_CONTENT;
                    }

                    @Override
                    public String getStatusText() {
                        return "No Content";
                    }

                    @Override
                    public void close() {
                    }

                    @Override
                    public InputStream getBody() {
                        return new ByteArrayInputStream(new byte[0]);
                    }

                    @Override
                    public HttpHeaders getHeaders() {
                        return new HttpHeaders();
                    }
                };
            }

            @Override
            public OutputStream getBody() {
                return body;
            }

            @Override
            public HttpMethod getMethod() {
                return method;
            }

            @Override
            public URI getURI() {
                return uri;
            }

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }

            @Override
            public java.util.Map<String, Object> getAttributes() {
                return attributes;
            }
        };
    }
}
