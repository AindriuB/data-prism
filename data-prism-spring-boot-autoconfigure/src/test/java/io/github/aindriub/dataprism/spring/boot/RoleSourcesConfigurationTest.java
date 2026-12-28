package io.github.aindriub.dataprism.spring.boot;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.orchestration.catalog.SourceVisibility;
import io.github.aindriub.dataprism.security.SecurityPolicy;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ByteArrayResource;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/** {@code dataprism.security-policy.role-sources}: binding, and every startup refusal and warning about it. */
class RoleSourcesConfigurationTest {

    private final WebApplicationContextRunner context = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                    io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
            .withUserConfiguration(LimitsConfigurationTest.ReviewedIntegrations.class)
            .withPropertyValues(valid());

    @Test
    void a_configuration_without_role_sources_is_refused() {
        // The 0.8 policy taken over unchanged.
        refused(context, "MISSING_ROLE_SOURCES", "role 'investigator'", "\"*\"", "0.8");
    }

    @Test
    void a_yaml_list_binds_as_written() {
        withPolicy(twoSources().withPropertyValues(
                "dataprism.security-policy.roles.auditor[0]=LIST_SOURCES").withInitializer(yamlSource("""
                dataprism:
                  security-policy:
                    role-sources:
                      investigator: ["customer", "ledger*"]
                      auditor: ["*"]
                """)), policy -> {
            assertThat(policy.roleSources()).containsOnlyKeys("investigator", "auditor");
            assertThat(policy.roleSources().get("investigator")).containsExactlyInAnyOrder("customer", "ledger*");
            assertThat(policy.roleSources().get("auditor")).containsExactly("*");
        });
    }

    @Test
    void an_empty_yaml_list_is_refused() {
        refused(yaml("""
                dataprism:
                  security-policy:
                    role-sources:
                      investigator: []
                """), "MISSING_ROLE_SOURCES", "role 'investigator'");
    }

    @Test
    void a_comma_separated_environment_value_and_a_star_bind_as_written() {
        withPolicy(twoSources().withPropertyValues("dataprism.security-policy.roles.auditor[0]=LIST_SOURCES")
                .withInitializer(environmentSource(Map.of(
                        "DATAPRISM_SECURITYPOLICY_ROLESOURCES_INVESTIGATOR", "customer,ledger*",
                        "DATAPRISM_SECURITYPOLICY_ROLESOURCES_AUDITOR", "*"))), policy -> {
            assertThat(policy.roleSources().get("investigator")).containsExactlyInAnyOrder("customer", "ledger*");
            assertThat(policy.roleSources().get("auditor")).containsExactly("*");
        });
    }

    @Test
    void the_environment_names_of_roles_and_role_sources_for_one_role_do_not_mix() {
        withPolicy(environment(Map.of(
                "DATAPRISM_SECURITYPOLICY_ROLES_AUDITOR", "LIST_SOURCES",
                "DATAPRISM_SECURITYPOLICY_ROLESOURCES_INVESTIGATOR", "*",
                "DATAPRISM_SECURITYPOLICY_ROLESOURCES_AUDITOR", "customer")), policy -> {
            assertThat(policy.roleCapabilities().get("auditor")).containsExactly("LIST_SOURCES");
            assertThat(policy.roleSources()).containsOnlyKeys("investigator", "auditor");
            assertThat(policy.roleSources().get("auditor")).containsExactly("customer");
        });
    }

    @Test
    void sources_for_an_unknown_role_are_refused() {
        refused(context.withPropertyValues(
                "dataprism.security-policy.role-sources.investigator[0]=*",
                "dataprism.security-policy.role-sources.ghost[0]=*"), "INVALID_SOURCE_ROLE", "ghost");
    }

    @Test
    void sources_for_a_role_that_only_exposes_names_are_refused() {
        refused(context.withPropertyValues(
                "dataprism.security-policy.roles.auditor[0]=EXPOSE_SOURCE_NAMES",
                "dataprism.security-policy.role-sources.investigator[0]=*",
                "dataprism.security-policy.role-sources.auditor[0]=*"), "INVALID_SOURCE_ROLE", "auditor");
    }

