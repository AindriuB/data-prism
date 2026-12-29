package io.github.aindriub.dataprism.orchestration;

import com.fasterxml.jackson.annotation.JsonIgnore;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.model.ConsistencyFinding;
import io.github.aindriub.dataprism.orchestration.catalog.SourceLabels;
import io.github.aindriub.dataprism.orchestration.links.LinkBuilder;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * A privacy-safe view of one entity.
 *
 * <p>{@code subject} is the scope-local pseudonym, not the real identifier — the
 * model gets something stable to reason with and to quote back, without ever
 * holding the key to the source systems.
 *
 * <p>{@code sources} names every source that was asked and how it answered,
 * including the ones that did not. A response assembled from four systems out of
 * five is a real answer with a stated gap, and a reader who cannot see the gap
 * will read absence as evidence. Same principle as the consistency findings:
 * never let the data look better than it is. The entries are in ascending key order,
 * the same on every run. Declared (fan-out) order is not used: under aliasing the
 * position of a key would then name the same system in every scope, which links
 * aliases across scopes and defeats {@code SourceAliasing}.
 *
 * <p>Each entry is a {@link SourceResult}: the status and, for an {@code ANSWERED} source only, that
 * source's own scrubbed record. Records are never merged. Two systems that use the same field name for
 * different values would otherwise overwrite one another and hide the very disagreement the platform exists
 * to show. A source whose scrub or validation refused is {@code REFUSED} and contributes nothing else.
 *
 * <p>Timings are deliberately not returned. How long a source took is
 * operational telemetry that belongs in audit and metrics; putting it here would
 * tell an untrusted reader about the shape and health of infrastructure it
 * otherwise cannot see, and the model has no use for it.
 *
 * <p>{@code findings} is the other half of the platform's purpose. The identity
 * in each entity is deliberately consistent — one subject reads the same in
 * every source — and that consistency would hide the fact that the systems
 * disagree about it. The findings say so, without saying what any source held.
 *
 * <p>{@code fieldsByNamespace} holds names, never values: for each source key, the root fields of that
 * source's record that are in a namespace and belong to the record's own subject. A finding that compares
 * a namespace does not name those fields, and two sources can use different names, or one name for
 * different people. It is excluded from serialisation ({@link JsonIgnore}): it must never change what
 * {@code get_entity_context} emits. {@link #comparedValues()} reads it for {@code compare_entity_sources}.
 *
 * <p>{@code correlationId} is the id written to this call's audit event, so a
 * caller can join the two. It is excluded from serialisation ({@link JsonIgnore})
 * for the same reason as {@code fieldsByNamespace}: it must never change what
 * {@code get_entity_context} emits; the MCP layer decides how to return it.
 */
public record ContextResponse(
        String entityType,
        String subject,
        Map<String, SourceResult> sources,
        List<ConsistencyFinding> findings,
        @JsonIgnore Map<String, Map<PrivacyNamespace, List<String>>> fieldsByNamespace,
        @JsonIgnore String correlationId) {

    public ContextResponse {
        Map.copyOf(sources); // null keys and values throw
        sources = Collections.unmodifiableMap(new TreeMap<>(sources));
        findings = List.copyOf(findings);
        // Order is kept: it is the order the names appear in {@code identity}.
        Map<String, Map<PrivacyNamespace, List<String>>> copy = new LinkedHashMap<>();
        fieldsByNamespace.forEach((source, byNamespace) -> {
            Map<PrivacyNamespace, List<String>> names = new LinkedHashMap<>();
            byNamespace.forEach((namespace, fields) -> names.put(namespace, List.copyOf(fields)));
            copy.put(Objects.requireNonNull(source), Map.copyOf(names));
        });
        fieldsByNamespace = Collections.unmodifiableMap(copy);
        correlationId = correlationId == null ? "" : correlationId;
    }

    static ContextResponse of(String entityType, String subject, List<SourceOutcome> outcomes,
                              List<ConsistencyFinding> findings, Map<String, ObjectNode> trees,
                              Map<String, Map<PrivacyNamespace, List<String>>> fieldsByNamespace,
                              SourceLabels labels, String correlationId) {
        return of(entityType, subject, outcomes, findings, trees, fieldsByNamespace, labels, correlationId,
                Map.of());
    }

    /** As above; {@code links} is by label and applies to {@code ANSWERED} sources only. */
    static ContextResponse of(String entityType, String subject, List<SourceOutcome> outcomes,
                              List<ConsistencyFinding> findings, Map<String, ObjectNode> trees,
                              Map<String, Map<PrivacyNamespace, List<String>>> fieldsByNamespace,
                              SourceLabels labels, String correlationId,
                              Map<String, LinkBuilder.Linked> links) {
        Map<String, SourceResult> results = new LinkedHashMap<>();
        outcomes.forEach(outcome -> {
            ObjectNode tree = outcome.answered() ? trees.get(outcome.sourceName()) : null;
            String label = labels.labelOf(outcome.sourceName());
            LinkBuilder.Linked linked = tree == null ? null : links.get(label);
            results.put(label, tree == null ? SourceResult.of(outcome.status())
                    : linked == null ? SourceResult.answered(tree)
                    : SourceResult.answered(tree, linked.links(), linked.omitted()));
        });
        return new ContextResponse(entityType, subject, results, findings, fieldsByNamespace, correlationId);
    }

    /**
     * The root fields the source under {@code sourceKey} holds this namespace in, about its record's own
     * subject. Empty where there is none.
     */
    public List<String> fieldsFor(String sourceKey, PrivacyNamespace namespace) {
        return fieldsByNamespace.getOrDefault(sourceKey, Map.of()).getOrDefault(namespace, List.of());
    }

    /**
     * The scrubbed nodes, by field name, that {@code compare_entity_sources} shows as {@code identity}: the
     * root fields, in a namespace a comparison finding is about, that belong to the record's own subject.
     * Each is the node of the first answered source, in ascending key order, where the field is the record's
     * own and present. Another subject's field, a nested value and an instruction finding add nothing.
     * The nodes are those of {@link #sources()}, not copies.
     */
    public Map<String, JsonNode> comparedValues() {
        Map<String, JsonNode> values = new LinkedHashMap<>();
        for (ConsistencyFinding finding : findings) {
            PrivacyNamespace namespace = finding.namespace();
            if (finding.kind() == ConsistencyFinding.Kind.SUSPECTED_INSTRUCTION_CONTENT
                    || namespace == null || namespace == PrivacyNamespace.NONE) {
                continue;
            }
            fieldsByNamespace.keySet().stream()
                    .flatMap(key -> fieldsFor(key, namespace).stream())
                    .distinct()
                    .forEach(name -> sources.forEach((key, source) -> {
                        if (source.entity() != null && fieldsFor(key, namespace).contains(name)) {
                            JsonNode node = source.entity().get(name);
                            if (node != null && !node.isNull()) {
                                values.putIfAbsent(name, node);
                            }
                        }
                    }));
        }
        return values;
    }

    /** Whether any source disagreed with another about a shared field. */
    public boolean hasDisagreement() {
        return findings.stream().anyMatch(ConsistencyFinding::disagreement);
    }

    /** The sources that actually contributed an entity. */
    public List<String> answered() {
        return sources.entrySet().stream()
                .filter(e -> e.getValue().isAnswered())
                .map(Map.Entry::getKey)
                .toList();
    }

    /** Whether a source was asked and did not answer. */
    public boolean incomplete() {
        return sources.values().stream()
                .map(SourceResult::status)
                .anyMatch(status -> !status.equals(SourceOutcome.Status.ANSWERED.name())
                        && !status.equals(SourceOutcome.Status.NO_DATA.name()));
    }
}
