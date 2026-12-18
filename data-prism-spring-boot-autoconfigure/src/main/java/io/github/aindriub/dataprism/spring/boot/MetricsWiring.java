package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureOrder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

/**
 * The Micrometer-backed {@link PrivacyMetrics}. With Micrometer on the classpath, {@code dataprism.metrics.sink}
 * defaults to {@code micrometer} (see {@code EffectiveSettingsReport.Derivation}). With no {@link MeterRegistry}
 * bean there is no metrics bean and startup refuses {@code MISSING_METRICS_BINDING}; the application's own
 * {@link PrivacyMetrics} wins. A separate auto-configuration so that it runs after Boot has registered its
 * {@link MeterRegistry} ({@code @ConditionalOnBean} sees only what is already registered) and before
 * {@link DataPrismAutoConfiguration}, whose conditions and validator look for the {@link PrivacyMetrics} bean.
 */
@AutoConfigureOrder(Ordered.LOWEST_PRECEDENCE)
@AutoConfiguration(before = DataPrismAutoConfiguration.class, afterName = {
        "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration",
        "org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration"})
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
