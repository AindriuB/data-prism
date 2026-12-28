package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Proves {@link DataPrismConfigurationFailureAnalyzer} is actually reached — registered via
 * {@code META-INF/spring.factories} and invoked by {@link org.springframework.boot.SpringApplication}
 * itself, not exercised by calling the analyzer directly — for two of the three refusal
 * families the task requires: the {@code BeanFactoryPostProcessor} family ({@code
 * UNSUPPORTED_IDENTITY_RESOLVER}, refused by the identity-resolver preflight) and {@link DataPrismProperties#validate()}. The third family, the
 * contract validator's {@code MISSING_SOURCE_ADAPTER}, needs a real servlet web application (this
 * module carries no embedded container on its test classpath) and is proven instead in {@code
 * data-prism-server}'s {@code ConfigurationRefusalMessageIT}, against the packaged distribution.
 *
 * <p>Every test here runs {@code dataprism.transport.mode=stdio} with {@code
 * fixture-development=true}: that combination lets {@link org.springframework.boot.WebApplicationType#NONE}
 * pass {@code dataPrismMcpTransportPreflight} (stdio is exempt) without ever registering a
 * usable transport — a state {@code dataPrismStdioTransportRefused} always refuses on its own,
 * but only once bean creation reaches it, which is after the refusal this test wants to observe.
 * It also lets {@link DataPrismProperties#validate()} skip every {@code protectedDeployment()}
 * check (JWT, caller claims, privacy, audit, metrics, Hazelcast), so a minimal property set is
 * enough to reach {@code validateSources()} — the one {@code validate()} check that still runs
 * unconditionally.
 */
@ExtendWith(OutputCaptureExtension.class)
class DataPrismConfigurationFailureAnalyzerTest {

    @Test
    void aBeanFactoryPostProcessorRefusalPrintsAnOperatorFacingBlockWithNoStackFrame(CapturedOutput output) {
        assertThrows(Throwable.class, () -> run(OneAdapterOnly.class, "--dataprism.identity.resolver=whatever"));

        assertOperatorFacingBlock(output.getOut(), "UNSUPPORTED_IDENTITY_RESOLVER");
    }

    @Test
    void aDataPrismPropertiesValidateRefusalGetsTheSameTreatment(CapturedOutput output) {
        assertThrows(Throwable.class, () -> run(ReviewedFixtureIntegrations.class,
                "--dataprism.sources.customer.base-url=https://customer.example",
                "--dataprism.sources.customer.timeout=0s"));

        assertOperatorFacingBlock(output.getOut(), "INVALID_SOURCE_TIMEOUT");
    }

    /**
     * {@code refuse("INVALID_SOURCE_TIMEOUT", name)} passes the configured source's own map key
     * as the detail text — exactly the shape of a configured value the analyzer must never
     * repeat. This plants a distinctive one and asserts it never reaches the rendered block,
     * only the stable code does.
     */
    @Test
    void aDistinctiveConfiguredValueNeverReachesTheRenderedBlock(CapturedOutput output) {
        assertThrows(Throwable.class, () -> run(ReviewedFixtureIntegrations.class,
                "--dataprism.sources.DISTINCTIVE_MARKER_NOT_AN_APPROVED_VALUE.base-url=https://customer.example",
                "--dataprism.sources.DISTINCTIVE_MARKER_NOT_AN_APPROVED_VALUE.timeout=0s"));

        String printed = output.getOut();
        assertOperatorFacingBlock(printed, "INVALID_SOURCE_TIMEOUT");
        assertThat(printed).doesNotContain("DISTINCTIVE_MARKER_NOT_AN_APPROVED_VALUE");
    }

    private static final String SENTINEL = "zz-sentinel-7f3a";
    private static final String PAGE = "https://aindriub.github.io/data-prism/configuration/#";
    private static final String INTRO = "Data Prism refused to start: a required piece of deployment configuration is "
            + "missing, invalid, or unsafe.\n\nRefusal: ";
    private static final String DEMO = "\nFor a runnable, fully configured demo to compare against, see docs/quickstart.md.";

    static List<String> startupCodes() {
        return RefusalGuideCoverageTest.startupCodes();
    }

    @ParameterizedTest
    @MethodSource("startupCodes")
    void everyStartupCodeRendersItsHintAndNeverTheDetail(String code) {
        RefusalGuide.Hint hint = RefusalGuide.hint(code).orElseThrow(() -> new AssertionError("no hint: " + code));
        IllegalStateException cause = new IllegalStateException(SENTINEL);

        for (FailureAnalysis analysis : List.of(
                new DataPrismConfigurationFailureAnalyzer()
                        .analyze(new DataPrismConfigurationException(code, SENTINEL, cause)),
                new StartupRefusalFailureAnalyzer().analyze(new StartupRefusalException(code, "a-source", SENTINEL)))) {
            assertThat(text(analysis))
                    .contains(": " + code, hint.place(), "Example: " + hint.example() + "\n",
                            PAGE + code.toLowerCase(Locale.ROOT) + " ")
                    .doesNotContain(SENTINEL);
        }
    }

    @Test
    void theWholeTextForAMissingHmacKeyReference() {
        assertWholeText(new DataPrismConfigurationException("MISSING_HMAC_KEY_REFERENCE", SENTINEL), null,
                "property dataprism.privacy.hmac-key.key-id, with exactly one of "
                        + "dataprism.privacy.hmac-key.environment-variable and dataprism.privacy.hmac-key.provider-reference",
                "dataprism.privacy.hmac-key: {key-id: privacy1, environment-variable: DATAPRISM_HMAC_KEY} # and no "
                        + "provider-reference beside it", "missing_hmac_key_reference");
    }

    @Test
    void theWholeTextForAMissingAuditSink() {
        assertWholeText(new DataPrismConfigurationException("MISSING_AUDIT_SINK", SENTINEL), null,
                "property dataprism.audit.sink: hash-chained, slf4j or approved-sink. hash-chained writes a tamper-evident "
                        + "chain and needs dataprism.audit.file-path or dataprism.audit.directory; slf4j writes log lines "
                        + "with no chain; approved-sink is your own AuditSink bean",
                "dataprism.audit: {sink: hash-chained, file-path: /var/log/dataprism/audit.log}", "missing_audit_sink");
    }

    @Test
    void theWholeTextForAMissingJwtIssuer() {
        assertWholeText(new DataPrismConfigurationException("MISSING_JWT_ISSUER", SENTINEL), null,
                "property spring.security.oauth2.resourceserver.jwt.issuer-uri",
                "spring.security.oauth2.resourceserver.jwt.issuer-uri: https://issuer.example", "missing_jwt_issuer");
    }

    @Test
    void theWholeTextForARecursiveDescentPath() {
        assertWholeText(new StartupRefusalException("JSON_PATH_RECURSIVE_DESCENT", "customers fields", SENTINEL),
                "customers fields", "json-sources key a key under fields, or subject-json-path: write every step",
                "$.orders[*].sku", "json_path_recursive_descent");
    }

    @Test
    void theAnchorDoesNotDependOnTheHostsLocale() {
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            assertThat(new DataPrismConfigurationFailureAnalyzer()
                    .analyze(new DataPrismConfigurationException("MISSING_JWT_ISSUER", SENTINEL)).getAction())
                    .contains(PAGE + "missing_jwt_issuer ");
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void aCoreRefusalWithNothingToNameHasNoWhereLine() {
        FailureAnalysis analysis = new StartupRefusalFailureAnalyzer()
                .analyze(new StartupRefusalException("MISSING_AUDIT_SINK", "", SENTINEL));

        assertThat(analysis.getDescription()).isEqualTo(INTRO + "StartupRefusalException: MISSING_AUDIT_SINK");
    }

    @Test
    void aCodeWithoutAHintKeepsTheGeneralText() {
        FailureAnalysis analysis = new DataPrismConfigurationFailureAnalyzer()
                .analyze(new DataPrismConfigurationException("NOT_A_KNOWN_CODE", SENTINEL));

        assertThat(analysis.getDescription())
                .isEqualTo(INTRO + "DataPrismConfigurationException: NOT_A_KNOWN_CODE");
        assertThat(analysis.getAction()).isEqualTo("Supply the configuration this refusal names. See the deployment "
                + "contract in docs/configuration.md for what `NOT_A_KNOWN_CODE` requires, and docs/quickstart.md for a "
                + "runnable, fully-configured demo to compare against.");
    }

    @Test
    void aCoreRefusalPrintsItsBlockWithWhereAndNoStackFrame(CapturedOutput output) {
        assertThrows(Throwable.class, () -> refusedBy(new StartupRefusalException("JSON_SOURCE_TIMEOUT_INVALID",
                "customers timeout", SENTINEL)));

        assertThat(output.getOut()).contains("APPLICATION FAILED TO START",
                        "StartupRefusalException: JSON_SOURCE_TIMEOUT_INVALID", "Where: customers timeout",
                        "json-sources key timeout of the entry")
                .doesNotContain(SENTINEL, "\tat io.github.aindriub.dataprism", "\tat org.springframework");
    }

    /** The connector is not on this classpath: the server's ConfigurationRefusalMessageIT starts it for real. */
    @Test
    void theLineOfAYamlSyntaxErrorReachesTheBlockThroughWhere(CapturedOutput output) {
        assertThrows(Throwable.class, () -> refusedBy(new StartupRefusalException("JSON_SOURCE_CONFIG_INVALID",
                "file:/etc/dataprism/second.yaml, at or after line 7", SENTINEL)));

        assertThat(output.getOut()).contains("Where: file:/etc/dataprism/second.yaml, at or after line 7")
                .doesNotContain(SENTINEL);
    }

    /** The block never prints the message, so the hint is where the causes are. */
    @Test
    void theHintOfAnUnusableTlsStoreNamesItsFourCauses() {
        assertThat(RefusalGuide.hint("JSON_SOURCE_TLS_UNUSABLE").orElseThrow().place()).contains(
                "the file can be read", "the password and store-type match the store", "the store is not damaged",
                "the variable that holds the password is set");
    }

    @ParameterizedTest
    @CsvSource({
            "UNKNOWN_AUDIT_SINK,      dataprism.audit.sink",
            "UNKNOWN_METRICS_SINK,    dataprism.metrics.sink",
            "UNKNOWN_CAPABILITY,      dataprism.security-policy.roles.investigator[0]",
            "UNKNOWN_PRIVACY_PROFILE, dataprism.privacy.profile"})
    void aRefusedValueReachesNeitherTheBlockNorTheLog(String code, String property, CapturedOutput output) {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                        io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(DataPrismAutoConfigurationTest.ReviewedHttpIntegrations.class)
                .withPropertyValues(protectedDeployment())
                .withPropertyValues(property + "=" + SENTINEL)
                .run(result -> {
                    FailureAnalysis analysis =
                            new DataPrismConfigurationFailureAnalyzer().analyze(result.getStartupFailure());
                    assertThat(text(analysis)).contains(": " + code).doesNotContain(SENTINEL);
                });

        assertThat(output.getAll()).doesNotContain(SENTINEL);
    }

    private static String text(FailureAnalysis analysis) {
        return analysis.getDescription() + "\n" + analysis.getAction();
    }

    private static void assertWholeText(RuntimeException refusal, String where, String set, String example,
                                        String anchor) {
        boolean core = refusal instanceof StartupRefusalException;
        FailureAnalysis analysis = core ? new StartupRefusalFailureAnalyzer().analyze(refusal)
                : new DataPrismConfigurationFailureAnalyzer().analyze(refusal);
        String code = core ? ((StartupRefusalException) refusal).code()
                : ((DataPrismConfigurationException) refusal).code();

        assertThat(analysis.getDescription()).isEqualTo(INTRO + refusal.getClass().getSimpleName() + ": " + code
                + (where == null ? "" : "\nWhere: " + where));
        assertThat(analysis.getAction()).isEqualTo("Set: " + set + "\nExample: " + example + "\nRead: " + PAGE + anchor
                + " (docs/configuration.md)" + DEMO);
        assertThat(analysis.getCause()).isSameAs(refusal);
    }

    private static void refusedBy(RuntimeException refusal) {
        new SpringApplicationBuilder(Object.class).web(WebApplicationType.NONE)
                .initializers(context -> {
                    throw refusal;
                })
                .run("--spring.main.banner-mode=off");
    }

    private static String[] protectedDeployment() {
        return new String[] {
                "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example",
                "spring.security.oauth2.resourceserver.jwt.audiences=mcp",
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.example/jwks",
                "dataprism.security.caller-claims.principal=sub", "dataprism.security.caller-claims.roles=roles",
                "dataprism.security.caller-claims.investigation=case_id",
                "dataprism.security-policy.case-authorisation=token-trusted",
                "dataprism.security-policy.client-allowlist=unrestricted",
                "dataprism.security-policy.purposes[0]=investigation",
                "dataprism.security-policy.roles.investigator[0]=GET_ENTITY_CONTEXT",
                "dataprism.security-policy.role-sources.investigator[0]=*",
                "dataprism.privacy.profile=DEFAULT", "dataprism.privacy.scope-lifetime=8h",
                "dataprism.privacy.hmac-key.key-id=v1",
                "dataprism.privacy.hmac-key.environment-variable=DATAPRISM_HMAC_KEY_REF",
                "dataprism.audit.sink=approved-sink", "dataprism.audit.writer-id=test",
                "dataprism.metrics.sink=micrometer", "dataprism.hazelcast.topology=single-node",
                "dataprism.sources.customer.base-url=https://customer.example",
                "dataprism.sources.customer.timeout=2s"};
    }

    private static void assertOperatorFacingBlock(String printed, String code) {
        assertThat(printed).as(printed).contains("APPLICATION FAILED TO START");
        assertThat(printed).as(printed).contains("DataPrismConfigurationException: " + code);
        assertThat(printed).as(printed).contains("docs/configuration.md");
        assertThat(printed).as(printed).contains("docs/quickstart.md");
        assertThat(printed).as(printed).doesNotContain("\tat io.github.aindriub.dataprism");
        assertThat(printed).as(printed).doesNotContain("\tat org.springframework");
    }

    private static ConfigurableApplicationContext run(Class<?> userConfiguration, String... extraArgs) {
        SpringApplicationBuilder builder = new SpringApplicationBuilder(DataPrismAutoConfiguration.class,
                userConfiguration)
                .web(WebApplicationType.NONE);
        java.util.List<String> args = new java.util.ArrayList<>(java.util.List.of(
                "--spring.main.banner-mode=off",
                "--dataprism.transport.mode=stdio",
                "--dataprism.transport.fixture-development=true"));
        args.addAll(java.util.List.of(extraArgs));
        return builder.run(args.toArray(String[]::new));
    }

    @Configuration(proxyBeanMethods = false)
    static class ReviewedFixtureIntegrations {
        @Bean
        IdentityResolver identities() {
            return new PassThroughIdentityResolver();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class OneAdapterOnly {
        @Bean
        DataSourceAdapter<TestPayload> customerAdapter() {
            return new DataSourceAdapter<>() {
                @Override public String sourceName() { return "customer"; }
                @Override public Class<TestPayload> responseType() { return TestPayload.class; }
                @Override public TestPayload fetch(DataRequest request) { return null; }
            };
        }
    }
}
