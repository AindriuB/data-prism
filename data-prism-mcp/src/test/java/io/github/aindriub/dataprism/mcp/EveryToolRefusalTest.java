package io.github.aindriub.dataprism.mcp;

import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.correlation.InboundCorrelation;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.orchestration.ContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.orchestration.catalog.CatalogQueries;
import io.github.aindriub.dataprism.orchestration.catalog.SourceCatalog;
import io.github.aindriub.dataprism.oversight.InMemoryApprovalStore;
import io.github.aindriub.dataprism.oversight.InMemoryCallerRateLimiter;
import io.github.aindriub.dataprism.oversight.InMemoryOversightState;
import io.github.aindriub.dataprism.security.AdmissionDecision;
import io.github.aindriub.dataprism.security.AuthenticatedCaller;
import io.github.aindriub.dataprism.security.AuthorizationDecision;
import io.github.aindriub.dataprism.security.AuthorizationService;
import io.github.aindriub.dataprism.security.CaseAuthorizer;
import io.github.aindriub.dataprism.security.ClientAllowlist;
import io.github.aindriub.dataprism.security.OversightPolicy;
import io.github.aindriub.dataprism.security.PurposeValidator;
import io.github.aindriub.dataprism.security.ScopeResolver;
import io.github.aindriub.dataprism.security.SecurityPolicy;
import io.github.aindriub.dataprism.security.ToolAdmission;
import io.github.aindriub.dataprism.security.ToolInvocation;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpAsyncServerExchange;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Every tool {@link DataPrismMcpServer.Wiring} registers refuses alike: one audit event, one count, nothing run.
 * A tool added to the wiring is walked with no edit here. The differences between the tools are written out.
 */
class EveryToolRefusalTest {

    private static final Set<String> ALL = EveryToolValidatesInputTest.ALL;
    private static final ParameterFingerprinter FINGERPRINTER = new ParameterFingerprinter(ListSourcesToolTest.KEYS);
    private static final String UNREGISTERED = "<unregistered>";
    /** Satisfies every string schema a tool serves, and is a registered entity type by shape. */
    private static final String VALUE = "VALUE";

    /**
     * What one tool audits for the made arguments: entity type with and without a caller, entity type of
     * invalid input, and the {@code names} value of an admission refusal ({@code null}: none).
     */
    private record Expected(String entityType, String noCaller, String noCallerNoArguments, String invalid,
                            String names) {
    }

    private static final Map<String, Expected> EXPECTED = Map.of(
            "get_entity_context", new Expected(VALUE, VALUE, UNREGISTERED, UNREGISTERED, null),
            "compare_entity_sources", new Expected(VALUE, VALUE, UNREGISTERED, UNREGISTERED, null),
            "get_entity_contexts", new Expected(UNREGISTERED, UNREGISTERED, UNREGISTERED, UNREGISTERED, null),
            "list_sources", new Expected("", "", "", UNREGISTERED, "REAL"),
            "describe_source", new Expected("", "", "", "", "REAL"),
            "describe_entity_model", new Expected(VALUE, "", "", UNREGISTERED, "REAL"),
            "follow", new Expected(UNREGISTERED, "", "", UNREGISTERED, null),
            "follow_bulk", new Expected(UNREGISTERED, UNREGISTERED, UNREGISTERED, UNREGISTERED, null));

    /** A tool not yet listed is held to the safe default. */
    private static Expected expected(String tool) {
        return EXPECTED.getOrDefault(tool, new Expected(UNREGISTERED, "", "", UNREGISTERED, null));
    }

    private enum Refusal {
        NO_CALLER("NO_AUTHENTICATED_CALLER"),
        CORRELATION_MISSING("EXTERNAL_CORRELATION_ID_REQUIRED"),
        CORRELATION_INVALID("EXTERNAL_CORRELATION_ID_INVALID"),
        CAPABILITY_MISSING("TOOL_NOT_PERMITTED"),
        SCOPE_REFUSED("UNKNOWN_PURPOSE"),
        ADMISSION_REFUSED("APPROVAL_REQUIRED"),
        ADMISSION_THROWING("OVERSIGHT_UNAVAILABLE");

