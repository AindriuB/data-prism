package io.github.aindriub.dataprism.mcp;

import io.github.aindriub.dataprism.audit.AuditedEntityTypes;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.refusal.RefusalCodes;
import io.github.aindriub.dataprism.orchestration.AuditedRefusalException;
import io.github.aindriub.dataprism.orchestration.ContextResponse;
import io.github.aindriub.dataprism.orchestration.DenialAuditFailedException;
import io.github.aindriub.dataprism.security.PrivacySession;
import io.github.aindriub.dataprism.security.ReservedArguments;
import io.github.aindriub.dataprism.core.correlation.InboundCorrelation;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the tools share: argument names, bindings, refusal results and the entity tools' input. */
final class ToolCalls {

    /** The {@code _meta} key every tool result carries its call's correlation id under. */
    static final String CORRELATION_ID_META_KEY = "io.github.aindriub.dataprism/correlationId";

    /** Refusal code when a denial could not be written to the audit trail. */
    static final String AUDIT_UNAVAILABLE = DenialAuditFailedException.CODE;

    /**
     * Approval fields a caller must never be able to set. They are not part of
     * either tool's input schema and are never read from the arguments; their
     * names are only noted so the attempt is audited.
     */
    private static final Set<String> APPROVAL_ARGUMENTS = Set.of("approvalId", "approverId");

    /**
     * The longest {@code targetSources} entry, in code points as JSON Schema counts them: the
     * cap every schema puts on a source label.
     */
    static final int MAX_TARGET_LABEL_CODE_POINTS = 64;

    private ToolCalls() {
    }

    /**
     * The correlation the transport context carries, or {@code absent()} when there is no
     * exchange, no context, no entry, or an entry that is not an {@link InboundCorrelation}.
     * Never read from tool arguments.
     */
    static InboundCorrelation inboundCorrelation(McpSyncServerExchange exchange) {
        McpTransportContext context = exchange == null ? McpTransportContext.EMPTY : exchange.transportContext();
        Object value = context == null ? null : context.get(DataPrismMcpServer.TRANSPORT_CONTEXT_CORRELATION_KEY);
        return value instanceof InboundCorrelation inbound ? inbound : InboundCorrelation.absent();
    }

    static Set<String> rejectedArguments(Map<String, Object> arguments) {
        if (arguments == null) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>(ReservedArguments.rejected(arguments.keySet()));
        for (String name : arguments.keySet()) {
            if (APPROVAL_ARGUMENTS.contains(name)) {
                out.add(name);
            }
        }
        return Set.copyOf(out);
    }

    /**
     * The audited decision for a refusal: {@code DENY:<code>}, the form the
     * orchestrator and the re-identification service also write. A code that
     * is not a plain upper-case token is never copied into the audit file.
     */
    static String denyDecision(String code) {
        return "DENY:" + RefusalCodes.sanitise(code);
    }

    /**
     * The code, plus the approval id for the two codes a caller can act on. A code
     * that is not an upper-case token is replaced, as in {@link #denyDecision}.
     */
    static String refusalText(String code, String approvalId) {
        boolean carriesApproval = ("APPROVAL_REQUIRED".equals(code) || "APPROVAL_PENDING".equals(code))
                && approvalId != null && !approvalId.isBlank();
        return carriesApproval ? code + " approvalId=" + approvalId : RefusalCodes.sanitise(code);
    }

    /**
     * What an approval is bound to: the entity and subject, and everything in
     * the call that decides what the orchestrator will do with them. Each
     * {@link InvestigationContext} field is accounted for:
     * <ul>
     *   <li>{@code principalId}: bound by {@code ToolAdmission}, which keys
     *       every approval on the caller, scope and tool.</li>
     *   <li>{@code clientId}: bound here.</li>
     *   <li>{@code capabilities}: bound here, sorted. They change the output
     *       (for example real source names under {@code EXPOSE_SOURCE_NAMES}),
     *       so a changed set is a different call.</li>
     *   <li>{@code sources}: bound here, the grant's patterns sorted. They decide
     *       which sources are read, so a wider or narrower grant is a different
     *       call.</li>
     *   <li>{@code caseId}: bound by {@code ToolAdmission} through scopeId
     *       {@code case:<caseId>}; it also keys the binding HMAC and
     *       pseudonymisation.</li>
     * </ul>
     * From the privacy context: purpose and redaction profile are bound; the
     * scope is bound by {@code ToolAdmission}. Length-prefixed, so no
     * caller-chosen value can shift a boundary into another field.
     */
    static String binding(String entityType, String subjectId, PrivacyContext context,
                          InvestigationContext investigation) {
        return binding(entityType, subjectId, context, investigation, null);
    }

