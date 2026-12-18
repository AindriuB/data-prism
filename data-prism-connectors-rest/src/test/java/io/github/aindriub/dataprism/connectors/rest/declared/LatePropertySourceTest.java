package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.core.correlation.CorrelationIdPolicy;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Settings that arrive through {@code @PropertySource} are read when the adapter is created, not before. */
class LatePropertySourceTest {

    @Configuration(proxyBeanMethods = false)
    @PropertySource("classpath:declared/late-base.properties")
    static class LateBase {
    }

    @Configuration(proxyBeanMethods = false)
    @PropertySource("classpath:declared/late-mtls.properties")
    static class LateMtls {
    }

    @Configuration(proxyBeanMethods = false)
    @PropertySource("classpath:declared/late-header.properties")
    static class LateHeader {
    }

    private final Harness server = new Harness();

    @AfterEach
    void stop() {
        server.close();
    }

    private ApplicationContextRunner bare(Class<?> declared) {
        return new ApplicationContextRunner().withInitializer(context -> context.addBeanFactoryPostProcessor(
                new DeclaredSourcesRegistrar(context.getEnvironment(), context, List.of(declared))))
                .withPropertyValues("dataprism.transport.fixture-development=true",
                        "dataprism.sources.loans.timeout=2s");
    }

    private static String refusal(AssertableApplicationContext context) {
        assertThat(context).hasFailed();
        StringBuilder all = new StringBuilder();
        for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
            all.append(t.getMessage()).append('\n');
        }
        return all.toString();
    }

    @Test
    @DisplayName("a base-url set only through @PropertySource is served, on both routes")
    void lateBaseUrl() {
        for (Class<?> declared : List.of(Fixtures.RecordLoan.class, Fixtures.GetWithQueryParam.class)) {
            server.seen.clear();
            bare(declared).withPropertyValues("late.base=" + server.baseUrl()).withUserConfiguration(LateBase.class)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        context.getBean(DataSourceAdapter.class).fetch(DataRequest.of("LOAN", "L-1"));
                        assertThat(server.seen).hasSize(1);
                    });
        }
    }

    @Test
    @DisplayName("an mtls key-reference set only through @PropertySource is not ignored: startup refuses, coded")
    void lateMtlsKeyReference() {
        for (Class<?> declared : List.of(Fixtures.RecordLoan.class, Fixtures.GetWithQueryParam.class)) {
            bare(declared).withPropertyValues("dataprism.sources.loans.base-url=" + server.baseUrl())
                    .withUserConfiguration(LateMtls.class)
                    .run(context -> assertThat(refusal(context)).contains("UNSUPPORTED_SOURCE_SETTING:")
                            .contains("dataprism.sources.loans.mtls.key-reference")
                            .doesNotContain("late-key-ref"));
        }
    }

    @Test
    @DisplayName("the outbound correlation header set only through @PropertySource is sent, on both routes")
    void lateCorrelationHeader() {
        var id = CorrelationIdPolicy.opaque(CorrelationIdPolicy.DEFAULT_OPAQUE_PATTERN)
                .validate("abcdef0123456789abcd").orElseThrow();
        for (Class<?> declared : List.of(Fixtures.RecordLoan.class, Fixtures.GetWithQueryParam.class)) {
            server.seen.clear();
            bare(declared).withPropertyValues("dataprism.sources.loans.base-url=" + server.baseUrl())
                    .withUserConfiguration(LateHeader.class).run(context -> {
                        assertThat(context).hasNotFailed();
                        context.getBean(DataSourceAdapter.class)
                                .fetch(DataRequest.of("LOAN", "L-1").withContext(SourceCallContext.of(id)));
                        assertThat(server.seen.get(0).headers().getFirst("X-Correlation-Id")).isEqualTo(id.value());
                    });
        }
    }
}
