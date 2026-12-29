package io.github.aindriub.dataprism.orchestration.bulk;

import io.github.aindriub.dataprism.core.correlation.ExternalCorrelationId;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The arguments of one {@code follow_bulk} call.
 *
 * @param links             the sealed tokens exactly as the client sent them, at least one; untrusted, and never
 *                          audited or logged
 * @param exceptionStatuses the statuses a drill-in link is wanted for; empty means every status but
 *                          {@code ANSWERED}
 * @param rejectedArguments the names of reserved arguments the caller sent and the tool ignored; never a value
 */
public record BulkFollowRequest(List<String> links, Set<String> exceptionStatuses, String approvalId,
                                String approverId, Set<String> rejectedArguments,
                                Optional<ExternalCorrelationId> externalCorrelationId) {

    public BulkFollowRequest {
        links = List.copyOf(links);
        if (links.isEmpty()) {
            throw new IllegalArgumentException("a bulk follow needs at least one link");
        }
        exceptionStatuses = exceptionStatuses == null ? Set.of() : Set.copyOf(exceptionStatuses);
        approvalId = approvalId == null ? "" : approvalId;
        approverId = approverId == null ? "" : approverId;
        rejectedArguments = Set.copyOf(Objects.requireNonNull(rejectedArguments, "rejectedArguments"));
        externalCorrelationId = externalCorrelationId == null ? Optional.empty() : externalCorrelationId;
    }

    /** A request for {@code links} with nothing else on it. */
    public static BulkFollowRequest of(List<String> links) {
        return new BulkFollowRequest(links, Set.of(), "", "", Set.of(), Optional.empty());
    }

    /** Shows no token. */
    @Override
    public String toString() {
        return "BulkFollowRequest[redacted]";
    }
}
