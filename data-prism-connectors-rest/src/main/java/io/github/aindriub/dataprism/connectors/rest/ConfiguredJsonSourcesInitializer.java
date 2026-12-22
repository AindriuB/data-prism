package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import io.github.aindriub.dataprism.core.model.StrictYaml;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.convert.Delimiter;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Registers one {@link ConfiguredJsonDataSourceAdapter} bean per configured
 * source, before the context refreshes.
 *
 * <p>Discovered automatically by Spring Boot from {@code META-INF/spring.factories}
 * in this jar, under the {@code org.springframework.context.ApplicationContextInitializer}
 * key — {@code ApplicationContextInitializer} is not one of the SPI types the
 * newer {@code META-INF/spring/*.imports} mechanism covers, unlike {@link
 * ConfiguredJsonSourcesAutoConfiguration}'s own registration. Whichever file
 * loads it, this runs earlier in startup than that class's beans do. See that
 * class's Javadoc for why the timing matters: {@code
 * @ConditionalOnBean(DataSourceAdapter.class)} elsewhere in the platform cannot
 * see an adapter registered any later than this.
 *
 * <p>No-ops when {@link ConfiguredJsonSourcesAutoConfiguration#CONFIG_LOCATION_PROPERTY}
 * is unset, so a server distribution that never configured this feature is
 * completely unaffected by this jar being present on its loader path.
 */
public final class ConfiguredJsonSourcesInitializer
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    /** Mirrors {@code dataprism.transport.fixture-development}; see {@link ConfiguredJsonSources#fromYaml(InputStream, boolean)}. */
    private static final String FIXTURE_DEVELOPMENT_PROPERTY = "dataprism.transport.fixture-development";

    /** The optional global default for the outbound correlation header; a source's own key wins. */
    private static final String OUTBOUND_HEADER_PROPERTY = "dataprism.correlation.outbound.header";

    /** The name the auto-configuration's {@code dataPrismJsonSourcesServedPreflight} reads, as a literal. */
    static final String SERVED_LOCATIONS_BEAN = "dataPrismConfiguredJsonSourceLocations";

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        Environment environment = context.getEnvironment();
        List<String> locations = locations(environment);
        if (locations.isEmpty()) {
            return;
        }

        Loaded loaded = load(environment);
        ConfiguredJsonSourcesConfig config = loaded.config();
        rejectTransportDisagreement(environment, config);
        ConfigurableListableBeanFactory beanFactory = context.getBeanFactory();

        RestClient client = config.tlsConfigured()
                ? mutualTls(config.tls(), loaded.tlsLocation())
                : RestClient.create();
        // Not an autowire candidate: it must not compete with the application's own RestClient injected by type.
        RootBeanDefinition clientDefinition = new RootBeanDefinition(RestClient.class, () -> client);
        clientDefinition.setAutowireCandidate(false);
        ((BeanDefinitionRegistry) beanFactory)
                .registerBeanDefinition("dataPrismConfiguredJsonSourcesRestClient", clientDefinition);

        // By name, so the registration order does not depend on the order of the files.
        for (Map.Entry<String, ConfiguredJsonSource> entry : new TreeMap<>(config.sources()).entrySet()) {
            beanFactory.registerSingleton("dataPrismConfiguredJsonSource_" + entry.getKey(),
                    new ConfiguredJsonDataSourceAdapter(entry.getValue(), client));
        }

        // What the auto-configuration's preflight compares the property against. Not an autowire candidate, so it
        // cannot compete with the application's own List<String>.
        RootBeanDefinition served = new RootBeanDefinition(List.class, () -> locations);
        served.setAutowireCandidate(false);
        ((BeanDefinitionRegistry) beanFactory).registerBeanDefinition(SERVED_LOCATIONS_BEAN, served);
    }

    @Delimiter(Delimiter.NONE)
    private static final List<String> NO_DELIMITER_CARRIER = List.of();

    private static final Annotation NO_DELIMITER;

    static {
        try {
            NO_DELIMITER = ConfiguredJsonSourcesInitializer.class.getDeclaredField("NO_DELIMITER_CARRIER")
                    .getAnnotation(Delimiter.class);
        } catch (NoSuchFieldException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /**
     * The configured locations: one value or an indexed list, in the order given. A single value is
     * never split at commas (a comma is legal in a path and in user-info, and splitting would show a
     * fragment of a credential, past {@link #describe}'s rule). Blank entries are ignored, so a blank
     * property counts as unset.
     */
    static List<String> locations(Environment environment) {
        Binder binder = Binder.get(environment);
        String property = ConfiguredJsonSourcesAutoConfiguration.CONFIG_LOCATION_PROPERTY;
        // One bind, so normal precedence applies; NONE keeps a single value from being split at commas.
        List<String> configured = binder.bind(property,
                Bindable.listOf(String.class).withAnnotations(NO_DELIMITER)).orElse(List.of());
        return configured.stream()
                .filter(location -> location != null && !location.isBlank())
                .map(String::trim)
                .toList();
    }

    /**
     * Reads and parses every location, each strictly, and joins them. A source name declared in two
     * files refuses startup with {@code DUPLICATE_JSON_SOURCE}, naming the source and neither location.
     * The returned map is unordered ({@code Map.copyOf}); {@link #initialize} sorts by name when it
     * registers the beans, so the file order decides nothing.
     */
    static ConfiguredJsonSourcesConfig loadConfig(Environment environment) {
        return load(environment).config();
    }

    /** The joined configuration, and the shown location of the file holding its {@code tls:} block. */
    private record Loaded(ConfiguredJsonSourcesConfig config, String tlsLocation) {
    }

    private static RestClient mutualTls(TlsSettings tls, String location) {
        try {
            return MutualTlsRestClients.build(tls);
        } catch (StartupRefusalException e) {
            // e.where() names the block or the store: "tls", "tls.key-store", "tls.trust-store" or "tls.store-type".
            throw new StartupRefusalException(e.code(), location + " " + e.where(),
                    e.getMessage().substring(e.code().length() + 2));
        }
    }

    private static Loaded load(Environment environment) {
        List<String> locations = locations(environment);
        boolean fixtureDevelopment = Binder.get(environment)
                .bind(FIXTURE_DEVELOPMENT_PROPERTY, Boolean.class)
                .orElse(false);
        String outboundHeader = bindString(environment, OUTBOUND_HEADER_PROPERTY);

        Map<String, ConfiguredJsonSource> merged = new TreeMap<>();
        TlsSettings tls = null;
        String tlsLocation = "";
        for (String location : locations) {
            ConfiguredJsonSourcesConfig one;
            try (InputStream in = open(location)) {
                one = ConfiguredJsonSources.read(in, fixtureDevelopment, outboundHeader, describe(location));
            } catch (IOException e) {
                // The cause is not chained (its message repeats the raw location) and the location is
                // shown without user-info, query string or fragment.
                throw new StartupRefusalException(ConfiguredJsonSources.FILE_UNREADABLE, describe(location),
                        ConfiguredJsonSourcesAutoConfiguration.CONFIG_LOCATION_PROPERTY
                                + " '" + describe(location) + "' could not be read");
            }
            for (Map.Entry<String, ConfiguredJsonSource> entry : one.sources().entrySet()) {
                if (merged.putIfAbsent(entry.getKey(), entry.getValue()) != null) {
                    // Neither location is named: either may carry a token.
                    throw new StartupRefusalException("DUPLICATE_JSON_SOURCE",
                            ConfiguredJsonSources.at(entry.getKey()), "json source " + StrictYaml.shown(entry.getKey())
                            + " is declared in more than one json-sources file");
                }
            }
            if (one.tls() != null) {
                if (tls != null) {
                    throw new StartupRefusalException(ConfiguredJsonSources.TLS_INVALID,
                            ConfiguredJsonSources.tlsAt(describe(location), ""),
                            "json-sources `tls:` is declared in more than one file; declare it in exactly one");
                }
                tls = one.tls();
                tlsLocation = describe(location);
            }
        }
        if (tls != null && locations.size() > 1) {
            // One client serves every source, so a plaintext source in another file would be dialled with it.
            for (Map.Entry<String, ConfiguredJsonSource> entry : merged.entrySet()) {
                if (!"https".equalsIgnoreCase(entry.getValue().transport().baseUrl().getScheme())) {
                    throw new StartupRefusalException(ConfiguredJsonSources.BASE_URL_INVALID,
                            ConfiguredJsonSources.at(entry.getKey(), "base-url"), "json source "
                            + StrictYaml.shown(entry.getKey())
                            + " base-url must be https when any json-sources file configures `tls:`");
                }
            }
        }
        return new Loaded(new ConfiguredJsonSourcesConfig(merged, tls), tlsLocation);
    }

    /** A bad location can also fail unchecked (a port over 65535); parsing is outside this, so keeps its code. */
    private static InputStream open(String location) throws IOException {
        try {
            return new DefaultResourceLoader().getResource(location).getInputStream();
        } catch (IllegalArgumentException e) {
            throw new IOException("unusable location");
        }
    }

    /**
     * A config location safe to name in a message, safe by construction:
     * <ul>
     *   <li>anything containing {@code @} is never shown (credentials can hide in a form no parser
     *       can be trusted to split);</li>
     *   <li>a location that starts with {@code //}, {@code file://} with a host, and {@code file:} with four
     *       or more slashes are never shown; a backslash counts as a slash;</li>
     *   <li>a {@code classpath:} or {@code file:} location, or a plain path, is cut at the first
     *       {@code ?} or {@code #}; over 64 characters it keeps its end, marked with {@code ...};</li>
     *   <li>any location with a {@code ://} other than after its leading scheme (a quoted URL, say) is
     *       never shown;</li>
     *   <li>any other scheme is reduced to {@code scheme://host[:port]}, never a path (it can embed
     *       a token), user-info, query or fragment.</li>
     * </ul>
     * Limit: for a remote location the host is shown, so a token placed in a host label would appear.
     */
    static String describe(String location) {
        // Windows reads a backslash as a slash, so the remote forms are looked for that way.
        String slashed = location.replace('\\', '/');
        if (location.indexOf('@') >= 0 || slashed.startsWith("//") || REMOTE_FILE.matcher(slashed).lookingAt()) {
            return LOCATION_NOT_SHOWN;
        }
        java.util.regex.Matcher scheme = SCHEME.matcher(location);
        boolean hasScheme = scheme.lookingAt() && scheme.group(1).length() > 1;
        boolean local = hasScheme
                && (scheme.group(1).equalsIgnoreCase("classpath") || scheme.group(1).equalsIgnoreCase("file"));
        if (slashed.indexOf("://", hasScheme ? scheme.end() : 0) >= 0) {
            return LOCATION_NOT_SHOWN;
        }
        if (!hasScheme || local) {
            int cut = indexOfAny(location, '?', '#');
            return shownEnd(cut < 0 ? location : location.substring(0, cut));
        }
        try {
            URI uri = new URI(location);
            if (uri.getHost() == null || uri.getScheme() == null) {
                return LOCATION_NOT_SHOWN;
            }
            return StrictYaml.shown(uri.getScheme() + "://" + uri.getHost()
                    + (uri.getPort() >= 0 ? ":" + uri.getPort() : ""));
        } catch (URISyntaxException e) {
            return LOCATION_NOT_SHOWN;
        }
    }

    /** As {@link StrictYaml#shown}, but a long path keeps its end, where the file name is. */
    private static String shownEnd(String path) {
        if (path.codePointCount(0, path.length()) <= 64) {
            return StrictYaml.shown(path);
        }
        return "..." + StrictYaml.shown(path.substring(path.offsetByCodePoints(path.length(), -61)));
    }

    private static final java.util.regex.Pattern SCHEME = java.util.regex.Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]*):");

    /** {@code file://} with a host, or a network share written after four or more slashes. */
    private static final java.util.regex.Pattern REMOTE_FILE =
            java.util.regex.Pattern.compile("(?i)file:(//[^/?#]|////)");

    static final String LOCATION_NOT_SHOWN = "<location not shown>";

    private static int indexOfAny(String text, char first, char second) {
        int a = text.indexOf(first);
        int b = text.indexOf(second);
        return a < 0 ? b : b < 0 ? a : Math.min(a, b);
    }

    /**
     * {@code DataPrismContractValidator} (owned by the base auto-configuration
     * module, not this one) no longer requires a {@code dataprism.sources}
     * entry for a {@code DataSourceAdapter} bean this initializer registers: a
     * configured JSON source's transport is stated exactly once, here,
     * authoritatively, in {@code json-sources:}. An earlier task made the
     * cross-name check unconditional and could not relax it without editing a
     * module it did not own; this one owns both, and the cross-check itself
     * has been narrowed instead (see {@code DataPrismContractValidator
     * .validateIntegrations}) so the duplicate entry is no longer needed to
     * satisfy it.
     *
     * <p>Nothing stops an operator from also naming the source under {@code
     * dataprism.sources} — the field still exists, unconditionally optional now
     * rather than required — and if they do, this method still refuses startup
     * the moment the two disagree, naming the source and the two properties but neither URL, since the validated URL
     * silently losing to the one {@link ConfiguredJsonDataSourceAdapter}
     * actually dials would otherwise go unnoticed.
     */
    private static void rejectTransportDisagreement(Environment environment, ConfiguredJsonSourcesConfig config) {
        for (Map.Entry<String, ConfiguredJsonSource> entry : config.sources().entrySet()) {
            String name = entry.getKey();
            URI declaredHere = entry.getValue().transport().baseUrl();
            // Exactly the names the bind below cannot take, so no name that starts is refused (D9).
            if (!ConfigurationPropertyName.isValid("dataprism.sources." + name + ".base-url")) {
                throw new StartupRefusalException("INVALID_SOURCE_NAME", ConfiguredJsonSources.at(name),
                        "json source " + StrictYaml.shown(name) + " has a name that cannot be used in a property"
                                + " name; use lower-case letters, digits and '-', starting with a letter");
            }
            String declaredElsewhereRaw = bindString(environment, "dataprism.sources." + name + ".base-url");
            if (declaredElsewhereRaw == null || declaredElsewhereRaw.isBlank()) {
                continue;
            }
            URI declaredElsewhere;
            try {
                declaredElsewhere = new URI(declaredElsewhereRaw);
            } catch (URISyntaxException e) {
                declaredElsewhere = null;
            }
            if (!declaredHere.equals(declaredElsewhere)) {
                // Neither URL is repeated: either may carry user-info.
                String shownName = StrictYaml.shown(name);
                throw new StartupRefusalException(ConfiguredJsonSources.BASE_URL_MISMATCH,
                        ConfiguredJsonSources.at(name, "base-url"),
                        "json source " + shownName + " base-url disagrees: json-sources "
                        + "declares one transport but dataprism.sources." + shownName + ".base-url declares another"
                        + "; these must name the same transport");
            }
        }
    }

    /**
     * Reads one {@code dataprism.*} property the same way {@code
     * @ConfigurationProperties} does: through {@link Binder}'s relaxed binding,
     * not {@link Environment#getProperty}.
     *
     * <p>{@code Environment#getProperty}, on a bare {@link
     * org.springframework.core.env.SystemEnvironmentPropertySource}, already
     * resolves a dotted name against the literal uppercased form with every
     * {@code .} and {@code -} substituted by {@code _}: {@code
     * dataprism.sources.customers.base-url} matches {@code
     * DATAPRISM_SOURCES_CUSTOMERS_BASE_URL} through either call, Binder or not.
     * What it cannot see is the hyphen <em>dropped</em> rather than
     * substituted — {@code DATAPRISM_SOURCES_CUSTOMERS_BASEURL} — which is
     * {@code compose.yaml}'s own documented convention (see its comment
     * there) and the form {@link Binder}'s relaxed matching additionally
     * accepts. A raw {@code getProperty} call here meant this exact property,
     * paired against {@code dataprism.sources.<name>.base-url}, could never be
     * read back in that specific form, and the disagreement check built on it
     * looked satisfied by an absent value it never actually saw.
     *
     * <p>In a full {@code SpringApplication} bootstrap, {@code
     * ConfigDataEnvironmentPostProcessor} already attaches a relaxed-binding
     * -aware property source to the environment before any {@code
     * ApplicationContextInitializer} — this one included — ever runs, which
     * makes even a plain {@code getProperty} call relaxed-binding-aware by the
     * time this class's {@code initialize} executes in the packaged server.
     * That does not make the raw call correct: it means this class's own
     * correctness was, until this method existed, an accident of when
     * something else in the startup sequence happens to run, not a property
     * of this code. Calling {@link Binder} directly removes that dependency on
     * an unrelated part of the bootstrap sequence having already run first.
     */
    private static String bindString(Environment environment, String propertyName) {
        return Binder.get(environment).bind(propertyName, String.class).orElse(null);
    }
}
