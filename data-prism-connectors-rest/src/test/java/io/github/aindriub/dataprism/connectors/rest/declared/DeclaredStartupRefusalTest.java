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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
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
                row("probe path outside base-url", Fixtures.RootPathVariable.class, "INVALID_DECLARED_SOURCE",
                        "loans base-url", "dataprism.sources.loans.base-url=https://api.example.invalid/PLANTED/.."),
                row("upper-case scheme", Fixtures.RecordLoan.class, "INVALID_SOURCE_URL", "loans base-url",
                        "dataprism.sources.loans.base-url=HTTPS://api.example.invalid/PLANTED"),
                row("correlation header, record route", Fixtures.RecordLoan.class, "INVALID_CORRELATION_HEADER",
                        "dataprism.correlation.outbound.header",
                        "dataprism.correlation.outbound.header=PLANTED header"),
                row("correlation header, interface route", Fixtures.GetWithQueryParam.class,
                        "INVALID_CORRELATION_HEADER", "dataprism.correlation.outbound.header",
                        "dataprism.correlation.outbound.header=PLANTED header"),
                row("unparseable contentType", UnparseableContentType.class, "INVALID_DECLARED_SOURCE",
                        "loans startup probe (InvalidMediaTypeException)"),
                row("unparseable accept", UnparseableAccept.class, "INVALID_DECLARED_SOURCE",
                        "loans startup probe (InvalidMediaTypeException)"),
                row("refused subject header name", CredentialSubjectHeader.class, "SOURCE_HEADER_NOT_ALLOWED",
                        "loans"),
                // A blank name leaves only the class to name; its end is what tells classes apart.
                row("blank name", BlankName.class, "INVALID_SOURCE_NAME",
                        "..." + BlankName.class.getName().substring(BlankName.class.getName().length() - 61)));
    }

    /** What the startup probe refuses: {@code where} names the part of the declaration at fault. */
    static Stream<Row> probe() {
        return Stream.of(
                probed("record constructor", ConstructorRefuses.class, "@RequestBody constructor"),
                probed("lost @PathVariable", LostPathVariable.class, "@PathVariable"),
                probed("String body", StringBodyNotPlain.class, "@RequestBody Content-Type"),
                probed("form", FormInUrl.class, "@RequestParam Content-Type"),
                probed("US-ASCII record body", UsAsciiRecord.class, "@RequestBody Content-Type"),
                probed("disagreeing types", DisagreeingTypes.class, "@RequestBody Content-Type"),
                probed("unreadable type", UnreadableType.class, "@RequestBody Content-Type"),
                probed("dot segment in the url", DotSegmentUrl.class, "url"),
                probed("url outside base-url", UrlOutsideBase.class, "url",
                        "dataprism.sources.loans.base-url=https://api.example.invalid/PLANTED"),
                probed("unfilled variable", UnfilledVariable.class, "startup probe (IllegalArgumentException)"),
                probed("no converter", NoConverter.class, "startup probe (RestClientException)"),
                probed("unwritable record", UnwritableRecord.class,
                        "startup probe (HttpMessageNotWritableException)"),
                probed("failure with no name", NamelessFailure.class, "startup probe"),
                // The name is cut to 64 characters, as StrictYaml shows any name.
                probed("failure with a long name", LongNamedFailure.class,
                        "startup probe (" + LongNameOfAFailureThatIsCutBecauseItIsLongerThanSixtyFourCharacters.class
                                .getSimpleName().substring(0, 64) + ")"));
    }

    private static Row probed(String name, Class<?> declared, String part, String... properties) {
        return row(name, declared, "INVALID_DECLARED_SOURCE", "loans " + part, properties);
    }

    @DataPrismSource(name = "loans")
    interface ConstructorRefuses {
        @PostExchange(url = "/PLANTED", contentType = "application/vnd.PLANTED+json")
        Fixtures.Loan lookup(@RequestBody Fixtures.StrictQuery query);
    }

    @DataPrismSource(name = "loans")
    interface LostPathVariable {
        @GetExchange("/PLANTED")
        Fixtures.Loan lookup(@PathVariable("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface StringBodyNotPlain {
        @PostExchange(url = "/PLANTED", contentType = "application/PLANTED")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    @DataPrismSource(name = "loans")
    interface FormInUrl {
        @PostExchange(url = "/PLANTED", contentType = "application/x-www-form-urlencoded;v=PLANTED")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface UsAsciiRecord {
        @PostExchange(url = "/PLANTED", contentType = "application/json;charset=US-ASCII;v=PLANTED")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface DisagreeingTypes {
        @PostExchange(url = "/PLANTED", contentType = "application/json;v=PLANTED",
                headers = "Content-Type=application/json;charset=ISO-8859-1")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface UnreadableType {
        @PostExchange(url = "/PLANTED", contentType = "application/json",
                headers = "Content-Type=application/json;charset=PLANTED")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface DotSegmentUrl {
        @GetExchange("/PLANTED/../{id}")
        Fixtures.Loan lookup(@PathVariable("id") String id);
    }

    /** With no leading slash the url runs on from the last segment of base-url. */
    @DataPrismSource(name = "loans")
    interface UrlOutsideBase {
        @GetExchange("PLANTED/{id}")
        Fixtures.Loan lookup(@PathVariable("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface UnfilledVariable {
        @GetExchange("/PLANTED/{region}/{id}")
        Fixtures.Loan lookup(@PathVariable("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface NoConverter {
        @PostExchange(url = "/PLANTED", contentType = "text/plain;v=PLANTED")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    record Unwritable(String loanId) {
        @Override
        public String loanId() {
            throw new IllegalStateException("PLANTED");
        }
    }

    @DataPrismSource(name = "loans")
    interface UnwritableRecord {
        @PostExchange("/PLANTED")
        Fixtures.Loan lookup(@RequestBody Unwritable query);
    }

    /** Jackson passes an Error on as it is, so these reach the probe under their own class. */
    record Nameless(String loanId) {
        @Override
        public String loanId() {
            throw new AssertionError() {
            };
        }
    }

    @DataPrismSource(name = "loans")
    interface NamelessFailure {
        @PostExchange("/PLANTED")
        Fixtures.Loan lookup(@RequestBody Nameless query);
    }

    static final class LongNameOfAFailureThatIsCutBecauseItIsLongerThanSixtyFourCharacters extends AssertionError {
    }

    record LongNamed(String loanId) {
        @Override
        public String loanId() {
            throw new LongNameOfAFailureThatIsCutBecauseItIsLongerThanSixtyFourCharacters();
        }
    }

    @DataPrismSource(name = "loans")
    interface LongNamedFailure {
        @PostExchange("/PLANTED")
        Fixtures.Loan lookup(@RequestBody LongNamed query);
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
    @MethodSource({"codes", "other", "probe"})
    @DisplayName("startup fails with the core type, its code and where, no cause and no configured value")
    void startupRefuses(Row row) {
        assertRefused(row);
    }

    private static final String ENCODED_BASE = "dataprism.sources.loans.base-url=https://api.example.invalid/PLANTED%20x";

    /** Task 333: under an encoded base-url, {@code where} still names the part at fault. */
    static Stream<Row> basePath() {
        return Stream.of(
                probed("encoded dot segment in base-url", Fixtures.GetWithPathVariable.class, "base-url",
                        "dataprism.sources.loans.base-url=https://api.example.invalid/PLANTED/%2e%2e/x"),
                probed("base-url ending in an encoded dot segment", Fixtures.GetWithPathVariable.class, "base-url",
                        "dataprism.sources.loans.base-url=https://api.example.invalid/PLANTED/.%2E"),
                probed("no leading slash, encoded base-url", UrlOutsideBase.class, "url", ENCODED_BASE),
                probed("url that becomes a host", SlashOnType.class, "url", ENCODED_BASE),
                probed("dot segment in the url, encoded base-url", DotSegmentUrl.class, "url", ENCODED_BASE),
                probed("regex url variable", RegexUrl.class, "startup probe (IllegalArgumentException)",
                        "dataprism.sources.loans.base-url=https://api.example.invalid/PLANTED"));
    }

    @DataPrismSource(name = "loans")
    @HttpExchange("/")
    interface SlashOnType {
        @GetExchange("/loans/{id}")
        Fixtures.Loan lookup(@PathVariable("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface RegexUrl {
        @GetExchange("{region:.*}")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("basePath")
    void startupRefusesUnderABasePath(Row row) {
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
