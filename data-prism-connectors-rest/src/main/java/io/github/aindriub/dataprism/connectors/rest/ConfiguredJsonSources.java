package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.connectors.rest.jsonpath.JsonPath;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.spi.ChainableField;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.model.StrictYaml;
import io.github.aindriub.dataprism.core.spi.CostHint;
import io.github.aindriub.dataprism.core.spi.FreshnessHint;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.SourceDescription;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
        OutboundCorrelationHeader.validate(defaultCorrelationHeader, "the global outbound header default", 0);
        byte[] bytes;
        try {
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("configured JSON source configuration could not be read", e);
        }
        Map<String, Object> root = StrictYaml.readMapping(bytes, KIND);
        if (root == null) {
            throw new IllegalArgumentException(
                    "JSON_SOURCE_CONFIG_INVALID: configured JSON source configuration has no `json-sources` section");
        }
        StrictYaml.requireOnlyKeys(root.keySet(), ROOT_KEYS, KIND);

        Object sources = root.get("json-sources");
        if (!(sources instanceof Map<?, ?> map) || map.isEmpty()) {
            throw new IllegalArgumentException(
                    "JSON_SOURCE_CONFIG_INVALID: configured JSON source configuration has no `json-sources` section");
        }

        TlsSettings tls = RestSources.tls(root);

        Map<String, ConfiguredJsonSource> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = String.valueOf(entry.getKey());
            if (name.isBlank()) {
                throw new IllegalArgumentException("JSON_SOURCE_CONFIG_INVALID: a json-sources entry has a blank name");
            }
            if (!(entry.getValue() instanceof Map<?, ?> body)) {
                throw new IllegalArgumentException("JSON_SOURCE_CONFIG_INVALID: json source " + StrictYaml.shown(name) + " is not a mapping");
            }
            out.put(name, source(name, (Map<String, Object>) body, fixtureDevelopment, tls != null,
                    defaultCorrelationHeader, bytes));
        }
        return new ConfiguredJsonSourcesConfig(Map.copyOf(out), tls);
    }

    @SuppressWarnings("unchecked")
    private static ConfiguredJsonSource source(String name, Map<String, Object> body,
                                               boolean fixtureDevelopment, boolean tlsConfigured,
                                               String defaultCorrelationHeader, byte[] yaml) {
        rejectUnknownKeys(body.keySet(), SOURCE_KEYS, "json source " + StrictYaml.shown(name));

        String baseUrl = RestSources.required(body, "base-url", "json source " + StrictYaml.shown(name));
        String path = RestSources.required(body, "path", "json source " + StrictYaml.shown(name));
        String modelVersion = RestSources.required(body, "model-version", "json source " + StrictYaml.shown(name));
        String subjectJsonPath = RestSources.required(body, "subject-json-path", "json source " + StrictYaml.shown(name));
        Object timeoutNode = body.get("timeout");
        if (timeoutNode == null) {
            throw new IllegalArgumentException("JSON_SOURCE_TIMEOUT_INVALID: json source " + StrictYaml.shown(name)
                    + " has no timeout; this mode requires an explicit bounded timeout, it does not default one");
        }

        String timeoutRaw = StrictYaml.text(timeoutNode, "json source " + StrictYaml.shown(name) + " timeout");

        URI baseUri;
        try {
            baseUri = new URI(baseUrl);
        } catch (URISyntaxException e) {
            // No cause: URISyntaxException's message repeats the whole input, user-info included.
            throw new IllegalArgumentException("JSON_SOURCE_BASE_URL_INVALID: json source " + StrictYaml.shown(name)
                    + " has an unparseable base-url");
        }
        // The same gate a Java-first source's dataprism.sources.<name>.base-url must
        // clear (DataPrismProperties.trustedUri), reimplemented here rather than
        // depended on. Unconditional, regardless of the fixture-development
        // exception below: embedded credentials, a query string or a fragment
        // have no legitimate place in a server-owned base URL, and RestSource's
        // own validation does not check for them.
        if (baseUri.getUserInfo() != null || baseUri.getRawQuery() != null || baseUri.getRawFragment() != null) {
            throw new IllegalArgumentException("JSON_SOURCE_BASE_URL_INVALID: json source " + StrictYaml.shown(name)
                    + " base-url must not carry user-info, a query string or a fragment");
        }
        // A plaintext base URL is refused unless this is fixture development and
        // the host is loopback, and a tls: block always closes even that
        // exception, since configuring mTLS material for a plaintext connection
        // makes no sense.
        boolean permitPlaintextLoopback = fixtureDevelopment && !tlsConfigured && isLoopback(baseUri.getHost());
        boolean requireHttps = !permitPlaintextLoopback;

        String correlationHeader = RestSources.correlationHeader(
                name, body, defaultCorrelationHeader, "json-sources", yaml);
        RestSource transport;
        try {
            transport = new RestSource(name, baseUri, path,
                    Duration.parse(timeoutRaw), requireHttps, correlationHeader);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("JSON_SOURCE_TIMEOUT_INVALID: json source " + StrictYaml.shown(name)
                    + " has an unparseable timeout; use ISO-8601, e.g. PT2S", e);
        }

        if (body.containsKey("nested-catalogues")) {
            throw retired("json source " + StrictYaml.shown(name) + " declares nested-catalogues");
        }

        Object fieldsNode = body.get("fields");
        if (!(fieldsNode instanceof Map<?, ?> fieldsMap) || fieldsMap.isEmpty()) {
            throw new IllegalArgumentException("JSON_SOURCE_CONFIG_INVALID: json source " + StrictYaml.shown(name)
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
                throw new IllegalArgumentException("JSON_SOURCE_FIELD_INVALID: json source " + StrictYaml.shown(name)
                        + " field " + StrictYaml.shown(fieldName) + " is not a mapping");
            }
            fields.put(fieldName, field(name, fieldName, fieldPath, (Map<String, Object>) fieldBody, chainables));
        }

        List<ChainableField> chainableFields = new ArrayList<>();
        chainables.forEach((field, ns) -> chainableFields.add(new ChainableField(field, ns, false)));
        return new ConfiguredJsonSource(transport, modelVersion, subjectJsonPath, fields, description, chainableFields);
    }

    private static IllegalArgumentException retired(String what) {
        return new IllegalArgumentException("JSON_SOURCE_NESTED_CATALOGUE_RETIRED: " + what + "; nested catalogues"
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
        if (!(body.get("description") instanceof Map<?, ?> raw)) {
            throw new IllegalArgumentException(StrictYaml.INVALID_SHAPE + ": " + where + " must be a mapping");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> block = (Map<String, Object>) raw;
        rejectUnknownKeys(block.keySet(), DESCRIPTION_KEYS, where);

        Set<String> entityTypes = new LinkedHashSet<>();
        List<Object> types = StrictYaml.optionalList(block, "entity-types", where);
        if (types != null) {
            for (Object type : types) {
                if (!entityTypes.add(StrictYaml.text(type, where + ".entity-types"))) {
                    throw new IllegalArgumentException(INVALID_DESCRIPTION + ": " + where
                            + ".entity-types has a duplicate entry");
                }
            }
        }
        List<KeyNamespace> inputKeys = new ArrayList<>();
        List<Object> keys = StrictYaml.optionalList(block, "input-keys", where);
        if (keys != null) {
            for (Object key : keys) {
                String text = StrictYaml.text(key, where + ".input-keys");
                try {
                    KeyNamespace namespace = new KeyNamespace(text);
                    if (inputKeys.contains(namespace)) {
                        throw new IllegalArgumentException(INVALID_DESCRIPTION + ": " + where
                                + ".input-keys has a duplicate entry");
                    }
                    inputKeys.add(namespace);
                } catch (IllegalArgumentException e) {
                    if (e.getMessage() != null && e.getMessage().startsWith(INVALID_DESCRIPTION)) {
                        throw e;
                    }
                    throw new IllegalArgumentException(INVALID_DESCRIPTION + ": " + where
                            + ".input-keys has an entry that is not a key namespace");
                }
            }
        }
        Map<KeyNamespace, String> namespaceTypes = new LinkedHashMap<>();
        Map<String, Object> mapped = StrictYaml.optionalMapping(block, "namespace-types", where);
        if (mapped != null) {
            for (Map.Entry<String, Object> entry : mapped.entrySet()) {
                String type = StrictYaml.text(entry.getValue(), where + ".namespace-types");
                try {
                    namespaceTypes.put(new KeyNamespace(entry.getKey()), type);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException(INVALID_DESCRIPTION + ": " + where
                            + ".namespace-types has a key that is not a key namespace");
                }
            }
        }
        String alias = StrictYaml.optionalString(block, "alias-description", where);
        String real = StrictYaml.optionalString(block, "real-description", where);
        CostHint cost = hint(CostHint.class, block, "cost", where);
        FreshnessHint freshness = hint(FreshnessHint.class, block, "freshness", where);
        try {
            return new SourceDescription(entityTypes, alias, real, inputKeys, cost, freshness, namespaceTypes);
        } catch (IllegalArgumentException e) {
            // SourceDescription's messages carry no value; this one adds only where.
            throw new IllegalArgumentException(INVALID_DESCRIPTION + ": " + where + " is not valid: " + e.getMessage());
        }
    }

    private static <E extends Enum<E>> E hint(Class<E> type, Map<String, Object> block, String key, String where) {
        if (!block.containsKey(key)) {
            return null;
        }
        String text = StrictYaml.text(block.get(key), where + "." + key);
        try {
            return Enum.valueOf(type, text.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            // The value is not repeated.
            throw new IllegalArgumentException("INVALID_SOURCE_DESCRIPTION: " + where + "." + key
                    + " is not one of the allowed values");
        }
    }

    private static IllegalArgumentException invalidChainable(String where, String reason) {
        return new IllegalArgumentException("INVALID_CHAINABLE_FIELD: " + where + " " + reason);
    }

    /**
     * One {@code fields:} entry. The key was already parsed as a path; chainable fields are named in the
     * dotted form a {@code ChainableField} carries.
     */
    private static FieldMetadata field(String sourceName, String fieldName, JsonPath path, Map<String, Object> body,
                                       Map<String, KeyNamespace> chainables) {
        String where = "json source " + StrictYaml.shown(sourceName) + " field " + StrictYaml.shown(fieldName);
        boolean identifier = body.containsKey("identifier");
        boolean nonSensitive = body.containsKey("nonSensitive");
        boolean sensitive = body.containsKey("classifications") || body.containsKey("namespace")
                || body.containsKey("action");

        if (body.containsKey("nested")) {
            throw retired(where + " states `nested:`");
        }
        if ((body.containsKey("chainable") || body.containsKey("keyNamespace")) && !identifier) {
            throw invalidChainable(where, "is chainable, but only an `identifier: true` entry of `fields:` may be");
        }

        if ((identifier ? 1 : 0) + (nonSensitive ? 1 : 0) + (sensitive ? 1 : 0) != 1) {
            throw new IllegalArgumentException("JSON_SOURCE_FIELD_INVALID: " + where + " must state exactly one of:"
                    + " `identifier: true`, `nonSensitive: <reason>`,"
                    + " or classifications (with optional namespace/action)");
        }

        if (identifier) {
            rejectUnknownKeys(body.keySet(), IDENTIFIER_FIELD_KEYS, where);
            if (!StrictYaml.optionalBoolean(body, "identifier", where)) {
                throw new IllegalArgumentException("JSON_SOURCE_FIELD_INVALID: " + where + " sets identifier: false;"
                        + " remove the key entirely instead of stating a negative");
            }
            if (body.containsKey("chainable") || body.containsKey("keyNamespace")) {
                if (!body.containsKey("chainable") || !body.containsKey("keyNamespace")
                        || !Boolean.TRUE.equals(StrictYaml.optionalBoolean(body, "chainable", where))) {
                    throw invalidChainable(where, "must state `chainable: true` together with a `keyNamespace`");
                }
                if (!ConfiguredJsonPaths.keysOnly(path)) {
                    throw new IllegalArgumentException(ConfiguredJsonPaths.CHAINABLE_WILDCARD + ": " + where
                            + " is chainable but its path has [*]; a link is issued from one value, so the"
                            + " identifier a link is issued from must not sit in an array");
                }
                String dotted = ConfiguredJsonPaths.chainablePath(fieldName);
                if (dotted == null) {
                    throw invalidChainable(where, "has a path with a key that is not a plain name");
                }
                String namespace = StrictYaml.text(body.get("keyNamespace"), where + " keyNamespace");
                try {
                    chainables.put(dotted, new KeyNamespace(namespace));
                } catch (IllegalArgumentException e) {
                    throw invalidChainable(where, "has a keyNamespace that is not a key namespace");
                }
            }
            return new FieldMetadata(fieldName, true, FieldMetadata.SELF, List.of(),
                    PrivacyNamespace.NONE, null, "", null, String.class, null);
        }

        if (nonSensitive) {
            rejectUnknownKeys(body.keySet(), NON_SENSITIVE_FIELD_KEYS, where);
            String reason = StrictYaml.text(body.get("nonSensitive"), where + " nonSensitive");
            if (reason.isBlank()) {
                throw new IllegalArgumentException("JSON_SOURCE_FIELD_INVALID: " + where
                        + " has a blank nonSensitive reason");
            }
            return new FieldMetadata(fieldName, false, null, List.of(), PrivacyNamespace.NONE,
                    null, "", reason, String.class, null);
        }

        rejectUnknownKeys(body.keySet(), SENSITIVE_FIELD_KEYS, where);
        List<DataClassification> classifications = new ArrayList<>();
        Object raw = body.get("classifications");
        if (raw instanceof List<?> list) {
            if (list.isEmpty()) {
                throw new IllegalArgumentException("JSON_SOURCE_FIELD_INVALID: " + where
                        + " has an empty classifications list");
            }
            for (Object value : list) {
                classifications.add(StrictYaml.enumValue(DataClassification.class, value, where + ".classifications"));
            }
        } else if (raw != null) {
            classifications.add(StrictYaml.enumValue(DataClassification.class, raw, where + ".classifications"));
        } else if (body.containsKey("classifications")) {
            throw new IllegalArgumentException(StrictYaml.NON_STRING_SCALAR + ": " + where
                    + " classifications must be a quoted string");
        } else {
            throw new IllegalArgumentException("JSON_SOURCE_FIELD_INVALID: " + where + " has no classifications");
        }

        PrivacyNamespace namespace = body.containsKey("namespace")
                ? StrictYaml.optionalEnum(PrivacyNamespace.class, body, "namespace", where + ".namespace")
                : PrivacyNamespace.NONE;
        PrivacyAction action = body.containsKey("action")
                ? StrictYaml.optionalEnum(PrivacyAction.class, body, "action", where + ".action")
                : PrivacyAction.REDACT;

        return new FieldMetadata(fieldName, false, null, classifications, namespace, action,
                "", null, String.class, null);
    }

    /** Exactly the two hosts {@code DataPrismProperties.trustedUri} treats as local. */
    private static boolean isLoopback(String host) {
        return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host);
    }

    private static void rejectUnknownKeys(Set<?> present, Set<String> allowed, String where) {
        StrictYaml.requireOnlyKeys(present, allowed, where);
    }
}
