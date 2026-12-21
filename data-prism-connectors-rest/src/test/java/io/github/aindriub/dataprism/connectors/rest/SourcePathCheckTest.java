package io.github.aindriub.dataprism.connectors.rest;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class SourcePathCheckTest {

    @ParameterizedTest(name = "refuses {0}")
    @ValueSource(strings = {
            "/api/loans/../history", "/api/loans/./history", "/api/loans/..", "/api/loans/.", "/..", "/.",
            "/api/loans/%2E%2E/history", "/api/loans/.%2e/history", "/api/loans/%2e/history", "/api/%2E%2E"})
    void refusesADotSegment(String rawPath) {
        assertThat(SourcePathCheck.hasDotSegment(rawPath)).isTrue();
    }

    @ParameterizedTest(name = "accepts {0}")
    @ValueSource(strings = {
            "/api/loans/L-1/history", "/api/loans/.../history", "/api/loans/.hidden", "/api/loans/a.b",
            "/api/loans/..a", "/api/loans/a..", "/api/loans/%252E%252E/history", "/api/loans/..%2F..%2Fadmin"})
    void acceptsAnythingElse(String rawPath) {
        assertThat(SourcePathCheck.hasDotSegment(rawPath)).isFalse();
    }
}
