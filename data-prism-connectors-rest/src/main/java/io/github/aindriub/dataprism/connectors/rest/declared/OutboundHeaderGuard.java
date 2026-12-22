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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The one check point for what a declared source sends. It wraps the request factory, so it sees the final
 * header map, after Spring's own binding and every interceptor, and refuses before anything is sent.
 *
 * <p>The allowed names are the static allowlist, the approved subject header, the correlation header and the
 * framing headers the client sets itself. A value element of any other header may not be credential-shaped.
 * The subject header carries exactly the call's subject and the correlation header exactly the value sent.
 * At startup the probe records every other header (value closure); on a call, a name or value that differs
 * from the probe's refuses that single call at runtime. A message names the source and the header, never a value.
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
    /** The probe's fixed headers (lower-case name to values) that every call must repeat; null if not per call. */
    private final Map<String, List<String>> fixed;
    /** When set, every request URI must keep this URI's scheme, host, port and path prefix. */
    private final URI base;
    /** When set (the probe), receives the headers other than S, C and Content-Length. */
    private Map<String, List<String>> recorded;

    OutboundHeaderGuard(String owner, ClientHttpRequestFactory delegate, String subjectHeader,
            String correlationHeader, String watchedSubject, String watchedCorrelation) {
        this(owner, delegate, subjectHeader, correlationHeader, watchedSubject, watchedCorrelation, null, null);
    }

    private OutboundHeaderGuard(String owner, ClientHttpRequestFactory delegate, String subjectHeader,
            String correlationHeader, String watchedSubject, String watchedCorrelation,
            Map<String, List<String>> fixed, URI base) {
        this.fixed = fixed;
        this.base = base;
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

    /**
     * The same guard and transport for one call: it watches that call's subject and the correlation value sent
     * (null if none), and requires every other header to equal the probe's {@code fixed} value.
     */
    OutboundHeaderGuard forCall(String subject, String correlation, Map<String, List<String>> fixed) {
        return new OutboundHeaderGuard(owner, delegate, subjectHeader, correlationHeader, subject, correlation,
                Objects.requireNonNull(fixed, "fixed"), base);
    }

    /** The same guard, but it also refuses any request whose URI leaves {@code base} (host, port or path prefix). */
    OutboundHeaderGuard within(URI base) {
        return new OutboundHeaderGuard(owner, delegate, subjectHeader, correlationHeader, watchedSubject,
                watchedCorrelation, fixed, Objects.requireNonNull(base, "base"));
    }

    /** This guard, but it records the fixed headers it sees; for the startup probe. */
    OutboundHeaderGuard recording() {
        OutboundHeaderGuard guard = new OutboundHeaderGuard(owner, delegate, subjectHeader, correlationHeader,
                watchedSubject, watchedCorrelation, null, base);
        guard.recorded = new LinkedHashMap<>();
        return guard;
    }

    /** The headers other than S, C and Content-Length seen by the last checks of a {@link #recording()} guard. */
    Map<String, List<String>> recordedHeaders() {
        return recorded;
    }

    private static String lower(String name) {
        return name == null ? null : name.toLowerCase(Locale.ROOT);
    }

    @Override
    public ClientHttpRequest createRequest(URI uri, HttpMethod method) throws IOException {
        checkWithinBase(uri);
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

    /**
     * Spring joins the declared urls onto base-url itself, so only the final URI says where the call goes. A raw
     * path with a dot segment (also percent-encoded) is refused, because the upstream may resolve it elsewhere.
     */
    private void checkWithinBase(URI uri) {
        if (base == null) {
            return;
        }
        String path = uri.normalize().getRawPath();
        String prefix = base.normalize().getRawPath() == null ? "" : base.normalize().getRawPath().replaceAll("/+$", "");
        boolean dotSegment = hasDotSegment(uri.getRawPath());
        boolean inside = uri.getScheme() != null && uri.getScheme().equalsIgnoreCase(base.getScheme())
                && uri.getHost() != null && uri.getHost().equalsIgnoreCase(base.getHost())
                && uri.getUserInfo() == null && portOf(uri) == portOf(base) && path != null
                && !dotSegment
                && (path.equals(prefix) || path.startsWith(prefix + "/"));
        if (!inside) {
            // A startup probe refusal is a bad declaration; the same check on a call is a runtime refusal.
            String message = dotSegment
                    ? owner + " sends a request path with a dot segment; declare the full path without relative segments"
                    : owner + " sends a request outside its base-url; the host and path prefix come from dataprism.sources.<name>.base-url";
            throw recorded != null
                    ? DeclaredSourceRefusal.of(DeclaredSourceRefusal.INVALID_DECLARED_SOURCE, message)
                    : DeclaredSourceRefusal.atCall(DeclaredSourceRefusal.SOURCE_PATH_NOT_ALLOWED, message);
        }
    }

    /** True if any segment of the raw path is "." or "..", after decoding %2E (either case) for this test only. */
    static boolean hasDotSegment(String rawPath) {
        if (rawPath == null) {
            return false;
        }
        for (String segment : rawPath.split("/", -1)) {
            String decoded = segment.replaceAll("(?i)%2e", ".");
            if (decoded.equals(".") || decoded.equals("..")) {
                return true;
            }
        }
        return false;
    }

    /** The values the JDK client accepts when it builds a request: tab, and U+0020 to U+00FF except U+007F. */
    static boolean isLegalHeaderValue(String value) {
        return value.chars().allMatch(c -> c == '\t' || (c >= 0x20 && c <= 0xff && c != 0x7f));
    }

    private static int portOf(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private void check(HttpHeaders headers) {
        Map<String, List<String>> others = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> header : headers.headerSet()) {
            String name = header.getKey();
            String key = lower(name);
            if (!allowed.contains(key)) {
                throw refusal("sends a header that is not allowed: " + StaticHeaders.safe(name));
            }
            boolean ownsSubject = key.equals(subjectHeader);
            boolean ownsCorrelation = key.equals(correlationHeader);
            if (ownsSubject && watchedSubject != null && !header.getValue().equals(List.of(watchedSubject))) {
                throw refusal("sends the header " + StaticHeaders.safe(name) + " with a value other than the subject id");
            }
            // Refused here: the JDK client would throw later, and that counts against the breaker.
            if (ownsSubject && !header.getValue().stream().allMatch(OutboundHeaderGuard::isLegalHeaderValue)) {
                throw refusal("cannot send the subject id in the header " + StaticHeaders.safe(name)
                        + " because it is not a legal header value");
            }
            if (ownsCorrelation && (watchedCorrelation != null || fixed != null)
                    && !header.getValue().equals(watchedCorrelation == null ? List.of() : List.of(watchedCorrelation))) {
                throw refusal("sends the header " + StaticHeaders.safe(name)
                        + " with a value other than the correlation id of the call");
            }
            for (String value : header.getValue()) {
                if (!ownsSubject && !ownsCorrelation && StaticHeaders.hasCredentialElement(value)) {
                    throw refusal("sends the header " + StaticHeaders.safe(name) + " with a value shaped like a credential");
                }
                // Only the probe has no fixed values to compare, so it looks for the sentinels by substring.
                if (fixed == null && !ownsSubject && watchedSubject != null && value.contains(watchedSubject)) {
                    throw refusal("sends the subject id in the header " + StaticHeaders.safe(name));
                }
                if (fixed == null && !ownsCorrelation && watchedCorrelation != null
                        && value.contains(watchedCorrelation)) {
                    throw refusal("sends the correlation id in the header " + StaticHeaders.safe(name));
                }
            }
            if (!ownsSubject && !ownsCorrelation && !FRAMING.contains(key)) {
                others.put(key, List.copyOf(header.getValue()));
            }
        }
        if (recorded != null) {
            recorded.clear();
            recorded.putAll(others);
        }
        if (fixed != null && !fixed.equals(others)) {
            String differing = others.keySet().stream().filter(k -> !others.get(k).equals(fixed.get(k))).findFirst()
                    .orElseGet(() -> fixed.keySet().stream().filter(k -> !others.containsKey(k)).findFirst().orElse("?"));
            throw refusal("sends headers that differ from its declaration at startup, at: "
                    + StaticHeaders.safe(differing));
        }
    }

    /** The probe's refusal stays a startup refusal; a call's is the SPI type. */
    private IllegalStateException refusal(String what) {
        return recorded != null
                ? DeclaredSourceRefusal.of(DeclaredSourceRefusal.SOURCE_HEADER_NOT_ALLOWED, owner + " " + what)
                : DeclaredSourceRefusal.atCall(DeclaredSourceRefusal.SOURCE_HEADER_NOT_ALLOWED, owner + " " + what);
    }
}
