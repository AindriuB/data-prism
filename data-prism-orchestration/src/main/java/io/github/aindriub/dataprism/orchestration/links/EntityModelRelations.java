package io.github.aindriub.dataprism.orchestration.links;

import io.github.aindriub.dataprism.core.link.LinkRelation;
import io.github.aindriub.dataprism.core.model.FieldProtection;
import io.github.aindriub.dataprism.core.model.ModelDescription;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.orchestration.catalog.SourceCatalog;
import io.github.aindriub.dataprism.orchestration.catalog.SourceLabels;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The key namespaces that join the sources of one entity type, from declarations only (catalog.md section 5).
 * Which source accepts a namespace, directly or through one resolver, is {@link LinkTargets#forNamespace}, so
 * the model cannot drift from the links. No resolver is called, no adapter is read, and no resolver name
 * leaves this class. Every source is named by its label, and every list is ascending.
 */
public final class EntityModelRelations {

    /** No source has this name, so no target is left out as the origin. */
    private static final String NO_ORIGIN = "";

    public record SourceField(String source, String field) {
    }

    public record Reach(String keyNamespace, List<String> acceptedBy) {
    }

    /**
     * {@code producedBy} is empty while links are off. {@code reachesAs} is empty wherever {@code producedBy} is:
     * no link starts from a namespace that no permitted source produces.
     */
    public record Relation(String keyNamespace, List<SourceField> producedBy, List<String> acceptedBy,
                           List<Reach> reachesAs) {
    }

    private EntityModelRelations() {
    }

    /**
     * @param labels     the sources the caller may use and their labels
     * @param described  the description of every permitted source that serves {@code entityType}, by real name
     * @param linksEnabled {@code false} reports who accepts a namespace and nothing else
     */
    public static List<Relation> of(SourceLabels labels, String entityType, Map<String, ModelDescription> described,
                                    KeyResolvers resolvers, boolean linksEnabled) {
        Objects.requireNonNull(labels, "labels");
        Objects.requireNonNull(entityType, "entityType");
        Objects.requireNonNull(described, "described");
        Objects.requireNonNull(resolvers, "resolvers");

        // The namespaces listed: what a source of the type accepts, and what it produces.
        Map<String, List<SourceField>> producers = new TreeMap<>();
        for (SourceCatalog.Entry entry : labels.permittedEntries().values()) {
            if (!SourceLabels.serves(entry, entityType)) {
                continue;
            }
            entry.description().inputKeys()
                    .forEach(key -> producers.computeIfAbsent(key.value(), k -> new ArrayList<>()));
            ModelDescription model = described.get(entry.name());
            if (!linksEnabled || model == null) {
                continue;
            }
            for (FieldProtection field : model.fields()) {
                if (field.keyNamespace() != null) {
                    producers.computeIfAbsent(field.keyNamespace(), k -> new ArrayList<>())
                            .add(new SourceField(labels.labelOf(entry.name()), field.path()));
                }
            }
        }

        List<Relation> relations = new ArrayList<>();
        producers.forEach((namespace, fields) -> {
            TreeSet<String> direct = new TreeSet<>();
            Map<String, TreeSet<String>> translated = new TreeMap<>();
            KeyResolvers used = fields.isEmpty() ? new KeyResolvers(List.of()) : resolvers;
            for (LinkTargets.Target target : LinkTargets.forNamespace(new KeyNamespace(namespace), NO_ORIGIN,
                    labels, used)) {
                if (target.relation() == LinkRelation.DIRECT) {
                    direct.add(target.label());
                } else {
                    translated.computeIfAbsent(target.toNamespace().value(), k -> new TreeSet<>())
                            .add(target.label());
                }
            }
            List<SourceField> sorted = fields.stream()
                    .sorted(Comparator.comparing(SourceField::source).thenComparing(SourceField::field)).toList();
            List<Reach> reaches = translated.entrySet().stream()
                    .map(e -> new Reach(e.getKey(), List.copyOf(e.getValue()))).toList();
            relations.add(new Relation(namespace, sorted, List.copyOf(direct), reaches));
        });
        return List.copyOf(relations);
    }
}