    /**
     * As above, and the source selection (task 247). {@code targetSources} is {@code null} when the caller
     * chose none: nothing is added. An explicit selection adds a marked section holding the labels as sent,
     * sorted and de-duplicated, so a permutation or a repeated label is the same call and any other set is
     * not. The section is never equal to the absent case, whatever it lists.
     *
     * <p>The labels, not the sources they resolve to: a label means one source only within one scope and
     * one label kind, and the scope, the client, the capabilities that decide the kind and the source grant
     * are all bound already, so the same labels cannot reach a different set under the same approval. The binding is
     * only ever fingerprinted with the scope's key and compared server-side; no label or real name is
     * returned to a client or written to the approval record.
     */
    static String binding(String entityType, String subjectId, PrivacyContext context,
                          InvestigationContext investigation, List<String> targetSources) {
        StringBuilder out = new StringBuilder(unselectedBinding(entityType, subjectId, context, investigation));
        if (targetSources != null) {
            List<String> labels = new ArrayList<>(new java.util.TreeSet<>(targetSources));
            out.append("targetSources:").append(labels.size()).append('#');
            for (String label : labels) {
                append(out, label);
            }
        }
        return out.toString();
    }

    /**
     * What a batch's approval is bound to: what {@link #binding} binds of the context and caller, once, then
     * every item in order with its effective source selection.
     */
    static String batchBinding(List<EntityArguments> items, PrivacyContext context,
                               InvestigationContext investigation) {
        StringBuilder out = new StringBuilder();
        appendCall(out, context, investigation);
        out.append("items:").append(items.size()).append('#');
        for (EntityArguments item : items) {
            append(out, item.entityType());
            append(out, item.subjectId());
            if (item.targetSources() == null) {
                out.append('-');
            } else {
                appendSorted(out, item.targetSources());
            }
        }
        return out.toString();
    }

    /**
     * What a bulk follow's approval is bound to: the context and caller as {@link #batchBinding} binds them, then
     * every link in order, then the statuses asked for, sorted. {@code exceptionStatuses} is {@code null} when the
     * caller sent none, which no list reads as.
     */
    static String bulkBinding(List<String> links, List<String> exceptionStatuses, PrivacyContext context,
                              InvestigationContext investigation) {
        StringBuilder out = new StringBuilder();
        appendCall(out, context, investigation);
        out.append("links:").append(links.size()).append('#');
        for (String link : links) {
            append(out, link);
        }
        if (exceptionStatuses == null) {
            out.append('-');
        } else {
            appendSorted(out, exceptionStatuses);
        }
        return out.toString();
    }

    /** The context and caller of a call of many entries, bound once. */
    private static void appendCall(StringBuilder out, PrivacyContext context, InvestigationContext investigation) {
        for (String part : new String[] {context.purpose(), context.redactionProfile(), investigation.clientId()}) {
            append(out, part);
        }
        appendSorted(out, investigation.capabilities());
        appendSorted(out, investigation.sources().patterns());
    }

    private static String unselectedBinding(String entityType, String subjectId, PrivacyContext context,
                                            InvestigationContext investigation) {
        StringBuilder out = new StringBuilder();
        for (String part : new String[] {entityType, subjectId, context.purpose(),
                context.redactionProfile(), investigation.clientId()}) {
            append(out, part);
        }
        appendSorted(out, investigation.capabilities());
        appendSorted(out, investigation.sources().patterns());
        return out.toString();
    }

    /** The count, then each value in order, so two sets can never read as one. */
    private static void appendSorted(StringBuilder out, Collection<String> values) {
        List<String> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        out.append(sorted.size()).append('#');
        for (String value : sorted) {
            append(out, value);
        }
    }

    private static void append(StringBuilder out, String part) {
        String value = part == null ? "" : part;
        out.append(value.length()).append(':').append(value).append('\u0000');
    }

    /** The input schema of both entity tools, served and checked. */
    static final Map<String, Object> ENTITY_INPUT_SCHEMA = Map.of(
            "type", "object",
            "required", List.of("entityType", "subjectId"),
            "properties", Map.of(
                    "entityType", Map.of(
                            "type", "string",
                            "description", "The kind of entity, e.g. CUSTOMER"),
                    "subjectId", Map.of(
                            "type", "string",
                            "description", "The correlation identifier for the subject"),
                    "targetSources", Map.of(
                            "type", "array",
                            "description", "Source labels as returned by list_sources. When "
                                    + "absent, every permitted source is asked, and the call is "
                                    + "refused if there are too many.",
                            "items", Map.of("type", "string", "minLength", 1, "maxLength",
                                    MAX_TARGET_LABEL_CODE_POINTS),
                            "minItems", 1,
                            "uniqueItems", true)));

