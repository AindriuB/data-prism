package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.core.spi.ChainableField;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import io.github.aindriub.dataprism.core.spi.SourceDescription;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One configuration-driven JSON REST source: everything {@link RestSource}
 * already states, plus what the generic-JSON mode adds on top of it.
 *
 * <p>{@code fields} is the allowlisted field classification catalogue. It is the
 * only source of classification for this source's response: there is no
 * annotated Java model behind it, so a value no key of this map covers is
 * unclassified by construction and the engine refuses it. See
 * {@link ConfiguredJsonFieldMetadataResolver}.
 *
 * @param transport     the reviewed transport: base URL, caller-independent path
 *                       template, timeout and TLS requirement, identical in kind
 *                       to a Java-first source
 * @param modelVersion  an explicit, operator-stated tag for the response shape
 *                       this catalogue was reviewed against. Not compared to
 *                       anything at the wire; it exists so that reclassifying a
 *                       source is a deliberate edit to a named version rather
 *                       than a silent reinterpretation of the same name
 * @param subjectField  the key in {@code fields} (a restricted JSONPath, or a bare
 *                       name read as {@code $.name}) carrying this source's own
 *                       correlation identifier. It must hold no {@code [*]} and
 *                       name an entry marked {@code identifier}
 * @param fields        the allowlisted catalogue, keyed by the restricted JSONPath
 *                       (or bare name) it classifies
 */
public record ConfiguredJsonSource(RestSource transport, String modelVersion,
                                    String subjectField, Map<String, FieldMetadata> fields,
                                    SourceDescription description, List<ChainableField> chainableFields) {

    public ConfiguredJsonSource(RestSource transport, String modelVersion,
                                String subjectField, Map<String, FieldMetadata> fields) {
        this(transport, modelVersion, subjectField, fields, SourceDescription.undeclared(), List.of());
    }

    public ConfiguredJsonSource {
        Objects.requireNonNull(transport, "transport");
        if (modelVersion == null || modelVersion.isBlank()) {
            throw new StartupRefusalException("JSON_SOURCE_CONFIG_INVALID",
                    ConfiguredJsonSources.at(safeName(transport), "model-version"), "source " + safeName(transport) + " has no model-version");
        }
        if (fields == null || fields.isEmpty()) {
            throw new StartupRefusalException("JSON_SOURCE_CONFIG_INVALID",
                    ConfiguredJsonSources.at(safeName(transport), "fields"), "source " + safeName(transport) + " has no fields catalogue");
        }
        if (subjectField == null || subjectField.isBlank()) {
            throw new StartupRefusalException("JSON_SOURCE_SUBJECT_INVALID",
                    ConfiguredJsonSources.at(safeName(transport), "subject-json-path"), "source " + safeName(transport) + " has no subject-json-path");
        }
        fields = Map.copyOf(fields);
        description = description == null ? SourceDescription.undeclared() : description;
        chainableFields = chainableFields == null ? List.of() : List.copyOf(chainableFields);
        // Parses every key and checks the set, the subject and the pool bound, so a source built directly
        // is held to what one read from YAML is.
        ConfiguredJsonPaths.compile(transport.name(), fields, subjectField);
        String chainablePath = ConfiguredJsonPaths.chainablePath(subjectField);
        for (ChainableField chainable : chainableFields) {
            if (!chainable.path().equals(chainablePath)) {
                throw new StartupRefusalException("INVALID_CHAINABLE_FIELD",
                        ConfiguredJsonSources.at(safeName(transport), chainable.path()), "source " + safeName(transport)
                        + " field " + chainable.path() + " is chainable but is not the subject identifier: true entry");
            }
        }
    }

    /** The host of the base URL, for the catalog's check that a description does not name it. */
    public String baseUrlHost() {
        return transport.baseUrl().getHost();
    }

    private static String safeName(RestSource transport) {
        return transport == null ? "<unknown>" : transport.name();
    }
}
