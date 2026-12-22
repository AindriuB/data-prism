package io.github.aindriub.dataprism.spring.boot;

import com.hazelcast.core.Hazelcast;
import io.github.aindriub.dataprism.hazelcast.PrivacyCluster;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A scope pause left by 0.7 refuses startup as a configuration refusal with its own code. */
class LegacyOversightRefusalTest {

    @AfterEach
    void shutDown() {
        Hazelcast.shutdownAll();
    }

    @Configuration(proxyBeanMethods = false)
    static class LegacyPause extends ClusterKeyConfigurationTest.KeyIntegrations {
        /** Writes the entry once the member exists and before the oversight state reads the map. */
        @Bean
        static BeanPostProcessor legacyPauseWriter() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (bean instanceof PrivacyCluster cluster) {
                        cluster.instance().getMap(PrivacyCluster.OVERSIGHT_MAP).put("CASE-A\0paused", Boolean.TRUE);
                    }
                    return bean;
                }
            };
        }
    }

    @Test
    void aLegacyPauseRefusesStartupAsAConfigurationRefusal() {
        Map<String, String> p = ClusterKeyConfigurationTest.valid("none");
        p.put("dataprism.hazelcast.member.port", String.valueOf(ClusterConfigurationTest.freePort()));
        List<String> all = new ArrayList<>();
        p.forEach((k, v) -> all.add(k + "=" + v));

        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                        io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(LegacyPause.class)
                .withPropertyValues(OversightConfigurationTest.base("embedded"))
                .withPropertyValues(all.toArray(String[]::new))
                .run(context -> {
                    assertThat(context).hasFailed();
                    Throwable thrown = context.getStartupFailure();
                    while (!(thrown instanceof DataPrismConfigurationException) && thrown.getCause() != null) {
                        thrown = thrown.getCause();
                    }
                    assertThat(thrown).isInstanceOf(DataPrismConfigurationException.class);
                    assertThat(((DataPrismConfigurationException) thrown).code()).isEqualTo("LEGACY_OVERSIGHT_STATE");
                    assertThat(thrown.getMessage()).startsWith("LEGACY_OVERSIGHT_STATE: the cluster holds").doesNotContain("CASE-A");
                });
    }
}
