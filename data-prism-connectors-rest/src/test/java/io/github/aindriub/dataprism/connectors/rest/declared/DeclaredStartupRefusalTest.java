package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import org.junit.jupiter.api.AfterEach;
import io.github.aindriub.dataprism.annotations.DataPrismSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every code a declared source's startup can raise: the core type, no cause, a {@code where} naming the source
 * and key, and no configured value. Everything planted is invented.
 */
class DeclaredStartupRefusalTest {

    private static final List<String> PLANTED = List.of("PLANTED", "sentinel-secret-value");
    private final Harness server = new Harness();

    @AfterEach
    void stop() {
        server.close();
    }

    record Row(String name, Class<?> declared, String code, String where, List<String> properties) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static Row row(String name, Class<?> declared, String code, String where, String... properties) {
        return new Row(name, declared, code, where, List.of(properties));
    }

    static Stream<Row> codes() {
        return Stream.of(
                row("INVALID_DECLARED_SOURCE", Fixtures.IntegerParam.class, "INVALID_DECLARED_SOURCE", "loans"),
                // Raised by the guard during the startup probe, not by the static header check.
                row("SOURCE_HEADER_NOT_ALLOWED from the probe", Fixtures.AcceptCredential.class,
                        "SOURCE_HEADER_NOT_ALLOWED", "loans"),
                row("UNSUPPORTED_SOURCE_SETTING", Fixtures.RecordLoan.class, "UNSUPPORTED_SOURCE_SETTING",
                        "loans mtls.key-reference", "dataprism.sources.loans.mtls.key-reference=PLANTED"),
                row("INVALID_SOURCE_NAME", Fixtures.UppercaseName.class, "INVALID_SOURCE_NAME", "Loans"),
                row("INVALID_SOURCE_TIMEOUT", Fixtures.RecordLoan.class, "INVALID_SOURCE_TIMEOUT", "loans timeout",
                        "dataprism.sources.loans.timeout=PLANTED"),
                row("INVALID_SOURCE_URL", Fixtures.RecordLoan.class, "INVALID_SOURCE_URL", "loans base-url",
                        "dataprism.sources.loans.base-url=http://user:PLANTED@elsewhere.example"));
    }

    static Stream<Row> other() {
        return Stream.of(
                row("static header", Fixtures.MethodHeaderByValue.class, "SOURCE_HEADER_NOT_ALLOWED", "loans"),
                row("probe path outside base-url", Fixtures.RootPathVariable.class, "INVALID_DECLARED_SOURCE", "loans",
                        "dataprism.sources.loans.base-url=https://api.example.invalid/PLANTED/.."),
                row("upper-case scheme", Fixtures.RecordLoan.class, "INVALID_SOURCE_URL", "loans base-url",
                        "dataprism.sources.loans.base-url=HTTPS://api.example.invalid/PLANTED"),
                row("correlation header, record route", Fixtures.RecordLoan.class, "INVALID_CORRELATION_HEADER",
                        "dataprism.correlation.outbound.header",
                        "dataprism.correlation.outbound.header=PLANTED header"),
                row("correlation header, interface route", Fixtures.GetWithQueryParam.class,
                        "INVALID_CORRELATION_HEADER", "dataprism.correlation.outbound.header",
                        "dataprism.correlation.outbound.header=PLANTED header"),
                row("unparseable contentType", UnparseableContentType.class, "INVALID_DECLARED_SOURCE", "loans"),
                row("unparseable accept", UnparseableAccept.class, "INVALID_DECLARED_SOURCE", "loans"),
                row("refused subject header name", CredentialSubjectHeader.class, "SOURCE_HEADER_NOT_ALLOWED",
                        "loans"),
                // A blank name leaves only the class to name; its end is what tells classes apart.
                row("blank name", BlankName.class, "INVALID_SOURCE_NAME",
                        "..." + BlankName.class.getName().substring(BlankName.class.getName().length() - 61)));
    }

    @DataPrismSource(name = "loans")
    interface UnparseableContentType {
        @PostExchange(url = "/loans/lookup", contentType = "not a PLANTED type")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface UnparseableAccept {
        @GetExchange(url = "/loans", accept = "PLANTED")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface CredentialSubjectHeader {
        @GetExchange("/loans")
        Fixtures.Loan lookup(@RequestHeader("Authorization") String id);
    }

    @DataPrismSource(name = "")
    interface BlankName {
        @GetExchange("/loans")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource({"codes", "other"})
    @DisplayName("startup fails with the core type, its code and where, no cause and no configured value")
    void startupRefuses(Row row) {
        assertRefused(row);
    }

    /** Task 330: a class the scan finds but the class loader refuses. */
    @Test
    @DisplayName("a class that cannot be loaded keeps the end of its name in where")
    void unloadableClassKeepsTheEndOfItsName() {
        new ApplicationContextRunner()
                .withClassLoader(new FilteredClassLoader(TheSourceWhoseSimpleNameMustSurviveTheCut.class))
                .withUserConfiguration(ScansThisPackage.class)
                .withInitializer(context -> context.addBeanFactoryPostProcessor(
                        new DeclaredSourcesRegistrar(context.getEnvironment(), context)))
                .run(context -> {
                    assertThat(context).hasFailed();
                    Throwable thrown = context.getStartupFailure();
                    while (!(thrown instanceof StartupRefusalException) && thrown.getCause() != null) {
                        thrown = thrown.getCause();
                    }
                    assertThat(thrown).isExactlyInstanceOf(StartupRefusalException.class).hasNoCause()
                            .hasMessageStartingWith("INVALID_DECLARED_SOURCE: ");
                    assertThat(((StartupRefusalException) thrown).where()).startsWith("...")
                            .endsWith("TheSourceWhoseSimpleNameMustSurviveTheCut");
                });
    }

    @AutoConfigurationPackage(basePackageClasses = DeclaredStartupRefusalTest.class)
    static class ScansThisPackage {
    }

    @DataPrismSource(name = "unloadable")
    interface TheSourceWhoseSimpleNameMustSurviveTheCut {
        @GetExchange("/loans")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    private void assertRefused(Row row) {
        server.runner(row.declared()).withPropertyValues(row.properties().toArray(String[]::new)).run(context -> {
            assertThat(context).as(row.name()).hasFailed();
            Throwable thrown = context.getStartupFailure();
            for (Throwable t = thrown; t != null; t = t.getCause()) {
                assertThat(String.valueOf(t.getMessage())).as(row.name()).doesNotContain(PLANTED);
            }
            while (!(thrown instanceof StartupRefusalException) && thrown.getCause() != null) {
                thrown = thrown.getCause();
            }
            assertThat(thrown).as(row.name()).isExactlyInstanceOf(StartupRefusalException.class).hasNoCause()
                    .hasMessageStartingWith(row.code() + ": ");
            StartupRefusalException refusal = (StartupRefusalException) thrown;
            assertThat(refusal.code()).as(row.name()).isEqualTo(row.code());
            assertThat(refusal.where()).as(row.name()).isEqualTo(row.where());
        });
    }
}
