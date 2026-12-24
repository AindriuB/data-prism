package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.connectors.rest.jsonpath.JsonPath;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.spi.ChainableField;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.model.StrictYaml;
import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import io.github.aindriub.dataprism.core.spi.CostHint;
import io.github.aindriub.dataprism.core.spi.FreshnessHint;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.SourceDescription;

import tools.jackson.core.JacksonException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Loads configuration-driven JSON REST sources from YAML.
 *
 * <p>This is a separate configuration surface from {@link RestSources}, read
 * from its own {@code json-sources:} root key, never from {@code sources:}. That
 * separation is deliberate: docs/configuration.md is explicit that generic JSON
 * sources are not a hidden interpretation of the Java-first vocabulary, and
 * mixing the two root keys would make a typo in one file capable of turning a
 * reviewed Java-first source into an unreviewed generic one.
 *
 * <p>Every property this mode can ever emit for a source must be named in that
 * source's {@code fields:} map, including the field carrying the subject
 * identifier. There is no default that lets a property through unclassified:
 * an entry not listed here never reaches {@link ConfiguredJsonFieldMetadataResolver}
 * and is refused by {@link io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine}
 * as an unknown field before anything is returned.
 */
public final class ConfiguredJsonSources {

    private static final Set<String> SOURCE_KEYS =
            Set.of("base-url", "path", "timeout", "model-version", "subject-json-path", "fields",
                    "nested-catalogues", "description", OutboundCorrelationHeader.KEY);
    private static final Set<String> DESCRIPTION_KEYS =
            Set.of("entity-types", "alias-description", "real-description", "input-keys", "cost", "freshness",
                    "namespace-types");
    private static final Set<String> IDENTIFIER_FIELD_KEYS = Set.of("identifier", "chainable", "keyNamespace");
    private static final Set<String> NON_SENSITIVE_FIELD_KEYS = Set.of("nonSensitive");
    private static final Set<String> SENSITIVE_FIELD_KEYS =
            Set.of("classifications", "namespace", "action");

    /** A source or field written in the retired two-grammar nesting. */
    static final String NESTED_RETIRED = "JSON_SOURCE_NESTED_CATALOGUE_RETIRED";
    static final String CONFIG_INVALID = "JSON_SOURCE_CONFIG_INVALID";
    static final String FIELD_INVALID = "JSON_SOURCE_FIELD_INVALID";
    static final String TIMEOUT_INVALID = "JSON_SOURCE_TIMEOUT_INVALID";
    static final String BASE_URL_INVALID = "JSON_SOURCE_BASE_URL_INVALID";
    static final String BASE_URL_MISMATCH = "JSON_SOURCE_BASE_URL_MISMATCH";
    static final String PATH_INVALID = "JSON_SOURCE_PATH_INVALID";
    static final String TLS_INVALID = "JSON_SOURCE_TLS_INVALID";
    static final String TLS_UNUSABLE = "JSON_SOURCE_TLS_UNUSABLE";
    static final String FILE_UNREADABLE = "JSON_SOURCE_FILE_UNREADABLE";

    private static final String SUBJECT = "{subject}";

    /** The codes of the shared readers, which throw a plain {@link IllegalArgumentException}. */
    private static final Set<String> TRANSLATED = Set.of(StrictYaml.DUPLICATE_KEY, StrictYaml.UNKNOWN_KEY,
            StrictYaml.TRAILING_CONTENT, StrictYaml.NON_STRING_SCALAR, StrictYaml.INVALID_BOOLEAN,
            StrictYaml.UNSUPPORTED_YAML, StrictYaml.INVALID_SHAPE, StrictYaml.NULL_LIKE_SCALAR,
            OutboundCorrelationHeader.CODE);

    private static final String KIND = "configured JSON source configuration";
    private static final Set<String> ROOT_KEYS = Set.of("json-sources", "tls");

    private ConfiguredJsonSources() {
    }

    public static ConfiguredJsonSourcesConfig fromYaml(InputStream in) {
        return fromYaml(in, false);
    }

