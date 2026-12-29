package io.github.aindriub.dataprism.mcp;

import io.github.aindriub.dataprism.audit.AuditEntry;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.correlation.CorrelationMdc;
import io.github.aindriub.dataprism.core.correlation.ExternalCorrelationId;
import io.github.aindriub.dataprism.core.correlation.InboundCorrelation;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.security.AdmissionDecision;
import io.github.aindriub.dataprism.security.AuthenticatedCaller;
import io.github.aindriub.dataprism.security.AuthorizationDecision;
import io.github.aindriub.dataprism.security.AuthorizationService;
import io.github.aindriub.dataprism.security.PrivacySession;
import io.github.aindriub.dataprism.security.ScopeResolver;
import io.github.aindriub.dataprism.security.SecurityRefusedException;
import io.github.aindriub.dataprism.security.ToolAdmission;
import io.github.aindriub.dataprism.security.ToolInvocation;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * The steps every tool call takes before it does any work, in this order: caller, input check, correlation
 * requirement, authorisation, scope, input refusal, admission. A refusal is counted and audited here, once.
 *
 * <p>Only this class may authorise, resolve a scope or admit ({@code ToolGateArchitectureTest}), so a tool
 * reaches a session only through an {@link Admitted} call.
 *
 * @param <A> what a tool makes of its arguments
 */
final class ToolGate<A> {

    private static final Logger LOG = LoggerFactory.getLogger(ToolGate.class);
    private static final String UNAUTHENTICATED_PRINCIPAL = "unauthenticated";

    /** Refusal code when admission itself could not be evaluated. */
    private static final String OVERSIGHT_UNAVAILABLE = "OVERSIGHT_UNAVAILABLE";

    /** What one tool states about itself. No method may echo or log an argument. */
    interface Steps<A> {

        /** The input, from arguments that passed the schema; {@code null} refuses them as invalid. */
        A parse(Map<String, Object> arguments);

        /** The input to go on with when the schema was broken; {@code null} refuses the call. */
        default A onInvalid(Map<String, Object> arguments) {
            return null;
        }

        /** How many permits of the caller's limit the call takes. */
        default int permits(A input) {
            return 1;
        }

        /**
         * The reserved argument names inside the arguments' own objects; the gate has the top level. Runs on
         * unchecked input, so only names of the reserved list may be returned.
         */
        default Set<String> nestedRejected(Map<String, Object> arguments) {
            return Set.of();
        }

        /** The audit {@code entityType} of this call; {@code input} is {@code null} when it was refused. */
        String entityType(A input);

        /** The audit {@code entityType} of a call with no caller: the arguments are unchecked. */
        default String unauthenticatedEntityType(Map<String, Object> arguments) {
            return "";
        }

        /** The whole string an approval is bound to; only ever passed through the keyed fingerprint. */
        String binding(A input, PrivacySession session);

        /** The {@code names} value of an admission refusal; {@code null} records none. */
        default String names(PrivacySession session) {
            return null;
        }
    }

    /** A call that may do the tool's work. */
    record Admitted<A>(A input, AuthenticatedCaller caller, PrivacySession session, AdmissionDecision admission,
                       String entityType, Set<String> rejectedArguments, InboundCorrelation inbound) {

        /** The caller's correlation id as audited: empty when there is none. */
        String externalId() {
            return ToolGate.externalId(inbound);
        }

        @Override
        public String toString() {
            return "Admitted[redacted]";
        }
    }

    private final String name;
    private final ToolInvocation invocation;
    private final ToolInput input;
    private final Steps<A> steps;
    private final AuthorizationService authorizationService;
    private final ScopeResolver scopeResolver;
    private final PrivacyMetrics metrics;
    private final AuditRecorder audit;
    private final Clock clock;
    private final AuthenticatedCaller developmentCaller;
    private final ToolAdmission admission;
    private final ParameterFingerprinter fingerprinter;
    private final CorrelationRequirement correlationRequirement;
    private final CorrelationMdc mdc;

