package io.github.aindriub.dataprism.core.spi;

import io.github.aindriub.dataprism.core.model.FieldMetadata;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What an engine says about one record it holds a reviewed declaration for: the raw tree, the type and resolver its
 * fields are read with, and the value of its own subject identifier. Holds raw values, so it is used for the length of
 * one call and never printed.
 */
public record RecordView(JsonNode tree, Class<?> type, FieldMetadataResolver resolver, Optional<String> subject) {

    public RecordView {
        Objects.requireNonNull(tree, "tree");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(resolver, "resolver");
        Objects.requireNonNull(subject, "subject");
    }

    /** The fields declared at the root of {@link #tree()}. */
    public List<FieldMetadata> rootFields() {
        return resolver.resolve(type);
    }

    @Override
    public String toString() {
        return "RecordView[redacted]";
    }
}