    /**
     * @param fixtureDevelopment mirrors {@code dataprism.transport.fixture-development},
     *                           the one narrow exception {@code
     *                           DataPrismProperties.trustedUri} grants a Java-first
     *                           source's {@code dataprism.sources.<name>.base-url}: a
     *                           plaintext {@code http} base URL is permitted only for
     *                           a loopback host ({@code localhost} or {@code 127.0.0.1})
     *                           and only when this is set. Every other base URL,
     *                           regardless of this flag, must be {@code https}. False
     *                           is the default every caller except a fixture harness
     *                           wants; the standalone server distribution never sets
     *                           it, since fixture development is stdio-only and
     *                           refused outright for an HTTP-transport deployment.
     */
    @SuppressWarnings("unchecked")
    public static ConfiguredJsonSourcesConfig fromYaml(InputStream in, boolean fixtureDevelopment) {
        return fromYaml(in, fixtureDevelopment, null);
    }

    /**
     * @param defaultCorrelationHeader the global {@code dataprism.correlation.outbound.header},
     *                                 used by every source without its own
     *                                 {@code correlation-header}; null for none
     */
    @SuppressWarnings("unchecked")
    public static ConfiguredJsonSourcesConfig fromYaml(InputStream in, boolean fixtureDevelopment,
                                                       String defaultCorrelationHeader) {
        return read(in, fixtureDevelopment, defaultCorrelationHeader, "");
    }

