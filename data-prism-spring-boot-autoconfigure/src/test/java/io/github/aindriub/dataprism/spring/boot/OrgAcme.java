package org.acme;

import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.ScopeBudget;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.oversight.InMemoryOversightState;
import io.github.aindriub.dataprism.oversight.OversightState;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * Extension auto-configurations with no ordering. They are declared under {@code org.acme} on purpose: the name
 * sorts after {@code io.github...DataPrismAutoConfiguration} and the decoder's configuration, so only the
 * starter's own lowest order lets them register first. Tests load them through the real sorter.
 */
public class OrgAcme {
    private OrgAcme() {
    }

    @AutoConfiguration
    public static class Resolver {
        @Bean
        @ConditionalOnMissingBean(IdentityResolver.class)
        IdentityResolver acmeIdentityResolver() {
            return new PassThroughIdentityResolver();
        }
    }

    @AutoConfiguration
    public static class SharedState {
        @Bean
        @ConditionalOnMissingBean
        ScopeBudget acmeScopeBudget() {
            return new InMemoryScopeBudget();
        }

        @Bean
        @ConditionalOnMissingBean
        OversightState acmeOversightState() {
            return new InMemoryOversightState();
        }
    }

    @AutoConfiguration
    public static class Decoder {
        @Bean
        @ConditionalOnMissingBean
        JwtDecoder acmeJwtDecoder() {
            return token -> {
                throw new BadJwtException("test");
            };
        }
    }
}
