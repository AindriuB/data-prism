package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.limits.ScopeBudget;
import io.github.aindriub.dataprism.oversight.OversightState;
import io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.hazelcast.core.Hazelcast;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The six low-stakes settings default, everything that is a security decision stays required, and the
 * startup report says what was defaulted.
 */
@ExtendWith(OutputCaptureExtension.class)
class DefaultedSettingsConfigurationTest {
    static final String SENTINEL = "SENTINEL-HMAC-KEY-MATERIAL-0123456789abcdef";

    /** One source, no identity resolver (so the default applies), and every integration bean a deployment supplies. */
    @Configuration(proxyBeanMethods = false)
    static class Integrations {
        @Bean
        DataSourceAdapter<TestPayload> customerAdapter() {
            return new DataSourceAdapter<>() {
                public String sourceName() { return "customer"; }
                public Class<TestPayload> responseType() { return TestPayload.class; }
                public TestPayload fetch(DataRequest request) { return null; }
            };
        }
        @Bean HmacKeyReferenceResolver keys() { return (id, reference) -> SENTINEL.getBytes(); }
        @Bean AuditSink audit() { return event -> { }; }
        @Bean PrivacyMetrics metrics() { return PrivacyMetrics.none(); }
        @Bean McpTransportContextExtractor<HttpServletRequest> callerExtractor() {
            return request -> McpTransportContext.EMPTY;
        }
    }

    /** Every still-required setting, and none of the defaulted ones. */
    static Map<String, String> required() {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("spring.security.oauth2.resourceserver.jwt.issuer-uri", "https://issuer.example");
        p.put("spring.security.oauth2.resourceserver.jwt.audiences", "mcp");
        p.put("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", "https://issuer.example/jwks");
        p.put("dataprism.security.caller-claims.principal", "sub");
        p.put("dataprism.security.caller-claims.roles", "roles");
        p.put("dataprism.security.caller-claims.investigation", "case_id");
        p.put("dataprism.security-policy.case-authorisation", "token-trusted");
        p.put("dataprism.security-policy.client-allowlist", "unrestricted");
        p.put("dataprism.security-policy.purposes[0]", "investigation");
        p.put("dataprism.security-policy.roles.investigator[0]", "GET_ENTITY_CONTEXT");
        p.put("dataprism.security-policy.role-sources.investigator[0]", "*");
        p.put("dataprism.privacy.hmac-key.key-id", "v1");
        p.put("dataprism.privacy.hmac-key.environment-variable", "DATAPRISM_HMAC_KEY_REF");
        p.put("dataprism.audit.sink", "approved-sink");
        p.put("dataprism.audit.writer-id", "test");
        p.put("dataprism.metrics.sink", "micrometer");
        p.put("dataprism.sources.customer.base-url", "https://customer.example");
        p.put("dataprism.sources.customer.timeout", "2s");
        return p;
    }

    static String[] asArray(Map<String, String> properties) {
        return properties.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toArray(String[]::new);
    }

    static WebApplicationContextRunner runner(Map<String, String> properties) {
        return new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class, JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(Integrations.class)
                .withPropertyValues(asArray(properties));
    }

