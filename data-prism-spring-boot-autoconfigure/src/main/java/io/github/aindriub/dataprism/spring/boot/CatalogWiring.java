package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.engine.ChainableFields;
import io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.link.LinkAttemptGate;
import io.github.aindriub.dataprism.core.link.LinkCodec;
import io.github.aindriub.dataprism.core.link.LinkKeys;
import io.github.aindriub.dataprism.core.link.LinkSettings;
import io.github.aindriub.dataprism.core.link.LinkConfigurationException;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.model.StrictYaml;
import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.ValueTokenSource;
import io.github.aindriub.dataprism.orchestration.ContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.OrchestrationOptions;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.catalog.CatalogQueries;
import io.github.aindriub.dataprism.orchestration.catalog.PagingSettings;
import io.github.aindriub.dataprism.orchestration.catalog.RealNamesPolicy;
import io.github.aindriub.dataprism.orchestration.catalog.SourceCatalog;
import io.github.aindriub.dataprism.orchestration.catalog.SourceHosts;
import io.github.aindriub.dataprism.orchestration.catalog.SourceVisibility;
import io.github.aindriub.dataprism.orchestration.links.KeyResolvers;
import io.github.aindriub.dataprism.security.SecurityPolicy;
import io.github.aindriub.dataprism.spring.boot.validation.DataPrismPropertiesValidator;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.net.URI;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The source catalog, the options that carry it into every orchestrator, the link key that page links need, and the
 * queries behind {@code list_sources}, {@code describe_source} and {@code describe_entity_model}.
 *
 * <p>The catalog is built once from every {@link DataSourceAdapter} bean and the base-url host of every configured
 * source, and is the one catalog of the context: the orchestrator, configured or not, and the queries use it. A
 * description that breaks a rule refuses startup. None of these beans can be replaced by an application bean: each is
 * refused by {@link #dataPrismCatalogPreflight()}.
 */
@Configuration(proxyBeanMethods = false)
class CatalogWiring {
    private static final Logger LOG = LoggerFactory.getLogger(CatalogWiring.class);

    /** Resolve this before singleton creation: an application bean of one of these types takes none of them over. */
    @Bean
    static BeanFactoryPostProcessor dataPrismCatalogPreflight() {
        return factory -> {
            refuseCompeting(factory, SourceCatalog.class, "dataPrismSourceCatalog");
            refuseCompeting(factory, OrchestrationOptions.class, "dataPrismOrchestrationOptions");
            refuseCompeting(factory, CatalogQueries.class, "dataPrismCatalogQueries");
            refuseCompeting(factory, LinkKeys.class, "dataPrismLinkKeys");
            refuseCompeting(factory, LinkCodec.class, "dataPrismLinkCodec");
            // The framework wires no SourceVisibility bean, so no name is excepted: a bean name is never empty.
            refuseCompeting(factory, SourceVisibility.class, "");
        };
    }

    private static void refuseCompeting(ConfigurableListableBeanFactory factory, Class<?> type, String ownName) {
        PrivacyExtensionPoints.refuseCompetingBeans(factory, type, ownName,
                () -> new DataPrismConfigurationException("FORBIDDEN_PRIVACY_OVERRIDE",
                        "an application " + type.getSimpleName() + " bean cannot replace the framework's"));
    }

    /**
     * Built from every adapter, so a configured source is in it too. The hosts are published by the connector module
     * when {@code dataprism.json-sources.config-location} is set.
     */
    @Bean
    SourceCatalog dataPrismSourceCatalog(List<DataSourceAdapter<?>> adapters, ObjectProvider<SourceHosts> hosts,
                                         ObjectProvider<JsonTreeScrubbingEngine> engines,
                                         DataPrismProperties properties) {
        checkChainableDeclarations(adapters, engines.getIfUnique());
        SourceCatalog catalog;
        try {
            catalog = SourceCatalog.build(adapters, sourceHosts(properties, hosts.getIfAvailable(SourceHosts::none)));
        } catch (StartupRefusalException refused) {
            // It goes as it is: only this type gives the failure report a place, the source name.
            throw refused;
        } catch (IllegalArgumentException refused) {
            throw catalogRefusal(refused);
        }
        PagingProperties.ListSources paging = properties.getPaging().getListSources();
        if (catalog.entries().size() > paging.pageSizeValue() && !properties.getLinks().keyConfigured()) {
            throw new DataPrismConfigurationException("MISSING_PAGING_KEY",
                    "more sources are registered than dataprism.paging.list-sources.page-size; "
                            + "dataprism.links.key-id is required to page list_sources");
        }
        log(catalog);
        return catalog;
    }

    /**
     * The host of every configured source: each {@code dataprism.sources.<name>.base-url}, then the hosts the connector
     * module published, which win for a name in both. A base URL that cannot be read here is left to the property
     * validation, which refuses it with its own code.
     */
    private static Map<String, String> sourceHosts(DataPrismProperties properties, SourceHosts published) {
        Map<String, String> hosts = new HashMap<>();
        properties.getSources().forEach((name, source) -> {
            String baseUrl = source == null ? null : source.getBaseUrl();
            if (baseUrl != null && !baseUrl.isBlank()) {
                try {
                    String host = URI.create(baseUrl.strip()).getHost();
                    if (host != null) {
                        hosts.put(name, host);
                    }
                } catch (IllegalArgumentException unreadable) {
                    // Not a URI: INVALID_SOURCE_URL is raised by the property validation.
                }
            }
        });
        hosts.putAll(published.byName());
        return hosts;
    }

    /**
     * What a person declared must be right before anything is served: a chainable path that is not a key, not
     * classified, or longer than the cap refuses startup, not the first {@code describe_source} that meets it.
     */
    private static void checkChainableDeclarations(List<DataSourceAdapter<?>> adapters,
                                                   JsonTreeScrubbingEngine engine) {
        for (DataSourceAdapter<?> adapter : adapters) {
            try {
                ChainableFields.of(adapter.responseType(), engine == null ? Map.of() : engine.descriptors());
            } catch (IllegalStateException refused) {
                throw new DataPrismConfigurationException(ChainableFields.CODE,
                        "source " + adapter.sourceName() + ": " + afterCode(refused.getMessage(), ChainableFields.CODE));
            }
        }
    }

    private static String afterCode(String message, String code) {
        String prefix = code + ":";
        return message != null && message.startsWith(prefix) ? message.substring(prefix.length()).strip()
                : "a chainable declaration is not valid";
    }

    private static DataPrismConfigurationException catalogRefusal(IllegalArgumentException refused) {
        String message = String.valueOf(refused.getMessage());
        for (String code : List.of("SOURCE_DESCRIPTION_LEAKS_NAME", "INVALID_SOURCE_DESCRIPTION")) {
            if (message.startsWith(code + ":")) {
                // The catalog names the source and the rule, never the text; the cause is dropped all the same.
                return new DataPrismConfigurationException(code, message.substring(code.length() + 1).strip());
            }
        }
        return new DataPrismConfigurationException("INVALID_SOURCE_DESCRIPTION", "the source catalog could not be built");
    }

    /** One INFO line for the sources on the generated fallback. Never a description. */
    private static void log(SourceCatalog catalog) {
        if (catalog.generatedDescriptionCount() > 0) {
            LOG.info("{} source(s) have no declared description and use the generated fallback: {}",
                    catalog.generatedDescriptionCount(), catalog.generatedDescriptionSources());
        }
    }

    /**
     * The one set of options every orchestrator in the context is built with: the catalog above, the real-names
     * scopes, the unselected-source limit, and the batch and bulk settings. The connector module's orchestrator takes
     * it too.
     */
    @Bean
    OrchestrationOptions dataPrismOrchestrationOptions(SourceCatalog catalog, DataPrismProperties properties,
                                                       ObjectProvider<LinkWiring.Parts> links,
                                                       RequestLimits limits) {
        CatalogProperties settings = properties.getCatalog();
        OrchestrationOptions options = OrchestrationOptions.defaults().withCatalog(catalog)
                .withRealNames(new RealNamesPolicy(settings.getRealNamesScopes()))
                .withUnselectedSourceLimit(settings.unselectedSourceLimitValue())
                .withBatch(properties.getBatch().toBatchSettings(limits))
                .withBulk(properties.getBulk().toBulkSettings(limits));
        LinkWiring.Parts parts = links.getIfAvailable();
        return parts == null ? options : parts.applyTo(options, properties);
    }

    /**
     * The link keys, built only when a link key is configured, by the same rule the startup check for an estate larger
     * than one page uses ({@link LinksProperties#keyConfigured()}): page links need them even while
     * {@code dataprism.links.enabled} is false.
     */
    @Bean
    @Conditional(LinkKeyConfigured.class)
    LinkKeys dataPrismLinkKeys(DataPrismProperties properties, ObjectProvider<HmacKeyReferenceResolver> resolver) {
        return LinkKeyResolution.resolve(properties, resolver.getIfAvailable());
    }

    @Bean
    @Conditional(LinkKeyConfigured.class)
    LinkCodec dataPrismLinkCodec(LinkKeys keys, DataPrismProperties properties, Clock clock) {
        try {
            LinksProperties links = properties.getLinks();
            return new LinkCodec(new LinkSettings(links.getKeyId(), Optional.ofNullable(links.lifetimeValue()),
                    links.maxLengthValue(), links.isBindCaller(), links.clockSkewValue()), keys, clock);
        } catch (LinkConfigurationException refused) {
            throw new DataPrismConfigurationException(refused.code(), "dataprism.links: the link settings are not valid");
        }
    }

    /**
     * {@code list_sources}, {@code describe_source} and {@code describe_entity_model}. It asks the context's
     * orchestrator (299), which holds the scrubber that really scrubs a configured source. With a link key configured
     * it pages through sealed page links and opens them only through the one {@link LinkAttemptGate}; without one, a
     * call returns the whole visible list (startup refuses an estate larger than one page then). Only
     * {@code dataprism.links.enabled} adds {@code chainable} to a description.
     */
    @Bean
    CatalogQueries dataPrismCatalogQueries(SourceCatalog catalog, OrchestrationOptions options,
                                           ContextOrchestrator orchestrator, ValueTokenSource tokens,
                                           List<LlmResponseValidator> validators, PrivacyMetrics metrics, Clock clock,
                                           DataPrismProperties properties, ObjectProvider<LinkCodec> codec,
                                           ObjectProvider<LinkKeys> keys, ObjectProvider<LinkAttemptGate> gate) {
        PagingProperties paging = properties.getPaging();
        return new CatalogQueries(catalog, options.visibility(), new SourceAliasing(tokens), options.realNames(),
                orchestrator, List.copyOf(validators),
                new PagingSettings(paging.getListSources().pageSizeValue(), paging.getListSources().maxPageSizeValue(),
                        paging.lifetimeValue()),
                pageLinks(codec.getIfAvailable(), keys.getIfAvailable(), gate.getIfAvailable()),
                properties.getLinks().isEnabled(), metrics, clock,
                // The registry follow translates with; there is none while links are off.
                options.links().map(OrchestrationOptions.LinkIssuing::resolvers)
                        .orElseGet(() -> new KeyResolvers(List.of())));
    }

    /** All three or none: the gate exists exactly when a link key is configured. */
    private static CatalogQueries.PageLinks pageLinks(LinkCodec codec, LinkKeys keys, LinkAttemptGate gate) {
        return codec == null || keys == null || gate == null ? null : new CatalogQueries.PageLinks(codec, keys, gate);
    }

    /**
     * The catalog count of OD-08-10 (a): the sources on the generated description, as a gauge. A count only, never a
     * name. A gauge that will not register is logged and startup goes on.
     */
    @org.springframework.context.annotation.Lazy(false)
    @Bean
    static org.springframework.beans.factory.SmartInitializingSingleton dataPrismCatalogSignals(
            ConfigurableListableBeanFactory beans, ObjectProvider<PrivacyMetrics> metrics) {
        return () -> {
            // Outside the try: on a lazy start this builds the catalog, and its refusals must stop the start.
            SourceCatalog catalog = beans.getBean(SourceCatalog.class);
            SecurityPolicy policy = beans.getBeanProvider(SecurityPolicy.class).getIfAvailable();
            if (policy != null) {
                checkRoleSources(catalog, policy);
                DataPrismPropertiesValidator.requireBulkGated(beans.getBean(DataPrismProperties.class), policy);
            }
            try {
                PrivacyMetrics sink = metrics.getIfAvailable(PrivacyMetrics::none);
                sink.gauge(Metric.CATALOG_DESCRIPTIONS_GENERATED, catalog::generatedDescriptionCount);
            } catch (RuntimeException registrationFailed) {
                LOG.warn("the catalog gauge could not be registered: {}", registrationFailed.getClass().getSimpleName());
            }
        };
    }

    /**
     * The effective policy's {@code role-sources} against the registered sources. A full name that is not
     * registered is refused: a typo would otherwise read as missing data. A prefix that matches nothing, and a
     * source that nothing matches, grant and get nothing, and are each warned about once.
     */
    private static void checkRoleSources(SourceCatalog catalog, SecurityPolicy policy) {
        Set<String> registered = catalog.entries().stream().map(SourceCatalog.Entry::name)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> unmatchedPrefixes = new TreeSet<>();
        Set<String> ungranted = new TreeSet<>(registered);
        new TreeMap<>(policy.roleSources()).forEach((role, patterns) -> {
            for (String pattern : new TreeSet<>(patterns)) {
                SourceGrant grant = SourceGrant.of(Set.of(pattern));
                boolean matched = registered.stream().anyMatch(grant::permits);
                ungranted.removeIf(grant::permits);
                if (matched || "*".equals(pattern)) {
                    continue;
                }
                if (!pattern.endsWith("*")) {
                    throw new DataPrismConfigurationException("UNKNOWN_SOURCE_PATTERN",
                            "dataprism.security-policy.role-sources for role " + StrictYaml.shown(role)
                                    + " names source '" + pattern + "', which is not registered");
                }
                unmatchedPrefixes.add(pattern);
            }
        });
        if (!unmatchedPrefixes.isEmpty()) {
            LOG.warn("role-sources prefix(es) {} match no registered source; each grants nothing until a matching "
                    + "source is registered", unmatchedPrefixes);
        }
        if (!ungranted.isEmpty()) {
            LOG.warn("no role-sources pattern matches the registered source(s) {}; every call is denied them",
                    ungranted);
        }
    }

    /**
     * True when {@code dataprism.links.key-id} has text, which is what {@link LinksProperties#keyConfigured()} says.
     * {@code @ConditionalOnProperty} is not used: it reads the text {@code false} as "not set".
     */
    static final class LinkKeyConfigured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            String keyId = context.getEnvironment().getProperty("dataprism.links.key-id");
            return keyId != null && !keyId.isBlank();
        }
    }
}