        final String code;

        Refusal(String code) {
            this.code = code;
        }
    }

    /** How admission answers: {@code refusal} {@code null} admits nothing either, so no tool's own work runs. */
    private static final class Admission extends ToolAdmission {
        final List<String> bindings = new ArrayList<>();
        final boolean throwing;

        Admission(boolean throwing) {
            super(new InMemoryOversightState(), new InMemoryApprovalStore(), new InMemoryCallerRateLimiter(),
                    OversightPolicy.none(), ListSourcesToolTest.FIXED);
            this.throwing = throwing;
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding,
                                       int permits) {
            bindings.add(binding);
            if (throwing) {
                throw new IllegalStateException("admission store down");
            }
            return new AdmissionDecision(false, "APPROVAL_REQUIRED", "appr-1", null);
        }
    }

    private static final class Fixture {
        final List<AuditEvent> audited = new ArrayList<>();
        final ListSourcesToolTest.CountingMetrics metrics = new ListSourcesToolTest.CountingMetrics();
        final ContextOrchestrator orchestrator = mock(ContextOrchestrator.class);
        final CatalogQueries queries = mock(CatalogQueries.class);
        final Admission admission;
        final ScopeResolver scopes;
        final AuthorizationService authorization;
        final DataPrismMcpServer.Wiring wiring;
        final Refusal refusal;

        Fixture(Refusal refusal, boolean auditFails) {
            this.refusal = refusal;
            Set<String> capabilities = refusal == Refusal.CAPABILITY_MISSING ? Set.of("EXPOSE_SOURCE_NAMES") : ALL;
            authorization = new AuthorizationService(
                    new SecurityPolicy(Set.of("demonstration"), Map.of("investigator", capabilities),
                            refusal == Refusal.CAPABILITY_MISSING
                                    ? Map.of() : Map.of("investigator", Set.of("*"))), "DEFAULT",
                    PrivacyScopeType.INVESTIGATION, ClientAllowlist.unrestricted());
            scopes = new ScopeResolver(
                    PseudonymisationVersion.HMAC_SHA256_V1.withKey("key-1").withVocabulary("vocab-1"),
                    Duration.ofHours(8), new PurposeValidator(Set.of(
                    refusal == Refusal.SCOPE_REFUSED ? "other" : "demonstration")), CaseAuthorizer.tokenTrusted());
            admission = new Admission(refusal == Refusal.ADMISSION_THROWING);
            ToolOptions.Builder options = ToolOptions.defaults().admission(admission, FINGERPRINTER);
            if (refusal == Refusal.CORRELATION_MISSING || refusal == Refusal.CORRELATION_INVALID) {
                options.correlationRequirement(CorrelationRequirement.REQUIRED);
            }
            AuditRecorder audit = new AuditRecorder(auditFails ? event -> {
                throw new IllegalStateException("sink down");
            } : audited::add, ListSourcesToolTest.FIXED, "test-mcp");
            when(queries.names(any(), any())).thenReturn(SourceCatalog.LabelKind.REAL);
            wiring = DataPrismMcpServer.Wiring.of(orchestrator, authorization, scopes, metrics, audit,
                    ListSourcesToolTest.FIXED, null, options.build(), queries, 1024, true);
        }