    @Test
    void a_pattern_outside_the_grammar_is_refused_and_never_shown() {
        context.withPropertyValues("dataprism.security-policy.role-sources.investigator[0]=Zz-Secret*Pattern")
                .run(result -> {
                    assertThat(result).hasFailed();
                    assertThat(NestedExceptionUtils.getMostSpecificCause(result.getStartupFailure()))
                            .isInstanceOfSatisfying(DataPrismConfigurationException.class,
                                    e -> assertThat(e.code()).isEqualTo("INVALID_SOURCE_PATTERN"));
                    StringWriter trace = new StringWriter();
                    result.getStartupFailure().printStackTrace(new PrintWriter(trace));
                    assertThat(trace.toString()).doesNotContain("Zz-Secret");
                });
    }

    @Test
    void a_full_name_that_is_not_registered_is_refused() {
        refused(context.withPropertyValues(
                "dataprism.security-policy.role-sources.investigator[0]=customer",
                "dataprism.security-policy.role-sources.investigator[1]=custmer"),
                "UNKNOWN_SOURCE_PATTERN", "custmer", "investigator");
    }

    @Test
    void an_application_security_policy_is_checked_against_the_registered_sources() {
        refused(context.withPropertyValues("dataprism.security-policy.role-sources.investigator[0]=*")
                .withBean(SecurityPolicy.class, () -> new SecurityPolicy(Set.of("investigation"),
                        Map.of("investigator", Set.of("GET_ENTITY_CONTEXT")),
                        Map.of("investigator", Set.of("absent")))), "UNKNOWN_SOURCE_PATTERN", "absent");
    }

    @Test
    void a_lazy_start_refuses_an_unregistered_name_too() {
        context.withPropertyValues("dataprism.security-policy.role-sources.investigator[0]=absent")
                .withInitializer(c -> c.addBeanFactoryPostProcessor(
                        new org.springframework.boot.LazyInitializationBeanFactoryPostProcessor()))
                .run(result -> assertThat(result).hasFailed());
    }

    @Test
    void a_prefix_that_matches_no_source_starts_with_one_warning() {
        List<ILoggingEvent> warnings = warnings(context.withPropertyValues(
                "dataprism.security-policy.role-sources.investigator[0]=customer",
                "dataprism.security-policy.role-sources.investigator[1]=later-*",
                "dataprism.security-policy.role-sources.investigator[2]=other-*"));

        assertThat(warnings).singleElement().satisfies(event -> assertThat(event.getFormattedMessage())
                .contains("later-*").contains("other-*").contains("grants nothing"));
    }

    @Test
    void a_registered_source_that_no_pattern_matches_starts_with_one_warning_that_lists_it() {
        List<ILoggingEvent> warnings = warnings(declared("archive",
                twoSources().withBean("archiveAdapter", DataSourceAdapter.class, () -> adapter("archive")))
                .withPropertyValues("dataprism.security-policy.role-sources.investigator[0]=customer"));

        assertThat(warnings).singleElement().satisfies(event -> assertThat(event.getFormattedMessage())
                .contains("archive").contains("ledger-eu").doesNotContain("customer"));
    }

    @Test
    void patterns_that_cover_every_source_start_without_a_warning() {
        assertThat(warnings(twoSources().withPropertyValues(
                "dataprism.security-policy.role-sources.investigator[0]=*"))).isEmpty();
    }

    @Test
    void an_application_source_visibility_is_refused() {
        refused(context.withPropertyValues("dataprism.security-policy.role-sources.investigator[0]=*")
                        .withBean(SourceVisibility.class, SourceVisibility::allowAll),
                "FORBIDDEN_PRIVACY_OVERRIDE", "SourceVisibility");
    }

    private record Row(String id) {
    }

