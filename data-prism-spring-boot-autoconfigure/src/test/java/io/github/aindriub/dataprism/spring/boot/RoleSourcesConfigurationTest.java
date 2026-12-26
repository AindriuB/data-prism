package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.security.SecurityPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ByteArrayResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/** {@code dataprism.security-policy.role-sources} binds as written, and changes nothing when unset. */
class RoleSourcesConfigurationTest {

    private final WebApplicationContextRunner context = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                    io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
            .withUserConfiguration(LimitsConfigurationTest.ReviewedIntegrations.class)
            .withPropertyValues(valid());

    @Test
    void a_configuration_without_role_sources_starts_with_none() {
        withPolicy(context, policy -> {
            assertThat(policy.roleSources()).isEmpty();
            assertThat(policy.roleCapabilities()).containsOnlyKeys("investigator");
        });
    }

    @Test
    void a_yaml_list_binds_as_written() {
        withPolicy(yaml("""
                dataprism:
                  security-policy:
                    role-sources:
                      investigator: ["orders", "crm-*"]
                      auditor: ["*"]
                """), policy -> {
            assertThat(policy.roleSources()).containsOnlyKeys("investigator", "auditor");
            assertThat(policy.roleSources().get("investigator")).containsExactlyInAnyOrder("orders", "crm-*");
            assertThat(policy.roleSources().get("auditor")).containsExactly("*");
        });
    }

    @Test
    void an_empty_yaml_list_binds_as_an_empty_list() {
        withPolicy(yaml("""
                dataprism:
                  security-policy:
                    role-sources:
                      investigator: []
                """), policy -> {
            assertThat(policy.roleSources()).containsOnlyKeys("investigator");
            assertThat(policy.roleSources().get("investigator")).isEmpty();
        });
    }

    @Test
    void a_comma_separated_environment_value_and_a_star_bind_as_written() {
        withPolicy(environment(Map.of(
                "DATAPRISM_SECURITYPOLICY_ROLESOURCES_INVESTIGATOR", "orders,crm-*",
                "DATAPRISM_SECURITYPOLICY_ROLESOURCES_AUDITOR", "*")), policy -> {
            assertThat(policy.roleSources().get("investigator")).containsExactlyInAnyOrder("orders", "crm-*");
            assertThat(policy.roleSources().get("auditor")).containsExactly("*");
        });
    }

    @Test
    void the_environment_names_of_roles_and_role_sources_for_one_role_do_not_mix() {
        withPolicy(environment(Map.of(
                "DATAPRISM_SECURITYPOLICY_ROLES_AUDITOR", "LIST_SOURCES",
                "DATAPRISM_SECURITYPOLICY_ROLESOURCES_AUDITOR", "orders")), policy -> {
            assertThat(policy.roleCapabilities().get("auditor")).containsExactly("LIST_SOURCES");
            assertThat(policy.roleSources()).containsOnlyKeys("auditor");
            assertThat(policy.roleSources().get("auditor")).containsExactly("orders");
        });
    }

    private static void withPolicy(WebApplicationContextRunner runner, Consumer<SecurityPolicy> check) {
        runner.run(result -> {
            assertThat(result).hasNotFailed();
            check.accept(result.getBean(SecurityPolicy.class));
        });
    }

    private WebApplicationContextRunner yaml(String body) {
        try {
            PropertySource<?> source = new YamlPropertySourceLoader()
                    .load("role-sources", new ByteArrayResource(body.getBytes(StandardCharsets.UTF_8))).get(0);
            return context.withInitializer(c -> c.getEnvironment().getPropertySources().addFirst(source));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private WebApplicationContextRunner environment(Map<String, String> variables) {
        return context.withInitializer(c -> c.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("systemEnvironment", new LinkedHashMap<>(variables))));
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