    ToolGate(String name, String capability, ToolInput input, Steps<A> steps,
             AuthorizationService authorizationService, ScopeResolver scopeResolver, PrivacyMetrics metrics,
             AuditRecorder audit, Clock clock, AuthenticatedCaller developmentCaller, ToolOptions options) {
        Objects.requireNonNull(options, "options");
        this.name = Objects.requireNonNull(name, "name");
        this.invocation = new ToolInvocation(name, capability);
        this.input = Objects.requireNonNull(input, "input");
        this.steps = Objects.requireNonNull(steps, "steps");
        this.authorizationService = Objects.requireNonNull(authorizationService, "authorizationService");
        this.scopeResolver = Objects.requireNonNull(scopeResolver, "scopeResolver");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.developmentCaller = developmentCaller;
        this.admission = options.admission();
        this.fingerprinter = options.fingerprinter();
        this.correlationRequirement = options.correlationRequirement();
        this.mdc = options.mdc();
    }

    /** Refuses the call, or hands it to {@code work} admitted. */
    McpSchema.CallToolResult call(McpSyncServerExchange exchange, McpSchema.CallToolRequest request,
                                  Function<Admitted<A>, McpSchema.CallToolResult> work) {
        // First, so nothing below can run before the id is known. Read from the transport context only. The
        // MDC scope covers every return and throw path, denials and the tool's work included.
        InboundCorrelation inbound = ToolCalls.inboundCorrelation(exchange);
        try (CorrelationMdc.Scope ignored = mdc.open(inbound)) {
            return gate(exchange, request, inbound, work);
        }
    }

    private McpSchema.CallToolResult gate(McpSyncServerExchange exchange, McpSchema.CallToolRequest request,
                                          InboundCorrelation inbound,
                                          Function<Admitted<A>, McpSchema.CallToolResult> work) {
        String externalId = externalId(inbound);
        // A call may omit arguments or send null: that is the empty call, for every tool.
        Map<String, Object> arguments = request.arguments() == null ? Map.of() : request.arguments();
        Set<String> found = new LinkedHashSet<>(ToolCalls.rejectedArguments(arguments));
        found.addAll(steps.nestedRejected(arguments));
        Set<String> rejected = Set.copyOf(found);

        AuthenticatedCaller caller = callerFrom(exchange);
        if (caller == null) {
            return refuse(null, GetEntityContextTool.NO_AUTHENTICATED_CALLER, null,
                    steps.unauthenticatedEntityType(arguments), null, rejected, externalId);
        }

        // Checked here, acted on after authorisation and scope: a role without the capability is
        // TOOL_NOT_PERMITTED whether or not its input is valid.
        A parsed = input.valid(arguments) ? steps.parse(arguments) : steps.onInvalid(arguments);
        String entityType = steps.entityType(parsed);

        if (correlationRequirement == CorrelationRequirement.REQUIRED && !inbound.isPresent()) {
            return refuse(caller, inbound.isRejected() ? DataPrismMcpServer.EXTERNAL_CORRELATION_ID_INVALID
                    : DataPrismMcpServer.EXTERNAL_CORRELATION_ID_REQUIRED, null, entityType, null, rejected,
                    externalId);
        }
        AuthorizationDecision decision = authorizationService.authorize(caller, invocation);
        if (!decision.allowed()) {
            return refuse(caller, decision.denialCode(), null, entityType, null, rejected, externalId);
        }
        PrivacySession session;
        try {
            session = scopeResolver.resolve(caller, decision, clock);
        } catch (SecurityRefusedException refused) {
            return refuse(caller, refused.code(), null, entityType, null, rejected, externalId);
        }
        if (parsed == null) {
            return refuse(caller, ToolInput.TOOL_INPUT_INVALID, null, entityType, null, rejected, externalId);
        }

        // Admission runs before anything reaches the tool's work. It is never told an approval id by the
        // caller: the id and approver come only from the approval store's own record.
        String names = steps.names(session);
        AdmissionDecision admitted = admit(caller, session.privacyContext(), steps.binding(parsed, session),
                steps.permits(parsed));
        if (!admitted.admitted()) {
            return refuse(caller, admitted.code(), admitted.approvalId(), entityType, names, rejected, externalId);
        }

        // Past this point the call is accepted, whatever the tool's work does with it.
        metrics.increment(Metric.MCP_REQUESTS);
        return work.apply(new Admitted<>(parsed, caller, session, admitted, entityType, rejected, inbound));
    }

