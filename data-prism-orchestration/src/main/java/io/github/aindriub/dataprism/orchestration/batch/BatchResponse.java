package io.github.aindriub.dataprism.orchestration.batch;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.aindriub.dataprism.core.model.ConsistencyFinding;
import io.github.aindriub.dataprism.orchestration.SourceResult;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The body of one {@code get_entity_contexts} answer: one result per item, in input order.
 *
 * @param correlationId the id on every audit event of the call; part of the body, unlike a single call's
 * @param limits        the batch size in force for the caller's scope
 */
public record BatchResponse(String correlationId, Limits limits, Summary summary, List<ItemResult> results) {

    /** Whether an item ran, was refused as a single call would be, or was not returned. */
    public enum Outcome { DONE, REFUSED, DEFERRED }

    /** Why an item was not returned. */
    public enum DeferredBy { DEADLINE, RESPONSE_CAP }

    public record Limits(int batchSize) {
    }

    public record Summary(int done, int refused, int deferred) {
    }

    /**
     * One item's result. A {@code DONE} item carries what a single call returns, a {@code REFUSED} one only
     * its code, a {@code DEFERRED} one only why.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ItemResult(int index, Outcome outcome, String code, DeferredBy deferredBy, String entityType,
                             String subject, Map<String, SourceResult> sources,
                             List<ConsistencyFinding> findings) {

        public ItemResult {
            Objects.requireNonNull(outcome, "outcome");
            if ((outcome == Outcome.REFUSED) != (code != null)
                    || (outcome == Outcome.DEFERRED) != (deferredBy != null)
                    || (outcome == Outcome.DONE) != (sources != null)) {
                throw new IllegalArgumentException("an item result carries exactly what its outcome allows");
            }
            sources = sources == null ? null : Collections.unmodifiableMap(new TreeMap<>(sources));
            findings = findings == null ? null : List.copyOf(findings);
        }

        public static ItemResult done(int index, String entityType, String subject,
                                      Map<String, SourceResult> sources, List<ConsistencyFinding> findings) {
            return new ItemResult(index, Outcome.DONE, null, null, entityType, subject, sources, findings);
        }

        public static ItemResult refused(int index, String code) {
            return new ItemResult(index, Outcome.REFUSED, code, null, null, null, null, null);
        }

        public static ItemResult deferred(int index, DeferredBy deferredBy) {
            return new ItemResult(index, Outcome.DEFERRED, null, deferredBy, null, null, null, null);
        }
    }

    public BatchResponse {
        Objects.requireNonNull(correlationId, "correlationId");
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(summary, "summary");
        results = List.copyOf(results);
    }
}