    /**
     * @param location the file's location as it may be shown, which starts the {@code where} of a refusal that no
     *                 one source causes; empty when there is none
     */
    @SuppressWarnings("unchecked")
    static ConfiguredJsonSourcesConfig read(InputStream in, boolean fixtureDevelopment,
                                            String defaultCorrelationHeader, String location) {
        coded("dataprism.correlation.outbound.header", () -> OutboundCorrelationHeader.validate(
                defaultCorrelationHeader, "the global outbound header default", 0));
        byte[] bytes;
        try {
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new StartupRefusalException(FILE_UNREADABLE, location,
                    "configured JSON source configuration could not be read");
        }
        Map<String, Object> root;
        AtomicReference<String> refusedAt = new AtomicReference<>("");
        try {
            root = coded(() -> keyAt(location, refusedAt.get()),
                    () -> StrictYaml.readMapping(new ByteArrayInputStream(bytes), KIND, refusedAt::set));
        } catch (UncheckedIOException e) {
            // No cause: the parser's message quotes the file. Only its line number is kept.
            int line = syntaxErrorLine(e);
            // The line goes into where(), which the failure analyzer prints; the message is not printed.
            throw new StartupRefusalException(CONFIG_INVALID,
                    line == 0 || location.isEmpty() ? location : location + ", at or after line " + line,
                    KIND + " could not be read as a YAML mapping"
                            + (line == 0 ? "" : "; syntax error at or after line " + line));
        }
        if (root == null) {
            throw new StartupRefusalException(CONFIG_INVALID, location, KIND + " has no `json-sources` section");
        }
        onlyKeys(root.keySet(), ROOT_KEYS, KIND, key -> keyAt(location, StrictYaml.shown(key)));

        Object sources = root.get("json-sources");
        if (!(sources instanceof Map<?, ?> map) || map.isEmpty()) {
            throw new StartupRefusalException(CONFIG_INVALID, location, KIND + " has no `json-sources` section");
        }

        TlsSettings tls = tls(root, location);

        Map<String, ConfiguredJsonSource> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = String.valueOf(entry.getKey());
            if (name.isBlank()) {
                throw new StartupRefusalException(CONFIG_INVALID, location, "a json-sources entry has a blank name");
            }
            if (!(entry.getValue() instanceof Map<?, ?> body)) {
                throw new StartupRefusalException(CONFIG_INVALID, at(name),
                        "json source " + StrictYaml.shown(name) + " is not a mapping");
            }
            out.put(name, source(name, (Map<String, Object>) body, fixtureDevelopment, tls != null,
                    defaultCorrelationHeader, bytes));
        }
        return new ConfiguredJsonSourcesConfig(Map.copyOf(out), tls);
    }

    private static int syntaxErrorLine(UncheckedIOException failure) {
        for (Throwable t = failure.getCause(); t != null; t = t.getCause()) {
            if (t instanceof JacksonException parser && parser.getLocation() != null
                    && parser.getLocation().getLineNr() > 0) {
                return parser.getLocation().getLineNr();
            }
        }
        return 0;
    }

    /** {@link RestSources#tls}, with every condition refused here first so that it carries a code. */
    private static TlsSettings tls(Map<String, Object> root, String location) {
        String block = tlsAt(location, "");
        Map<String, Object> body = coded(block,
                () -> StrictYaml.optionalMapping(root, "tls", "tls configuration", true));
        if (body == null) {
            return null;
        }
        onlyKeys(body.keySet(), RestSources.TLS_KEYS, "tls configuration",
                key -> tlsAt(location, StrictYaml.shown(key)));
        Map<String, String> values = new LinkedHashMap<>();
        for (String key : List.of("key-store", "key-store-password-env", "trust-store", "trust-store-password-env",
                "store-type")) {
            values.put(key, required(body, key, TLS_INVALID, tlsAt(location, key), "tls configuration"));
        }
        for (String key : List.of("key-store", "trust-store")) {
            try {
                Path.of(values.get(key));
            } catch (InvalidPathException e) {
                throw new StartupRefusalException(TLS_INVALID, tlsAt(location, key),
                        "tls configuration has an unparseable " + key + " path");
            }
        }
        for (String key : List.of("key-store-password-env", "trust-store-password-env")) {
            if (System.getenv(values.get(key)) == null) {
                // The variable's name is not repeated: a password can be pasted where the name belongs.
                throw new StartupRefusalException(TLS_UNUSABLE, tlsAt(location, key),
                        "the environment variable named by " + key + " is not set");
            }
        }
        return RestSources.tls(root);
    }

    /** {@code where} for the {@code tls:} block or one of its keys; empty for a caller with no location. */
    static String tlsAt(String location, String key) {
        return location.isEmpty() ? "" : location + " tls" + (key.isEmpty() ? "" : "." + key);
    }

    /** {@code where} for the key at {@code path} of the whole file; an empty path or location is left out. */
    private static String keyAt(String location, String path) {
        return path.isEmpty() ? location : (location.isEmpty() ? "" : location + ", ") + "key " + path;
    }

    /** {@code where} for one source. */
    static String at(String name) {
        return StrictYaml.shown(name);
    }

    /** {@code where} for one key of one source. */
    static String at(String name, Object key) {
        return StrictYaml.shown(name) + " " + StrictYaml.shown(key);
    }

    /** {@code where} for one key of the block that {@code at} names. */
    private static String under(String at, Object key) {
        return at + "." + StrictYaml.shown(key);
    }

    private static <T> T coded(String where, Supplier<T> read) {
        return coded(() -> where, read);
    }

    /** Runs a shared reader and gives its coded refusal the core type and a {@code where}, asked for only then. */
    private static <T> T coded(Supplier<String> where, Supplier<T> read) {
        try {
            return read.get();
        } catch (IllegalArgumentException e) {
            String message = String.valueOf(e.getMessage());
            int colon = message.indexOf(": ");
            if (colon > 0 && TRANSLATED.contains(message.substring(0, colon))) {
                throw new StartupRefusalException(message.substring(0, colon), where.get(),
                        message.substring(colon + 2));
            }
            throw e;
        }
    }

    private static void onlyKeys(Set<?> present, Set<String> allowed, String what, Function<Object, String> where) {
        for (Object key : present) {
            if (!allowed.contains(String.valueOf(key))) {
                coded(where.apply(key), () -> {
                    StrictYaml.requireOnlyKeys(Set.of(key), allowed, what);
                    return null;
                });
            }
        }
    }

    private static String required(Map<String, Object> body, String key, String code, String where, String context) {
        Object value = body.get(key);
        String text = value == null ? "" : coded(where, () -> StrictYaml.text(value, context + " " + key));
        if (text.isBlank()) {
            throw new StartupRefusalException(code, where, context + " has no " + key);
        }
        return text;
    }

    @SuppressWarnings("unchecked")
    private static ConfiguredJsonSource source(String name, Map<String, Object> body,
                                               boolean fixtureDevelopment, boolean tlsConfigured,
                                               String defaultCorrelationHeader, byte[] yaml) {
        String who = "json source " + StrictYaml.shown(name);
        onlyKeys(body.keySet(), SOURCE_KEYS, who, key -> at(name, key));

        String baseUrl = required(body, "base-url", BASE_URL_INVALID, at(name, "base-url"), who);
        String path = required(body, "path", PATH_INVALID, at(name, "path"), who);
        String modelVersion = required(body, "model-version", CONFIG_INVALID, at(name, "model-version"), who);
        String subjectJsonPath = required(body, "subject-json-path", ConfiguredJsonPaths.SUBJECT_INVALID,
                at(name, "subject-json-path"), who);
        Object timeoutNode = body.get("timeout");
        if (timeoutNode == null) {
            throw new StartupRefusalException(TIMEOUT_INVALID, at(name, "timeout"), who
                    + " has no timeout; this mode requires an explicit bounded timeout, it does not default one");
        }

        String timeoutRaw = coded(at(name, "timeout"), () -> StrictYaml.text(timeoutNode, who + " timeout"));

        URI baseUri;
        try {
            baseUri = new URI(baseUrl);
        } catch (URISyntaxException e) {
            // No cause: URISyntaxException's message repeats the whole input, user-info included.
            throw new StartupRefusalException(BASE_URL_INVALID, at(name, "base-url"),
                    who + " has an unparseable base-url");
        }
        // The same gate a Java-first source's dataprism.sources.<name>.base-url must
        // clear (DataPrismProperties.trustedUri), reimplemented here rather than
        // depended on. Unconditional, regardless of the fixture-development
        // exception below: embedded credentials, a query string or a fragment
        // have no legitimate place in a server-owned base URL, and RestSource's
        // own validation does not check for them.
        if (baseUri.getUserInfo() != null || baseUri.getRawQuery() != null || baseUri.getRawFragment() != null) {
            throw new StartupRefusalException(BASE_URL_INVALID, at(name, "base-url"),
                    who + " base-url must not carry user-info, a query string or a fragment");
        }
        // A plaintext base URL is refused unless this is fixture development and
        // the host is loopback, and a tls: block always closes even that
        // exception, since configuring mTLS material for a plaintext connection
        // makes no sense.
        boolean permitPlaintextLoopback = fixtureDevelopment && !tlsConfigured && isLoopback(baseUri.getHost());
        boolean requireHttps = !permitPlaintextLoopback;

        String correlationHeader = coded(at(name, OutboundCorrelationHeader.KEY), () -> RestSources.correlationHeader(
                name, body, defaultCorrelationHeader, "json-sources", yaml));
        Duration timeout;
        try {
            timeout = Duration.parse(timeoutRaw);
        } catch (DateTimeParseException e) {
            // No cause: its message repeats the value.
            throw new StartupRefusalException(TIMEOUT_INVALID, at(name, "timeout"),
                    who + " has an unparseable timeout; use ISO-8601, e.g. PT2S");
        }
        checkTransport(name, baseUri, path, timeout, requireHttps);
        RestSource transport = new RestSource(name, baseUri, path, timeout, requireHttps, correlationHeader);

        if (body.containsKey("nested-catalogues")) {
            throw retired(at(name, "nested-catalogues"), who + " declares nested-catalogues");
        }

        Object fieldsNode = body.get("fields");
        if (!(fieldsNode instanceof Map<?, ?> fieldsMap) || fieldsMap.isEmpty()) {
            throw new StartupRefusalException(CONFIG_INVALID, at(name, "fields"), who
                    + " has no fields catalogue; every value this source may ever emit, including its subject,"
                    + " must be named here");
        }

        SourceDescription description = description(name, body);

        Map<String, KeyNamespace> chainables = new LinkedHashMap<>();
        Map<String, FieldMetadata> fields = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : fieldsMap.entrySet()) {
            // Parses the key (null, malformed or unsupported refuses with its own code); the path itself is
            // checked against the whole set when the source is built.
            JsonPath fieldPath = ConfiguredJsonPaths.parse(name, entry.getKey());
            String fieldName = String.valueOf(entry.getKey());
            if (!(entry.getValue() instanceof Map<?, ?> fieldBody)) {
                throw new StartupRefusalException(FIELD_INVALID, at(name, fieldName),
                        who + " field " + StrictYaml.shown(fieldName) + " is not a mapping");
            }
            fields.put(fieldName, field(name, fieldName, fieldPath, (Map<String, Object>) fieldBody, chainables));
        }

        List<ChainableField> chainableFields = new ArrayList<>();
        chainables.forEach((field, ns) -> chainableFields.add(new ChainableField(field, ns, false)));
        return new ConfiguredJsonSource(transport, modelVersion, subjectJsonPath, fields, description, chainableFields);
    }

    /** What {@link RestSource} checks, refused here first with a code. */
    private static void checkTransport(String name, URI baseUrl, String path, Duration timeout,
                                       boolean requireHttps) {
        String who = "json source " + StrictYaml.shown(name);
        String scheme = baseUrl.getScheme();
        String url = !"http".equals(scheme) && !"https".equals(scheme) ? "base-url must be http or https"
                : requireHttps && scheme.equals("http") ? "requires https but its base-url is plaintext http"
                : baseUrl.getHost() == null ? "base-url has no host" : null;
        if (url != null) {
            throw new StartupRefusalException(BASE_URL_INVALID, at(name, "base-url"), who + " " + url);
        }
        int first = path.indexOf(SUBJECT);
        if (first < 0 || first != path.lastIndexOf(SUBJECT)) {
            throw new StartupRefusalException(PATH_INVALID, at(name, "path"),
                    who + " path must contain " + SUBJECT + " exactly once");
        }
        if (!SourcePathCheck.isUnderBaseUrl(baseUrl, path)) {
            throw new StartupRefusalException(PATH_INVALID, at(name, "path"), who + " path must be a path under"
                    + " base-url, with " + SUBJECT + " as its only variable, before any #");
        }
        if (timeout.isZero() || timeout.isNegative()) {
            throw new StartupRefusalException(TIMEOUT_INVALID, at(name, "timeout"), who + " timeout must be positive");
        }
    }

    private static StartupRefusalException retired(String where, String what) {
        return new StartupRefusalException(NESTED_RETIRED, where, what + "; nested catalogues"
                + " were replaced by restricted JSONPath keys in `fields:`, for example `$.address.city` or"
                + " `$.orders[*].sku`. See the migration note for the same catalogue in path form");
    }

    private static final String INVALID_DESCRIPTION = "INVALID_SOURCE_DESCRIPTION";

    /**
     * The optional {@code description:} block. Messages name the source and the key, never a value:
     * description text is operator prose and must not reach a log through a parser message.
     */
    private static SourceDescription description(String sourceName, Map<String, Object> body) {
        if (!body.containsKey("description")) {
            return SourceDescription.undeclared();
        }
        String where = "json source " + StrictYaml.shown(sourceName) + " description";
        String at = at(sourceName, "description");
        if (!(body.get("description") instanceof Map<?, ?> raw)) {
            throw new StartupRefusalException(StrictYaml.INVALID_SHAPE, at, where + " must be a mapping");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> block = (Map<String, Object>) raw;
        onlyKeys(block.keySet(), DESCRIPTION_KEYS, where, key -> under(at, key));

        Set<String> entityTypes = new LinkedHashSet<>();
        List<Object> types = coded(at + ".entity-types",
                () -> StrictYaml.optionalList(block, "entity-types", where));
        if (types != null) {
            for (Object type : types) {
                if (!entityTypes.add(coded(at + ".entity-types",
                        () -> StrictYaml.text(type, where + ".entity-types")))) {
                    throw new StartupRefusalException(INVALID_DESCRIPTION, at + ".entity-types", where
                            + ".entity-types has a duplicate entry");
                }
            }
        }
        List<KeyNamespace> inputKeys = new ArrayList<>();
        List<Object> keys = coded(at + ".input-keys",
                () -> StrictYaml.optionalList(block, "input-keys", where));
        if (keys != null) {
            for (Object key : keys) {
                String text = coded(at + ".input-keys", () -> StrictYaml.text(key, where + ".input-keys"));
                KeyNamespace namespace;
                try {
                    namespace = new KeyNamespace(text);
                } catch (IllegalArgumentException e) {
                    throw new StartupRefusalException(INVALID_DESCRIPTION, at + ".input-keys", where
                            + ".input-keys has an entry that is not a key namespace");
                }
                if (inputKeys.contains(namespace)) {
                    throw new StartupRefusalException(INVALID_DESCRIPTION, at + ".input-keys", where
                            + ".input-keys has a duplicate entry");
                }
                inputKeys.add(namespace);
            }
        }
        Map<KeyNamespace, String> namespaceTypes = new LinkedHashMap<>();
        Map<String, Object> mapped = coded(at + ".namespace-types",
                () -> StrictYaml.optionalMapping(block, "namespace-types", where));
        if (mapped != null) {
            for (Map.Entry<String, Object> entry : mapped.entrySet()) {
                String type = coded(at + ".namespace-types",
                        () -> StrictYaml.text(entry.getValue(), where + ".namespace-types"));
                try {
                    namespaceTypes.put(new KeyNamespace(entry.getKey()), type);
                } catch (IllegalArgumentException e) {
                    throw new StartupRefusalException(INVALID_DESCRIPTION, at + ".namespace-types", where
                            + ".namespace-types has a key that is not a key namespace");
                }
            }
        }
        String alias = coded(at + ".alias-description",
                () -> StrictYaml.optionalString(block, "alias-description", where));
        String real = coded(at + ".real-description",
                () -> StrictYaml.optionalString(block, "real-description", where));
        CostHint cost = hint(CostHint.class, block, "cost", where, at);
        FreshnessHint freshness = hint(FreshnessHint.class, block, "freshness", where, at);
        try {
            return new SourceDescription(entityTypes, alias, real, inputKeys, cost, freshness, namespaceTypes);
        } catch (IllegalArgumentException e) {
            // SourceDescription's messages carry no value; this one adds only where.
            throw new StartupRefusalException(INVALID_DESCRIPTION, at, where + " is not valid: " + e.getMessage());
        }
    }

    private static <E extends Enum<E>> E hint(Class<E> type, Map<String, Object> block, String key, String where,
                                              String at) {
        if (!block.containsKey(key)) {
            return null;
        }
        String text = coded(at + "." + key, () -> StrictYaml.text(block.get(key), where + "." + key));
        try {
            return Enum.valueOf(type, text.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            // The value is not repeated.
            throw new StartupRefusalException(INVALID_DESCRIPTION, at + "." + key, where + "." + key
                    + " is not one of the allowed values");
        }
    }

    private static StartupRefusalException invalidChainable(String at, String where, String reason) {
        return new StartupRefusalException("INVALID_CHAINABLE_FIELD", at, where + " " + reason);
    }

    /**
     * One {@code fields:} entry. The key was already parsed as a path; chainable fields are named in the
     * dotted form a {@code ChainableField} carries.
     */
    private static FieldMetadata field(String sourceName, String fieldName, JsonPath path, Map<String, Object> body,
                                       Map<String, KeyNamespace> chainables) {
        String where = "json source " + StrictYaml.shown(sourceName) + " field " + StrictYaml.shown(fieldName);
        String at = at(sourceName, fieldName);
        boolean identifier = body.containsKey("identifier");
        boolean nonSensitive = body.containsKey("nonSensitive");
        boolean sensitive = body.containsKey("classifications") || body.containsKey("namespace")
                || body.containsKey("action");

        if (body.containsKey("nested")) {
            throw retired(at, where + " states `nested:`");
        }
        if ((body.containsKey("chainable") || body.containsKey("keyNamespace")) && !identifier) {
            throw invalidChainable(at, where, "is chainable, but only an `identifier: true` entry of `fields:` may be");
        }

        if ((identifier ? 1 : 0) + (nonSensitive ? 1 : 0) + (sensitive ? 1 : 0) != 1) {
            throw new StartupRefusalException(FIELD_INVALID, at, where + " must state exactly one of:"
                    + " `identifier: true`, `nonSensitive: <reason>`,"
                    + " or classifications (with optional namespace/action)");
        }

        if (identifier) {
            onlyKeys(body.keySet(), IDENTIFIER_FIELD_KEYS, where, key -> under(at, key));
            if (!coded(at, () -> StrictYaml.optionalBoolean(body, "identifier", where))) {
                throw new StartupRefusalException(FIELD_INVALID, at, where + " sets identifier: false;"
                        + " remove the key entirely instead of stating a negative");
            }
            if (body.containsKey("chainable") || body.containsKey("keyNamespace")) {
                if (!body.containsKey("chainable") || !body.containsKey("keyNamespace")
                        || !Boolean.TRUE.equals(coded(at, () -> StrictYaml.optionalBoolean(body, "chainable", where)))) {
                    throw invalidChainable(at, where, "must state `chainable: true` together with a `keyNamespace`");
                }
                if (!ConfiguredJsonPaths.keysOnly(path)) {
                    throw new StartupRefusalException(ConfiguredJsonPaths.CHAINABLE_WILDCARD, at, where
                            + " is chainable but its path has [*]; a link is issued from one value, so the"
                            + " identifier a link is issued from must not sit in an array");
                }
                String dotted = ConfiguredJsonPaths.chainablePath(fieldName);
                if (dotted == null) {
                    throw invalidChainable(at, where, "has a path with a key that is not a plain name");
                }
                String namespace = coded(at,
                        () -> StrictYaml.text(body.get("keyNamespace"), where + " keyNamespace"));
                try {
                    chainables.put(dotted, new KeyNamespace(namespace));
                } catch (IllegalArgumentException e) {
                    throw invalidChainable(at, where, "has a keyNamespace that is not a key namespace");
                }
            }
            return new FieldMetadata(fieldName, true, FieldMetadata.SELF, List.of(),
                    PrivacyNamespace.NONE, null, "", null, String.class, null);
        }

        if (nonSensitive) {
            onlyKeys(body.keySet(), NON_SENSITIVE_FIELD_KEYS, where, key -> under(at, key));
            String reason = coded(at, () -> StrictYaml.text(body.get("nonSensitive"), where + " nonSensitive"));
            if (reason.isBlank()) {
                throw new StartupRefusalException(FIELD_INVALID, at, where + " has a blank nonSensitive reason");
            }
            return new FieldMetadata(fieldName, false, null, List.of(), PrivacyNamespace.NONE,
                    null, "", reason, String.class, null);
        }

        onlyKeys(body.keySet(), SENSITIVE_FIELD_KEYS, where, key -> under(at, key));
        List<DataClassification> classifications = new ArrayList<>();
        Object raw = body.get("classifications");
        if (raw instanceof List<?> list) {
            if (list.isEmpty()) {
                throw new StartupRefusalException(FIELD_INVALID, at, where + " has an empty classifications list");
            }
            for (Object value : list) {
                classifications.add(known(DataClassification.class, at, where + ".classifications",
                        () -> StrictYaml.enumValue(DataClassification.class, value, where + ".classifications")));
            }
        } else if (raw != null) {
            classifications.add(known(DataClassification.class, at, where + ".classifications",
                    () -> StrictYaml.enumValue(DataClassification.class, raw, where + ".classifications")));
        } else if (body.containsKey("classifications")) {
            throw new StartupRefusalException(StrictYaml.NON_STRING_SCALAR, at, where
                    + " classifications must be a quoted string");
        } else {
            throw new StartupRefusalException(FIELD_INVALID, at, where + " has no classifications");
        }

        PrivacyNamespace namespace = body.containsKey("namespace")
                ? known(PrivacyNamespace.class, at, where + ".namespace",
                        () -> StrictYaml.optionalEnum(PrivacyNamespace.class, body, "namespace", where + ".namespace"))
                : PrivacyNamespace.NONE;
        PrivacyAction action = body.containsKey("action")
                ? known(PrivacyAction.class, at, where + ".action",
                        () -> StrictYaml.optionalEnum(PrivacyAction.class, body, "action", where + ".action"))
                : PrivacyAction.REDACT;

        return new FieldMetadata(fieldName, false, null, classifications, namespace, action,
                "", null, String.class, null);
    }

    /** Exactly the two hosts {@code DataPrismProperties.trustedUri} treats as local. */
    private static boolean isLoopback(String host) {
        return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host);
    }

    /** An enum read whose own refusal of an unknown constant quotes the value, which is dropped here. */
    private static <E extends Enum<E>> E known(Class<E> type, String at, String what, Supplier<E> read) {
        try {
            return coded(at, read);
        } catch (StartupRefusalException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new StartupRefusalException(FIELD_INVALID, at, what + " is an unknown " + type.getSimpleName());
        }
    }
}
