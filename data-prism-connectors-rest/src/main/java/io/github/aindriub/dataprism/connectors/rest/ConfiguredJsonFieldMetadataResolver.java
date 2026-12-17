package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;

import java.util.List;
import java.util.Objects;

/**
 * The field metadata for exactly one configured JSON source, dedicated to that one source.
 *
 * <p>Every other {@link FieldMetadataResolver} resolves metadata from a Java {@code Class}. A configured
 * source has no such type, so the root answers for any class that is not one of the marker classes
 * {@link ConfiguredJsonPaths} minted for the source's object positions, and each marker class answers with
 * the fields declared at its position. Core already keys descent on {@code Class}, so it needs no change.
 * {@link #resolve} never returns an entry the catalogue did not declare.
 */
final class ConfiguredJsonFieldMetadataResolver implements FieldMetadataResolver {

    private final ConfiguredJsonPaths.Compiled compiled;

    ConfiguredJsonFieldMetadataResolver(ConfiguredJsonSource source) {
        Objects.requireNonNull(source, "source");
        this.compiled = ConfiguredJsonPaths.compile(source.transport().name(), source.fields(),
                source.subjectField());
    }

    /** For a test that drives core with a plan the startup check did not see. */
    ConfiguredJsonFieldMetadataResolver(ConfiguredJsonPaths.Compiled compiled) {
        this.compiled = Objects.requireNonNull(compiled, "compiled");
    }

    /** The compiled plan this resolver answers from. */
    ConfiguredJsonPaths.Compiled compiled() {
        return compiled;
    }

    @Override
    public List<FieldMetadata> resolve(Class<?> type) {
        List<FieldMetadata> position = compiled.byToken().get(type);
        return position == null ? compiled.rootFields() : position;
    }

    /** Always true: this instance exists to serve exactly one reviewed catalogue. */
    @Override
    public boolean exposed(Class<?> type) {
        return true;
    }

    /** True only for one of this source's own marker classes, never for a plain leaf type. */
    @Override
    public boolean descendable(Class<?> type) {
        return compiled.byToken().containsKey(type);
    }
}
