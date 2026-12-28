package io.github.aindriub.dataprism.orchestration.catalog;

import io.github.aindriub.dataprism.core.model.InvestigationContext;

/**
 * A further narrowing of the sources a caller's grant permits.
 *
 * <p>The grant ({@code InvestigationContext.sources()}) is applied first, by {@link SourceLabels}; a predicate is
 * asked only about a source the grant matches, so it can never widen one. A source that no role pattern matches is
 * denied (D-RM-11). {@link #allowAll()} is the only implementation the framework wires.
 */
@FunctionalInterface
public interface SourceVisibility {

    boolean permitted(InvestigationContext caller, String sourceName);

    /** Narrows nothing: every source the grant permits stays permitted. */
    static SourceVisibility allowAll() {
        return (caller, sourceName) -> true;
    }
}
