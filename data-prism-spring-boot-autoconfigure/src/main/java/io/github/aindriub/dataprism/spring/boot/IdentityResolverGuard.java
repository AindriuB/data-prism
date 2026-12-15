package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.orchestration.ContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.DefaultContextOrchestrator;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.NamedBeanHolder;

import java.util.Collection;

/**
 * Refuses a defaulted pass-through identity resolver unless exactly one source is served. A pass-through resolver
 * uses the requested subject id as every source's key, which is harmless for one source and would silently join
 * records from sources that key a person differently for two or more.
 *
 * <p>It runs once every singleton exists and reads what the framework's orchestrators actually serve
 * ({@link DefaultContextOrchestrator#sourceCount()}), never bean definitions. An orchestrator it cannot count
 * (any other implementation) is refused, and so is a context with none. An application resolver and an explicit
 * {@code dataprism.identity.resolver: pass-through} pass: only the defaulted type is checked.
 */
final class IdentityResolverGuard implements SmartInitializingSingleton {
    private final ConfigurableListableBeanFactory beanFactory;

    IdentityResolverGuard(ConfigurableListableBeanFactory beanFactory) {
        this.beanFactory = beanFactory;
    }

    @Override
    public void afterSingletonsInstantiated() {
        NamedBeanHolder<IdentityResolver> resolver;
        try {
            resolver = beanFactory.resolveNamedBean(IdentityResolver.class);
        } catch (NoSuchBeanDefinitionException none) {
            return; // Preflights#dataPrismIdentityResolverPreflight owns "no resolver at all".
        }
        if (!(unwrap(resolver.getBeanInstance()) instanceof DefaultedPassThroughIdentityResolver)) {
            return;
        }
        Collection<ContextOrchestrator> orchestrators =
                beanFactory.getBeansOfType(ContextOrchestrator.class, true, true).values();
        if (orchestrators.isEmpty()) {
            throw new DataPrismConfigurationException("MISSING_IDENTITY_RESOLVER", "no ContextOrchestrator found "
                    + "(usually: no data source is configured). Configure a source with dataprism.sources, a "
                    + "json-sources: file through dataprism.json-sources.config-location, or @DataPrismSource; "
                    + "or set dataprism.identity.resolver, supply an IdentityResolver bean, or set "
                    + "dataprism.identity.resolver: pass-through explicitly");
        }
        int sources = 0;
        for (ContextOrchestrator orchestrator : orchestrators) {
            if (!(unwrap(orchestrator) instanceof DefaultContextOrchestrator framework)) {
                throw new DataPrismConfigurationException("MISSING_IDENTITY_RESOLVER", "a custom ContextOrchestrator "
                        + "requires dataprism.identity.resolver or an IdentityResolver bean, or an explicit "
                        + "dataprism.identity.resolver: pass-through, because the framework cannot see what a "
                        + "custom orchestrator serves");
            }
            sources = Math.max(sources, framework.sourceCount());
        }
        if (sources >= 2) {
            throw new DataPrismConfigurationException("MISSING_IDENTITY_RESOLVER", sources + " sources are served "
                    + "and no identity resolver is configured: a default pass-through resolver would use one key "
                    + "for every source. Configure dataprism.identity.resolver or an IdentityResolver bean, or "
                    + "set dataprism.identity.resolver: pass-through explicitly");
        }
    }

    /** The target behind any AOP proxies, nested ones included. */
    static Object unwrap(Object bean) {
        Object current = bean;
        while (current instanceof Advised advised && AopUtils.isAopProxy(current)) {
            Object target;
            try {
                target = advised.getTargetSource().getTarget();
            } catch (Exception e) {
                throw new DataPrismConfigurationException("MISSING_IDENTITY_RESOLVER",
                        "a proxied bean could not be resolved to check the identity resolver");
            }
            if (target == null || target == current) {
                break;
            }
            current = target;
        }
        return current;
    }
}
