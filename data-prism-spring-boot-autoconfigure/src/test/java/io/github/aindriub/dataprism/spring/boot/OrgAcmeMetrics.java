package org.acme;

import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Extension auto-configurations with no ordering that supply their own {@link PrivacyMetrics}. Declared under
 * {@code org.acme} on purpose, for the sort order of its name (see {@code OrgAcme}).
 */
public class OrgAcmeMetrics {
    public static final PrivacyMetrics CONDITIONAL = PrivacyMetrics.none();
    public static final PrivacyMetrics UNCONDITIONAL = PrivacyMetrics.none();

    private OrgAcmeMetrics() {
    }

    @AutoConfiguration
    public static class Conditional {
        @Bean
        @ConditionalOnMissingBean(PrivacyMetrics.class)
        PrivacyMetrics acmeConditionalMetrics() {
            return CONDITIONAL;
        }
    }

    @AutoConfiguration
    public static class Unconditional {
        @Bean
        PrivacyMetrics acmeUnconditionalMetrics() {
            return UNCONDITIONAL;
        }
    }
}
