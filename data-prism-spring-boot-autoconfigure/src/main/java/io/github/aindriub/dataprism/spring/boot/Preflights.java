package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.limits.ScopeBudget;
import io.github.aindriub.dataprism.core.link.ClusterWideLinkAttemptLimiter;
import io.github.aindriub.dataprism.core.link.LinkAttemptLimiter;
import io.github.aindriub.dataprism.core.policy.PrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.reidentification.ReidentificationService;
import io.github.aindriub.dataprism.security.CaseAuthorizer;
import io.github.aindriub.dataprism.security.ClientAllowlist;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;

import java.util.Arrays;
import java.util.List;



/**
 * The {@link org.springframework.beans.factory.config.BeanFactoryPostProcessor} refusals that must run before
 * any singleton is created. Their relative order is the order they were declared in on
 * {@link DataPrismAutoConfiguration}.
 */
@Configuration(proxyBeanMethods = false)
class Preflights {
    /**
     * Resolve this before singleton creation: an empty protected pipeline is never
     * valid. Also refuses an unrecognised {@code dataprism.identity.resolver}
     * value outright rather than silently falling back to pass-through, or to the
     * generic {@code MISSING_IDENTITY_RESOLVER} below. A recognised value never
     * reaches this check with no {@link IdentityResolver} bean present: see
     * {@link IdentityResolverSelection}.
     */
    @Bean
    static BeanFactoryPostProcessor dataPrismIdentityResolverPreflight(Environment environment) {
        return factory -> {
            String resolver = environment.getProperty("dataprism.identity.resolver");
            if (resolver != null && !resolver.isBlank() && !"pass-through".equals(resolver)) {
                throw new DataPrismConfigurationException("UNSUPPORTED_IDENTITY_RESOLVER",
                        "dataprism.identity.resolver must be one of: pass-through");
            }
            if (factory.getBeanNamesForType(IdentityResolver.class, true, false).length == 0) {
                throw new DataPrismConfigurationException("MISSING_IDENTITY_RESOLVER", "provide an IdentityResolver bean");
            }
        };
    }

    /**
     * The case-authorisation and client-allowlist settings, refused before any singleton exists: an unsupported
     * or malformed value, and a setting that defines the bean together with an application bean of the same type.
     * Run here rather than when the default resolver or service is built, so that the refusal does not depend on
     * which bean happens to be created first. The settings' own beans are not counted as application beans.
     */
    @Bean
    static BeanFactoryPostProcessor dataPrismSecurityPolicyPreflight(Environment environment) {
        return factory -> {
            SecurityPolicyProperties decisions = SecurityPolicyProperties.decisionsFrom(environment);
            decisions.validateDecisions();
            if (decisions.tokenTrusted() && hasOtherBean(factory, CaseAuthorizer.class, "dataPrismCaseAuthorizer")) {
                throw new DataPrismConfigurationException("CASE_AUTHORISATION_CONFLICT",
                        "dataprism.security-policy.case-authorisation=token-trusted and a CaseAuthorizer bean are "
                                + "both present; remove the setting to use the bean, or remove the bean");
            }
            if (decisions.clientAllowlistSet() && hasOtherBean(factory, ClientAllowlist.class, "dataPrismClientAllowlist")) {
                throw new DataPrismConfigurationException("CLIENT_ALLOWLIST_CONFLICT",
                        "dataprism.security-policy.allowed-clients or client-allowlist and a ClientAllowlist bean "
                                + "are both present; remove the setting to use the bean, or remove the bean");
            }
        };
    }

    /** Whether a bean of the type other than the settings' own, in this context or an ancestor, is defined. */
    private static boolean hasOtherBean(ListableBeanFactory factory, Class<?> type, String ownName) {
        return Arrays.stream(BeanFactoryUtils.beanNamesForTypeIncludingAncestors(factory, type, true, false))
                .anyMatch(name -> !name.equals(ownName));
    }

    /** Resolve this before singleton creation, same reasoning as {@link #dataPrismIdentityResolverPreflight()}. */
    @Bean
    static BeanFactoryPostProcessor dataPrismPrivacyPolicyResolverPreflight() {
        // Also refuses a raw FactoryBean: its product type is only known once it is created.
        return factory -> PrivacyExtensionPoints.refuseCompetingBeans(factory, PrivacyPolicyResolver.class,
                "dataPrismPrivacyPolicyResolver", () -> new DataPrismConfigurationException(
                        "FORBIDDEN_PRIVACY_OVERRIDE",
                        "an application PrivacyPolicyResolver bean cannot replace the framework's profile-backed resolver"));
    }

