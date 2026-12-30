package io.github.aindriub.dataprism.spring.boot;

import com.hazelcast.core.Hazelcast;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.hazelcast.HazelcastApprovalStore;
import io.github.aindriub.dataprism.hazelcast.HazelcastCallerRateLimiter;
import io.github.aindriub.dataprism.hazelcast.HazelcastOversightState;
import io.github.aindriub.dataprism.oversight.ApprovalStore;
import io.github.aindriub.dataprism.oversight.CallerRateLimiter;
import io.github.aindriub.dataprism.oversight.InMemoryApprovalStore;
import io.github.aindriub.dataprism.oversight.InMemoryCallerRateLimiter;
import io.github.aindriub.dataprism.oversight.InMemoryOversightState;
import io.github.aindriub.dataprism.oversight.OversightState;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.security.AuthenticatedCaller;
import io.github.aindriub.dataprism.security.OversightPolicy;
import io.github.aindriub.dataprism.security.ToolAdmission;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpAsyncServerExchange;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.spec.McpSchema;
import io.github.aindriub.dataprism.mcp.GetEntityContextTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code dataprism.oversight.*} and {@code dataprism.operator.*}: bound, validated, and carried
 * through to the Spring-built MCP server rather than only parsed.
 */
class OversightConfigurationTest {

    static final List<AuditEvent> AUDITED = new CopyOnWriteArrayList<>();

    private static final String[] OPERATOR = {
            "dataprism.operator.enabled=true", "dataprism.operator.port=9443",
            "dataprism.operator.required-audience=operator", "dataprism.operator.required-scope=dataprism.operate"};

    @AfterEach
    void shutDownEveryClusterMemberThisTestStarted() {
        Hazelcast.shutdownAll();
        AUDITED.clear();
    }

