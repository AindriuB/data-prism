package io.github.aindriub.dataprism.mcp;

import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.audit.AuditChainMode;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.orchestration.DefaultContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.NamespaceCorrelationService;
import io.github.aindriub.dataprism.orchestration.OrchestrationOptions;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.oversight.InMemoryApprovalStore;
import io.github.aindriub.dataprism.oversight.InMemoryCallerRateLimiter;
import io.github.aindriub.dataprism.oversight.InMemoryOversightState;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.security.AuthenticatedCaller;
import io.github.aindriub.dataprism.security.AuthorizationService;
import io.github.aindriub.dataprism.security.CaseAuthorizer;
import io.github.aindriub.dataprism.security.ClientAllowlist;
import io.github.aindriub.dataprism.security.OversightPolicy;
import io.github.aindriub.dataprism.security.PurposeValidator;
import io.github.aindriub.dataprism.security.ScopeResolver;
import io.github.aindriub.dataprism.security.SecurityPolicy;
import io.github.aindriub.dataprism.security.ToolAdmission;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** What a client sees of a call whose audit entry is over the cap (task 356). */
class AuditEntryLimitToolTest {

    private static final long CAP = 3_000;
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");

    private record Parcel(String label) {
    }

    private final List<AuditEvent> events = new ArrayList<>();
    private final InMemoryApprovalStore approvals = new InMemoryApprovalStore();

    private AuditRecorder recorder(AuditSink sink) {
        return new AuditRecorder(sink, CLOCK, "test-mcp", null, null, AuditChainMode.unkeyed(), CAP);
    }

    private McpSchema.CallToolResult call(String tool, AuditRecorder recorder, boolean approvalRequired) {
        DataSourceAdapter<Parcel> adapter = new DataSourceAdapter<>() {
            public String sourceName() {
                return "synthetic-depot";
            }

            public Class<Parcel> responseType() {
                return Parcel.class;
            }

            public Parcel fetch(DataRequest request) {
                return new Parcel("synthetic-parcel");
            }
        };
        Map<String, PrivacyAction> dispositions = new LinkedHashMap<>();
        for (int i = 0; i < 200; i++) {
            dispositions.put("/secretfield-" + i, PrivacyAction.PASS_THROUGH);
        }
        var resolver = new DefaultFieldMetadataResolver();
        var orchestrator = new DefaultContextOrchestrator(List.of(adapter),
                (record, context) -> new ScrubResult(
                        JsonNodeFactory.instance.objectNode().put("label", "withheld-sentinel-value"), Set.of(),
                        dispositions),
                resolver, List.of((node, prohibited, emitted, context) -> ValidationResult.ok()),
                (subject, namespace, context) -> "SUBJ-1", new ParameterFingerprinter(KEYS), recorder,
                new PassThroughIdentityResolver(),
                new SourceFanOut(SourceCircuitBreaker.disabled(), Clock.systemUTC(), SourceFanOutOptions.defaults()),
                new InMemoryScopeBudget(), RequestLimits.DEFAULT, new NamespaceCorrelationService(resolver),
                new SourceAliasing(new HmacValueTokenSource(KEYS)), PrivacyMetrics.none(),
                OrchestrationOptions.defaults());
        var authz = new AuthorizationService(new SecurityPolicy(Set.of("test"),
                Map.of("operator", Set.of("GET_ENTITY_CONTEXT", "COMPARE_ENTITY_SOURCES")),
                Map.of("operator", Set.of("*"))), "DEFAULT", PrivacyScopeType.CASE, ClientAllowlist.unrestricted());
        var scopes = new ScopeResolver(PseudonymisationVersion.HMAC_SHA256_V1, Duration.ofHours(1),
                new PurposeValidator(Set.of("test")), CaseAuthorizer.tokenTrusted());
        var caller = new AuthenticatedCaller("principal-1", "client-1", Set.of("operator"), "test", "case-1", null);
        ToolOptions.Builder options = ToolOptions.defaults();
        if (approvalRequired) {
            options.admission(new ToolAdmission(new InMemoryOversightState(), approvals,
                    new InMemoryCallerRateLimiter(), new OversightPolicy(Set.of(tool), OptionalInt.empty(),
                    Duration.ofMinutes(1), Duration.ofHours(1)), CLOCK), new ParameterFingerprinter(KEYS));
        } else {
            options.noAdmission();
        }
        var spec = tool.equals(GetEntityContextTool.NAME)
                ? new GetEntityContextTool(orchestrator, authz, scopes, PrivacyMetrics.none(), recorder, CLOCK,
                        caller, options.build()).specification()
                : new CompareEntitySourcesTool(orchestrator, authz, scopes, PrivacyMetrics.none(), recorder, CLOCK,
                        caller, options.build()).specification();
        return spec.callHandler().apply(null,
                new McpSchema.CallToolRequest(tool, Map.of("entityType", "PARCEL", "subjectId", "fixture-1")));
    }

    private static String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }

    @ParameterizedTest
    @ValueSource(strings = {"get_entity_context", "compare_entity_sources"})
    void theClientGetsTheCodeAndTheCorrelationIdAndNoData(String tool) {
        McpSchema.CallToolResult result = call(tool, recorder(events::add), false);

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).isEqualTo("refused: AUDIT_ENTRY_TOO_LARGE at $");
        assertThat(result.structuredContent()).isNull();
        assertThat(result.toString()).doesNotContain("withheld-sentinel-value", "secretfield");
        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.policyDecision()).isEqualTo("DENY:AUDIT_ENTRY_TOO_LARGE");
            assertThat(result.meta().get(ToolCalls.CORRELATION_ID_META_KEY)).isEqualTo(event.correlationId());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"get_entity_context", "compare_entity_sources"})
    void aReducedEntryThatCannotBeWrittenAnswersAuditUnavailable(String tool) {
        McpSchema.CallToolResult result = call(tool, recorder(event -> {
            throw new IllegalStateException("sink down");
        }), false);

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).isEqualTo("refused: AUDIT_UNAVAILABLE");
        assertThat(result.structuredContent()).isNull();
    }

    @Test
    void anApprovalIsUsedByARefusedCall() {
        AuditRecorder recorder = recorder(events::add);
        String tool = GetEntityContextTool.NAME;
        call(tool, recorder, true);
        String approvalId = events.get(0).approvalId();
        approvals.approve(approvalId, "approver-9", CLOCK.instant());

        McpSchema.CallToolResult refused = call(tool, recorder, true);
        McpSchema.CallToolResult retry = call(tool, recorder, true);

        assertThat(text(refused)).isEqualTo("refused: AUDIT_ENTRY_TOO_LARGE at $");
        assertThat(events.get(1).approvalId()).isEqualTo(approvalId);
        assertThat(text(retry)).startsWith("APPROVAL_REQUIRED approvalId=").doesNotContain(approvalId);
    }
}