    /**
     * Fail closed on a missing module. {@link ReidentificationWiring} is
     * {@code @ConditionalOnClass}, so with {@code dataprism.reidentification.enabled=true} and
     * {@code data-prism-reidentification} absent from the classpath (the starter makes it
     * optional) the wiring would be skipped and startup would succeed with no service, while the
     * operator surface reports re-identification as switched on. Refuse instead.
     *
     * <p>Reads the raw {@code Environment} and checks the class by name, for the reasons given on
     * {@link #dataPrismSharedBudgetPreflight}; this class never references the type here, because
     * it is exactly the type that may be absent.
     */
    @Bean
    static BeanFactoryPostProcessor dataPrismReidentificationModulePreflight(Environment environment) {
        return factory -> {
            if ("true".equalsIgnoreCase(environment.getProperty("dataprism.reidentification.enabled"))
                    && !org.springframework.util.ClassUtils.isPresent(
                            "io.github.aindriub.dataprism.reidentification.ReidentificationService",
                            factory.getBeanClassLoader())) {
                throw new DataPrismConfigurationException("REIDENTIFICATION_MODULE_MISSING",
                        "dataprism.reidentification.enabled=true requires data-prism-reidentification"
                                + " on the classpath");
            }
        };
    }

    /**
     * {@code JSON_SOURCES_NOT_SERVED}: {@code dataprism.json-sources.config-location} is set but the connector did not
     * serve exactly those locations. The connector's initializer publishes the locations it served under a fixed name
     * (a literal here: this module does not depend on it); it is absent when the connector is not on the classpath or
     * the property was not yet set when the initializer ran, and different when the property changed since. Compared
     * on locations, not source names. Reads the {@code Environment} (see {@link #dataPrismSharedBudgetPreflight}).
     * The message never shows a location: it can carry a token.
     */
    @Bean
    static BeanFactoryPostProcessor dataPrismJsonSourcesServedPreflight(Environment environment) {
        return factory -> {
            List<String> configured = Binder.get(environment)
                    .bind("dataprism.json-sources", JsonSourcesProperties.class)
                    .map(JsonSourcesProperties::getConfigLocation).orElse(List.of()).stream()
                    .filter(location -> location != null && !location.isBlank())
                    .map(String::trim)
                    .toList();
            if (configured.isEmpty()) {
                return;
            }
            Object served = factory.containsBean("dataPrismConfiguredJsonSourceLocations")
                    ? factory.getBean("dataPrismConfiguredJsonSourceLocations") : null;
            if (!configured.equals(served)) {
                throw new DataPrismConfigurationException("JSON_SOURCES_NOT_SERVED",
                        "dataprism.json-sources.config-location is set but its sources are not served: put "
                                + "data-prism-connectors-rest on the classpath, and set the property where Spring Boot "
                                + "reads it before the context starts (application.yaml, a system property or an "
                                + "environment variable), not through @PropertySource");
            }
        };
    }

    /**
     * Resolve this before singleton creation, same reasoning as
     * {@link #dataPrismIdentityResolverPreflight()}: an {@code embedded} topology
     * that silently ends up with no shared budget — because the optional
     * {@code data-prism-hazelcast} dependency is missing — is the exact defect
     * this task exists to close. {@code single-node} is unaffected: it never
     * depends on the missing classes, so it is never silently short a bean here.
     *
     * <p>Reads the raw {@code Environment} property rather than the bound
     * {@link DataPrismProperties} bean: forcing that bean's creation this early,
     * before {@code ConfigurationPropertiesBindingPostProcessor} is registered as
     * a {@code BeanPostProcessor} later in refresh, would hand every later
     * injection point an instance whose fields were never bound at all.
     */
    @Bean
    static BeanFactoryPostProcessor dataPrismSharedBudgetPreflight(Environment environment) {
        return factory -> {
            if ("embedded".equals(environment.getProperty("dataprism.hazelcast.topology"))
                    && factory.getBeanNamesForType(ScopeBudget.class, true, false).length == 0) {
                throw new DataPrismConfigurationException("MISSING_SHARED_BUDGET",
                        "dataprism.hazelcast.topology=embedded requires data-prism-hazelcast on the classpath");
            }
        };
    }