        McpSchema.CallToolResult call(McpServerFeatures.SyncToolSpecification spec, Map<String, Object> arguments) {
            Map<String, Object> context = new HashMap<>();
            if (refusal != Refusal.NO_CALLER) {
                context.put(GetEntityContextTool.TRANSPORT_CONTEXT_CALLER_KEY, ListSourcesToolTest.CALLER);
            }
            if (refusal == Refusal.CORRELATION_INVALID) {
                context.put(DataPrismMcpServer.TRANSPORT_CONTEXT_CORRELATION_KEY, InboundCorrelation.rejected());
            }
            return spec.callHandler().apply(
                    new McpSyncServerExchange(new McpAsyncServerExchange("s", null, null, null,
                            McpTransportContext.create(context))),
                    new McpSchema.CallToolRequest(spec.tool().name(), arguments));
        }

        void nothingRan() {
            verifyNoInteractions(orchestrator);
            verify(queries, never()).listSources(any(), any(), any(), any(), any());
            verify(queries, never()).describeSource(any(), any(), any(), any());
            verify(queries, never()).describeEntityModel(any(), any(), any(), any());
        }
    }

    private static List<String> toolNames() {
        return List.of(new Fixture(Refusal.NO_CALLER, false).wiring.specifications()).stream()
                .map(s -> s.tool().name()).toList();
    }

    private static McpServerFeatures.SyncToolSpecification spec(Fixture fx, String tool) {
        return List.of(fx.wiring.specifications()).stream().filter(s -> s.tool().name().equals(tool))
                .findFirst().orElseThrow();
    }

