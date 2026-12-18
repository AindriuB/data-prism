package io.github.aindriub.dataprism.connectors.rest.declared;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequest;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The one check point on the final header map, in front of a transport that never touches the network. */
class OutboundHeaderGuardTest {

    private static final String CODE = "SOURCE_HEADER_NOT_ALLOWED";
    private static final String SUBJECT = "subject-sentinel-1";
    private static final String CORRELATION = "correlation-sentinel-1";

    private static ClientHttpRequest request() throws Exception {
        return new OutboundHeaderGuard("source loans", new ProbeTransport(), "X-Loan-Id", "X-Correlation-Id",
                SUBJECT, CORRELATION).createRequest(URI.create("http://127.0.0.1/loans"), HttpMethod.POST);
    }

    @Test
    @DisplayName("the allowlist, the approved subject header, the correlation header and framing pass")
    void passes() throws Exception {
        ClientHttpRequest request = request();
        request.getHeaders().add("Accept", "application/json");
        request.getHeaders().add("content-type", "application/json");
        request.getHeaders().add("Content-Length", "20");
        request.getHeaders().add("X-Client-Version", "1.4.0");
        request.getHeaders().add("x-loan-id", SUBJECT);
        request.getHeaders().add("X-Correlation-Id", CORRELATION);
        assertThatCode(request::execute).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("a subject that looks like a credential is allowed in its own header")
    void subjectOwnHeaderIsNotCredentialChecked() throws Exception {
        ClientHttpRequest request = new OutboundHeaderGuard("source loans", new ProbeTransport(), "X-Loan-Id", null,
                "Bearer abc", null).createRequest(URI.create("http://127.0.0.1/loans"), HttpMethod.GET);
        request.getHeaders().add("X-Loan-Id", "Bearer abc");
        assertThatCode(request::execute).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Authorization", "X-Custom-Flag", "Cookie", "X-Functions-Key"})
    @DisplayName("a header name outside the allowed set is refused, without its value")
    void unknownName(String name) throws Exception {
        ClientHttpRequest request = request();
        request.getHeaders().add(name, "value-sentinel");
        assertThatThrownBy(request::execute).hasMessageStartingWith(CODE + ":").hasMessageContaining("source loans")
                .hasMessageNotContaining("value-sentinel");
    }

    @Test
    @DisplayName("the subject value in a header other than its approved one is refused")
    void subjectElsewhere() throws Exception {
        ClientHttpRequest request = request();
        request.getHeaders().add("X-Client-Name", "viewer-" + SUBJECT);
        assertThatThrownBy(request::execute).hasMessageStartingWith(CODE + ":").hasMessageNotContaining(SUBJECT);
    }

    @Test
    @DisplayName("the correlation value in a header other than its approved one is refused")
    void correlationElsewhere() throws Exception {
        ClientHttpRequest request = request();
        request.getHeaders().add("X-Loan-Id", CORRELATION);
        assertThatThrownBy(request::execute).hasMessageStartingWith(CODE + ":").hasMessageNotContaining(CORRELATION);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Accept", "Content-Type", "User-Agent", "X-Client-Name"})
    @DisplayName("a credential-shaped element in any non-subject header value is refused, anywhere in the element")
    void credentialValue(String name) throws Exception {
        ClientHttpRequest request = request();
        request.getHeaders().add(name, "application/json;note=\"client/1.0 Bearer sentinel-x\", text/plain");
        assertThatThrownBy(request::execute).hasMessageStartingWith(CODE + ":").hasMessageContaining(name)
                .hasMessageNotContaining("sentinel-x");
    }

    private static final java.util.Map<String, java.util.List<String>> FIXED = java.util.Map.of(
            "accept", java.util.List.of("application/json"), "x-client-version", java.util.List.of("1.4.0"));

    private static ClientHttpRequest perCall(String subject, String correlation) throws Exception {
        return new OutboundHeaderGuard("source loans", new ProbeTransport(), "X-Loan-Id", "X-Correlation-Id", null, null)
                .forCall(subject, correlation, FIXED)
                .createRequest(URI.create("http://127.0.0.1/loans"), HttpMethod.GET);
    }

    private static void fixedHeaders(ClientHttpRequest request) {
        request.getHeaders().add("Accept", "application/json");
        request.getHeaders().add("X-Client-Version", "1.4.0");
    }

    @ParameterizedTest(name = "subject {0}")
    @ValueSource(strings = {"1", "4", "json"})
    @DisplayName("value closure: a subject that is a substring of a fixed value is served")
    void coincidenceServed(String subject) throws Exception {
        ClientHttpRequest request = perCall(subject, null);
        fixedHeaders(request);
        request.getHeaders().add("X-Loan-Id", subject);
        assertThatCode(request::execute).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("value closure: a changed value, an added header or a removed header is refused, without values")
    void closureRefusals() throws Exception {
        ClientHttpRequest changed = perCall("L-1", null);
        changed.getHeaders().add("Accept", "text/plain-sentinel");
        changed.getHeaders().add("X-Client-Version", "1.4.0");
        assertThatThrownBy(changed::execute).hasMessageStartingWith(CODE + ":").hasMessageNotContaining("sentinel");

        ClientHttpRequest added = perCall("L-1", null);
        fixedHeaders(added);
        added.getHeaders().add("X-Client-Name", "L-1");
        assertThatThrownBy(added::execute).hasMessageStartingWith(CODE + ":").hasMessageNotContaining("L-1");

        ClientHttpRequest removed = perCall("L-1", null);
        removed.getHeaders().add("Accept", "application/json");
        assertThatThrownBy(removed::execute).hasMessageStartingWith(CODE + ":");
    }

    @Test
    @DisplayName("S and C must carry exactly the call's values")
    void subjectAndCorrelationExact() throws Exception {
        ClientHttpRequest badSubject = perCall("L-1", null);
        fixedHeaders(badSubject);
        badSubject.getHeaders().add("X-Loan-Id", "L-1-extra");
        assertThatThrownBy(badSubject::execute).hasMessageStartingWith(CODE + ":").hasMessageNotContaining("extra");

        ClientHttpRequest badCorrelation = perCall("L-1", "corr-1");
        fixedHeaders(badCorrelation);
        badCorrelation.getHeaders().add("X-Correlation-Id", "corr-2-sentinel");
        assertThatThrownBy(badCorrelation::execute).hasMessageStartingWith(CODE + ":").hasMessageNotContaining("sentinel");

        ClientHttpRequest good = perCall("L-1", "corr-1");
        fixedHeaders(good);
        good.getHeaders().add("X-Correlation-Id", "corr-1");
        assertThatCode(good::execute).doesNotThrowAnyException();
    }

    private static void create(String base, String uri) throws Exception {
        new OutboundHeaderGuard("source loans", new ProbeTransport(), null, null, null, null)
                .within(URI.create(base)).createRequest(URI.create(uri), HttpMethod.GET);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"https://evil.example/x", "http://api.example.invalid/x", "https://api.example.invalid:8443/x",
            "https://api.example.invalid@evil.example/x", "https://api.example.invalid/other/x",
            "https://api.example.invalid/api/../x", "https://api.example.invalid/apix"})
    @DisplayName("a request URI that leaves base-url's scheme, host, port or path prefix is refused at runtime")
    void outsideBase(String uri) {
        assertThatThrownBy(() -> create("https://api.example.invalid/api", uri))
                .hasMessageStartingWith("SOURCE_PATH_NOT_ALLOWED:").hasMessageNotContaining("evil");
    }

    @org.junit.jupiter.api.Test
    @DisplayName("a request to another host is refused with the base-url wording, not the dot-segment one")
    void outsideBaseWording() {
        assertThatThrownBy(() -> create("https://api.example.invalid/api", "https://evil.example/x"))
                .hasMessageContaining("outside its base-url").hasMessageNotContaining("dot segment");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/api/a/../x", "/api/a/./x", "/api/a/..", "/api/a/%2E%2E/x", "/api/a/%2e%2e/x",
            "/api/a/.%2E/x", "/api/a/%2E./x", "/api/a/%2e/x", "/api/a/%2E"})
    @DisplayName("a request whose raw path differs from its normalized path is refused, encoded dots included")
    void dotSegments(String path) {
        assertThatThrownBy(() -> create("https://api.example.invalid/api", "https://api.example.invalid" + path))
                .hasMessageStartingWith("SOURCE_PATH_NOT_ALLOWED:").hasMessageNotContaining("/x")
                .hasMessageContaining("with a dot segment").hasMessageNotContaining("outside its base-url");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/..", "/../x", "/%2E%2E", "/."})
    @DisplayName("a leading dot segment is refused even with no base-url path prefix")
    void leadingDotSegmentNoPrefix(String path) {
        assertThatThrownBy(() -> create("https://api.example.invalid", "https://api.example.invalid" + path))
                .hasMessageStartingWith("SOURCE_PATH_NOT_ALLOWED:");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/api/...", "/api/.hidden", "/api/a.b", "/api/..a", "/api/a..", "/api/%252E%252E"})
    @DisplayName("segments that only contain dots are not dot segments and are served")
    void notDotSegments(String path) {
        assertThatCode(() -> create("https://api.example.invalid/api", "https://api.example.invalid" + path))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("the startup probe's refusal of a URI outside base-url stays INVALID_DECLARED_SOURCE")
    void probeKeepsStartupCode() {
        assertThatThrownBy(() -> new OutboundHeaderGuard("source loans", new ProbeTransport(), null, null, null, null)
                .within(URI.create("https://api.example.invalid/api")).recording()
                .createRequest(URI.create("https://evil.example/x"), HttpMethod.GET))
                .hasMessageStartingWith("INVALID_DECLARED_SOURCE:");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"https://API.example.invalid/api/x?id=1", "https://api.example.invalid:443/api/x",
            "https://api.example.invalid/api", "https://api.example.invalid/api/a%2E%2Fb/x"})
    @DisplayName("a request URI under base-url is allowed")
    void insideBase(String uri) {
        assertThatCode(() -> create("https://api.example.invalid/api", uri)).doesNotThrowAnyException();
    }
}