    static Throwable root(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    @Test
    void starts_with_none_of_the_defaulted_keys_set_and_uses_the_defaults() {
        runner(required()).run(result -> {
            assertThat(result).hasNotFailed();
            DataPrismProperties properties = result.getBean(DataPrismProperties.class);
            assertThat(properties.getPrivacy().getProfile()).isEqualTo("DEFAULT");
            assertThat(properties.getPrivacy().getScopeLifetime()).isEqualTo(Duration.ofHours(8));
            assertThat(properties.getHazelcast().getTopology()).isEqualTo("single-node");
            assertThat(properties.getTransport().getMode()).isEqualTo(TransportProperties.Mode.HTTP);
            assertThat(result.getBean(IdentityResolver.class)).isInstanceOf(DefaultedPassThroughIdentityResolver.class);
        });
    }

    @Test
    void each_defaulted_key_set_explicitly_overrides_its_default() {
        runner(required()).withPropertyValues("dataprism.privacy.scope-lifetime=PT1H").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(DataPrismProperties.class).getPrivacy().getScopeLifetime())
                    .isEqualTo(Duration.ofHours(1));
        });
        runner(required()).withPropertyValues("dataprism.identity.resolver=pass-through").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(IdentityResolver.class).getClass()).isEqualTo(PassThroughIdentityResolver.class);
        });
        runner(required()).withPropertyValues("dataprism.hazelcast.topology=single-node").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(DataPrismProperties.class).getHazelcast().getTopology()).isEqualTo("single-node");
        });
        // A key that is read takes effect: these values would be accepted if the default were still used.
        runner(required()).withPropertyValues("dataprism.privacy.profile=NO_SUCH_PROFILE").run(result ->
                assertThat(root(result.getStartupFailure()).getMessage()).startsWith("UNKNOWN_PRIVACY_PROFILE"));
        runner(required()).withPropertyValues("dataprism.transport.mode=stdio").run(result ->
                assertThat(root(result.getStartupFailure()).getMessage()).startsWith("STDIO_DEVELOPMENT_ONLY"));
        runner(required()).withPropertyValues("dataprism.hazelcast.topology=embedded").run(result ->
                assertThat(root(result.getStartupFailure()).getMessage()).startsWith("MISSING_CLUSTER_NAME"));
    }

    // ---- what stays required ---------------------------------------------------------------------------------

    @ParameterizedTest(name = "removing {0} alone refuses {1}")
    @CsvSource({
            "dataprism.privacy.hmac-key.key-id, MISSING_HMAC_KEY_REFERENCE",
            "dataprism.security.caller-claims.principal, MISSING_CALLER_CLAIM",
            "dataprism.security-policy.purposes[0], EMPTY_PURPOSE_LIST",
            "dataprism.security.caller-claims.roles, MISSING_CALLER_CLAIM",
            "dataprism.security.caller-claims.investigation, MISSING_CALLER_CLAIM",
            "dataprism.security-policy.roles.investigator[0], MISSING_ROLE_POLICY",
            "dataprism.audit.sink, MISSING_AUDIT_SINK",
            "dataprism.security-policy.case-authorisation, MISSING_CASE_AUTHORIZER",
            "spring.security.oauth2.resourceserver.jwt.issuer-uri, MISSING_JWT_ISSUER",
            "spring.security.oauth2.resourceserver.jwt.audiences, MISSING_JWT_AUDIENCE",
            "dataprism.audit.writer-id, MISSING_AUDIT_WRITER"})
    void a_security_decision_is_still_required(String removed, String code) {
        Map<String, String> properties = required();
        assertThat(properties.remove(removed)).isNotNull();
        runner(properties).run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()).getMessage()).startsWith(code);
        });
    }

    // ---- topology --------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0} without embedded refuses, whether the topology is unset or single-node")
    @CsvSource({
            "dataprism.hazelcast.join.mode, none",
            "dataprism.hazelcast.join.members[0], 10.0.0.1",
            "dataprism.hazelcast.member.interface, 10.0.0.*",
            "dataprism.hazelcast.cluster-name, orders",
            "dataprism.hazelcast.security.cluster-key.key-id, k1",
            "dataprism.hazelcast.security.name-key.key-id, k2",
            "dataprism.hazelcast.trusted-network, true",
            "dataprism.hazelcast.approval-minimum-members, 2",
            "dataprism.hazelcast.lock-timeout, PT5S",
            "dataprism.hazelcast.approval-sweep-interval, PT10M"})
    void a_cluster_setting_without_an_embedded_topology_is_refused_by_name(String property, String value) {
        String expected = property.replace("[0]", "");
        runner(required()).withPropertyValues(property + "=" + value).run(result -> assertRefusedNaming(result, expected));
        runner(required()).withPropertyValues(property + "=" + value, "dataprism.hazelcast.topology=single-node")
                .run(result -> assertRefusedNaming(result, expected));
        runner(required()).withPropertyValues(property + "=" + value, "dataprism.hazelcast.topology=embedded")
                .run(result -> {
                    if (result.getStartupFailure() != null) {
                        assertThat(root(result.getStartupFailure()).getMessage())
                                .doesNotStartWith("CLUSTER_SETTINGS_IGNORED");
                    }
                });
    }

    private static void assertRefusedNaming(
            org.springframework.boot.test.context.assertj.AssertableWebApplicationContext result, String property) {
        assertThat(result).hasFailed();
        String message = root(result.getStartupFailure()).getMessage();
        assertThat(message).startsWith("CLUSTER_SETTINGS_IGNORED").contains(property)
                .contains("dataprism.hazelcast.topology: embedded");
    }

    @Test
    void re_identification_without_an_explicit_embedded_topology_still_refuses() {
        runner(required()).withPropertyValues("dataprism.reidentification.enabled=true",
                "dataprism.hazelcast.reidentification-enabled=true",
                "dataprism.hazelcast.reidentification-controls-reference=reviewed-controls").run(result -> {
                    assertThat(result).hasFailed();
                    assertThat(root(result.getStartupFailure()).getMessage())
                            .startsWith("REIDENTIFICATION_REQUIRES_CLUSTER");
                });
    }

    // ---- load order (amendment 4) ----------------------------------------------------------------------------

    @AfterEach
    void stopClusterMembers() {
        Hazelcast.shutdownAll();
    }

    /** The starter, Boot's real resource-server configuration and unordered extensions, sorted by Boot's sorter. */
    private static WebApplicationContextRunner withExtensions(Class<?>... extensions) {
        return runner(required())
                .withConfiguration(AutoConfigurations.of(OAuth2ResourceServerAutoConfiguration.class))
                .withConfiguration(AutoConfigurations.of(extensions));
    }

    @ParameterizedTest
    @ValueSource(classes = {org.acme.OrgAcme.Resolver.class, uk.co.UkCo.Resolver.class})
    void an_extensions_conditional_resolver_is_the_only_resolver_and_the_default_steps_aside(Class<?> extension) {
        withExtensions(extension).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBeansOfType(IdentityResolver.class)).hasSize(1);
            assertThat(result.getBean(IdentityResolver.class).getClass()).isEqualTo(PassThroughIdentityResolver.class);
            assertThat(result).doesNotHaveBean("dataPrismPassThroughIdentityResolver").hasBean("dataPrismContextOrchestrator");
        });
    }

    @ParameterizedTest
    @ValueSource(classes = {org.acme.OrgAcme.SharedState.class, uk.co.UkCo.SharedState.class})
    void an_extensions_conditional_budget_and_oversight_state_are_the_only_ones(Class<?> extension) {
        withExtensions(extension).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBeansOfType(ScopeBudget.class)).hasSize(1).doesNotContainKey("dataPrismScopeBudget");
            assertThat(result.getBeansOfType(OversightState.class)).hasSize(1)
                    .doesNotContainKey("dataPrismOversightState");
        });
    }

    @ParameterizedTest
    @ValueSource(classes = {ClusterConfigurationTest.SuppliedCluster.class, ClusterConfigurationTest.DefaultNamedCluster.class})
    void a_supplied_cluster_without_embedded_is_refused_not_ignored(Class<?> cluster) {
        runner(required()).withUserConfiguration(cluster).run(result -> assertClusterBeanRefused(result));
        runner(required()).withUserConfiguration(cluster).withPropertyValues("dataprism.hazelcast.topology=single-node")
                .run(result -> assertClusterBeanRefused(result));
    }

    private static void assertClusterBeanRefused(
            org.springframework.boot.test.context.assertj.AssertableWebApplicationContext result) {
        assertThat(result).hasFailed();
        assertThat(root(result.getStartupFailure()).getMessage()).startsWith("CLUSTER_SETTINGS_IGNORED")
                .contains("PrivacyCluster").contains("single-node, which is the default")
                .contains("dataprism.hazelcast.topology: embedded");
    }

    // ---- the startup report ----------------------------------------------------------------------------------

    private static int count(String text, String part) {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    @Test
    void the_report_lists_every_defaulted_and_derived_value_once_and_never_a_secret(CapturedOutput output) {
        Map<String, String> properties = required();
        properties.remove("dataprism.audit.writer-id");
        runner(properties).withPropertyValues("spring.application.name=library-loans",
                "DATAPRISM_HMAC_KEY_REF=" + SENTINEL).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getEnvironment().getProperty("DATAPRISM_HMAC_KEY_REF")).isEqualTo(SENTINEL);
            String log = output.getAll();
            assertThat(count(log, "data-prism effective settings")).isEqualTo(1);
            assertThat(log).contains("dataprism.privacy.profile=DEFAULT (default)")
                    .contains("dataprism.privacy.scope-lifetime=PT8H (default)")
                    .contains("dataprism.identity.resolver=pass-through (default: one source served)")
                    .contains("dataprism.hazelcast.topology=single-node (default; each replica runs alone, so "
                            + "budgets and limits are per replica)")
                    .contains("dataprism.transport.mode=http (default)")
                    .contains("dataprism.audit.writer-id=library-loans (derived from spring.application.name)")
                    .contains("JWT issuer=https://issuer.example (derived from "
                            + "spring.security.oauth2.resourceserver.jwt.issuer-uri)")
                    .contains("JWT audiences=[mcp]")
                    .contains("JWT keys=JWKS location, no discovery");
            // Spring's own DEBUG lines name the variable, so only the value is asserted absent.
            assertThat(log).doesNotContain(SENTINEL)
                    .doesNotContain("https://issuer.example/jwks");
        });
    }

    @Test
    void a_blank_writer_id_is_derived_and_reported_too(CapturedOutput output) {
        Map<String, String> properties = required();
        properties.put("dataprism.audit.writer-id", "");
        runner(properties).withPropertyValues("spring.application.name=library-loans").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(DataPrismProperties.class).getAudit().getWriterId()).isEqualTo("library-loans");
            assertThat(output.getAll())
                    .contains("dataprism.audit.writer-id=library-loans (derived from spring.application.name)");
        });
    }

    @Test
    void the_report_always_shows_the_topology_even_when_it_was_set(CapturedOutput output) {
        runner(required()).withPropertyValues("dataprism.hazelcast.topology=single-node").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(count(output.getAll(), "dataprism.hazelcast.topology=single-node (set)")).isEqualTo(1);
        });
    }

    @Test
    void the_kubernetes_warning_fires_only_for_a_defaulted_topology_and_a_non_blank_variable(CapturedOutput output) {
        String warning = "replicas will not share state";
        runner(required()).withPropertyValues("KUBERNETES_SERVICE_HOST=10.0.0.1").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(count(output.getAll(), warning)).isEqualTo(1);
            assertThat(output.getAll()).contains("dataprism.hazelcast.topology: embedded");
        });
        runner(required()).withPropertyValues("KUBERNETES_SERVICE_HOST=10.0.0.1",
                "dataprism.hazelcast.topology=single-node").run(result -> {
                    assertThat(result).hasNotFailed();
                    assertThat(count(output.getAll(), warning)).isEqualTo(1);
                });
        runner(required()).withPropertyValues("KUBERNETES_SERVICE_HOST=").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(count(output.getAll(), warning)).isEqualTo(1);
        });
        runner(required()).withPropertyValues("KUBERNETES_SERVICE_HOST= ").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(count(output.getAll(), warning)).isEqualTo(1);
        });
    }
}