    /**
     * Resolve this before singleton creation, same reasoning as
     * {@link #dataPrismIdentityResolverPreflight()}. Checks whether the {@link
     * McpTransportWiring#dataPrismHttpTransportValidated} bean definition exists after conditions are
     * evaluated, rather than re-deriving the servlet/property check directly, so it
     * also catches a WebFlux application and a missing servlet dependency, not only
     * {@code spring.main.web-application-type=none}. Not a check for {@link
     * McpSyncServer} itself: that bean is additionally gated on an {@link
     * McpTransportContextExtractor}, and a servlet application missing only that
     * already gets the more specific {@code MISSING_CALLER_CONTEXT_EXTRACTOR} from
     * {@link McpTransportWiring#dataPrismHttpTransportValidated} instead — this preflight must not
     * shadow that. Excludes {@code dataprism.transport.mode=stdio}, which {@link
     * McpTransportWiring#dataPrismStdioTransportRefused} already refuses with a more specific message.
     *
     * <p>Four codes now mean "this deployment has no usable MCP transport", each at
     * a different layer with different remediation advice:
     * <ul>
     *   <li>{@code STDIO_DEVELOPMENT_ONLY} ({@link DataPrismProperties#validate()})
     *       — stdio requested without {@code fixture-development=true}.
     *   <li>{@code STDIO_TRANSPORT_UNSUPPORTED} ({@link McpTransportWiring#dataPrismStdioTransportRefused})
     *       — stdio requested inside a Spring context, which has no stdio wiring.
     *   <li>{@code STANDALONE_HTTP_ONLY} ({@code ServerIntegrationsConfiguration}
     *       in {@code data-prism-server}) — the standalone server only supports
     *       protected HTTP deployments.
     *   <li>{@code MCP_TRANSPORT_UNAVAILABLE} (here) — HTTP requested or defaulted,
     *       but this application is not a servlet web application.
     * </ul>
     * A consumer keying on "no usable MCP transport" must match all four.
     */
    @Bean
    static BeanFactoryPostProcessor dataPrismMcpTransportPreflight(Environment environment) {
        return factory -> {
            // Here and not with the other empty settings: an empty mode registers no transport, refused below.
            EmptySettings.refuse(environment, EmptySettings.TRANSPORT_MODE);
            String mode = environment.getProperty("dataprism.transport.mode");
            boolean stdio = mode != null
                    && TransportProperties.Mode.STDIO.name().equalsIgnoreCase(mode.trim());
            if (stdio) {
                return;
            }
            if (!factory.containsBeanDefinition("dataPrismHttpTransportValidated")) {
                throw new DataPrismConfigurationException("MCP_TRANSPORT_UNAVAILABLE",
                        "no MCP transport is registered for this application: the HTTP transport requires"
                                + " a servlet web application");
            }
        };
    }

    /**
     * {@code MISSING_SHARED_LINK_LIMITER}, before any singleton exists, so a refused member never joins the cluster.
     * Sealed links (follow links and page links) are in use ({@link LinkWiring#consumerActive}) on a member that joins
     * a cluster through {@code tcp-ip} or {@code kubernetes}, or that supplies its own {@code PrivacyCluster}: the
     * failed-attempt count must then be shared, or a caller could try the limit again on every member. Satisfied only
     * by an application limiter bean whose declared type is assignable to {@link ClusterWideLinkAttemptLimiter}, read
     * with {@code getType(name, false)}: no bean is built here, because a limiter built before property binding sees
     * unbound settings. An unresolvable type, or one declared only as {@link LinkAttemptLimiter}, is refused. Never
     * raised on {@code single-node} or on {@code join.mode: none} with the framework's own cluster. Reads the raw
     * {@code Environment}, as {@link #dataPrismSharedBudgetPreflight} explains. Names the condition and never a value.
     */
    @Bean
    static BeanFactoryPostProcessor dataPrismLinkLimiterPreflight(Environment environment) {
        return factory -> {
            if (!LinkWiring.consumerActive(environment) || !LinkWiring.joinsCluster(environment, factory)) {
                return;
            }
            boolean shared = false;
            for (String name : factory.getBeanNamesForType(LinkAttemptLimiter.class, true, false)) {
                if (LinkWiring.defaultLimiterBuiltHere(factory, name)) {
                    continue;
                }
                Class<?> declared = factory.getType(name, false);
                shared = declared != null && ClusterWideLinkAttemptLimiter.class.isAssignableFrom(declared);
                if (!shared) {
                    break;
                }
            }
            if (!shared) {
                throw new DataPrismConfigurationException("MISSING_SHARED_LINK_LIMITER",
                        "sealed links (follow links and page links) are in use on a member that joins a cluster "
                                + "through tcp-ip or kubernetes, or that supplies its own PrivacyCluster, so the "
                                + "failed-attempt count must be shared by every member: declare the application's "
                                + "limiter @Bean return type, or its class, as ClusterWideLinkAttemptLimiter");
            }
        };
    }
}
