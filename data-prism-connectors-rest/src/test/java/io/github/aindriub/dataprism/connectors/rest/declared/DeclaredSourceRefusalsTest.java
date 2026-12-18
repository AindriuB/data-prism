package io.github.aindriub.dataprism.connectors.rest.declared;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Every startup refusal: its code, the class and method it names, and that no configured value is in it. */
class DeclaredSourceRefusalsTest {

    private static final String SENTINEL = "sentinel-secret-value";
    private final Harness server = new Harness();

    @AfterEach
    void stop() {
        server.close();
    }

    private static String refusal(org.springframework.boot.test.context.assertj.AssertableApplicationContext context) {
        assertThat(context).hasFailed();
        StringBuilder all = new StringBuilder();
        for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
            all.append(t.getMessage()).append('\n');
        }
        return all.toString();
    }

    private void refused(Class<?> declared, String code, String... mentions) {
        server.runner(declared).run(context -> assertThat(refusal(context))
                .contains(code + ":").contains(mentions).doesNotContain(SENTINEL));
    }

    // ---- parameter shapes ----

    static Stream<Arguments> allowedShapes() {
        return Stream.of(
                Arguments.of(Fixtures.GetWithPathVariable.class, "GET", "/loans/L-1", null),
                Arguments.of(Fixtures.GetWithQueryParam.class, "GET", "/loans", null),
                Arguments.of(Fixtures.GetWithHeader.class, "GET", "/loans/by-header", null),
                Arguments.of(Fixtures.PostWithStringBody.class, "POST", "/loans/lookup", "L-1"),
                Arguments.of(Fixtures.PostWithRecordBody.class, "POST", "/loans/lookup", "{\"loanId\":\"L-1\"}"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("allowedShapes")
    @DisplayName("each allowed parameter shape produces the request the interface declares")
    void allowedShape(Class<?> declared, String method, String path, String body) {
        server.runner(declared).run(context -> {
            assertThat(context).hasNotFailed();
            Harness.adapters(context).get(0)
                    .fetch(io.github.aindriub.dataprism.core.spi.DataRequest.of("LOAN", "L-1"));
            Harness.Seen seen = server.seen.get(0);
            assertThat(seen.method()).isEqualTo(method);
            assertThat(seen.rawPath()).isEqualTo(path);
            if (body != null) {
                assertThat(seen.body()).isEqualTo(body);
            }
        });
        if (declared == Fixtures.GetWithHeader.class) {
            assertThat(server.seen.get(0).headers().getFirst("X-Loan-Id")).isEqualTo("L-1");
        }
    }

    static Stream<Arguments> refusedShapes() {
        return Stream.of(
                Arguments.of(Fixtures.IntegerParam.class, "lookup"),
                Arguments.of(Fixtures.TwoComponentBody.class, "lookup"),
                Arguments.of(Fixtures.LongComponentBody.class, "lookup"),
                Arguments.of(Fixtures.UnannotatedString.class, "lookup"),
                Arguments.of(Fixtures.MapBody.class, "lookup"),
                Arguments.of(Fixtures.OptionalReturn.class, "lookup"),
                Arguments.of(Fixtures.UnexposedReturn.class, "lookup"),
                Arguments.of(Fixtures.AbsoluteUrl.class, "lookup"),
                Arguments.of(Fixtures.JoinedHost.class, "lookup"),
                Arguments.of(Fixtures.JoinedProtocolRelative.class, "lookup"),
                // two Spring binding annotations on one parameter (f-1v0h, f-tt23)
                Arguments.of(Fixtures.RecordBodyAlsoHeader.class, "lookup"),
                Arguments.of(Fixtures.StackedSessionHeaderParam.class, "lookup"),
                // the probe's sentinel subject is rejected by the record's constructor: fail closed
                Arguments.of(Fixtures.StrictBody.class, "lookup"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedShapes")
    @DisplayName("each refused shape gives INVALID_DECLARED_SOURCE naming the interface and method")
    void refusedShape(Class<?> declared, String method) {
        refused(declared, "INVALID_DECLARED_SOURCE", declared.getName() + "#" + method, "source loans");
    }

    @Test
    @DisplayName("an interface with two methods, or a default method, is refused")
    void wrongInterfaceShape() {
        refused(Fixtures.TwoMethods.class, "INVALID_DECLARED_SOURCE", Fixtures.TwoMethods.class.getName());
        refused(Fixtures.DefaultMethod.class, "INVALID_DECLARED_SOURCE", Fixtures.DefaultMethod.class.getName());
    }

    // ---- record and name rules ----

    @Test
    @DisplayName("a path on an interface, a record that is not exposed, and a class that is not a record are refused")
    void wrongDeclarations() {
        refused(Fixtures.InterfaceWithPath.class, "INVALID_DECLARED_SOURCE", Fixtures.InterfaceWithPath.class.getName());
        refused(Fixtures.NotExposed.class, "INVALID_DECLARED_SOURCE", Fixtures.NotExposed.class.getName());
        refused(Fixtures.NotARecord.class, "INVALID_DECLARED_SOURCE", Fixtures.NotARecord.class.getName());
    }

    @Test
    @DisplayName("a name outside [a-z][a-z0-9-]{0,63} is refused with INVALID_SOURCE_NAME, not by Spring")
    void nameOutsideGrammar() {
        refused(Fixtures.UppercaseName.class, "INVALID_SOURCE_NAME", Fixtures.UppercaseName.class.getName());
        refused(Fixtures.UnderscoreName.class, "INVALID_SOURCE_NAME", Fixtures.UnderscoreName.class.getName());
    }

    static Stream<String> badPaths() {
        return Stream.of("/loans", "/loans/{subject}/{subject}", "loans/{subject}", "/loans/{subject}?x=1",
                "/loans/{subject}#f", "https://elsewhere.example/{subject}", "//elsewhere.example/{subject}",
                "/loans/id-{subject}", "/loans/{subject}/{other}");
    }

    @ParameterizedTest(name = "path {0}")
    @MethodSource("badPaths")
    @DisplayName("a record path that is not relative with exactly one {subject} segment is refused")
    void badRecordPath(String path) {
        // The registrar's own check, on the same rule the registrar applies at startup.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> DeclaredSourcesRegistrar
                .requireSubjectPathForTest(path)).hasMessageContaining("INVALID_DECLARED_SOURCE");
    }

    @Test
    @DisplayName("two declarations of one name are refused, naming both classes")
    void duplicateName() {
        server.runnerFor(List.of(Fixtures.RecordLoan.class, Fixtures.GetWithPathVariable.class), "2s")
                .run(context -> assertThat(refusal(context)).contains("INVALID_DECLARED_SOURCE:")
                        .contains(Fixtures.RecordLoan.class.getName())
                        .contains(Fixtures.GetWithPathVariable.class.getName()));
    }

    @Test
    @DisplayName("a declared name that another adapter also answers to is refused")
    void nameClashWithAnotherAdapter() {
        var other = new io.github.aindriub.dataprism.core.spi.DataSourceAdapter<Fixtures.Loan>() {
            @Override public String sourceName() { return "loans"; }
            @Override public Class<Fixtures.Loan> responseType() { return Fixtures.Loan.class; }
            @Override public Fixtures.Loan fetch(io.github.aindriub.dataprism.core.spi.DataRequest request) {
                return null;
            }
        };
        server.runner(Fixtures.RecordLoan.class)
                .withBean("handWritten", io.github.aindriub.dataprism.core.spi.DataSourceAdapter.class, () -> other)
                .run(context -> assertThat(refusal(context)).contains("INVALID_DECLARED_SOURCE:")
                        .contains("source loans"));
    }

    // ---- settings ----

    private ApplicationContextRunner bare(Class<?> declared) {
        return new ApplicationContextRunner().withInitializer(context -> context.addBeanFactoryPostProcessor(
                new DeclaredSourcesRegistrar(context.getEnvironment(), context, List.of(declared))));
    }

    @Test
    @DisplayName("a missing base-url or timeout refuses with the existing codes, naming the property")
    void missingSettings() {
        bare(Fixtures.RecordLoan.class).run(context -> assertThat(refusal(context))
                .contains("INVALID_SOURCE_URL:").contains("dataprism.sources.loans.base-url"));
        bare(Fixtures.RecordLoan.class).withPropertyValues("dataprism.sources.loans.base-url=" + server.baseUrl(),
                        "dataprism.transport.fixture-development=true")
                .run(context -> assertThat(refusal(context))
                        .contains("INVALID_SOURCE_TIMEOUT:").contains("dataprism.sources.loans.timeout"));
    }

    @Test
    @DisplayName("a plaintext base-url outside fixture development refuses, without repeating the URL")
    void plaintextBaseUrl() {
        bare(Fixtures.RecordLoan.class).withPropertyValues("dataprism.sources.loans.base-url=http://user:"
                        + SENTINEL + "@elsewhere.example", "dataprism.sources.loans.timeout=2s")
                .run(context -> assertThat(refusal(context)).contains("INVALID_SOURCE_URL:")
                        .doesNotContain(SENTINEL).doesNotContain("elsewhere"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unsupportedSettings")
    @DisplayName("mtls and service-credential-reference are not silently ignored: startup refuses, naming the property")
    void unsupportedSetting(String property) {
        server.runner(Fixtures.RecordLoan.class).withPropertyValues(property + "=" + SENTINEL)
                .run(context -> assertThat(refusal(context)).contains("UNSUPPORTED_SOURCE_SETTING:")
                        .contains(property).doesNotContain(SENTINEL));
    }

    static Stream<String> unsupportedSettings() {
        return Stream.of("dataprism.sources.loans.service-credential-reference",
                "dataprism.sources.loans.mtls.key-reference", "dataprism.sources.loans.mtls.trust-reference");
    }
}
