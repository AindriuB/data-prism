package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.orchestration.ContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.DefaultContextOrchestrator;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.NoUniqueBeanDefinitionException;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.NamedBeanHolder;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.core.env.Environment;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collection;

/**
 * Refuses a defaulted pass-through identity resolver unless exactly one source is served. A pass-through resolver
 * uses the requested subject id as every source's key, which is harmless for one source and would silently join
 * records from sources that key a person differently for two or more.
 *
 * <p>It runs once every singleton exists and reads what the framework's orchestrators actually serve
 * ({@link DefaultContextOrchestrator#sourceCount()}), never bean definitions. An orchestrator it cannot count
 * (any other implementation) is refused, and so is a context with none. An application resolver and an explicit
 * {@code dataprism.identity.resolver: pass-through} pass: only the starter's own defaulted bean is checked, by origin
 * ({@link #isDefaulted}).
 */
final class IdentityResolverGuard implements SmartInitializingSingleton {
    private static final String RESOLVER_PROPERTY = "dataprism.identity.resolver";
    private static final String SCOPED_TARGET = "scopedTarget.";

    private final ConfigurableListableBeanFactory beanFactory;
    private final Environment environment;

    IdentityResolverGuard(ConfigurableListableBeanFactory beanFactory, Environment environment) {
        this.beanFactory = beanFactory;
        this.environment = environment;
    }

    /**
     * Whether the identity resolver that injection selects is the starter's default: the bean defined by
     * {@link IdentityResolverSelection}'s bean method while {@code dataprism.identity.resolver} is unset. It
     * decides by the bean definition's origin, never by the instance, which a decorator may hide. An origin that
     * cannot be read counts as the default (fail closed). False when there is no resolver at all.
     */
    static boolean isDefaulted(ConfigurableListableBeanFactory beanFactory, Environment environment) {
        if (environment.getProperty(RESOLVER_PROPERTY) != null) {
            return false;
        }
        NamedBeanHolder<IdentityResolver> resolver;
        try {
            resolver = beanFactory.resolveNamedBean(IdentityResolver.class);
        } catch (NoUniqueBeanDefinitionException ambiguous) {
            // A second resolver beside ours: ours is still the default, and the guard refuses it as such.
            return Arrays.stream(beanFactory.getBeanNamesForType(IdentityResolver.class, true, false))
                    .anyMatch(name -> !name.startsWith(SCOPED_TARGET) && !definedByApplication(beanFactory, name));
        } catch (NoSuchBeanDefinitionException none) {
            return false; // Preflights#dataPrismIdentityResolverPreflight owns "no resolver at all".
        }
        return !definedByApplication(beanFactory, resolver.getBeanName());
    }

    /**
     * True when the bean is positively not the starter's: it has no bean definition (a registered singleton, which
     * the starter never produces) or its definition is not made by {@link IdentityResolverSelection}'s bean
     * method. Anything that cannot be read counts as the starter's (fail closed).
     */
    private static boolean definedByApplication(ConfigurableListableBeanFactory beanFactory, String name) {
        try {
            BeanFactory owner = beanFactory;
            while (owner instanceof ConfigurableListableBeanFactory configurable
                    && !configurable.containsBeanDefinition(name)) {
                owner = configurable.getParentBeanFactory();
            }
            if (!(owner instanceof ConfigurableListableBeanFactory configurable)) {
                return true; // no definition anywhere: a registered singleton
            }
            BeanDefinition definition = configurable.getMergedBeanDefinition(name);
            if (definition.getFactoryMethodName() == null) {
                return true; // not made by a factory method, so not by ours
            }
            Method method = definition instanceof RootBeanDefinition root ? root.getResolvedFactoryMethod() : null;
            return method != null && method.getDeclaringClass() != IdentityResolverSelection.class;
        } catch (RuntimeException unknown) {
            return false;
        }
    }

    /**
     * The default is only chosen when no resolver was visible while the definitions were registered. A resolver
     * that exists now, beside the default, was invisible then (for example a bean method declared to return
     * {@code Object}), so the application's own is being ignored.
     */
    private void refuseASecondResolver() {
        for (String name : beanFactory.getBeanNamesForType(IdentityResolver.class, true, false)) {
            if (!name.startsWith(SCOPED_TARGET) && definedByApplication(beanFactory, name)) {
                throw new DataPrismConfigurationException("MISSING_IDENTITY_RESOLVER", "another IdentityResolver bean "
                        + "exists beside the default pass-through resolver, so the default is used and yours is "
                        + "ignored. Declare it with a type that names IdentityResolver, or set "
                        + "dataprism.identity.resolver: pass-through to accept the default");
            }
        }
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (!isDefaulted(beanFactory, environment)) {
            return;
        }
        refuseASecondResolver();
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