    private WebApplicationContextRunner twoSources() {
        return declared("ledger-eu", context.withBean("ledgerAdapter", DataSourceAdapter.class,
                () -> adapter("ledger-eu")));
    }

    /** An application adapter is served only when {@code dataprism.sources} names it. */
    private static WebApplicationContextRunner declared(String name, WebApplicationContextRunner runner) {
        return runner.withPropertyValues("dataprism.sources." + name + ".base-url=https://" + name + ".example",
                "dataprism.sources." + name + ".timeout=2s");
    }

    private static DataSourceAdapter<Row> adapter(String name) {
        return new DataSourceAdapter<>() {
            @Override
            public String sourceName() {
                return name;
            }

            @Override
            public Class<Row> responseType() {
                return Row.class;
            }

            @Override
            public Row fetch(DataRequest request) {
                return null;
            }
        };
    }

    private static void refused(WebApplicationContextRunner runner, String code, String... named) {
        runner.run(result -> {
            assertThat(result).hasFailed();
            assertThat(NestedExceptionUtils.getMostSpecificCause(result.getStartupFailure()))
                    .isInstanceOfSatisfying(DataPrismConfigurationException.class,
                            e -> assertThat(e.code()).isEqualTo(code))
                    .message().contains(named);
        });
    }

    /** The warnings the startup check of the role sources logged, on a context that started. */
    private static List<ILoggingEvent> warnings(WebApplicationContextRunner runner) {
        Logger logger = (Logger) LoggerFactory.getLogger(CatalogWiring.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            runner.run(result -> assertThat(result).hasNotFailed());
            return appender.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
        } finally {
            logger.detachAppender(appender);
        }
    }

    private static void withPolicy(WebApplicationContextRunner runner, Consumer<SecurityPolicy> check) {
        runner.run(result -> {
            assertThat(result).hasNotFailed();
            check.accept(result.getBean(SecurityPolicy.class));
        });
    }

    private WebApplicationContextRunner yaml(String body) {
        return context.withInitializer(yamlSource(body));
    }

    private static ApplicationContextInitializer<ConfigurableApplicationContext> yamlSource(String body) {
        try {
            PropertySource<?> source = new YamlPropertySourceLoader()
                    .load("role-sources", new ByteArrayResource(body.getBytes(StandardCharsets.UTF_8))).get(0);
            return c -> c.getEnvironment().getPropertySources().addFirst(source);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private WebApplicationContextRunner environment(Map<String, String> variables) {
        return context.withInitializer(environmentSource(variables));
    }

    private static ApplicationContextInitializer<ConfigurableApplicationContext> environmentSource(
            Map<String, String> variables) {
        return c -> c.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("systemEnvironment", new LinkedHashMap<>(variables)));
    }

    private static String[] valid() {
        return new String[] {
                "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example", "spring.security.oauth2.resourceserver.jwt.audiences=mcp",
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.example/jwks",
                "dataprism.security.caller-claims.principal=sub", "dataprism.security.caller-claims.roles=roles",
                "dataprism.security.caller-claims.investigation=case_id",
                // A real deployment supplies a CaseAuthorizer bean and lists its allowed clients; this one trusts the token.
                "dataprism.security-policy.case-authorisation=token-trusted",
                "dataprism.security-policy.client-allowlist=unrestricted",
                "dataprism.security-policy.purposes[0]=investigation",
                "dataprism.security-policy.roles.investigator[0]=GET_ENTITY_CONTEXT",
                "dataprism.privacy.profile=DEFAULT", "dataprism.privacy.scope-lifetime=8h",
                "dataprism.privacy.hmac-key.key-id=v1",
                "dataprism.privacy.hmac-key.environment-variable=DATAPRISM_HMAC_KEY_REF",
                "dataprism.audit.sink=approved-sink", "dataprism.audit.writer-id=test",
                "dataprism.metrics.sink=micrometer",
                "dataprism.hazelcast.topology=single-node",
                "dataprism.sources.customer.base-url=https://customer.example",
                "dataprism.sources.customer.timeout=2s"};
    }
}