    /** Any failure to evaluate admission, including one while fingerprinting the binding, refuses the call. */
    private AdmissionDecision admit(AuthenticatedCaller caller, PrivacyContext context, String bindingValue,
                                    int permits) {
        try {
            String binding = fingerprinter == null ? "" : fingerprinter.fingerprint(bindingValue, context);
            // One permit keeps the four-argument form, which an application's ToolAdmission may override.
            AdmissionDecision decision = permits == 1
                    ? admission.admit(caller, name, context.scopeId(), binding)
                    : admission.admit(caller, name, context.scopeId(), binding, permits);
            if (decision == null || (!decision.admitted() && (decision.code() == null || decision.code().isBlank()))) {
                return AdmissionDecision.refuse(OVERSIGHT_UNAVAILABLE);
            }
            return decision;
        } catch (RuntimeException e) {
            return AdmissionDecision.refuse(OVERSIGHT_UNAVAILABLE);
        }
    }

    /**
     * @return the transport context's caller, else the configured development caller (stdio only), else
     *         {@code null}
     */
    private AuthenticatedCaller callerFrom(McpSyncServerExchange exchange) {
        McpTransportContext context = exchange == null ? McpTransportContext.EMPTY : exchange.transportContext();
        Object value = context == null ? null : context.get(GetEntityContextTool.TRANSPORT_CONTEXT_CALLER_KEY);
        return value instanceof AuthenticatedCaller caller ? caller : developmentCaller;
    }

    private static String externalId(InboundCorrelation inbound) {
        return inbound.id().map(ExternalCorrelationId::value).orElse("");
    }

    /**
     * A refusal: its code and never a value of the request, one audit event, and the event's id. A call with
     * no caller is audited under a fixed sentinel. A failure to record is not continued past: the call
     * answers {@code refused: AUDIT_UNAVAILABLE} and carries no text from the sink's exception.
     */
    private McpSchema.CallToolResult refuse(AuthenticatedCaller caller, String code, String approvalId,
                                            String entityType, String names, Set<String> rejected,
                                            String externalId) {
        metrics.increment(Metric.MCP_DENIED);
        String correlationId = UUID.randomUUID().toString();
        try {
            audit.record(new AuditEntry(caller == null ? UNAUTHENTICATED_PRINCIPAL : caller.principalId(),
                    caller == null ? UNAUTHENTICATED_PRINCIPAL : caller.clientId(), name, entityType, "", "", "",
                    "", caller == null ? "" : caller.purpose(), caller == null ? "" : caller.caseId(),
                    ToolCalls.denyDecision(code), Set.of(), rejected, correlationId,
                    names == null ? Map.of() : Map.of(AuditEvent.NAMES_KEY, names),
                    approvalId == null ? "" : approvalId, "", externalId));
        } catch (RuntimeException auditFailure) {
            // Full detail, which can name the sink's own file path, stays in the server's own log.
            LOG.error("audit record failed for {}; refusing the call as AUDIT_UNAVAILABLE rather than serving "
                    + "an unaudited decision", caller == null ? "an unauthenticated denial" : "a denial",
                    auditFailure);
            return ToolCalls.auditUnavailable(metrics);
        }
        return ToolCalls.withCorrelation(McpSchema.CallToolResult.builder().isError(true)
                .addTextContent(ToolCalls.refusalText(code, approvalId)), correlationId).build();
    }
}
