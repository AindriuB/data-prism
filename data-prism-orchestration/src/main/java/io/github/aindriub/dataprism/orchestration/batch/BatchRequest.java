package io.github.aindriub.dataprism.orchestration.batch;

import io.github.aindriub.dataprism.core.correlation.ExternalCorrelationId;
import io.github.aindriub.dataprism.orchestration.ContextRequest;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The arguments of one {@code get_entity_contexts} call.
 *
 * <p>Each item is what one {@code get_entity_context} call would ask. Of an item only its entity type, subject
 * id, audited entity type, target sources and rejected argument names are used: the tool name, the approval and
 * the external correlation id are the batch's own.
 *
 * @param items             the entities to ask about, in the order the results are returned; at least one
 * @param rejectedArguments the names of reserved arguments ignored on the envelope; never a value
 */
public record BatchRequest(List<ContextRequest> items, Set<String> rejectedArguments, String approvalId,
                           String approverId, Optional<ExternalCorrelationId> externalCorrelationId) {

    public BatchRequest {
        items = List.copyOf(items);
        if (items.isEmpty()) {
            throw new IllegalArgumentException("a batch needs at least one item");
        }
        rejectedArguments = Set.copyOf(Objects.requireNonNull(rejectedArguments, "rejectedArguments"));
        approvalId = approvalId == null ? "" : approvalId;
        approverId = approverId == null ? "" : approverId;
        externalCorrelationId = externalCorrelationId == null ? Optional.empty() : externalCorrelationId;
    }

    /** A batch with nothing on its envelope. */
    public static BatchRequest of(List<ContextRequest> items) {
        return new BatchRequest(items, Set.of(), "", "", Optional.empty());
    }
}
