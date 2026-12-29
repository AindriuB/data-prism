package io.github.aindriub.dataprism.orchestration.links;

import io.github.aindriub.dataprism.core.link.LinkBinding;
import io.github.aindriub.dataprism.core.link.LinkCodec;
import io.github.aindriub.dataprism.core.link.LinkKeys;
import io.github.aindriub.dataprism.core.link.LinkSettings;
import io.github.aindriub.dataprism.core.model.FieldProtection;
import io.github.aindriub.dataprism.core.model.FieldProtection.Protection;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.ModelDescription;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.spi.ChainableField;
import io.github.aindriub.dataprism.core.spi.ChainableView;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.KeyResolver;
import io.github.aindriub.dataprism.core.spi.ResolutionContext;
import io.github.aindriub.dataprism.core.spi.SourceDescription;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.catalog.RealNamesPolicy;
import io.github.aindriub.dataprism.orchestration.catalog.SourceCatalog;
import io.github.aindriub.dataprism.orchestration.catalog.SourceLabels;
import io.github.aindriub.dataprism.orchestration.catalog.SourceVisibility;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** The relations of an entity model are the links the builder would issue, from declarations only. */
class EntityModelRelationsTest {

    private static final Instant T0 = Instant.parse("2029-06-01T00:00:00Z");
    private static final Instant END = Instant.parse("2030-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(T0, ZoneOffset.UTC);
    private static final List<String> NAMESPACES = List.of("ns-a", "ns-b", "ns-c", "ns-d");
    private static final List<String> TYPES = List.of("PARCEL", "DEPOT");

    /** One source: its types, the namespaces it accepts, and its chainable fields by path. */
    private record Source(String name, Set<String> types, List<String> keys, Map<String, String> chainable,
                          Map<KeyNamespace, String> namespaceTypes) {
        Source(String name, Set<String> types, List<String> keys, Map<String, String> chainable) {
            this(name, types, keys, chainable, Map.of());
        }
    }

    private static KeyNamespace ns(String value) {
        return new KeyNamespace(value);
    }

    private static KeyResolver resolver(String name, String from, String to) {
        return new KeyResolver() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public KeyNamespace from() {
                return ns(from);
            }

            @Override
            public KeyNamespace to() {
                return ns(to);
            }

            @Override
            public Resolution resolve(String key, ResolutionContext context, int limit) {
                throw new AssertionError("a relation is never decided by calling a resolver");
            }
        };
    }

    private static DataSourceAdapter<Object> adapter(Source source) {
        return new DataSourceAdapter<>() {
            @Override
            public String sourceName() {
                return source.name();
            }

            @Override
            public Class<Object> responseType() {
                return Object.class;
            }

            @Override
            public Object fetch(DataRequest request) {
                throw new AssertionError("a relation is never decided by reading a source");
            }

            @Override
            public SourceDescription description() {
                return new SourceDescription(source.types(), null, null,
                        source.keys().stream().map(EntityModelRelationsTest::ns).toList(), null, null,
                        source.namespaceTypes());
            }
        };
    }

    private static PrivacyContext context() {
        return new PrivacyContext("scope-a", PrivacyScopeType.CASE, "DEFAULT", "test", END,
                PseudonymisationVersion.HMAC_SHA256_V1);
    }

