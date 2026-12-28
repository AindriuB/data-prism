package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** The Micrometer-backed {@link PrivacyMetrics} and the {@code dataprism.metrics.sink} default. */
class MicrometerMetricsAutoConfigurationTest {

    /** Every integration but the metrics bean, so the auto-configured one is the one in use. */
    @Configuration(proxyBeanMethods = false)
    static class WithoutMetrics {
        @Bean DataSourceAdapter<TestPayload> customerAdapter() {
            return new DataSourceAdapter<>() {
                @Override public String sourceName() { return "customer"; }
                @Override public Class<TestPayload> responseType() { return TestPayload.class; }
                @Override public TestPayload fetch(DataRequest request) { return null; }
            };
        }
        @Bean IdentityResolver identities() { return new PassThroughIdentityResolver(); }
        @Bean HmacKeyReferenceResolver keys() {
            return (id, reference) -> (reference + ":" + id + ":resolved-key-material").getBytes(StandardCharsets.UTF_8);
        }
        @Bean AuditSink audit() { return event -> { }; }
    }

    @Configuration(proxyBeanMethods = false)
    static class Registry {
        @Bean MeterRegistry registry() { return new SimpleMeterRegistry(); }
    }

    @Configuration(proxyBeanMethods = false)
    static class ApplicationMetrics {
        @Bean PrivacyMetrics applicationMetrics() { return PrivacyMetrics.none(); }
    }

    private static WebApplicationContextRunner runner(String... extra) {
        return new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, MetricsWiring.class, McpSecurityWiring.class,
                        JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(WithoutMetrics.class)
                .withPropertyValues(
                        "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example",
                        "spring.security.oauth2.resourceserver.jwt.audiences=mcp",
                        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.example/jwks",
                        "dataprism.security.caller-claims.principal=sub", "dataprism.security.caller-claims.roles=roles",
                        "dataprism.security.caller-claims.investigation=case_id",
                        "dataprism.security-policy.case-authorisation=token-trusted",
                        "dataprism.security-policy.client-allowlist=unrestricted",
                        "dataprism.security-policy.purposes[0]=investigation",
                        "dataprism.security-policy.roles.investigator[0]=GET_ENTITY_CONTEXT",
                        "dataprism.security-policy.role-sources.investigator[0]=*",
                        "dataprism.privacy.profile=DEFAULT", "dataprism.privacy.scope-lifetime=8h",
                        "dataprism.privacy.hmac-key.key-id=v1",
                        "dataprism.privacy.hmac-key.environment-variable=DATAPRISM_HMAC_KEY_REF",
                        "dataprism.audit.sink=approved-sink", "dataprism.audit.writer-id=test",
                        "dataprism.hazelcast.topology=single-node",
                        "dataprism.sources.customer.base-url=https://customer.example",
                        "dataprism.sources.customer.timeout=2s")
                .withPropertyValues(extra);
    }

    private static String rootMessage(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage();
    }

    @Test
    void with_a_registry_and_no_sink_set_the_sink_is_micrometer_and_an_increment_carries_only_the_source_tag() {
        runner().withUserConfiguration(Registry.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(DataPrismProperties.class).getMetrics().getSink()).isEqualTo("micrometer");
            PrivacyMetrics metrics = context.getBean(PrivacyMetrics.class);
            assertThat(metrics).isInstanceOf(MicrometerPrivacyMetrics.class);

            metrics.increment(Metric.MCP_DENIED, "customer");

            Counter counter = context.getBean(MeterRegistry.class).get(Metric.MCP_DENIED.metricName()).counter();
            assertThat(counter.count()).isEqualTo(1.0);
            assertThat(counter.getId().getTags()).extracting(tag -> tag.getKey()).containsExactly("source");
        });
    }

    @Test
    void boots_own_meter_registry_auto_configuration_backs_the_metrics_bean_without_a_user_registry() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration.class,
                        org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration.class,
                        org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration.class,
                        MetricsWiring.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PrivacyMetrics.class);
                    context.getBean(PrivacyMetrics.class).increment(Metric.MCP_DENIED, "customer");
                    assertThat(context.getBean(MeterRegistry.class).get(Metric.MCP_DENIED.metricName()).counter().count())
                            .isEqualTo(1.0);
                });
    }

    @Test
    void an_unordered_extension_auto_configuration_supplies_the_metrics_bean_ahead_of_ours() {
        runner().withUserConfiguration(Registry.class)
                .withConfiguration(AutoConfigurations.of(org.acme.OrgAcmeMetrics.Conditional.class)).run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PrivacyMetrics.class);
                    assertThat(context.getBean(PrivacyMetrics.class)).isSameAs(org.acme.OrgAcmeMetrics.CONDITIONAL);
                });
        runner().withUserConfiguration(Registry.class)
                .withConfiguration(AutoConfigurations.of(org.acme.OrgAcmeMetrics.Unconditional.class)).run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PrivacyMetrics.class);
                    assertThat(context.getBean(PrivacyMetrics.class)).isSameAs(org.acme.OrgAcmeMetrics.UNCONDITIONAL);
                });
    }

    @Test
    void the_startup_report_names_the_defaulted_sink_and_its_origin() {
        DataPrismProperties properties = new DataPrismProperties();
        properties.getMetrics().setSink("micrometer");

        assertThat(new EffectiveSettingsReport(new MockEnvironment()).lines(properties, false))
                .contains("dataprism.metrics.sink=micrometer (default: Micrometer on the classpath)");
        assertThat(new EffectiveSettingsReport(new MockEnvironment().withProperty("dataprism.metrics.sink", "micrometer"))
                .lines(properties, false)).noneMatch(line -> line.startsWith("dataprism.metrics.sink"));
    }

    @Test
    void without_micrometer_and_no_sink_set_startup_refuses_a_missing_sink() {
        runner().withClassLoader(new FilteredClassLoader("io.micrometer")).run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).startsWith("MISSING_METRICS_SINK:");
        });
    }

    @Test
    void with_micrometer_but_no_registry_startup_refuses_a_missing_binding() {
        runner().run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).startsWith("MISSING_METRICS_BINDING:");
        });
    }

    @Test
    void an_application_metrics_bean_replaces_ours() {
        runner().withUserConfiguration(Registry.class, ApplicationMetrics.class).run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean("dataPrismPrivacyMetrics");
            assertThat(context).hasBean("applicationMetrics");
        });
    }

    @Test
    void a_registry_that_throws_never_fails_the_reported_call() {
        MeterRegistry throwing = new SimpleMeterRegistry() {
            @Override
            protected io.micrometer.core.instrument.Timer newTimer(io.micrometer.core.instrument.Meter.Id id,
                    io.micrometer.core.instrument.distribution.DistributionStatisticConfig config,
                    io.micrometer.core.instrument.distribution.pause.PauseDetector detector) {
                throw new IllegalStateException("registration refused");
            }

            @Override
            protected Counter newCounter(io.micrometer.core.instrument.Meter.Id id) {
                throw new IllegalStateException("registration refused");
            }
        };
        MicrometerPrivacyMetrics metrics = new MicrometerPrivacyMetrics(throwing);

        metrics.increment(Metric.MCP_DENIED);
        metrics.increment(Metric.MCP_DENIED, "customer");
        metrics.record(Metric.MCP_DENIED, "customer", java.time.Duration.ofMillis(1));
        metrics.gauge(Metric.MCP_DENIED, () -> 1.0);
    }
}
