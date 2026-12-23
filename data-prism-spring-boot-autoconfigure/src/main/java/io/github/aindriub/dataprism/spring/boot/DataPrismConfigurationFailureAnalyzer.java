package io.github.aindriub.dataprism.spring.boot;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * Turns a {@link DataPrismConfigurationException} into an operator-facing block instead of
 * the Java stack trace Spring would otherwise log at {@code ERROR}. This is the first-contact
 * failure the distribution image's own contract produces on purpose (see
 * {@code .github/workflows/publish-image.yml}'s "Verify the image refuses to start with no
 * configuration" step): the refusal itself is correct, but a stack trace is not how an operator
 * discovers what to do about it.
 *
 * <p>Only the stable {@link DataPrismConfigurationException#code()} is rendered, never the
 * exception's full message: {@code detail} passed to the exception's constructor at some call
 * sites (for example {@code UNKNOWN_AUDIT_SINK}, {@code UNKNOWN_PRIVACY_PROFILE}) carries a
 * configured value read from the environment, and this analyzer's output must never repeat one
 * back.
 */
class DataPrismConfigurationFailureAnalyzer extends AbstractFailureAnalyzer<DataPrismConfigurationException> {
    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, DataPrismConfigurationException cause) {
        // Never getMessage(): the detail can hold a configured value. The publish workflow greps the
        // block for "DataPrismConfigurationException: <CODE>".
        return RefusalGuide.analysis(cause, cause.code(), "");
    }
}
