package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/** As {@link DataPrismConfigurationFailureAnalyzer}, for a refusal of a module below the auto-configuration. */
class StartupRefusalFailureAnalyzer extends AbstractFailureAnalyzer<StartupRefusalException> {
    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, StartupRefusalException cause) {
        return RefusalGuide.analysis(cause, cause.code(), cause.where());
    }
}
