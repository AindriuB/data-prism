package io.github.aindriub.dataprism.spring.boot;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.policy.EffectivePrivacyPolicy;
import io.github.aindriub.dataprism.core.policy.PrivacyPolicyResolver;
import io.github.aindriub.dataprism.orchestration.ContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.catalog.SourceVisibility;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.RawValueLeakValidator;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Behavioural proof that {@link PrivacyExtensionPoints}' classification
 * matches reality for the two beans that are not simply {@code @Primary}:
 * an application {@link PrivacyPolicyResolver} is refused outright, and an
 * application {@link LlmResponseValidator} can only add to the built-in leak
 * check, never replace it.
 *
 * <p>Non-vacuity for the resolver refusal (task 22, acceptance item 3) was
 * checked by hand rather than shipped as a test: with the guard in
 * {@code Preflights#dataPrismPrivacyPolicyResolverPreflight}
 * removed, {@link #application_privacy_policy_resolver_cannot_override_the_profile_backed_resolver()}
 * fails — the context in {@link IntegrationsWithPassThroughEverythingResolver}
 * boots successfully and the application's {@code PASS_THROUGH}-for-everything
 * resolver becomes the one the scrubber uses, so a sensitive value would reach
 * the response unscrubbed. With the guard restored, the same context refuses
 * startup with {@code FORBIDDEN_PRIVACY_OVERRIDE} before any bean using the
 * resolver is even created.
 */
class PrivacyExtensionPointsTest {

    /**
     * Migrated from {@code ApplicationContextRunner} to {@link
     * WebApplicationContextRunner} (task 39): the new {@code
     * dataPrismMcpTransportPreflight} refuses a non-web context at the default
     * {@code dataprism.transport.mode=HTTP}. Every assertion below is unchanged;
     * only the runner type and the addition of {@link ReviewedIntegrations
     * #callerExtractor()} changed.
     */
    private final WebApplicationContextRunner context = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                    io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
            .withPropertyValues(valid());

    @Test
    void application_privacy_policy_resolver_cannot_override_the_profile_backed_resolver() {
        context.withUserConfiguration(IntegrationsWithPassThroughEverythingResolver.class).run(result -> {
            assertThat(result).hasFailed();
            assertThat(rootMessage(result.getStartupFailure())).contains("FORBIDDEN_PRIVACY_OVERRIDE");
        });
    }

    /** A parent's bean would reach the child by injection, or be ignored without a word: both are refused. */
    @Test
    void a_guarded_bean_in_a_parent_context_is_refused() {
        PrivacyPolicyResolver resolver = new IntegrationsWithPassThroughEverythingResolver().passThroughEverything();
        for (Object bean : List.of(SourceVisibility.allowAll(), resolver)) {
            try (var parent = new AnnotationConfigApplicationContext()) {
                parent.getBeanFactory().registerSingleton("parentBean", bean);
                parent.refresh();
                context.withUserConfiguration(ReviewedIntegrations.class).withParent(parent).run(result -> {
                    assertThat(result).hasFailed();
                    assertThat(rootMessage(result.getStartupFailure())).startsWith("FORBIDDEN_PRIVACY_OVERRIDE:");
                });
            }
        }
    }

    @Test
    void a_parent_that_holds_only_the_frameworks_own_beans_does_not_refuse_the_child() {
        WebApplicationContextRunner withLinks = context.withUserConfiguration(ReviewedIntegrations.class)
                .withPropertyValues("dataprism.links.key-id=lk1",
                        "dataprism.links.keys.lk1.environment-variable=LINK_REF", "dataprism.links.enabled=true");
        withLinks.run(parent -> {
            assertThat(parent).hasNotFailed();
            withLinks.withParent(parent.getSourceApplicationContext())
                    .run(child -> assertThat(child).hasNotFailed());
        });
    }

    @Test
    void application_llm_response_validator_is_additive_and_the_built_in_leak_check_still_runs() {
        context.withUserConfiguration(IntegrationsWithAdditionalValidator.class).run(result -> {
            assertThat(result).hasNotFailed();

            ContextOrchestrator orchestrator = result.getBean(ContextOrchestrator.class);
            @SuppressWarnings("unchecked")
            List<LlmResponseValidator> validators =
                    (List<LlmResponseValidator>) ReflectionTestUtils.getField(orchestrator, "validators");
            assertThat(validators).isNotNull();
            assertThat(validators).hasAtLeastOneElementOfType(RawValueLeakValidator.class);
            assertThat(validators).hasAtLeastOneElementOfType(SensitivePatternValidator.class);
            assertThat(validators).contains(result.getBean("extraValidator", LlmResponseValidator.class));

            // The wired list is exactly what the orchestrator would evaluate:
            // aggregate every validator's result, the same as buildContext does,
            // and confirm a raw source value still fails it.
            ObjectNode response = JsonMapper.builder().build().createObjectNode();
            response.put("fullName", "Patrick Murphy");
            PrivacyContext privacyContext = new PrivacyContext("SCOPE-1", PrivacyScopeType.INVESTIGATION,
                    "DEFAULT", "test", Instant.parse("2030-01-01T00:00:00Z"), PseudonymisationVersion.HMAC_SHA256_V1);

            List<Violation> violations = new ArrayList<>();
            for (LlmResponseValidator validator : validators) {
                violations.addAll(validator.validate(response, Set.of("Patrick Murphy"), Set.of(), privacyContext)
                        .violations());
            }
            assertThat(violations).as("a raw source value must still fail the leak check").isNotEmpty();
        });
    }

    @Test
    void an_application_bean_cannot_take_the_name_of_the_identity_resolver_guard() {
        context.withUserConfiguration(IntegrationsWithShadowedGuard.class).run(result -> {
            assertThat(result).hasFailed();
            assertThat(result.getStartupFailure().getMessage()).contains("dataPrismIdentityResolverGuard");
        });
    }

    /** {@code FilterChainProxy} collects chains into a list: an application chain is added and removes nothing. */
    @Test
    void an_application_security_chain_is_added_beside_the_mcp_chain_and_cannot_remove_it() {
        context.withUserConfiguration(DataPrismAutoConfigurationTest.ReviewedHttpIntegrations.class,
                ApplicationChain.class).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBeansOfType(SecurityFilterChain.class))
                    .containsOnlyKeys("dataPrismMcpSecurityChain", "applicationChain");
            assertThat(PrivacyExtensionPoints.contractOf("dataPrismMcpSecurityChain").guard())
                    .isEqualTo(PrivacyExtensionPoints.Guard.COMPETING_BEAN_REFUSAL);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class ApplicationChain {
        @Bean SecurityFilterChain applicationChain(HttpSecurity http) throws Exception {
            http.securityMatcher(request -> request.getRequestURI().startsWith("/admin/"))
                    .authorizeHttpRequests(authorize -> authorize.anyRequest().denyAll());
            return http.build();
        }
    }

    private static String rootMessage(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage();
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
                "dataprism.security-policy.role-sources.investigator[0]=*",
                "dataprism.privacy.profile=DEFAULT", "dataprism.privacy.scope-lifetime=8h",
                "dataprism.privacy.hmac-key.key-id=v1",
                "dataprism.privacy.hmac-key.environment-variable=DATAPRISM_HMAC_KEY_REF",
                "dataprism.audit.sink=approved-sink", "dataprism.audit.writer-id=test",
                "dataprism.metrics.sink=micrometer",
                "dataprism.hazelcast.topology=single-node",
                "dataprism.sources.customer.base-url=https://customer.example",
                "dataprism.sources.customer.timeout=2s"};
    }

    @Configuration(proxyBeanMethods = false)
    static class ReviewedIntegrations {
        @Bean
        DataSourceAdapter<TestPayload> customerAdapter() {
            return new DataSourceAdapter<>() {
                public String sourceName() { return "customer"; }
                public Class<TestPayload> responseType() { return TestPayload.class; }
                public TestPayload fetch(DataRequest request) { return null; }
            };
        }
        @Bean IdentityResolver identities() { return new PassThroughIdentityResolver(); }
        @Bean HmacKeyReferenceResolver keys() { return (id, reference) -> (reference + ":" + id + ":resolved-key-material").getBytes(); }
        @Bean AuditSink audit() { return event -> { }; }
        @Bean PrivacyMetrics metrics() { return PrivacyMetrics.none(); }
        @Bean McpTransportContextExtractor<HttpServletRequest> callerExtractor() { return request -> McpTransportContext.EMPTY; }
    }

    @Configuration(proxyBeanMethods = false)
    static class IntegrationsWithPassThroughEverythingResolver extends ReviewedIntegrations {
        @Bean
        PrivacyPolicyResolver passThroughEverything() {
            return (field, ctx) -> new EffectivePrivacyPolicy(PrivacyAction.PASS_THROUGH, PrivacyNamespace.NONE,
                    true, "PASS_THROUGH_UNSAFE", EffectivePrivacyPolicy.Decided.PROFILE_RULE);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class IntegrationsWithAdditionalValidator extends ReviewedIntegrations {
        @Bean
        LlmResponseValidator extraValidator() {
            return (response, prohibited, emitted, ctx) -> ValidationResult.ok();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class IntegrationsWithShadowedGuard extends ReviewedIntegrations {
        @Bean("dataPrismIdentityResolverGuard")
        Object shadow() {
            return new Object();
        }
    }
}
