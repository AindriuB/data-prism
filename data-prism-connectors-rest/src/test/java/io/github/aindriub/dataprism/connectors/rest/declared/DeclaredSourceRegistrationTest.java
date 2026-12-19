package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.connectors.rest.ConfiguredJsonSourcesInitializer;
import io.github.aindriub.dataprism.connectors.rest.declared.discovery.DiscoveryApp;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** That generated adapters are visible to the platform's conditions, counted by the orchestrator, and discovered. */
class DeclaredSourceRegistrationTest {

    private final Harness server = new Harness();

    @AfterEach
    void stop() {
        server.close();
    }

    /** The platform's own beans are {@code @ConditionalOnBean(DataSourceAdapter.class)}; this stands in for one. */
    @Configuration(proxyBeanMethods = false)
    static class ConditionalProbe {
        static final List<String> TYPED_BEFORE_ANY_SINGLETON = new ArrayList<>();

        @Bean
        static BeanFactoryPostProcessor typeProbe() {
            return beanFactory -> {
                TYPED_BEFORE_ANY_SINGLETON.clear();
                // allowEagerInit=false: a definition whose type is known only after construction is invisible.
                TYPED_BEFORE_ANY_SINGLETON.addAll(List.of(
                        beanFactory.getBeanNamesForType(DataSourceAdapter.class, true, false)));
            };
        }

        @Bean
        @ConditionalOnBean(DataSourceAdapter.class)
        String dependsOnAnAdapter() {
            return "present";
        }
    }

    @Test
    @DisplayName("with only generated adapters, @ConditionalOnBean(DataSourceAdapter) is satisfied, on either route")
    void conditionalOnBeanSeesGeneratedAdapters() {
        for (Class<?> declared : List.of(Fixtures.RecordLoan.class, Fixtures.GetWithQueryParam.class)) {
            server.runner(declared).withUserConfiguration(ConditionalProbe.class).run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.containsBean("dependsOnAnAdapter")).isTrue();
                assertThat(ConditionalProbe.TYPED_BEFORE_ANY_SINGLETON)
                        .containsExactly(DeclaredSourcesRegistrar.BEAN_PREFIX + "loans");
            });
        }
    }

    @Test
    @DisplayName("control: with no declaration the same condition is not satisfied")
    void conditionalOnBeanControl() {
        server.runner().withUserConfiguration(ConditionalProbe.class)
                .run(context -> assertThat(context.containsBean("dependsOnAnAdapter")).isFalse());
    }

    @io.github.aindriub.dataprism.annotations.DataPrismSource(name = "titles")
    interface SecondInterface {
        @org.springframework.web.service.annotation.GetExchange("/titles")
        Fixtures.Loan lookup(@org.springframework.web.bind.annotation.RequestParam("id") String id);
    }

    @Test
    @DisplayName("the orchestrator counts every generated adapter, which is what the identity-resolver guard reads")
    void orchestratorCountsGeneratedAdapters() {
        server.runnerFor(List.of(Fixtures.RecordLoan.class, SecondInterface.class), "2s").run(context -> {
            assertThat(Harness.orchestrator(Harness.adapters(context), RequestLimits.DEFAULT).sourceCount()).isEqualTo(2);
        });
        server.runner(Fixtures.RecordLoan.class).run(context ->
                assertThat(Harness.orchestrator(Harness.adapters(context), RequestLimits.DEFAULT).sourceCount())
                        .isEqualTo(1));
    }

    @Test
    @DisplayName("discovery scans the auto-configuration package of the primary sources, both routes")
    void discovery() {
        new ApplicationContextRunner()
                .withInitializer(new DeclaredSourcesInitializer())
                .withUserConfiguration(DiscoveryApp.class)
                .withPropertyValues("dataprism.transport.fixture-development=true",
                        "dataprism.sources.found-record.base-url=" + server.baseUrl(),
                        "dataprism.sources.found-record.timeout=2s",
                        "dataprism.sources.found-interface.base-url=" + server.baseUrl(),
                        "dataprism.sources.found-interface.timeout=2s")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(Harness.adapters(context)).extracting(DataSourceAdapter::sourceName)
                            .containsExactlyInAnyOrder("found-record", "found-interface");
                });
    }

    @Test
    @DisplayName("without an auto-configuration package nothing is scanned and the initializer is inert")
    void inertWithoutAPackage() {
        new ApplicationContextRunner().withInitializer(new DeclaredSourcesInitializer())
                .run(context -> assertThat(context.getBeansOfType(DataSourceAdapter.class)).isEmpty());
    }

    @Test
    @DisplayName("generated adapters coexist with a configured JSON source and a hand-written adapter, and each answers")
    void coexistence(@TempDir Path directory) throws IOException {
        server.responseBody = "{\"id\":\"C-1\",\"status\":\"ACTIVE\"}";
        Path yaml = directory.resolve("json-source.yaml");
        String template = new String(getClass().getResourceAsStream("/declared/json-source.yaml").readAllBytes());
        Files.writeString(yaml, template.replace("__PORT__", String.valueOf(server.server.getAddress().getPort())));
        DataSourceAdapter<Fixtures.Loan> handWritten = new DataSourceAdapter<>() {
            @Override public String sourceName() { return "hand-written"; }
            @Override public Class<Fixtures.Loan> responseType() { return Fixtures.Loan.class; }
            @Override public Fixtures.Loan fetch(DataRequest request) { return new Fixtures.Loan("L-1", "Bob", "OK"); }
        };
        server.runnerFor(List.of(Fixtures.RecordLoan.class, SecondInterface.class), "2s")
                .withInitializer(new ConfiguredJsonSourcesInitializer())
                .withPropertyValues("dataprism.json-sources.config-location=file:" + yaml.toAbsolutePath())
                .withBean("handWritten", DataSourceAdapter.class, () -> handWritten)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var adapters = Harness.adapters(context);
                    assertThat(adapters).extracting(DataSourceAdapter::sourceName)
                            .containsExactlyInAnyOrder("loans", "titles", "customer-api", "hand-written");
                    for (DataSourceAdapter<?> adapter : adapters) {
                        assertThat(adapter.fetch(DataRequest.of("LOAN", "L-1"))).as(adapter.sourceName()).isNotNull();
                    }
                });
    }
}