    /** What a call to an entity tool asked. Only ever built from arguments {@link ToolInput} has passed. */
    record EntityArguments(String entityType, String subjectId, List<String> targetSources) {
    }

    /** What both entity tools state to {@link ToolGate}. */
    static ToolGate.Steps<EntityArguments> entitySteps(AuditedEntityTypes entityTypes) {
        return new ToolGate.Steps<>() {
            @Override
            public EntityArguments parse(Map<String, Object> arguments) {
                return parseEntityArguments(arguments);
            }

            @Override
            public String entityType(EntityArguments input) {
                return entityTypes.audited(input == null ? null : input.entityType());
            }

            @Override
            public String unauthenticatedEntityType(Map<String, Object> arguments) {
                // The one place an argument is read before ToolInput: a string is audited only if registered.
                return entityTypes.audited(arguments.get("entityType") instanceof String raw ? raw : null);
            }

            @Override
            public String binding(EntityArguments input, PrivacySession session) {
                return ToolCalls.binding(input.entityType(), input.subjectId(), session.privacyContext(),
                        session.investigationContext(), input.targetSources());
            }
        };
    }

    /**
     * The conversion, and the one check the schema cannot express: a blank {@code entityType} or
     * {@code subjectId}. {@code null} refuses the call as invalid. Never logged.
     */
    static EntityArguments parseEntityArguments(Map<String, Object> arguments) {
        if (!(arguments.get("entityType") instanceof String entityType) || entityType.isBlank()
                || !(arguments.get("subjectId") instanceof String subjectId) || subjectId.isBlank()) {
            return null;
        }
        List<String> targetSources = null;
        if (arguments.containsKey("targetSources")) {
            if (!(arguments.get("targetSources") instanceof Collection<?> items)) {
                return null;
            }
            LinkedHashSet<String> labels = new LinkedHashSet<>();
            for (Object item : items) {
                if (!(item instanceof String label)) {
                    return null;
                }
                labels.add(label);
            }
            targetSources = List.copyOf(labels);
        }
        return new EntityArguments(entityType, subjectId, targetSources);
    }

    /** A served schema kept as a resource beside the tools. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> schema(ObjectMapper mapper, String file) {
        try (InputStream in = ToolCalls.class.getResourceAsStream("schema/" + file)) {
            if (in == null) {
                throw new IllegalStateException("missing schema resource " + file);
            }
            return mapper.readValue(in, LinkedHashMap.class);
        } catch (IOException | JacksonException e) {
            throw new IllegalStateException("unreadable schema resource " + file, e);
        }
    }

    /** The object at {@code path} in a schema, to set a configured bound on it. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> member(Map<String, Object> schema, String... path) {
        Map<String, Object> at = schema;
        for (String name : path) {
            at = (Map<String, Object>) at.get(name);
        }
        return at;
    }

    /** An error that no audit event of this class stands behind. */
    static McpSchema.CallToolResult error(String message) {
        return McpSchema.CallToolResult.builder().isError(true).addTextContent(message).build();
    }

    /**
     * A denial whose audit write failed: counted, and answered with the code alone. There is no audit
     * event, so there is no correlation id to return, and nothing from the sink's exception.
     */
    static McpSchema.CallToolResult auditUnavailable(PrivacyMetrics metrics) {
        metrics.increment(Metric.DENIAL_AUDIT_UNAVAILABLE);
        return McpSchema.CallToolResult.builder().isError(true).addTextContent("refused: " + AUDIT_UNAVAILABLE)
                .build();
    }

    /** An orchestrator refusal that was already audited: its text, with that audit event's id. */
    static McpSchema.CallToolResult refused(AuditedRefusalException refused) {
        String text = AuditedRefusalException.REQUEST_FAILED.equals(refused.code())
                ? "the request could not be completed"
                : "refused: " + RefusalCodes.sanitise(refused.code()) + " at " + refused.path();
        return withCorrelation(McpSchema.CallToolResult.builder().isError(true).addTextContent(text),
                refused.correlationId()).build();
    }

    /** {@code result} with {@code response}'s correlation id, when the orchestrator had already audited the call. */
    static McpSchema.CallToolResult audited(McpSchema.CallToolResult result, ContextResponse response) {
        if (response == null || response.correlationId() == null) {
            return result;
        }
        return withCorrelation(McpSchema.CallToolResult.builder().isError(result.isError())
                .content(result.content()), response.correlationId()).build();
    }

    static McpSchema.CallToolResult.Builder withCorrelation(McpSchema.CallToolResult.Builder builder,
                                                           String correlationId) {
        return builder.meta(Map.of(CORRELATION_ID_META_KEY, correlationId));
    }
}
