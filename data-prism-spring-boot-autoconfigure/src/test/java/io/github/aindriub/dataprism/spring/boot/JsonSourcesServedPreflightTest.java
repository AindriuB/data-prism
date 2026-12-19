package io.github.aindriub.dataprism.spring.boot;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;

import com.hazelcast.core.Hazelcast;

import java.util.List;

import static io.github.aindriub.dataprism.spring.boot.OversightConfigurationTest.runner;
import static org.assertj.core.api.Assertions.assertThat;

/** A set {@code dataprism.json-sources.config-location} that the connector has not served refuses startup. */
class JsonSourcesServedPreflightTest {

    private static final String PROPERTY = "dataprism.json-sources.config-location";
    private static final String PUBLISHED = "dataPrismConfiguredJsonSourceLocations";
    private static final String SENTINEL = "SENTINEL-TOKEN-7f3a";
    private static final String SECRET_LOCATION =
            "https://user:" + SENTINEL + "@files.example/" + SENTINEL + "/sources.yaml?token=" + SENTINEL;

    @AfterEach
    void shutDown() {
        Hazelcast.shutdownAll();
    }

    /** Stands in for the connector's initializer: publishes the list the way it does. */
    private static WebApplicationContextRunner served(WebApplicationContextRunner runner, List<String> locations) {
        return runner.withInitializer(context -> publish(context, locations));
    }

    private static void publish(ConfigurableApplicationContext context, List<String> locations) {
        RootBeanDefinition definition = new RootBeanDefinition(List.class, () -> locations);
        definition.setAutowireCandidate(false);
        ((org.springframework.beans.factory.support.BeanDefinitionRegistry) context.getBeanFactory())
                .registerBeanDefinition(PUBLISHED, definition);
    }

    private static String chain(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            all.append(t).append('\n');
        }
        return all.toString();
    }

    private static String code(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof DataPrismConfigurationException e) {
                return e.code();
            }
        }
        throw new AssertionError("no DataPrismConfigurationException in the cause chain", failure);
    }

    @Test
    void refuses_when_the_connector_is_absent_and_another_source_is_present() {
        runner("single-node", PROPERTY + "=classpath:sources.yaml").run(result -> {
            assertThat(result).hasFailed();
            assertThat(code(result.getStartupFailure())).isEqualTo("JSON_SOURCES_NOT_SERVED");
        });
    }

    @Test
    void refuses_when_the_connector_is_absent_and_there_is_no_other_source() {
        new WebApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                        DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                        io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(DataPrismAutoConfigurationTest.IntegrationsWithoutAdapter.class)
                .withPropertyValues(OversightConfigurationTest.base("single-node"))
                .withPropertyValues(PROPERTY + "=classpath:sources.yaml")
                .run(result -> {
                    assertThat(result).hasFailed();
                    assertThat(code(result.getStartupFailure())).isEqualTo("JSON_SOURCES_NOT_SERVED");
                });
    }

    @Test
    void refuses_when_the_published_list_differs_from_the_property() {
        served(runner("single-node", PROPERTY + "=classpath:b.yaml"), List.of("classpath:a.yaml")).run(result -> {
            assertThat(result).hasFailed();
            assertThat(code(result.getStartupFailure())).isEqualTo("JSON_SOURCES_NOT_SERVED");
        });
    }

    @Test
    void starts_when_the_property_is_unset_or_blank() {
        runner("single-node").run(result -> assertThat(result).hasNotFailed());
        runner("single-node", PROPERTY + "=  ").run(result -> assertThat(result).hasNotFailed());
    }

    @Test
    void starts_when_a_single_value_is_served() {
        served(runner("single-node", PROPERTY + "=classpath:a.yaml"), List.of("classpath:a.yaml"))
                .run(result -> assertThat(result).hasNotFailed());
    }

    @Test
    void starts_when_a_list_is_served_in_order() {
        served(runner("single-node", PROPERTY + "[0]=classpath:a.yaml", PROPERTY + "[1]= classpath:b.yaml ",
                PROPERTY + "[2]="), List.of("classpath:a.yaml", "classpath:b.yaml"))
                .run(result -> assertThat(result).hasNotFailed());
    }

    @Test
    void starts_when_a_single_value_holding_a_comma_is_served_whole() {
        served(runner("single-node", PROPERTY + "=classpath:a,b.yaml"), List.of("classpath:a,b.yaml"))
                .run(result -> assertThat(result).hasNotFailed());
    }

    @Test
    void no_refusal_shows_a_location_or_its_token() {
        runner("single-node", PROPERTY + "=" + SECRET_LOCATION).run(result -> {
            assertThat(result).hasFailed();
            assertNoSentinel(result.getStartupFailure());
        });
        served(runner("single-node", PROPERTY + "=" + SECRET_LOCATION), List.of("classpath:a.yaml")).run(result -> {
            assertThat(result).hasFailed();
            assertNoSentinel(result.getStartupFailure());
        });
    }

    private static void assertNoSentinel(Throwable failure) {
        assertThat(chain(failure)).doesNotContain(SENTINEL).contains("JSON_SOURCES_NOT_SERVED");
        FailureAnalysis analysis = new DataPrismConfigurationFailureAnalyzer().analyze(failure);
        assertThat(analysis.getDescription() + analysis.getAction()).doesNotContain(SENTINEL);
    }
}