    /** Real labels, so a relation reads as the estate declares it. */
    private static SourceLabels labels(List<Source> estate) {
        List<DataSourceAdapter<?>> adapters = new ArrayList<>();
        estate.forEach(source -> adapters.add(adapter(source)));
        return SourceLabels.forRequest(SourceCatalog.build(adapters, Map.of()), SourceVisibility.allowAll(),
                new SourceAliasing(new HmacValueTokenSource(
                        StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data"))),
                new RealNamesPolicy(List.of("*")),
                new InvestigationContext("p", "c", "CASE-1", Set.of("EXPOSE_SOURCE_NAMES"),
                        SourceGrant.of(Set.of("*"))), context());
    }

    private static Map<String, ModelDescription> described(List<Source> estate, String entityType) {
        Map<String, ModelDescription> out = new LinkedHashMap<>();
        for (Source source : estate) {
            if (!source.types().isEmpty() && !source.types().contains(entityType)) {
                continue;
            }
            List<FieldProtection> fields = new ArrayList<>();
            source.chainable().forEach((path, namespace) ->
                    fields.add(new FieldProtection(path, Protection.ABSENT, null, namespace)));
            fields.add(new FieldProtection("note", Protection.VERBATIM, null, null));
            out.put(source.name(), new ModelDescription(fields, ModelDescription.Undeclared.REFUSE));
        }
        return out;
    }

    private static List<EntityModelRelations.Relation> relations(List<Source> estate, String entityType,
                                                                 List<KeyResolver> resolvers, boolean links) {
        return EntityModelRelations.of(labels(estate), entityType, described(estate, entityType),
                new KeyResolvers(resolvers), links);
    }

    private static EntityModelRelations.Relation relation(List<EntityModelRelations.Relation> all, String namespace) {
        return all.stream().filter(r -> r.keyNamespace().equals(namespace)).findFirst().orElseThrow();
    }

    // ---- the property: relations are the links ----

    /** One estate drawn from {@code random}. Entity types, keys, fields and resolvers all vary. */
    private static List<Source> estate(Random random) {
        List<Source> out = new ArrayList<>();
        int count = 2 + random.nextInt(6);
        for (int i = 0; i < count; i++) {
            Set<String> types = switch (random.nextInt(4)) {
                case 0 -> Set.of("PARCEL");
                case 1 -> Set.of("DEPOT");
                case 2 -> Set.of("PARCEL", "DEPOT");
                default -> Set.of();
            };
            List<String> keys = NAMESPACES.stream().filter(n -> random.nextInt(3) == 0).toList();
            Map<String, String> chainable = new LinkedHashMap<>();
            int fields = random.nextInt(3);
            for (int f = 0; f < fields; f++) {
                chainable.put("ref" + f, NAMESPACES.get(random.nextInt(NAMESPACES.size())));
            }
            // A source of two types is a link target only for a mapped namespace.
            Map<KeyNamespace, String> mapping = new LinkedHashMap<>();
            if (types.size() > 1) {
                keys.stream().filter(k -> random.nextBoolean()).forEach(k -> mapping.put(ns(k), "PARCEL"));
            }
            out.add(new Source("src-" + i, types, keys, chainable, mapping));
        }
        return out;
    }

    private static List<KeyResolver> resolvers(Random random) {
        List<KeyResolver> out = new ArrayList<>();
        for (String from : NAMESPACES) {
            for (String to : NAMESPACES) {
                if (!from.equals(to) && random.nextInt(5) == 0) {
                    out.add(resolver("r-" + from + "-" + to, from, to));
                }
            }
        }
        return out;
    }

    private static boolean eligible(Source target, String readNamespace) {
        return target.types().size() < 2 || target.namespaceTypes().containsKey(ns(readNamespace));
    }

    /** {@code origin|field|namespace|target|toNamespace} of every link the builder issues. */
    private static Set<String> issued(List<Source> estate, String entityType, List<KeyResolver> resolvers) {
        Map<String, Source> byName = new LinkedHashMap<>();
        estate.forEach(s -> byName.put(s.name(), s));
        LinkKeys keys = new LinkKeys(id -> (id + "-material-0123456789abcdef0123456789")
                .getBytes(StandardCharsets.US_ASCII), "link-key", "pseudo-key");
        LinkCodec codec = new LinkCodec(
                new LinkSettings("link-key", Optional.empty(), 1024, true, Duration.ofSeconds(5)), keys, CLOCK);
        LinkBuilder builder = new LinkBuilder(codec, 500, new KeyResolvers(resolvers), Map.of(), CLOCK,
                (name, record) -> {
                    ObjectNode tree = JsonNodeFactory.instance.objectNode();
                    List<ChainableField> fields = new ArrayList<>();
                    byName.get(name).chainable().forEach((path, namespace) -> {
                        tree.put(path, "K-" + name + "-" + path);
                        fields.add(new ChainableField(path, ns(namespace), false));
                    });
                    return Optional.of(new ChainableView(fields, tree));
                });
        SourceLabels labels = labels(estate);
        List<LinkBuilder.Origin> origins = new ArrayList<>();
        described(estate, entityType).keySet()
                .forEach(name -> origins.add(new LinkBuilder.Origin(name, name, new Object())));
        LinkBuilder.Result result = builder.build(origins, labels, new LinkBinding("scope-a", "p", END, END),
                name -> true);
        Set<String> out = new TreeSet<>();
        result.bySource().forEach((origin, linked) -> linked.links().forEach(link -> out.add(origin + "|"
                + link.field() + "|" + link.namespace() + "|" + link.target() + "|" + link.toNamespace())));
        return out;
    }

    /** The same lines, read off the model: eligible targets only, and never a source to itself. */
    private static Set<String> modelled(List<Source> estate, List<EntityModelRelations.Relation> relations) {
        Map<String, Source> byName = new LinkedHashMap<>();
        estate.forEach(s -> byName.put(s.name(), s));
        Set<String> out = new TreeSet<>();
        for (EntityModelRelations.Relation relation : relations) {
            for (EntityModelRelations.SourceField producer : relation.producedBy()) {
                String head = producer.source() + "|" + producer.field() + "|" + relation.keyNamespace() + "|";
                relation.acceptedBy().stream()
                        .filter(t -> !t.equals(producer.source()) && eligible(byName.get(t), relation.keyNamespace()))
                        .forEach(t -> out.add(head + t + "|null"));
                for (EntityModelRelations.Reach reach : relation.reachesAs()) {
                    reach.acceptedBy().stream()
                            .filter(t -> !t.equals(producer.source()) && eligible(byName.get(t), reach.keyNamespace()))
                            .forEach(t -> out.add(head + t + "|" + reach.keyNamespace()));
                }
            }
        }
        return out;
    }

    @Test
    void relationsEqualTheLinksTheBuilderIssuesForGeneratedEstates() {
        int direct = 0;
        int translated = 0;
        for (int seed = 0; seed < 300; seed++) {
            Random random = new Random(seed);
            List<Source> estate = estate(random);
            List<KeyResolver> resolvers = resolvers(random);
            for (String type : TYPES) {
                Set<String> links = issued(estate, type, resolvers);
                assertThat(modelled(estate, relations(estate, type, resolvers, true)))
                        .as("seed %s, %s", seed, type).isEqualTo(links);
                direct += (int) links.stream().filter(l -> l.endsWith("|null")).count();
                translated += (int) links.stream().filter(l -> !l.endsWith("|null")).count();
            }
        }
        // The generator must reach both kinds, or the equality above says nothing about one of them.
        assertThat(direct).isGreaterThan(100);
        assertThat(translated).isGreaterThan(100);
    }

    @Test
    void aTargetThatIsDirectIsNotAlsoListedAsTranslated() {
        List<Source> estate = List.of(
                new Source("aa", Set.of("PARCEL"), List.of(), Map.of("ref", "ns-a")),
                new Source("bb", Set.of("PARCEL"), List.of("ns-a", "ns-b"), Map.of()),
                new Source("cc", Set.of("PARCEL"), List.of("ns-b"), Map.of()));

        EntityModelRelations.Relation a = relation(
                relations(estate, "PARCEL", List.of(resolver("r-ab", "ns-a", "ns-b")), true), "ns-a");

        assertThat(a.acceptedBy()).containsExactly("bb");
        assertThat(a.reachesAs()).containsExactly(new EntityModelRelations.Reach("ns-b", List.of("cc")));
    }

    @Test
    void noRelationUsesTwoResolvers() {
        List<Source> estate = List.of(
                new Source("aa", Set.of("PARCEL"), List.of(), Map.of("ref", "ns-a")),
                new Source("cc", Set.of("PARCEL"), List.of("ns-c"), Map.of()));

        EntityModelRelations.Relation a = relation(relations(estate, "PARCEL",
                List.of(resolver("r-ab", "ns-a", "ns-b"), resolver("r-bc", "ns-b", "ns-c")), true), "ns-a");

        assertThat(a.acceptedBy()).isEmpty();
        assertThat(a.reachesAs()).isEmpty();
    }

    @Test
    void anIneligibleTargetAndAProducerItselfAreListedBecauseTheyDeclareTheKey() {
        List<Source> estate = List.of(
                new Source("aa", Set.of("PARCEL"), List.of("ns-a"), Map.of("ref", "ns-a")),
                // Two types and no mapping: never a link target.
                new Source("bb", Set.of("PARCEL", "DEPOT"), List.of("ns-a"), Map.of()));

        EntityModelRelations.Relation a = relation(relations(estate, "PARCEL", List.of(), true), "ns-a");

        assertThat(a.producedBy()).containsExactly(new EntityModelRelations.SourceField("aa", "ref"));
        assertThat(a.acceptedBy()).containsExactly("aa", "bb");
    }

    @Test
    void aSourceOfAnotherTypeAcceptsButNeitherProducesNorBringsItsOwnNamespaces() {
        List<Source> estate = List.of(
                new Source("aa", Set.of("PARCEL"), List.of(), Map.of("ref", "ns-a")),
                new Source("depot", Set.of("DEPOT"), List.of("ns-a", "ns-b"), Map.of("own", "ns-c")));

        List<EntityModelRelations.Relation> all = relations(estate, "PARCEL", List.of(), true);

        assertThat(all).extracting(EntityModelRelations.Relation::keyNamespace).containsExactly("ns-a");
        assertThat(all.get(0).acceptedBy()).containsExactly("depot");
    }

    @Test
    void withLinksOffOnlyAcceptedByIsPresent() {
        List<Source> estate = List.of(
                new Source("aa", Set.of("PARCEL"), List.of("ns-a"), Map.of("ref", "ns-d")),
                new Source("bb", Set.of("PARCEL"), List.of("ns-b"), Map.of()));

        List<EntityModelRelations.Relation> all =
                relations(estate, "PARCEL", List.of(resolver("r-ab", "ns-a", "ns-b")), false);

        assertThat(all).containsExactly(
                new EntityModelRelations.Relation("ns-a", List.of(), List.of("aa"), List.of()),
                new EntityModelRelations.Relation("ns-b", List.of(), List.of("bb"), List.of()));
    }

    @Test
    void everyListIsInAscendingOrder() {
        List<Source> estate = List.of(
                new Source("zz", Set.of("PARCEL"), List.of("ns-c", "ns-b"), Map.of("y", "ns-a", "x", "ns-a")),
                new Source("mm", Set.of("PARCEL"), List.of("ns-b", "ns-c", "ns-a"), Map.of("z", "ns-a")),
                new Source("aa", Set.of("PARCEL"), List.of("ns-c", "ns-b", "ns-a"), Map.of()),
                new Source("dd", Set.of("PARCEL"), List.of("ns-d"), Map.of()),
                new Source("ee", Set.of("PARCEL"), List.of("ns-b"), Map.of()));

        List<EntityModelRelations.Relation> all = relations(estate, "PARCEL",
                List.of(resolver("r1", "ns-a", "ns-d"), resolver("r2", "ns-a", "ns-b")), true);

        assertThat(all).extracting(EntityModelRelations.Relation::keyNamespace)
                .containsExactly("ns-a", "ns-b", "ns-c", "ns-d");
        EntityModelRelations.Relation a = relation(all, "ns-a");
        assertThat(a.producedBy()).containsExactly(new EntityModelRelations.SourceField("mm", "z"),
                new EntityModelRelations.SourceField("zz", "x"), new EntityModelRelations.SourceField("zz", "y"));
        assertThat(a.acceptedBy()).containsExactly("aa", "mm");
        assertThat(a.reachesAs()).containsExactly(
                new EntityModelRelations.Reach("ns-b", List.of("ee", "zz")),
                new EntityModelRelations.Reach("ns-d", List.of("dd")));
        assertThat(relation(all, "ns-b").acceptedBy()).containsExactly("aa", "ee", "mm", "zz");
    }
}