    /** Every property a protected deployment needs, for the topology named. */
    static String[] base(String topology) {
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
                "dataprism.metrics.sink=micrometer", "dataprism.hazelcast.topology=" + topology,
                "dataprism.sources.customer.base-url=https://customer.example",
                "dataprism.sources.customer.timeout=2s"};
    }

    static WebApplicationContextRunner runner(String topology, String... extra) {
        return new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                        io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(RecordingIntegrations.class)
                .withPropertyValues(base(topology))
                .withPropertyValues("embedded".equals(topology)
                        ? ClusterConfigurationTest.singleMember() : new String[0])
                .withPropertyValues(extra);
    }

    static String[] concat(String[] first, String... second) {
        List<String> all = new ArrayList<>(List.of(first));
        all.addAll(List.of(second));
        return all.toArray(String[]::new);
    }

    @Configuration(proxyBeanMethods = false)
    static class RecordingIntegrations extends DataPrismAutoConfigurationTest.ReviewedHttpIntegrations {
        @Override @Bean AuditSink audit() { return AUDITED::add; }
    }

    private static String rootMessage(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null) current = current.getCause();
        return current.getMessage();
    }

    private static void refuses(String code, String... properties) {
        runner("single-node", properties).run(result -> {
            assertThat(result).hasFailed();
            assertThat(rootMessage(result.getStartupFailure())).startsWith(code + ":");
        });
    }

    // ---- refusal codes -------------------------------------------------------------------------

    @Test void refuses_an_unknown_approval_required_tool() {
        refuses("UNKNOWN_OVERSIGHT_TOOL", concat(OPERATOR, "dataprism.oversight.approval-required-tools[0]=reidentify"));
    }
    @Test void accepts_every_tool_that_passes_through_admission_as_approval_required() {
        for (String tool : List.of("get_entity_context", "compare_entity_sources", "follow", "list_sources",
                "describe_source", "describe_entity_model", "get_entity_contexts", "follow_bulk")) {
            runner("single-node", concat(OPERATOR, "dataprism.oversight.approval-required-tools[0]=" + tool))
                    .run(result -> assertThat(result).as(tool).hasNotFailed());
        }
    }
    @Test void still_refuses_an_unknown_tool_beside_a_known_one() {
        refuses("UNKNOWN_OVERSIGHT_TOOL", concat(OPERATOR, "dataprism.oversight.approval-required-tools[0]=follow",
                "dataprism.oversight.approval-required-tools[1]=reidentify"));
    }
    @Test void refuses_a_non_positive_rate_limit() {
        refuses("INVALID_OVERSIGHT_LIMIT", concat(OPERATOR, "dataprism.oversight.caller-rate-limit.requests=0"));
    }
    @Test void refuses_a_non_positive_rate_limit_window() {
        refuses("INVALID_OVERSIGHT_LIMIT", concat(OPERATOR, "dataprism.oversight.caller-rate-limit.window=PT0S"));
    }
    @Test void refuses_a_non_positive_oversight_approval_ttl() {
        refuses("INVALID_OVERSIGHT_LIMIT", concat(OPERATOR, "dataprism.oversight.approval-ttl=PT0S"));
    }
    @Test void refuses_a_non_positive_oversight_max_pending_per_requester() {
        refuses("INVALID_OVERSIGHT_LIMIT", concat(OPERATOR, "dataprism.oversight.max-pending-per-requester=0"));
    }
    @Test void refuses_approval_required_tools_without_the_operator_surface() {
        refuses("OVERSIGHT_REQUIRES_OPERATOR_SURFACE", "dataprism.oversight.approval-required-tools[0]=get_entity_context");
    }
    @Test void refuses_a_rate_limit_without_the_operator_surface() {
        refuses("OVERSIGHT_REQUIRES_OPERATOR_SURFACE", "dataprism.oversight.caller-rate-limit.requests=10");
    }
    @Test void refuses_an_operator_surface_without_a_port() {
        refuses("MISSING_OPERATOR_SECURITY", "dataprism.operator.enabled=true",
                "dataprism.operator.required-audience=operator", "dataprism.operator.required-scope=s");
    }
    @Test void refuses_an_operator_surface_without_a_required_audience() {
        refuses("MISSING_OPERATOR_SECURITY", "dataprism.operator.enabled=true", "dataprism.operator.port=9443",
                "dataprism.operator.required-scope=s");
    }
    @Test void refuses_an_operator_surface_without_a_required_scope() {
        refuses("MISSING_OPERATOR_SECURITY", "dataprism.operator.enabled=true", "dataprism.operator.port=9443",
                "dataprism.operator.required-audience=operator");
    }
    @Test void refuses_an_operator_port_equal_to_the_server_port() {
        refuses("OPERATOR_PORT_SHARED", "server.port=9443", "dataprism.operator.enabled=true",
                "dataprism.operator.port=9443", "dataprism.operator.required-audience=operator",
                "dataprism.operator.required-scope=s");
    }
    @Test void refuses_an_operator_port_equal_to_the_default_server_port() {
        refuses("OPERATOR_PORT_SHARED", "dataprism.operator.enabled=true", "dataprism.operator.port=8080",
                "dataprism.operator.required-audience=operator", "dataprism.operator.required-scope=s");
    }

    // ---- defaults ------------------------------------------------------------------------------

    @Test void binds_the_documented_defaults() {
        runner("single-node").run(result -> {
            assertThat(result).hasNotFailed();
            DataPrismProperties p = result.getBean(DataPrismProperties.class);
            assertThat(p.getOversight().getApprovalRequiredTools()).isEmpty();
            assertThat(p.getOversight().getApprovalTtl()).isEqualTo(java.time.Duration.ofMinutes(15));
            assertThat(p.getOversight().getCallerRateLimit().getRequests()).isNull();
            assertThat(p.getOversight().getCallerRateLimit().getWindow()).isEqualTo(java.time.Duration.ofMinutes(1));
            assertThat(p.getOversight().getMaxPendingPerRequester()).isEqualTo(5);
            assertThat(p.getOperator().isEnabled()).isFalse();
            OversightPolicy policy = result.getBean(OversightPolicy.class);
            assertThat(policy.maxPendingPerRequester()).isEqualTo(5);
            assertThat(policy.approvalRequiredTools()).isEmpty();
            assertThat(policy.callerRequestLimit()).isEmpty();
        });
    }

    // ---- state selection -----------------------------------------------------------------------

    @Test void embedded_topology_uses_the_hazelcast_oversight_state() {
        runner("embedded").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(OversightState.class)).isInstanceOf(HazelcastOversightState.class);
            assertThat(result.getBean(ApprovalStore.class)).isInstanceOf(HazelcastApprovalStore.class);
            assertThat(result.getBean(CallerRateLimiter.class)).isInstanceOf(HazelcastCallerRateLimiter.class);
        });
    }

    @Test void single_node_topology_uses_the_in_memory_oversight_state() {
        runner("single-node").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(OversightState.class)).isInstanceOf(InMemoryOversightState.class);
            assertThat(result.getBean(ApprovalStore.class)).isInstanceOf(InMemoryApprovalStore.class);
            assertThat(result.getBean(CallerRateLimiter.class)).isInstanceOf(InMemoryCallerRateLimiter.class);
        });
    }

    // ---- admission through the Spring-built server ---------------------------------------------

    private static final AuthenticatedCaller CALLER = new AuthenticatedCaller("principal-1", "client-1",
            Set.of("investigator"), "investigation", "case-1", null);
    private static final Map<String, Object> ARGS = Map.of("entityType", "CUSTOMER", "subjectId", "123");

    /** Calls a tool on the Spring-built server's own registered handler, as the transport would. */
    static McpSchema.CallToolResult call(AssertableWebApplicationContext context, String tool,
            Map<String, Object> arguments) {
        McpSyncServer server = context.getBean(McpSyncServer.class);
        @SuppressWarnings("unchecked")
        List<McpServerFeatures.AsyncToolSpecification> tools = (List<McpServerFeatures.AsyncToolSpecification>)
                ReflectionTestUtils.getField(server.getAsyncServer(), "tools");
        McpServerFeatures.AsyncToolSpecification specification = tools.stream()
                .filter(t -> t.tool().name().equals(tool)).findFirst().orElseThrow();
        McpTransportContext transport = McpTransportContext.create(
                Map.of(GetEntityContextTool.TRANSPORT_CONTEXT_CALLER_KEY, CALLER));
        McpAsyncServerExchange exchange = new McpAsyncServerExchange("session-1", null, null, null, transport);
        return specification.callHandler().apply(exchange, new McpSchema.CallToolRequest(tool, arguments)).block();
    }

    private static String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }

    private static void run(String[] properties, Consumer<AssertableWebApplicationContext> assertions) {
        runner("single-node", properties).run(result -> {
            assertThat(result).hasNotFailed();
            assertions.accept(result);
        });
    }

    @Test void an_approval_required_tool_is_refused_through_the_spring_built_server() {
        run(concat(OPERATOR, "dataprism.oversight.approval-required-tools[0]=get_entity_context"), context -> {
            McpSchema.CallToolResult result = call(context, "get_entity_context", ARGS);
            assertThat(result.isError()).isTrue();
            assertThat(text(result)).startsWith("APPROVAL_REQUIRED approvalId=");
        });
    }

    @Test void describe_entity_model_can_require_approval() {
        run(concat(OPERATOR, "dataprism.oversight.approval-required-tools[0]=describe_entity_model",
                "dataprism.security-policy.roles.investigator[0]=DESCRIBE_ENTITY_MODEL"), context -> {
            McpSchema.CallToolResult result = call(context, "describe_entity_model", Map.of("entityType", "CUSTOMER"));
            assertThat(result.isError()).isTrue();
            assertThat(text(result)).startsWith("APPROVAL_REQUIRED approvalId=");
        });
    }

    @Test void a_paused_tool_is_refused_through_the_spring_built_server() {
        run(new String[0], context -> {
            context.getBean(OversightState.class).pauseTool("get_entity_context");
            McpSchema.CallToolResult result = call(context, "get_entity_context", ARGS);
            assertThat(result.isError()).isTrue();
            assertThat(text(result)).isEqualTo("TOOL_PAUSED");
        });
    }

    @Test void a_second_pending_request_over_the_cap_is_refused_and_audited() {
        run(concat(OPERATOR, "dataprism.oversight.approval-required-tools[0]=get_entity_context",
                "dataprism.oversight.max-pending-per-requester=1"), context -> {
            assertThat(text(call(context, "get_entity_context", ARGS))).startsWith("APPROVAL_REQUIRED");
            McpSchema.CallToolResult second = call(context, "get_entity_context",
                    Map.of("entityType", "CUSTOMER", "subjectId", "456"));
            assertThat(second.isError()).isTrue();
            assertThat(text(second)).startsWith("TOO_MANY_PENDING");
            assertThat(AUDITED).anySatisfy(event -> assertThat(event.policyDecision()).isEqualTo("DENY:TOO_MANY_PENDING"));
        });
    }

    @Test void the_tool_list_is_the_six_tools() {
        run(new String[0], context -> assertThat(context.getBean(McpSyncServer.class).listTools())
                .extracting(McpSchema.Tool::name)
                .containsExactlyInAnyOrder("get_entity_context", "compare_entity_sources", "get_entity_contexts", "list_sources", "describe_source",
                        "describe_entity_model"));
    }

    // ---- the oversight checks cannot be replaced ------------------------------------------------

    private static void overrideRefused(WebApplicationContextRunner runner, String type) {
        runner.run(result -> {
            assertThat(result).as(type).hasFailed();
            assertThat(rootMessage(result.getStartupFailure()))
                    .isEqualTo("FORBIDDEN_PRIVACY_OVERRIDE: an application " + type + " bean cannot replace the framework's");
        });
    }

    private static ToolAdmission admissionSubtype() {
        return new ToolAdmission(new InMemoryOversightState(), new InMemoryApprovalStore(),
                new InMemoryCallerRateLimiter(), OversightPolicy.none(), Clock.systemUTC()) { };
    }

    private static <T> WebApplicationContextRunner withApplicationBean(Class<T> type, Supplier<T> bean,
                                                                       boolean primary) {
        return runner("single-node").withBean("applicationBean", type, bean,
                definition -> definition.setPrimary(primary));
    }

    @Test void refuses_an_application_tool_admission_with_and_without_primary() {
        for (boolean primary : List.of(false, true)) {
            overrideRefused(withApplicationBean(ToolAdmission.class, ToolAdmission::none, primary), "ToolAdmission");
        }
    }

    @Test void refuses_an_application_oversight_policy_with_and_without_primary() {
        for (boolean primary : List.of(false, true)) {
            overrideRefused(withApplicationBean(OversightPolicy.class, OversightPolicy::none, primary),
                    "OversightPolicy");
        }
    }

    @Test void refuses_a_subtype_of_tool_admission() {
        overrideRefused(runner("single-node").withUserConfiguration(SubtypeAdmission.class), "ToolAdmission");
    }

    @Test void refuses_a_bean_in_a_parent_context() {
        for (Object bean : List.of(ToolAdmission.none(), OversightPolicy.none())) {
            try (var parent = new AnnotationConfigApplicationContext()) {
                parent.getBeanFactory().registerSingleton("parentBean", bean);
                parent.refresh();
                overrideRefused(runner("single-node").withParent(parent), bean.getClass().getSimpleName());
            }
        }
    }

    @Test void refuses_a_bean_in_a_parent_that_only_borrows_the_frameworks_name() {
        try (var parent = new AnnotationConfigApplicationContext()) {
            parent.getBeanFactory().registerSingleton("dataPrismToolAdmission", ToolAdmission.none());
            parent.refresh();
            overrideRefused(runner("single-node").withParent(parent), "ToolAdmission");
        }
    }

    @Test void a_parent_that_holds_only_the_frameworks_own_checks_does_not_refuse_the_child() {
        runner("single-node").run(parent -> {
            assertThat(parent).hasNotFailed();
            runner("single-node").withParent(parent.getSourceApplicationContext())
                    .run(child -> assertThat(child).hasNotFailed());
        });
    }

    @Test void refuses_a_lazy_factory_in_a_parent_whose_declaration_does_not_name_its_type() {
        try (var parent = new AnnotationConfigApplicationContext(LazyFactoryAdmission.class)) {
            overrideRefused(runner("single-node").withParent(parent), "ToolAdmission");
        }
    }

    @Test void refuses_a_bean_in_a_grandparent_context() {
        try (var grandparent = new AnnotationConfigApplicationContext(PrimaryObjectTypedAdmission.class);
                var parent = new AnnotationConfigApplicationContext()) {
            parent.setParent(grandparent);
            parent.refresh();
            overrideRefused(runner("single-node").withParent(parent), "ToolAdmission");
        }
    }

    @Test void refuses_a_definition_that_takes_the_frameworks_name_after_the_preflight() {
        overrideRefused(runner("single-node").withAllowBeanDefinitionOverriding(true)
                .withUserConfiguration(LateOverride.class), "ToolAdmission");
    }

    @Test void refuses_a_bean_whose_declaration_does_not_name_its_type() {
        overrideRefused(runner("single-node").withUserConfiguration(ObjectTypedAdmission.class), "ToolAdmission");
        overrideRefused(runner("single-node").withUserConfiguration(RawFactoryPolicy.class), "OversightPolicy");
        overrideRefused(runner("single-node").withInitializer(registers("supplied", () -> {
            RootBeanDefinition definition = new RootBeanDefinition();
            definition.setInstanceSupplier(ToolAdmission::none);
            definition.setPrimary(true);
            return definition;
        })), "ToolAdmission");
    }

    @Test void refuses_a_scoped_proxy() {
        overrideRefused(runner("single-node").withUserConfiguration(ScopedAdmission.class), "ToolAdmission");
    }

    @Test void refuses_an_instance_registered_by_hand() {
        overrideRefused(runner("single-node").withInitializer(context ->
                context.getBeanFactory().registerSingleton("byHand", ToolAdmission.none())), "ToolAdmission");
    }

    @Test void refuses_an_instance_registered_by_hand_under_the_frameworks_name() {
        for (Object bean : List.of(ToolAdmission.none(), OversightPolicy.none())) {
            String type = bean.getClass().getSimpleName();
            overrideRefused(runner("single-node").withBean("registrar", BeanFactoryPostProcessor.class,
                    () -> factory -> factory.registerSingleton("dataPrism" + type, bean)), type);
        }
    }

    @Test void refuses_a_definition_that_overrides_the_frameworks_name() {
        for (Object bean : List.of(ToolAdmission.none(), OversightPolicy.none())) {
            String type = bean.getClass().getSimpleName();
            overrideRefused(runner("single-node").withAllowBeanDefinitionOverriding(true)
                    .withInitializer(registers("dataPrism" + type, () -> {
                        RootBeanDefinition definition = new RootBeanDefinition();
                        definition.setInstanceSupplier(() -> bean);
                        return definition;
                    })), type);
        }
    }

    @Test void a_lazy_start_with_no_such_bean_still_starts() {
        runner("single-node").withInitializer(context -> context.addBeanFactoryPostProcessor(
                        new org.springframework.boot.LazyInitializationBeanFactoryPostProcessor()))
                .run(result -> assertThat(result).hasNotFailed());
    }

    @Test void the_state_approvals_limiter_and_fingerprinter_are_still_replaced_by_the_application() {
        runner("single-node").withUserConfiguration(ReplacedParts.class).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(OversightState.class)).isSameAs(result.getBean("ownState"));
            assertThat(result.getBean(ApprovalStore.class)).isSameAs(result.getBean("ownApprovals"));
            assertThat(result.getBean(CallerRateLimiter.class)).isSameAs(result.getBean("ownLimiter"));
            assertThat(result.getBean(ParameterFingerprinter.class)).isSameAs(result.getBean("ownFingerprinter"));
        });
    }

    private static ApplicationContextInitializer<ConfigurableApplicationContext> registers(String name,
            Supplier<RootBeanDefinition> definition) {
        return context -> context.addBeanFactoryPostProcessor(new BeanDefinitionRegistryPostProcessor() {
            @Override public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
                registry.registerBeanDefinition(name, definition.get());
            }
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class SubtypeAdmission {
        @Bean ToolAdmission applicationAdmission() { return admissionSubtype(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class ObjectTypedAdmission {
        @Bean Object applicationAdmission() { return ToolAdmission.none(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class LazyFactoryAdmission {
        @Bean @Lazy @Primary FactoryBean<?> applicationAdmission() {
            return new FactoryBean<ToolAdmission>() {
                @Override public ToolAdmission getObject() { return ToolAdmission.none(); }
                @Override public Class<?> getObjectType() { return ToolAdmission.class; }
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class PrimaryObjectTypedAdmission {
        @Bean @Primary Object applicationAdmission() { return ToolAdmission.none(); }
    }

    /** A bean post-processor is created after every factory post-processor, the preflight included, has run. */
    @Configuration(proxyBeanMethods = false)
    static class LateOverride {
        @Bean static BeanPostProcessor lateOverride(BeanFactory factory) {
            RootBeanDefinition definition = new RootBeanDefinition();
            definition.setInstanceSupplier(ToolAdmission::none);
            ((BeanDefinitionRegistry) factory).registerBeanDefinition("dataPrismToolAdmission", definition);
            return new BeanPostProcessor() { };
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class RawFactoryPolicy {
        @Bean FactoryBean<Object> applicationPolicy() {
            return new FactoryBean<>() {
                @Override public Object getObject() { return OversightPolicy.none(); }
                @Override public Class<?> getObjectType() { return OversightPolicy.class; }
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class ScopedAdmission {
        @Bean @Scope(value = "prototype", proxyMode = ScopedProxyMode.TARGET_CLASS)
        ToolAdmission applicationAdmission() { return admissionSubtype(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class ReplacedParts {
        @Bean OversightState ownState() { return new InMemoryOversightState(); }
        @Bean ApprovalStore ownApprovals() { return new InMemoryApprovalStore(); }
        @Bean CallerRateLimiter ownLimiter() { return new InMemoryCallerRateLimiter(); }
        @Bean ParameterFingerprinter ownFingerprinter(io.github.aindriub.dataprism.core.spi.SecretKeyProvider keys) {
            return new ParameterFingerprinter(keys);
        }
    }
}
