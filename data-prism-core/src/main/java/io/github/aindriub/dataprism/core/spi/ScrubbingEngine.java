package io.github.aindriub.dataprism.core.spi;

import io.github.aindriub.dataprism.core.spi.ChainableView;
import io.github.aindriub.dataprism.core.model.ModelDescription;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;

import java.util.Optional;
import java.util.Set;

/**
 * Turns a source object into a tree that is safe to show a model.
 *
 * <p>The engine works on a data tree rather than the Java object graph. Records
 * are immutable and their canonical constructors may validate, so there is no
 * way to write a scrubbed value back into one; and a tree makes unknown fields
 * visible, which is what fail-closed needs. See docs/design-review.md §A4.
 *
 * <p>The result carries the values the engine generated as well as the tree,
 * because the output validator cannot otherwise tell a synthesised email from a
 * leaked one.
 */
public interface ScrubbingEngine {

    /**
     * @throws PrivacyRefusedException if the result cannot be made safe, in which
     *                                 case nothing is returned to the caller at all
     */
    ScrubResult scrub(Object source, PrivacyContext context);

    /**
     * How each field of {@code model} is protected under this engine, computed from the plan the
     * scrubber applies (annotations, descriptors and the profile of {@code context}), with no data.
     *
     * <p>The default cannot describe anything and says so; a caller treats an empty result as a
     * refusal (fail closed).
     *
     * @param linksEnabled whether chainable fields are reported with their key namespace
     */
    default Optional<ModelDescription> describe(Class<?> model, PrivacyContext context, boolean linksEnabled) {
        return Optional.empty();
    }

    /**
     * As {@link #describe(Class, PrivacyContext, boolean)}, for an engine whose model class does not say
     * which source it scrubs (a configured source shares one wrapper class with every other). The default
     * ignores the name and gives the {@code Class} form's answer.
     */
    default Optional<ModelDescription> describe(String sourceName, Class<?> model, PrivacyContext context,
                                                boolean linksEnabled) {
        return describe(model, context, linksEnabled);
    }

    /**
     * The chainable fields of {@code record}, as the source named {@code sourceName} declares them, with the raw
     * tree they are declared against. The default says nothing, and the caller then decides by the record's class.
     * An engine whose records share one class (a configured source) overrides it, because the class does not say
     * which source a record came from.
     */
    default Optional<ChainableView> chainableView(String sourceName, Object record) {
        return Optional.empty();
    }

    /**
     * The raw tree of {@code record} and the fields it is compared by, as the source named {@code sourceName} declares
     * them. The default says nothing, and the caller then reads the record by its class. An engine whose records share
     * one class (a configured source) overrides it.
     */
    default Optional<RecordView> recordView(String sourceName, Object record) {
        return Optional.empty();
    }

    /**
     * The raw values of {@code record} that no answer of the same call may show, as the source named
     * {@code sourceName} classifies them. The caller unites them with what the record's class says. An answer is
     * complete, or the method throws; a throw refuses the whole call.
     *
     * <p>The default says nothing. That is enough for a record whose class says which values are sensitive. For
     * an {@link EngineReadRecord} it refuses the whole call, so an engine that wraps another must pass this on.
     */
    default Optional<Set<String>> prohibitedValues(String sourceName, Object record) {
        return Optional.empty();
    }
}
