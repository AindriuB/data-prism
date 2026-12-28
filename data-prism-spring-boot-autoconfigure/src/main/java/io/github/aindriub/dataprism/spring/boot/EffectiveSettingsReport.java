package io.github.aindriub.dataprism.spring.boot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanClassLoaderAware;
import org.springframework.beans.factory.config.InstantiationAwareBeanPostProcessor;
import org.springframework.boot.context.properties.ConfigurationPropertiesBindHandlerAdvisor;
import org.springframework.boot.context.properties.bind.AbstractBindHandler;
import org.springframework.boot.context.properties.bind.BindContext;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.Ordered;
import org.springframework.core.PriorityOrdered;
import org.springframework.core.env.Environment;

import org.springframework.util.ClassUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Derives the settings that come from Spring's own properties, and says once at startup which values were
 * defaulted or derived, so that nothing is silent. A setting the developer set is not listed, except the
 * topology. Never prints a secret, a key reference or the JWKS location: only names, effective non-secret values
 * (the JWT issuer among them) and origins.
 */
final class EffectiveSettingsReport implements ApplicationListener<ContextRefreshedEvent>, ApplicationContextAware {
    private static final Logger LOG = LoggerFactory.getLogger(EffectiveSettingsReport.class);

    static final String ISSUER_URI = "spring.security.oauth2.resourceserver.jwt.issuer-uri";
    static final String JWK_SET_URI = "spring.security.oauth2.resourceserver.jwt.jwk-set-uri";
    static final String AUDIENCES = "spring.security.oauth2.resourceserver.jwt.audiences";
    static final String JWS_ALGORITHMS = "spring.security.oauth2.resourceserver.jwt.jws-algorithms";
    static final String PUBLIC_KEY_LOCATION = "spring.security.oauth2.resourceserver.jwt.public-key-location";
    static final String APPLICATION_NAME = "spring.application.name";
    static final String METRICS_SINK = "dataprism.metrics.sink";
    static final String TOPOLOGY = "dataprism.hazelcast.topology";
    private static final String KUBERNETES_HOST = "KUBERNETES_SERVICE_HOST";
    private static final String DISCOVERY_PATH = "/.well-known/openid-configuration";

    private final Environment environment;
    private ApplicationContext context;
    private boolean logged;

