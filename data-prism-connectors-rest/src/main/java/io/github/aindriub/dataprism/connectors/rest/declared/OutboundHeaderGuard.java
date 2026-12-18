package io.github.aindriub.dataprism.connectors.rest.declared;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The one check point for what a declared source sends. It wraps the request factory, so it sees the final
 * header map, after Spring's own binding and every interceptor, and refuses before anything is sent.
 *
 * <p>The allowed names are the static allowlist, the approved subject header, the correlation header and the
 * framing headers the client sets itself. A value element of any other header may not be credential-shaped, and
 * the watched subject and correlation values (set by the startup probe) may appear only in their own header.
 * A message names the source and the header, never a value.
 */
final class OutboundHeaderGuard implements ClientHttpRequestFactory {

    /** Set by the client itself when it sends a body, established by the probe tests. */
    static final Set<String> FRAMING = Set.of("content-length");

    private final String owner;
    private final ClientHttpRequestFactory delegate;
    private final String subjectHeader;
    private final String correlationHeader;
    private final String watchedSubject;
    private final String watchedCorrelation;
    private final Set<String> allowed = new HashSet<>();

    OutboundHeaderGuard(String owner, ClientHttpRequestFactory delegate, String subjectHeader,
            String correlationHeader, String watchedSubject, String watchedCorrelation) {
        this.owner = owner;
        this.delegate = delegate;
        this.subjectHeader = lower(subjectHeader);
        this.correlationHeader = lower(correlationHeader);
        this.watchedSubject = watchedSubject;
        this.watchedCorrelation = watchedCorrelation;
        StaticHeaders.ALLOWED.forEach(name -> allowed.add(lower(name)));
        allowed.addAll(FRAMING);
        if (this.subjectHeader != null) {
            allowed.add(this.subjectHeader);
        }
        if (this.correlationHeader != null) {
            allowed.add(this.correlationHeader);
        }
    }

    /** The same guard and transport, watching this call's subject value and, if one is sent, its correlation value. */
    OutboundHeaderGuard forCall(String subject, String correlation) {
        return new OutboundHeaderGuard(owner, delegate, subjectHeader, correlationHeader, subject, correlation);
    }

    private static String lower(String name) {
        return name == null ? null : name.toLowerCase(Locale.ROOT);
    }

    @Override
    public ClientHttpRequest createRequest(URI uri, HttpMethod method) throws IOException {
        ClientHttpRequest request = delegate.createRequest(uri, method);
        return new ClientHttpRequest() {
            @Override
            public ClientHttpResponse execute() throws IOException {
                check(request.getHeaders());
                return request.execute();
            }

            @Override
            public OutputStream getBody() throws IOException {
                return request.getBody();
            }

            @Override
            public HttpMethod getMethod() {
                return request.getMethod();
            }

            @Override
            public URI getURI() {
                return request.getURI();
            }

            @Override
            public HttpHeaders getHeaders() {
                return request.getHeaders();
            }

            @Override
            public Map<String, Object> getAttributes() {
                return request.getAttributes();
            }
        };
    }

    private void check(HttpHeaders headers) {
        for (Map.Entry<String, List<String>> header : headers.headerSet()) {
            String name = header.getKey();
            String key = lower(name);
            if (!allowed.contains(key)) {
                throw refusal("sends a header that is not allowed: " + StaticHeaders.safe(name));
            }
            boolean ownsSubject = key.equals(subjectHeader);
            boolean ownsCorrelation = key.equals(correlationHeader);
            for (String value : header.getValue()) {
                if (!ownsSubject && !ownsCorrelation && StaticHeaders.hasCredentialElement(value)) {
                    throw refusal("sends the header " + StaticHeaders.safe(name) + " with a value shaped like a credential");
                }
                if (!ownsSubject && watchedSubject != null && value.contains(watchedSubject)) {
                    throw refusal("sends the subject id in the header " + StaticHeaders.safe(name));
                }
                if (!ownsCorrelation && watchedCorrelation != null && value.contains(watchedCorrelation)) {
                    throw refusal("sends the correlation id in the header " + StaticHeaders.safe(name));
                }
            }
        }
    }

    private IllegalStateException refusal(String what) {
        return DeclaredSourceRefusal.of(DeclaredSourceRefusal.SOURCE_HEADER_NOT_ALLOWED, owner + " " + what);
    }
}
