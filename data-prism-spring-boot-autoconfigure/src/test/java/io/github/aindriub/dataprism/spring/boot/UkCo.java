package uk.co;

import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.ScopeBudget;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.oversight.InMemoryOversightState;
import io.github.aindriub.dataprism.oversight.OversightState;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Extension auto-configurations with no ordering. They are declared under {@code uk.co} on purpose: the name
 * sorts after Boot's {@code OAuth2ResourceServerAutoConfiguration}, so only the starter's own
 * lowest order, with no {@code before} on the main class, lets them register first. Tests load them through the real sorter.
 */
public class UkCo {
    private UkCo() {
    }

    @AutoConfiguration
    public static class Resolver {
        @Bean
        @ConditionalOnMissingBean(IdentityResolver.class)
        IdentityResolver ukcoIdentityResolver() {
            return new PassThroughIdentityResolver();
        }
    }

    @AutoConfiguration
    public static class SharedState {
        @Bean
        @ConditionalOnMissingBean
        ScopeBudget ukcoScopeBudget() {
            return new InMemoryScopeBudget();
        }

        @Bean
        @ConditionalOnMissingBean
        OversightState ukcoOversightState() {
            return new InMemoryOversightState();
        }
    }
}