    EffectiveSettingsReport(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.context = applicationContext;
    }

    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        if (event.getApplicationContext() != context || logged) {
            return;
        }
        logged = true;
        DataPrismProperties properties = context.getBeanProvider(DataPrismProperties.class).getIfAvailable();
        if (properties == null) {
            return;
        }
        boolean defaultedResolver = context instanceof ConfigurableApplicationContext configurable
                && IdentityResolverGuard.isDefaulted(configurable.getBeanFactory(), environment);
        List<String> lines = lines(properties, defaultedResolver);
        LOG.info("data-prism effective settings that were defaulted or derived (a setting you set yourself is "
                + "not listed, except the topology):\n  {}", String.join("\n  ", lines));
        if (!isSet(TOPOLOGY) && "single-node".equals(properties.getHazelcast().getTopology())) {
            String kubernetes = environment.getProperty(KUBERNETES_HOST);
            if (kubernetes != null && !kubernetes.isBlank()) {
                LOG.warn("This looks like a Kubernetes pod and dataprism.hazelcast.topology defaults to single-node, "
                        + "so replicas will not share state. Set dataprism.hazelcast.topology: embedded to share it.");
            }
        }
    }

    /** One line per defaulted or derived property: {@code name=value (origin)}. */
    List<String> lines(DataPrismProperties properties, boolean defaultedResolver) {
        List<String> lines = new ArrayList<>();
        if (!isSet("dataprism.privacy.profile")) {
            lines.add("dataprism.privacy.profile=" + properties.getPrivacy().getProfile() + " (default)");
        }
        if (!isSet("dataprism.privacy.scope-lifetime")) {
            lines.add("dataprism.privacy.scope-lifetime=" + properties.getPrivacy().getScopeLifetime() + " (default)");
        }
        if (defaultedResolver) {
            lines.add("dataprism.identity.resolver=pass-through (default: one source served)");
        }
        if (!isSet(METRICS_SINK) && "micrometer".equals(properties.getMetrics().getSink())) {
            lines.add(METRICS_SINK + "=micrometer (default: Micrometer on the classpath)");
        }
        String topology = properties.getHazelcast().getTopology();
        lines.add(TOPOLOGY + "=" + topology + (isSet(TOPOLOGY) ? " (set)"
                : " (default; each replica runs alone, so budgets and limits are per replica)"));
        if (!isSet("dataprism.transport.mode")) {
            lines.add("dataprism.transport.mode=http (default)");
        }
        // Derivation fills the id when the value is unset or blank, so a blank value is derived too.
        if (blank(environment.getProperty("dataprism.audit.writer-id")) && !blank(properties.getAudit().getWriterId())) {
            lines.add("dataprism.audit.writer-id=" + properties.getAudit().getWriterId()
                    + " (derived from " + APPLICATION_NAME + ")");
        }
        SecurityProperties.Jwt jwt = properties.getSecurity().effectiveJwt();
        if (!blank(jwt.getIssuer())) {
            lines.add("JWT issuer=" + jwt.getIssuer() + " (derived from " + ISSUER_URI + ")");
            lines.add("JWT audiences=" + jwt.getAudiences() + " (derived from " + AUDIENCES + ")");
            lines.add(blank(jwt.getJwkSetUri())
                    ? "JWT keys=issuer discovery (derived: " + JWK_SET_URI + " is unset, so keys are found "
                            + "through " + ISSUER_URI + ")"
                    : "JWT keys=JWKS location, no discovery (derived from " + JWK_SET_URI + ")");
        }
        return lines;
    }

    private boolean isSet(String name) {
        return Binder.get(environment).bind(name, Bindable.of(String.class)).isBound();
    }

    private static boolean blank(String v) {
        return v == null || v.isBlank();
    }

    /**
     * Fills the values that come from Spring's properties into the bound {@link DataPrismProperties}, before its
     * {@code @PostConstruct} validation runs: after binding, before initialisation.
     */
    static final class Derivation implements InstantiationAwareBeanPostProcessor, PriorityOrdered,
            BeanClassLoaderAware, ConfigurationPropertiesBindHandlerAdvisor {
        private static final String METER_REGISTRY = "io.micrometer.core.instrument.MeterRegistry";
        private final Environment environment;
        private ClassLoader classLoader;

        @Override
        public void setBeanClassLoader(ClassLoader classLoader) {
            this.classLoader = classLoader;
        }

        Derivation(Environment environment) {
            this.environment = environment;
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE - 10;
        }

        // Before binding, which refuses an empty value from some sources with no code and silently keeps the
        // default for one from an environment variable. Not before instantiation: the message is lost there.
        @Override
        public boolean postProcessAfterInstantiation(Object bean, String beanName) throws BeansException {
            if (bean instanceof DataPrismProperties) {
                EmptySettings.refuse(environment);
            }
            return true;
        }

        @Override
        public BindHandler apply(BindHandler handler) {
            return new AbstractBindHandler(handler) {
                @Override
                public Object onSuccess(ConfigurationPropertyName name, Bindable<?> target, BindContext context,
                        Object result) {
                    Object bound = super.onSuccess(name, target, context, result);
                    // An empty section keeps the object it already has, as if absent.
                    return target.getValue() != null && EmptySettings.emptyObjectSection(environment, name)
                            ? target.getValue().get() : bound;
                }
            };
        }

        @Override
        public Object postProcessBeforeInitialization(Object bean, String beanName) throws BeansException {
            if (bean instanceof DataPrismProperties properties) {
                derive(properties);
            }
            return bean;
        }

        void derive(DataPrismProperties properties) {
            Binder binder = Binder.get(environment);
            SecurityProperties.Jwt jwt = properties.getSecurity().effectiveJwt();
            String issuer = binder.bind(ISSUER_URI, Bindable.of(String.class)).orElse(null);
            String jwkSetUri = binder.bind(JWK_SET_URI, Bindable.of(String.class)).orElse(null);
            jwt.setIssuer(issuer);
            jwt.setAudiences(binder.bind(AUDIENCES, Bindable.listOf(String.class)).orElse(List.of()));
            jwt.setJwkSetUri(jwkSetUri);
            jwt.setIssuerDiscoveryUri(blank(jwkSetUri) && !blank(issuer) ? discoveryUri(issuer) : null);
            // Bound as a list so the indexed form counts; only the key's name is kept.
            jwt.setUnsupportedKey(binder.bind(JWS_ALGORITHMS, Bindable.listOf(String.class)).isBound()
                    ? JWS_ALGORITHMS
                    : binder.bind(PUBLIC_KEY_LOCATION, Bindable.of(String.class)).isBound()
                            ? PUBLIC_KEY_LOCATION : null);
            // The default depends on the classpath, so it is applied here and not as a field initialiser.
            if (blank(properties.getMetrics().getSink()) && ClassUtils.isPresent(METER_REGISTRY, classLoader)) {
                properties.getMetrics().setSink("micrometer");
            }
            if (blank(properties.getAudit().getWriterId())) {
                String name = environment.getProperty(APPLICATION_NAME);
                if (!blank(name)) {
                    properties.getAudit().setWriterId(name);
                }
            }
        }

        private static String discoveryUri(String issuer) {
            String base = issuer.strip();
            return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + DISCOVERY_PATH;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Wiring {
        @Bean
        static Derivation dataPrismDerivedSettings(Environment environment) {
            return new Derivation(environment);
        }

        @Bean
        static EffectiveSettingsReport dataPrismEffectiveSettingsReport(Environment environment) {
            return new EffectiveSettingsReport(environment);
        }
    }
}
