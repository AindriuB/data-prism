package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.ModelDescription;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.orchestration.batch.BatchRequest;
import io.github.aindriub.dataprism.orchestration.batch.BatchResponse;
import io.github.aindriub.dataprism.orchestration.bulk.BulkFollowRequest;
import io.github.aindriub.dataprism.orchestration.bulk.BulkFollowResponse;

import java.util.Optional;

/** Runs the pipeline: fetch, scrub, validate, audit. */
public interface ContextOrchestrator {

    ContextResponse buildContext(ContextRequest request, PrivacyContext privacyContext,
                                 InvestigationContext investigationContext);

    /**
     * Follows one sealed link: re-checks everything a fresh call checks, reads the link's target on the holder's
     * behalf, and returns the {@code get_entity_context} envelope with exactly one entry, keyed by the target's
     * label. An invalid link is refused with {@code LINK_INVALID} whatever the reason.
     *
     * <p>The default refuses: an orchestrator that does not implement {@code follow} follows nothing.
     */
    default ContextResponse follow(FollowRequest request,
                                   PrivacyContext privacyContext, InvestigationContext investigationContext) {
        throw new UnsupportedOperationException("this orchestrator does not follow links");
    }

    /**
     * Runs each item as a full {@code get_entity_context}, under one deadline, one concurrency limit and one
     * response cap, and gives each its own outcome. Only a batch over its scope's size, or a failure that
     * belongs to no item, refuses the call.
     *
     * <p>The default refuses: an orchestrator that does not implement batches runs none.
     */
    default BatchResponse buildContexts(BatchRequest request, PrivacyContext privacyContext,
                                        InvestigationContext investigationContext) {
        throw new UnsupportedOperationException("this orchestrator does not run batches");
    }

    /**
     * Follows many sealed links, each as {@link #follow} follows it, and returns only how each ended: counts per
     * target and a drill-in link for the exceptions. No record, field or size of a record is returned.
     *
     * <p>The default refuses: an orchestrator that does not implement this follows nothing.
     */
    default BulkFollowResponse followBulk(BulkFollowRequest request, PrivacyContext privacyContext,
                                          InvestigationContext investigationContext) {
        throw new UnsupportedOperationException("this orchestrator does not follow links in bulk");
    }

    /**
     * How each field of the named source is protected, by the scrubber that scrubs it. The default describes
     * nothing, and a caller treats empty as a refusal (fail closed). Only the engine describes a source:
     * an adapter supplies no description.
     */
    default Optional<ModelDescription> describe(String sourceName, PrivacyContext context, boolean linksEnabled) {
        return Optional.empty();
    }
}
