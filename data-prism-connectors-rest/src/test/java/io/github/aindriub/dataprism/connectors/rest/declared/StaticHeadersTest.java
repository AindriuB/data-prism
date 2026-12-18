package io.github.aindriub.dataprism.connectors.rest.declared;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The static header allowlist, the credential-shaped value check and the subject-header name rule. */
class StaticHeadersTest {

    private static final String SENTINEL = "sentinel-secret-value";
    private static final String CODE = "SOURCE_HEADER_NOT_ALLOWED";
    private final Harness server = new Harness();

    @AfterEach
    void stop() {
        server.close();
    }

    private static void check(String entry) {
        StaticHeaders.checkStatic("com.example.Loans#lookup", List.of(entry));
    }

    static Stream<String> accepted() {
        // Each allowlist entry, with a plain value, in a different letter case from the constant.
        return Stream.concat(StaticHeaders.ALLOWED.stream()
                        .map(name -> name.toUpperCase(java.util.Locale.ROOT) + "=1.4.0"),
                Stream.of("accept=application/json", "x-client-version=1.4.0", "User-Agent=Bearerless/1.0",
                        "User-Agent=Tokenizer/2", "user-agent=Tokenizer/2"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    @DisplayName("an allowlisted name with a plain value is accepted, in any letter case")
    void acceptedHeaders(String entry) {
        assertThatCode(() -> check(entry)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Authorization", "Proxy-Authorization", "X-Authorization", "Cookie", "X-API-Key",
            "Ocp-Apim-Subscription-Key", "X-Functions-Key", "X-Access-Key", "X-Custom-Flag", "Accept-Encoding",
            "Accept-X", "XAccept"})
    @DisplayName("a name that is not exactly on the list is refused, whatever it is")
    void refusedByName(String name) {
        assertThatThrownBy(() -> check(name + "=" + SENTINEL)).hasMessageStartingWith(CODE + ":")
                .hasMessageContaining("com.example.Loans#lookup").hasMessageNotContaining(SENTINEL);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Basic abc", "Bearer abc", "Digest username=\"a\"", "Token abc",
            "AWS4-HMAC-SHA256 Credential=a", "Negotiate abc", "NTLM abc", "HOBA abc", "Mutual abc", "SCRAM-SHA-1 abc",
            "SCRAM-SHA-256 abc", "vapid abc", "DPoP abc", "ApiKey abc", "Hawk abc", "bearer abc", "BASIC abc",
            "Bearer", "token", "client/1.0 Bearer x", "agent/1 basic x",
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.c2lnbmF0dXJl",
            "client-eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.c2lnbmF0dXJl",
            "x_eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.c2lnbmF0dXJl",
            "client/1.0 eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.c2lnbmF0dXJl"})
    @DisplayName("an allowed name whose value is a credential is refused, without showing the value")
    void refusedByValue(String value) {
        assertThatThrownBy(() -> check("User-Agent=" + value)).hasMessageStartingWith(CODE + ":")
                .hasMessageContaining("User-Agent").hasMessageNotContaining(value);
    }

    @Test
    @DisplayName("a credential in any comma-separated element of a static value is refused")
    void commaListValue() {
        assertThatThrownBy(() -> check("User-Agent=agent/1, Bearer abc")).hasMessageStartingWith(CODE + ":")
                .hasMessageNotContaining("abc");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"X-Loan-Id", "Loan-Id", "x-loan-id"})
    @DisplayName("a subject header named ...-Id with no credential word is accepted")
    void subjectHeaderAccepted(String name) {
        assertThatCode(() -> StaticHeaders.checkSubjectHeaderName("x", name)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"X-Session-Id", "X-Access-Key-Id", "X-Loan", "Authorization", "X-Token-Id",
            "X_Secret_Id", "X-ApiKey-Id", "X-sessionId", "X-API-Key-Id"})
    @DisplayName("a subject header without -Id, or with a credential word in its name, is refused")
    void subjectHeaderRefused(String name) {
        assertThatThrownBy(() -> StaticHeaders.checkSubjectHeaderName("x", name))
                .hasMessageStartingWith(CODE + ":");
    }

    // ---- the same rules, wired to both places a declaration can put a header ----

    private void refused(Class<?> declared, String mention) {
        server.runner(declared).run(context -> {
            assertThat(context).hasFailed();
            assertThat(String.valueOf(context.getStartupFailure().getCause() != null
                    ? context.getStartupFailure().getCause().getMessage() : context.getStartupFailure().getMessage()))
                    .startsWith(CODE + ":").contains(mention).doesNotContain(SENTINEL, "sentinel");
        });
    }

    @Test
    @DisplayName("a credential in contentType or accept refuses at startup through the probe, with no request sent")
    void probeRefuses() {
        refused(Fixtures.ContentTypeCredential.class, "Content-Type");
        refused(Fixtures.AcceptCredential.class, "Accept");
        refused(Fixtures.TypeContentTypeCredential.class, "Content-Type");
        refused(Fixtures.TypeAcceptCredential.class, "Accept");
        assertThat(server.seen).isEmpty();
    }

    @Test
    @DisplayName("accepted headers start the context, on the exchange and on the interface")
    void wiredAccepted() {
        server.runner(Fixtures.MethodHeaderAccepted.class).run(context -> assertThat(context).hasNotFailed());
        server.runner(Fixtures.TypeHeaderAccepted.class).run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    @DisplayName("a refused header is refused on the exchange annotation and on the interface, by name and by value")
    void wiredRefused() {
        refused(Fixtures.MethodHeaderByName.class, "X-Functions-Key");
        refused(Fixtures.TypeHeaderByName.class, "Ocp-Apim-Subscription-Key");
        refused(Fixtures.MethodHeaderByValue.class, "User-Agent");
        refused(Fixtures.TypeHeaderByValue.class, "User-Agent");
        refused(Fixtures.MethodHeaderJwtMidElement.class, "User-Agent");
        refused(Fixtures.TypeHeaderJwtMidElement.class, "User-Agent");
        refused(Fixtures.SessionHeaderParam.class, "X-Session-Id");
        refused(Fixtures.CommaListHeader.class, "User-Agent");
    }
}
