package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;

/**
 * Supplies the built-in {@link PassThroughIdentityResolver} when the application supplies none.
 * {@code @ConditionalOnMissingBean} means an application {@link IdentityResolver} always wins, never producing
 * two. With {@code dataprism.identity.resolver} unset the bean is a {@link DefaultedPassThroughIdentityResolver},
 * which {@link IdentityResolverGuard} accepts only while one source is served; an explicit {@code pass-through}
 * is a plain resolver and is never refused.
 *
 * <p>Declared on this nested, imported class rather than on {@link DataPrismAutoConfiguration} purely for
 * bean-definition ordering: imported ahead of it, its conditional bean definition is registered before
 * {@code DataPrismAutoConfiguration}'s own {@code @Bean} methods run, so {@code @ConditionalOnMissingBean} here
 * and {@code @ConditionalOnBean(IdentityResolver.class)} on beans declared below it see the final state.
 */
@Configuration(proxyBeanMethods = false)
class IdentityResolverSelection {
    @Bean
    @ConditionalOnMissingBean(IdentityResolver.class)
    @ConditionalOnProperty(prefix = "dataprism.identity", name = "resolver", havingValue = "pass-through",
            matchIfMissing = true)
    IdentityResolver dataPrismPassThroughIdentityResolver(Environment environment) {
        return environment.getProperty("dataprism.identity.resolver") == null
                ? new DefaultedPassThroughIdentityResolver()
                : new PassThroughIdentityResolver();
    }

    @Lazy(false)
    @Bean
    static IdentityResolverGuard dataPrismIdentityResolverGuard(ConfigurableListableBeanFactory beanFactory,
            Environment environment) {
        return new IdentityResolverGuard(beanFactory, environment);
    }
}
