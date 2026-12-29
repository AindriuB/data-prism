package io.github.aindriub.dataprism.orchestration.bulk;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The body of one {@code follow_bulk} answer: how each link ended, and never what a source held.
 *
 * @param correlationId the id on every audit event of the call
 * @param requested     the links given
 * @param targets       the counts of each target label, never added across targets
 * @param invalidLinks  links that failed verification and were not read; null when there are none
 * @param exceptions    in ascending index, then item
 * @param deferredBy    present exactly when some target counts {@code DEFERRED}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BulkFollowResponse(String correlationId, int requested, Map<String, TargetCounts> targets,
                                 Integer invalidLinks, List<DrillIn> exceptions, DeferredBy deferredBy) {

    /** Why some links were not followed. */
    public enum DeferredBy { DEADLINE }

    /**
     * @param counts             by status, each at least one
     * @param exceptionsOmitted  exceptions of this target that got no drill-in link; null when there are none
     * @param truncatedLinks     followed one-to-many links that had more keys than were read, as a follow says with
     *                           {@code itemsTruncated}, never one a follow refuses; in no sum of the counts; null when
     *                           there are none
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TargetCounts(Map<String, Integer> counts, Integer exceptionsOmitted,
                               Integer truncatedLinks) {
        public TargetCounts {
            counts = Collections.unmodifiableMap(new TreeMap<>(counts));
        }
    }

    /**
     * One followed link, or one item of it, that the caller may want to look at.
     *
     * @param index     the position of the input link
     * @param item      for a one-to-many link, the position in the {@code items} a follow of it returns; null
     *                  otherwise, for a {@code REFUSED} item, which a follow leaves out, and for a link a follow refuses
     * @param link      the input link, unchanged
     * @param expiresAt that link's own expiry
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DrillIn(int index, Integer item, String status, String target, String link, String expiresAt) {

        /** Shows no token. */
        @Override
        public String toString() {
            return "DrillIn[redacted]";
        }
    }

    public BulkFollowResponse {
        Objects.requireNonNull(correlationId, "correlationId");
        targets = Collections.unmodifiableMap(new TreeMap<>(targets));
        exceptions = List.copyOf(exceptions);
    }
}
