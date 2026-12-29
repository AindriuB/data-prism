package io.github.aindriub.dataprism.mcp;

import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.mcp.ListSourcesToolTest.Env;
import io.github.aindriub.dataprism.security.AuthorizationService;
import io.github.aindriub.dataprism.security.CaseAuthorizer;
import io.github.aindriub.dataprism.security.ClientAllowlist;
import io.github.aindriub.dataprism.security.PurposeValidator;
import io.github.aindriub.dataprism.security.ScopeResolver;
import io.github.aindriub.dataprism.security.SecurityPolicy;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.modelcontextprotocol.json.schema.jackson3.DefaultJsonSchemaValidator;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.aindriub.dataprism.mcp.ListSourcesToolTest.args;
import static io.github.aindriub.dataprism.mcp.ListSourcesToolTest.call;
import static io.github.aindriub.dataprism.mcp.ListSourcesToolTest.text;
import static org.assertj.core.api.Assertions.assertThat;

/** {@code describe_entity_model} as a tool: authorisation, the one refusal, the audit and the served schema. */
class DescribeEntityModelToolTest {

    private static final Set<String> MODEL = Set.of("DESCRIBE_ENTITY_MODEL");
    private static final Set<String> MODEL_AND_NAMES = Set.of("DESCRIBE_ENTITY_MODEL", "EXPOSE_SOURCE_NAMES");

    /** The tool over the catalog fixture: two sources that declare no type, so they serve any. */
    private static McpServerFeatures.SyncToolSpecification spec(Env env, Set<String> capabilities) {
        SecurityPolicy security = new SecurityPolicy(Set.of("demonstration"), Map.of("investigator", capabilities),
                Map.of("investigator", Set.of("*")));
        AuthorizationService authz = new AuthorizationService(security, "DEFAULT", PrivacyScopeType.INVESTIGATION,
                ClientAllowlist.unrestricted());
        ScopeResolver scopes = new ScopeResolver(
                PseudonymisationVersion.HMAC_SHA256_V1.withKey("key-1").withVocabulary("vocab-1"),
                Duration.ofHours(8), new PurposeValidator(Set.of("demonstration")), CaseAuthorizer.tokenTrusted());
        return new DescribeEntityModelTool(env.queries, authz, scopes, env.metrics, env.audit,
                ListSourcesToolTest.FIXED, null, ToolOptions.defaults().noAdmission().build()).specification();
    }

