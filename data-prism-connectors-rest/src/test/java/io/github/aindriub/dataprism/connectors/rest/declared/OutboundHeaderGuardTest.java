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
}
