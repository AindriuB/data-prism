package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The Micrometer-backed {@link PrivacyMetrics}. With Micrometer on the classpath, {@code dataprism.metrics.sink}
 * defaults to {@code micrometer} (see {@code EffectiveSettingsReport.Derivation}). With no {@link MeterRegistry}
 * bean there is no metrics bean and startup refuses {@code MISSING_METRICS_BINDING}; the application's own
 * {@link PrivacyMetrics} wins.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = "io.micrometer.core.instrument.MeterRegistry")
class MetricsWiring {

    @Bean
    @ConditionalOnMissingBean(PrivacyMetrics.class)
    @ConditionalOnBean(MeterRegistry.class)
    @ConditionalOnProperty(prefix = "dataprism.metrics", name = "sink", havingValue = "micrometer",
            matchIfMissing = true)
    PrivacyMetrics dataPrismPrivacyMetrics(MeterRegistry registry) {
        return new MicrometerPrivacyMetrics(registry);
    }
}