    @Test
    @DisplayName("a role without DESCRIBE_ENTITY_MODEL gets TOOL_NOT_PERMITTED, audited under the tool's name")
    void withoutTheCapabilityIsRefused() {
        Env env = new Env(Set.of("DESCRIBE_SOURCE"), 2);

        McpSchema.CallToolResult result =
                call(spec(env, Set.of("DESCRIBE_SOURCE")), args("entityType", "PARCEL"));

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).isEqualTo("TOOL_NOT_PERMITTED");
        assertThat(env.audited).singleElement().satisfies(event -> {
            assertThat(event.tool()).isEqualTo("describe_entity_model");
            assertThat(event.policyDecision()).isEqualTo("DENY:TOOL_NOT_PERMITTED");
        });
    }

    @Test
    @DisplayName("a model validates against the served schema and audits one event with the type and real names")
    @SuppressWarnings("unchecked")
    void successAndAudit() {
        Env env = new Env(MODEL_AND_NAMES, 2);
        var spec = spec(env, MODEL_AND_NAMES);

        McpSchema.CallToolResult result = call(spec, args("entityType", "PARCEL"));

        assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
        Map<String, Object> body = (Map<String, Object>) result.structuredContent();
        assertThat(body).containsEntry("labels", "REAL").containsEntry("entityType", "PARCEL")
                .containsEntry("sources", List.of("src-001", "src-002"));
        assertThat(new DefaultJsonSchemaValidator().validate(spec.tool().outputSchema(), body).valid()).isTrue();
        assertThat(env.audited).singleElement().satisfies(event -> {
            assertThat(event.tool()).isEqualTo("describe_entity_model");
            assertThat(event.entityType()).isEqualTo("PARCEL");
            assertThat(event.policyDecision()).isEqualTo("ALLOW");
            assertThat(event.sourceSystems()).containsExactlyInAnyOrder("src-001", "src-002");
            assertThat(event.fieldDispositions()).containsExactly(Map.entry("names", "REAL"));
        });
        assertThat(env.metrics.counts).containsEntry(Metric.MCP_REQUESTS, 1).doesNotContainKey(Metric.MCP_DENIED);
    }

    @Test
    @DisplayName("a refused model is one text and one audit event that holds the reason")
    void refusal() {
        Env env = new Env(MODEL, 0);

        McpSchema.CallToolResult result = call(spec(env, MODEL), args("entityType", "PARCEL"));

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).isEqualTo("ENTITY_MODEL_NOT_AVAILABLE");
        assertThat(result.structuredContent()).isNull();
        assertThat(env.audited).singleElement().satisfies(event -> {
            assertThat(event.policyDecision()).isEqualTo("DENY:ENTITY_MODEL_NOT_AVAILABLE");
            assertThat(event.fieldDispositions()).containsEntry("catalog", "REFUSED:CATALOG_UNKNOWN_ENTITY_TYPE")
                    .containsEntry("names", "ALIAS");
            assertThat(event.entityType()).isEqualTo("PARCEL");
        });
        assertThat(env.metrics.counts).containsEntry(Metric.MCP_DENIED, 1);
    }

    @Test
    @DisplayName("input that breaks the schema is refused, and the client's text is never audited")
    void invalidInput() {
        Env env = new Env(MODEL, 2);
        var spec = spec(env, MODEL);

        for (Map<String, Object> bad : List.of(args(), args("entityType", "has space SENTINEL"),
                args("entityType", 5), args("entityType", "A".repeat(65)))) {
            McpSchema.CallToolResult result = call(spec, bad);
            assertThat(result.isError()).isTrue();
            assertThat(text(result)).isEqualTo("TOOL_INPUT_INVALID");
        }

        assertThat(env.audited).hasSize(4).allSatisfy(event -> {
            assertThat(event.policyDecision()).isEqualTo("DENY:TOOL_INPUT_INVALID");
            assertThat(event.entityType()).isEqualTo("<unregistered>");
        });
        assertThat(env.audited.toString()).doesNotContain("SENTINEL");
    }

    @Test
    @DisplayName("a type that is not of the audited shape is served and audited as unregistered")
    void anUnregisteredTypeIsNotCopiedToTheAudit() {
        Env env = new Env(MODEL, 2);

        McpSchema.CallToolResult result = call(spec(env, MODEL), args("entityType", "mixed-Case"));

        assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
        assertThat(env.audited).singleElement()
                .extracting(AuditEvent::entityType).isEqualTo("<unregistered>");
    }

    @Test
    @DisplayName("the server's wiring serves the tool with the catalog, and not without it")
    void servedWithTheCatalog() {
        Env env = new Env(MODEL, 2);

        assertThat(wiredNames(env, true)).contains("describe_entity_model");
        assertThat(wiredNames(env, false)).doesNotContain("describe_entity_model");
    }

    private static List<String> wiredNames(Env env, boolean catalog) {
        EveryToolValidatesInputTest.Fixture fx =
                new EveryToolValidatesInputTest.Fixture(MODEL, ListSourcesToolTest.CALLER);
        DataPrismMcpServer.Wiring wiring = catalog ? fx.wiring : DataPrismMcpServer.Wiring.of(
                (request, privacy, caller) -> {
                    throw new AssertionError("never called");
                }, authorization(), scopes(), env.metrics, env.audit,
                ListSourcesToolTest.FIXED, ListSourcesToolTest.CALLER, ToolOptions.defaults().noAdmission().build());
        return List.of(wiring.specifications()).stream().map(s -> s.tool().name()).toList();
    }

    private static AuthorizationService authorization() {
        return new AuthorizationService(new SecurityPolicy(Set.of("demonstration"), Map.of(), Map.of()), "DEFAULT",
                PrivacyScopeType.INVESTIGATION, ClientAllowlist.unrestricted());
    }

    private static ScopeResolver scopes() {
        return new ScopeResolver(PseudonymisationVersion.HMAC_SHA256_V1, Duration.ofHours(1),
                new PurposeValidator(Set.of("demonstration")), CaseAuthorizer.tokenTrusted());
    }
}