    /** One value for each required property, checked against the schema the tool serves. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> madeArguments(McpServerFeatures.SyncToolSpecification spec) {
        Map<String, Object> schema = spec.tool().inputSchema();
        Map<String, Object> arguments = new LinkedHashMap<>();
        for (String name : (List<String>) schema.getOrDefault("required", List.of())) {
            arguments.put(name, switch (name) {
                case "items" -> List.of(Map.of("entityType", VALUE, "subjectId", VALUE));
                case "links" -> List.of(VALUE);
                default -> VALUE;
            });
        }
        assertThat(new ToolInput(ToolInput.validatorFor(DataPrismObjectMapper.create()), schema).valid(arguments))
                .as("the made arguments of %s pass its schema", spec.tool().name()).isTrue();
        return arguments;
    }

    @Test
    @DisplayName("the walk reaches all eight tools, and the made arguments pass each schema")
    void allToolsAreWalked() {
        assertThat(toolNames()).containsAll(EXPECTED.keySet());
        for (McpServerFeatures.SyncToolSpecification spec
                : new Fixture(Refusal.NO_CALLER, false).wiring.specifications()) {
            madeArguments(spec);
        }
    }

    @ParameterizedTest
    @EnumSource(Refusal.class)
    @DisplayName("each refusal of each tool is answered, audited once and counted once, and nothing runs")
    void refusalIsAuditedOnce(Refusal refusal) {
        for (String tool : toolNames()) {
            Fixture fx = new Fixture(refusal, false);
            McpServerFeatures.SyncToolSpecification spec = spec(fx, tool);
            Expected expected = expected(tool);
            boolean admissionRefusal = refusal == Refusal.ADMISSION_REFUSED || refusal == Refusal.ADMISSION_THROWING;
            String where = tool + " " + refusal;

            McpSchema.CallToolResult result = fx.call(spec, madeArguments(spec));

            assertThat(result.isError()).as(where).isTrue();
            assertThat(ListSourcesToolTest.text(result)).as(where).isEqualTo(
                    refusal == Refusal.ADMISSION_REFUSED ? "APPROVAL_REQUIRED approvalId=appr-1" : refusal.code);
            assertThat(fx.audited).as(where).hasSize(1);
            AuditEvent event = fx.audited.get(0);
            assertThat(event.policyDecision()).as(where).isEqualTo("DENY:" + refusal.code);
            assertThat(event.tool()).as(where).isEqualTo(tool);
            assertThat(event.principalId()).as(where)
                    .isEqualTo(refusal == Refusal.NO_CALLER ? "unauthenticated" : "principal-1");
            assertThat(event.entityType()).as(where)
                    .isEqualTo(refusal == Refusal.NO_CALLER ? expected.noCaller() : expected.entityType());
            assertThat(event.fieldDispositions()).as(where).isEqualTo(
                    admissionRefusal && expected.names() != null
                            ? Map.of(AuditEvent.NAMES_KEY, expected.names()) : Map.of());
            assertThat(event.approvalId()).as(where)
                    .isEqualTo(refusal == Refusal.ADMISSION_REFUSED ? "appr-1" : "");
            assertThat(result.meta().get(ToolCalls.CORRELATION_ID_META_KEY)).as(where)
                    .isEqualTo(event.correlationId());
            assertThat(fx.metrics.counts).as(where).isEqualTo(Map.of(Metric.MCP_DENIED, 1));
            fx.nothingRan();
        }
    }

    @ParameterizedTest
    @EnumSource(Refusal.class)
    @DisplayName("a refusal whose audit write fails answers AUDIT_UNAVAILABLE, with no correlation id")
    void failedAuditWriteIsAuditUnavailable(Refusal refusal) {
        for (String tool : toolNames()) {
            Fixture fx = new Fixture(refusal, true);
            McpServerFeatures.SyncToolSpecification spec = spec(fx, tool);
            String where = tool + " " + refusal;

            McpSchema.CallToolResult result = fx.call(spec, madeArguments(spec));

            assertThat(result.isError()).as(where).isTrue();
            assertThat(ListSourcesToolTest.text(result)).as(where).isEqualTo("refused: AUDIT_UNAVAILABLE");
            assertThat(result.meta()).as(where).isNullOrEmpty();
            assertThat(fx.metrics.counts).as(where)
                    .isEqualTo(Map.of(Metric.MCP_DENIED, 1, Metric.DENIAL_AUDIT_UNAVAILABLE, 1));
            fx.nothingRan();
        }
    }

    @Test
    @DisplayName("input that breaks the schema is refused after authorisation and scope, not before")
    void invalidInputIsRefusedAfterAuthorisation() {
        for (String tool : toolNames()) {
            for (Refusal refusal : new Refusal[] {Refusal.CAPABILITY_MISSING, Refusal.SCOPE_REFUSED, null}) {
                Fixture fx = new Fixture(refusal, false);
                McpServerFeatures.SyncToolSpecification spec = spec(fx, tool);
                Map<String, Object> invalid = invalidArguments(spec);
                String where = tool + " " + refusal;

                McpSchema.CallToolResult result = fx.call(spec, invalid);

                String code = refusal == null ? "TOOL_INPUT_INVALID" : refusal.code;
                assertThat(ListSourcesToolTest.text(result)).as(where).isEqualTo(code);
                assertThat(fx.audited).as(where).hasSize(1);
                assertThat(fx.audited.get(0).policyDecision()).as(where).isEqualTo("DENY:" + code);
                assertThat(fx.audited.get(0).entityType()).as(where).isEqualTo(expected(tool).invalid());
                assertThat(fx.audited.get(0).fieldDispositions()).as(where).isEmpty();
                assertThat(fx.admission.bindings).as(where).isEmpty();
                assertThat(fx.metrics.counts).as(where).isEqualTo(Map.of(Metric.MCP_DENIED, 1));
                fx.nothingRan();
            }
        }
    }

    /** No required property sent; for a tool that requires none, one declared property of the wrong type. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> invalidArguments(McpServerFeatures.SyncToolSpecification spec) {
        Map<String, Object> schema = spec.tool().inputSchema();
        if (schema.containsKey("required")) {
            return Map.of();
        }
        String property = ((Map<String, Object>) schema.get("properties")).keySet().stream()
                .filter(p -> !p.equals("page")).findFirst().orElseThrow();
        return Map.of(property, Map.of());
    }

    @Test
    @DisplayName("a call with no caller and no arguments keeps each tool's own entity type")
    void noCallerAndNoArguments() {
        for (String tool : toolNames()) {
            for (Map<String, Object> arguments : java.util.Arrays.asList(Map.<String, Object>of(), null)) {
                Fixture fx = new Fixture(Refusal.NO_CALLER, false);

                fx.call(spec(fx, tool), arguments);

                assertThat(fx.audited).as(tool).hasSize(1);
                assertThat(fx.audited.get(0).entityType()).as(tool).isEqualTo(expected(tool).noCallerNoArguments());
            }
        }
    }

    @Test
    @DisplayName("when the names value cannot be read, an admission refusal is audited without it")
    void unreadableNamesAreLeftOut() {
        for (String tool : toolNames()) {
            Fixture fx = new Fixture(Refusal.ADMISSION_REFUSED, false);
            when(fx.queries.names(any(), any())).thenThrow(new IllegalStateException("no names"));
            McpServerFeatures.SyncToolSpecification spec = spec(fx, tool);

            fx.call(spec, madeArguments(spec));

            assertThat(fx.audited).as(tool).hasSize(1);
            assertThat(fx.audited.get(0).fieldDispositions()).as(tool).isEmpty();
        }
    }

    // ---- AC4: what an approval is bound to ----

    private static final String CAPABILITIES = "8#22:COMPARE_ENTITY_SOURCES\0"
            + "21:DESCRIBE_ENTITY_MODEL\0" + "15:DESCRIBE_SOURCE\0" + "6:FOLLOW\0" + "11:FOLLOW_BULK\0" + "18:GET_ENTITY_CONTEXT\0" + "19:GET_ENTITY_CONTEXTS\0"
            + "12:LIST_SOURCES\0";
    private static final String CONTEXT = "13:demonstration\0" + "7:DEFAULT\0" + "8:client-1\0" + CAPABILITIES
            + "1#1:*\0";

    private static String entity(String targetSources) {
        return "5:VALUE\0" + "5:VALUE\0" + CONTEXT + targetSources;
    }

    private static final String SELECTED = "targetSources:2#1:a\0" + "1:b\0";

    private record Binding(String tool, Map<String, Object> arguments, String expected) {
    }

    @Test
    @DisplayName("the string each tool binds an approval to is unchanged")
    void bindingsAreUnchanged() {
        List<Binding> bindings = new ArrayList<>();
        Fixture made = new Fixture(Refusal.ADMISSION_REFUSED, false);
        bindings.add(new Binding("get_entity_context", madeArguments(spec(made, "get_entity_context")), entity("")));
        bindings.add(new Binding("compare_entity_sources", madeArguments(spec(made, "compare_entity_sources")),
                entity("")));
        bindings.add(new Binding("list_sources", madeArguments(spec(made, "list_sources")),
                "12:list_sources\0" + "4:\0\0\0" + "0\0" + CONTEXT));
        bindings.add(new Binding("describe_source", madeArguments(spec(made, "describe_source")),
                "15:describe_source\0" + "5:VALUE\0" + CONTEXT));
        bindings.add(new Binding("describe_entity_model", madeArguments(spec(made, "describe_entity_model")),
                "21:describe_entity_model\0" + "5:VALUE\0" + CONTEXT));
        bindings.add(new Binding("follow", madeArguments(spec(made, "follow")),
                "6:follow\0" + "5:VALUE\0" + CONTEXT));

        // A batch binds the context once, then each item in order with its own effective sources, or "-".
        String batchContext = CONTEXT + "items:";
        bindings.add(new Binding("get_entity_contexts", madeArguments(spec(made, "get_entity_contexts")),
                batchContext + "1#" + "5:VALUE\0" + "5:VALUE\0" + "-"));
        bindings.add(new Binding("get_entity_contexts", Map.of("items", List.of(
                        Map.of("entityType", VALUE, "subjectId", VALUE, "targetSources", List.of("b", "a")),
                        Map.of("entityType", "THING", "subjectId", "s-2"))),
                batchContext + "2#" + "5:VALUE\0" + "5:VALUE\0" + "2#1:a\0" + "1:b\0" + "5:THING\0" + "3:s-2\0"
                        + "-"));

        // A bulk binds the context once, then each link in order, then the statuses sorted, or "-".
        String bulkContext = CONTEXT + "links:";
        bindings.add(new Binding("follow_bulk", madeArguments(spec(made, "follow_bulk")),
                bulkContext + "1#" + "5:VALUE\0" + "-"));
        bindings.add(new Binding("follow_bulk", Map.of("links", List.of("b", "a"),
                        "exceptionStatuses", List.of("NO_DATA", "FAILED")),
                bulkContext + "2#" + "1:b\0" + "1:a\0" + "2#6:FAILED\0" + "7:NO_DATA\0"));
        bindings.add(new Binding("follow_bulk", Map.of("links", List.of("", "a b")),
                bulkContext + "2#" + "1:!\0" + "3:a b\0" + "-"));

        Map<String, Object> selected = Map.of("entityType", VALUE, "subjectId", VALUE,
                "targetSources", List.of("b", "a"));
        bindings.add(new Binding("get_entity_context", selected, entity(SELECTED)));
        bindings.add(new Binding("compare_entity_sources", selected, entity(SELECTED)));
        bindings.add(new Binding("list_sources",
                Map.of("entityType", "THING", "keyNamespace", "ref", "pageSize", 3, "page", "abc"),
                "12:list_sources\0" + "17:THING\0ref\0" + "3\0" + "1:abc\0" + CONTEXT));
        // A page or a link that breaks the schema goes on to the link gate, under its own binding.
        bindings.add(new Binding("list_sources", Map.of("page", Map.of()),
                "12:list_sources\0" + "6:\0\0\0" + "1:!\0" + CONTEXT));
        bindings.add(new Binding("follow", Map.of("link", Map.of()), "6:follow\0" + "1:!\0" + CONTEXT));

        for (Binding binding : bindings) {
            Fixture fx = new Fixture(Refusal.ADMISSION_REFUSED, false);

            fx.call(spec(fx, binding.tool()), binding.arguments());

            assertThat(fx.admission.bindings).as("%s %s", binding.tool(), binding.arguments())
                    .containsExactly(FINGERPRINTER.fingerprint(binding.expected(), privacyContext(fx)));
        }
    }

    // Set.copyOf orders differently from one JVM to the next, and approvals can live in a shared store.
    @Test
    @DisplayName("the source grant's patterns are bound in sorted order, the same in every JVM")
    void grantPatternsAreBoundSorted() {
        InvestigationContext investigation = new InvestigationContext("principal-1", "client-1", "case-1", ALL,
                SourceGrant.of(List.of("public-*", "hr-*", "ledger", "crm-*", "audit", "billing-*", "stock")));

        assertThat(ToolCalls.binding("VALUE", "VALUE",
                privacyContext(new Fixture(Refusal.ADMISSION_REFUSED, false)), investigation))
                .isEqualTo("5:VALUE\0" + "5:VALUE\0" + "13:demonstration\0" + "7:DEFAULT\0" + "8:client-1\0"
                        + CAPABILITIES + "7#5:audit\0" + "9:billing-*\0" + "5:crm-*\0" + "4:hr-*\0" + "6:ledger\0"
                        + "8:public-*\0" + "5:stock\0");
    }

    private static PrivacyContext privacyContext(Fixture fx) {
        AuthorizationDecision decision = fx.authorization.authorize(ListSourcesToolTest.CALLER,
                new ToolInvocation("follow", io.github.aindriub.dataprism.core.model.Capability.FOLLOW));
        return fx.scopes.resolve(ListSourcesToolTest.CALLER, decision, ListSourcesToolTest.FIXED).privacyContext();
    }
}
