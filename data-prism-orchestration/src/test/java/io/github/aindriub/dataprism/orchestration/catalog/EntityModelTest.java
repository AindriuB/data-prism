package io.github.aindriub.dataprism.orchestration.catalog;

import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.model.FieldProtection;
import io.github.aindriub.dataprism.core.model.FieldProtection.Protection;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.ModelDescription;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.KeyResolver;
import io.github.aindriub.dataprism.core.spi.ResolutionContext;
import io.github.aindriub.dataprism.core.spi.SourceDescription;
import io.github.aindriub.dataprism.core.spi.ValueTokenSource;
import io.github.aindriub.dataprism.orchestration.ContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.ContextRequest;
import io.github.aindriub.dataprism.orchestration.ContextResponse;
import io.github.aindriub.dataprism.orchestration.FollowRequest;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.links.KeyResolvers;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** {@code describe_entity_model} below the tool: what is in the model, what is left out, and every refusal. */
class EntityModelTest {

    private static final String RESOLVER = "hidden-translator";

    /** One source: its types, accepted namespaces and fields. */
    private record Source(String name, Set<String> types, List<String> keys, List<FieldProtection> fields) {
    }

    private static FieldProtection chainable(String path, String namespace) {
        return new FieldProtection(path, Protection.ABSENT, null, namespace);
    }

    private static FieldProtection valued(String path, Protection protection, String namespace) {
        return new FieldProtection(path, protection, namespace, null);
    }

    private static Source source(String name, Set<String> types, List<String> keys, FieldProtection... fields) {
        return new Source(name, types, keys, List.of(fields));
    }

    /** Three sources of PARCEL and one of DEPOT that accepts a parcel key. */
    private static List<Source> estate() {
        return List.of(
                source("ledger-src", Set.of("PARCEL"), List.of("parcel-ref"), chainable("parcel", "parcel-ref"),
                        valued("owner", Protection.SYNTHETIC, "PERSON_NAME"),
                        valued("account", Protection.TOKEN, "ACCOUNT"),
                        valued("shown", Protection.VERBATIM, null)),
                source("scan-src", Set.of("PARCEL"), List.of("parcel-ref"),
                        valued("holder", Protection.TOKEN, "PERSON_NAME"),
                        valued("mail", Protection.SYNTHETIC, "EMAIL")),
                source("route-src", Set.of("PARCEL"), List.of("route-code"),
                        valued("gone", Protection.ABSENT, null), valued("masked", Protection.MARKER, null)),
                source("depot-src", Set.of("DEPOT"), List.of("parcel-ref"),
                        valued("keeper", Protection.SYNTHETIC, "ACCOUNT")));
    }

    private static final class Fixture {
        final AtomicInteger fetches = new AtomicInteger();
        final AtomicInteger resolutions = new AtomicInteger();
        final AtomicInteger builds = new AtomicInteger();
        List<LlmResponseValidator> validators = List.of(new SensitivePatternValidator());
        SourceVisibility visibility = SourceVisibility.allowAll();
        Set<String> undescribable = Set.of();
        boolean describeThrows;
        boolean links = true;
        boolean ignoresWithLinks;
        ValueTokenSource tokens = new HmacValueTokenSource(
                StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data"));
        final List<Source> sources;

        Fixture(List<Source> sources) {
            this.sources = sources;
        }

        CatalogQueries queries() {
            List<DataSourceAdapter<?>> adapters = new ArrayList<>();
            sources.forEach(source -> adapters.add(adapter(source)));
            ContextOrchestrator orchestrator = new ContextOrchestrator() {
                @Override
                public ContextResponse buildContext(ContextRequest request, PrivacyContext privacy,
                                                    InvestigationContext caller) {
                    builds.incrementAndGet();
                    throw new IllegalStateException("never");
                }

                @Override
                public ContextResponse follow(FollowRequest request, PrivacyContext privacy,
                                              InvestigationContext caller) {
                    builds.incrementAndGet();
                    throw new IllegalStateException("never");
                }

                @Override
                public Optional<ModelDescription> describe(String name, PrivacyContext privacy, boolean withLinks) {
                    if (describeThrows) {
                        throw new IllegalStateException("describe failed with SECRET-TEXT");
                    }
                    if (undescribable.contains(name)) {
                        return Optional.empty();
                    }
                    return sources.stream().filter(s -> s.name().equals(name)).findFirst()
                            .map(s -> new ModelDescription(withLinks || ignoresWithLinks ? s.fields()
                                    : s.fields().stream().map(f -> new FieldProtection(f.path(), f.protection(),
                                            f.valueNamespace(), null)).toList(),
                                    ModelDescription.Undeclared.REFUSE));
                }
            };
            return new CatalogQueries(SourceCatalog.build(adapters, Map.of()), visibility,
                    new SourceAliasing(tokens),
                    new RealNamesPolicy(List.of("scope-*")), orchestrator, validators, PagingSettings.defaults(), null,
                    links, new CatalogQueriesTest.CountingMetrics(),
                    Clock.fixed(Instant.parse("2029-06-01T00:00:00Z"), ZoneOffset.UTC),
                    new KeyResolvers(List.of(resolver("parcel-ref", "route-code"))));
        }

        private DataSourceAdapter<String> adapter(Source source) {
            return new DataSourceAdapter<>() {
                @Override
                public String sourceName() {
                    return source.name();
                }

                @Override
                public Class<String> responseType() {
                    return String.class;
                }

                @Override
                public String fetch(DataRequest request) {
                    fetches.incrementAndGet();
                    throw new IllegalStateException("never");
                }

                @Override
                public SourceDescription description() {
                    return new SourceDescription(source.types(), null, null,
                            source.keys().stream().map(KeyNamespace::new).toList(), null, null);
                }
            };
        }

        private KeyResolver resolver(String from, String to) {
            return new KeyResolver() {
                @Override
                public String name() {
                    return RESOLVER;
                }

                @Override
                public KeyNamespace from() {
                    return new KeyNamespace(from);
                }

                @Override
                public KeyNamespace to() {
                    return new KeyNamespace(to);
                }

                @Override
                public Resolution resolve(String key, ResolutionContext context, int limit) {
                    resolutions.incrementAndGet();
                    throw new IllegalStateException("never");
                }
            };
        }

        CatalogQueries.Outcome model(String entityType, boolean real, String... grant) {
            InvestigationContext caller = new InvestigationContext("p", "c", "CASE-1",
                    real ? Set.of(Capability.EXPOSE_SOURCE_NAMES) : Set.of(),
                    SourceGrant.of(grant.length == 0 ? Set.of("*") : Set.of(grant)));
            return queries().describeEntityModel(entityType, caller, CatalogQueriesTest.context("scope-a"), "c-1");
        }
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(node -> out.add(node.asString()));
        return out;
    }

    /** {@code source:field} of each entry. */
    private static List<String> fields(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(node -> out.add(node.get("source").asString() + ":" + node.get("field").asString()));
        return out;
    }

    private static Map<String, List<String>> comparable(JsonNode body) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        body.path("comparableValues")
                .forEach(node -> out.put(node.get("valueNamespace").asString(), fields(node.get("fields"))));
        return out;
    }

    private static void assertRefused(CatalogQueries.Outcome outcome, String reason) {
        assertThat(outcome.refusalCode()).isEqualTo("ENTITY_MODEL_NOT_AVAILABLE");
        assertThat(outcome.body()).isNull();
        assertThat(outcome.dispositions()).containsExactly(Map.entry("catalog", "REFUSED:" + reason));
    }

    @Test
    @DisplayName("the model holds the sources of the type, the namespaces between them and the comparable values")
    void theWholeModel() {
        CatalogQueries.Outcome outcome = new Fixture(estate()).model("PARCEL", true);

        JsonNode body = outcome.body();
        assertThat(body.get("correlationId").asString()).isEqualTo("c-1");
        assertThat(body.get("labels").asString()).isEqualTo("REAL");
        assertThat(body.get("entityType").asString()).isEqualTo("PARCEL");
        assertThat(texts(body.get("sources"))).containsExactly("ledger-src", "route-src", "scan-src");
        JsonNode parcel = body.get("keyNamespaces").get(0);
        assertThat(parcel.get("keyNamespace").asString()).isEqualTo("parcel-ref");
        assertThat(fields(parcel.get("producedBy"))).containsExactly("ledger-src:parcel");
        assertThat(texts(parcel.get("acceptedBy"))).containsExactly("depot-src", "ledger-src", "scan-src");
        assertThat(parcel.get("reachesAs").size()).isEqualTo(1);
        assertThat(parcel.get("reachesAs").get(0).get("keyNamespace").asString()).isEqualTo("route-code");
        assertThat(texts(parcel.get("reachesAs").get(0).get("acceptedBy"))).containsExactly("route-src");
        JsonNode route = body.get("keyNamespaces").get(1);
        assertThat(route.get("keyNamespace").asString()).isEqualTo("route-code");
        assertThat(route.has("producedBy")).isFalse();
        assertThat(route.has("reachesAs")).isFalse();
        // The depot source accepts a parcel key, so it is named in the response and audited.
        assertThat(outcome.sourceSystems())
                .containsExactlyInAnyOrder("depot-src", "ledger-src", "route-src", "scan-src");
        assertThat(outcome.dispositions()).isEmpty();
    }

    @Test
    @DisplayName("comparableValues needs two sources of the type with a SYNTHETIC or TOKEN field in the namespace")
    void comparableValuesNeedTwoPermittedSources() {
        JsonNode body = new Fixture(estate()).model("PARCEL", true).body();

        // ACCOUNT has one such source of the type, the other being of another type; EMAIL has one.
        assertThat(comparable(body)).containsExactly(
                Map.entry("PERSON_NAME", List.of("ledger-src:owner", "scan-src:holder")));
    }

    @Test
    @DisplayName("two fields of one source are not comparable, and a left-out source takes its comparison with it")
    void comparableValuesCountSourcesNotFields() {
        List<Source> one = List.of(source("aa-src", Set.of("PARCEL"), List.of(),
                        valued("x", Protection.SYNTHETIC, "PERSON_NAME"), valued("y", Protection.TOKEN, "PERSON_NAME")));

        assertThat(new Fixture(one).model("PARCEL", true).body().has("comparableValues")).isFalse();
        assertThat(new Fixture(estate()).model("PARCEL", true, "ledger-src", "route-src").body()
                .has("comparableValues")).isFalse();
    }

    @Test
    @DisplayName("with links off the model holds acceptedBy only, and comparable values stay")
    void linksOff() {
        // The second orchestrator hands out key namespaces although it was not asked for them.
        for (boolean ignoresWithLinks : new boolean[] {false, true}) {
            Fixture fx = new Fixture(estate());
            fx.links = false;
            fx.ignoresWithLinks = ignoresWithLinks;

            JsonNode body = fx.model("PARCEL", true).body();

            assertThat(body.get("keyNamespaces").size()).isEqualTo(2);
            body.get("keyNamespaces").forEach(relation -> assertThat(relation.propertyNames())
                    .containsExactlyInAnyOrder("keyNamespace", "acceptedBy"));
            assertThat(comparable(body)).containsKey("PERSON_NAME");
        }
    }

    @Test
    @DisplayName("reachesAs is shown only where a permitted source produces the namespace")
    void reachesAsNeedsAPermittedProducer() {
        // ledger-src is the one producer of parcel-ref.
        JsonNode without = new Fixture(estate()).model("PARCEL", true, "scan-src", "route-src").body()
                .get("keyNamespaces");

        assertThat(without.get(0).get("keyNamespace").asString()).isEqualTo("parcel-ref");
        assertThat(without.get(0).propertyNames()).containsExactlyInAnyOrder("keyNamespace", "acceptedBy");
        assertThat(texts(without.get(0).get("acceptedBy"))).containsExactly("scan-src");

        JsonNode with = new Fixture(estate()).model("PARCEL", true, "ledger-src", "route-src").body()
                .get("keyNamespaces").get(0);

        assertThat(fields(with.get("producedBy"))).containsExactly("ledger-src:parcel");
        assertThat(texts(with.get("reachesAs").get(0).get("acceptedBy"))).containsExactly("route-src");
    }

    @Test
    @DisplayName("a source named only in reachesAs is audited")
    void aSourceReachedByTranslationIsAudited() {
        List<Source> estate = List.of(
                source("aa-src", Set.of("PARCEL"), List.of(), chainable("parcel", "parcel-ref")),
                source("zz-src", Set.of("DEPOT"), List.of("route-code")));

        CatalogQueries.Outcome outcome = new Fixture(estate).model("PARCEL", true);

        assertThat(texts(outcome.body().get("sources"))).containsExactly("aa-src");
        assertThat(outcome.sourceSystems()).containsExactlyInAnyOrder("aa-src", "zz-src");
    }

    @Test
    @DisplayName("two permitted sources under one label refuse the model, and the audit names both")
    void aLabelCollisionIsRefused() {
        Fixture fx = new Fixture(List.of(source("aa-src", Set.of("PARCEL"), List.of()),
                source("bb-src", Set.of("PARCEL"), List.of())));
        fx.tokens = new ValueTokenSource() {
            @Override
            public String hash(String value, PrivacyNamespace namespace, PrivacyContext context) {
                return "one-alias";
            }

            @Override
            public String token(String value, PrivacyNamespace namespace, PrivacyContext context) {
                return "one-alias";
            }

            @Override
            public boolean available() {
                return true;
            }
        };

        CatalogQueries.Outcome outcome = fx.model("PARCEL", false);

        assertThat(outcome.refusalCode()).isEqualTo("SOURCE_LABEL_COLLISION");
        assertThat(outcome.body()).isNull();
        assertThat(outcome.sourceSystems()).containsExactlyInAnyOrder("aa-src", "bb-src");
    }

    @Test
    @DisplayName("labels that cannot be made refuse the model")
    void labelsThatFailAreRefused() {
        Fixture fx = new Fixture(estate());
        fx.visibility = (caller, name) -> {
            throw new IllegalStateException("visibility down");
        };

        assertRefused(fx.model("PARCEL", true), "CATALOG_LABELS_FAILED");
    }

    @Test
    @DisplayName("a label over 64 code points refuses the model")
    void theLabelCapIsChecked() {
        List<Source> one = List.of(source("aa-src", Set.of("PARCEL"), List.of("parcel-ref")));
        Fixture at = new Fixture(one);
        at.tokens = new CatalogQueriesTest.ShapedTokens("n".repeat(58));
        Fixture over = new Fixture(one);
        over.tokens = new CatalogQueriesTest.ShapedTokens("n".repeat(59));

        assertThat(at.model("PARCEL", false).refused()).isFalse();
        assertRefused(over.model("PARCEL", false), "CATALOG_DESCRIPTION_REFUSED");
    }

    @Test
    @DisplayName("every list is ascending, and two estates that differ in registration order give the same body")
    void orderDoesNotDependOnRegistration() {
        List<Source> reversed = new ArrayList<>(estate());
        Collections.reverse(reversed);

        for (boolean real : new boolean[] {true, false}) {
            JsonNode first = new Fixture(estate()).model("PARCEL", real).body();
            JsonNode second = new Fixture(reversed).model("PARCEL", real).body();

            assertThat(second.toString()).isEqualTo(first.toString());
            assertThat(texts(first.get("sources"))).isSorted().hasSize(3);
            first.get("keyNamespaces").forEach(relation ->
                    assertThat(texts(relation.get("acceptedBy"))).isSorted());
            assertThat(fields(first.get("comparableValues").get(0).get("fields"))).isSorted();
        }
    }

    @Test
    @DisplayName("value namespaces and their fields are ascending")
    void comparableValuesAreOrdered() {
        List<Source> two = List.of(
                source("zz-src", Set.of("PARCEL"), List.of(), valued("b", Protection.TOKEN, "PERSON_NAME"),
                        valued("a", Protection.TOKEN, "PERSON_NAME"), valued("e", Protection.TOKEN, "EMAIL")),
                source("aa-src", Set.of("PARCEL"), List.of(), valued("n", Protection.SYNTHETIC, "PERSON_NAME"),
                        valued("e", Protection.SYNTHETIC, "EMAIL")));

        Map<String, List<String>> values = comparable(new Fixture(two).model("PARCEL", true).body());

        assertThat(values.keySet()).containsExactly("EMAIL", "PERSON_NAME");
        assertThat(values.get("PERSON_NAME")).containsExactly("aa-src:n", "zz-src:a", "zz-src:b");
    }

    @Test
    @DisplayName("a source the grant leaves out appears nowhere and changes no other line")
    void aSourceTheCallerMayNotSeeIsAsIfAbsent() {
        for (String hidden : List.of("scan-src", "route-src", "depot-src")) {
            List<Source> without = estate().stream().filter(s -> !s.name().equals(hidden)).toList();
            String[] grant = without.stream().map(Source::name).toArray(String[]::new);

            CatalogQueries.Outcome granted = new Fixture(estate()).model("PARCEL", true, grant);

            assertThat(granted.body().toString()).as(hidden)
                    .isEqualTo(new Fixture(without).model("PARCEL", true).body().toString())
                    .doesNotContain(hidden);
            assertThat(granted.sourceSystems()).as(hidden).doesNotContain(hidden);
        }
    }

    @Test
    @DisplayName("visibility narrows acceptedBy as well as sources")
    void visibilityNarrowsEveryList() {
        Fixture fx = new Fixture(estate());
        fx.visibility = (caller, name) -> !name.equals("depot-src") && !name.equals("scan-src");

        String body = fx.model("PARCEL", true).body().toString();

        assertThat(body).contains("ledger-src").doesNotContain("depot-src").doesNotContain("scan-src");
    }

    @Test
    @DisplayName("no resolver name appears, and under aliases no real name appears")
    void noResolverNameAndNoRealNameUnderAliases() {
        CatalogQueries.Outcome outcome = new Fixture(estate()).model("PARCEL", false);

        String body = outcome.body().toString();
        assertThat(outcome.body().get("labels").asString()).isEqualTo("ALIAS");
        assertThat(body).contains("reachesAs").doesNotContain(RESOLVER);
        estate().forEach(source -> assertThat(body).doesNotContain(source.name()));
        assertThat(new Fixture(estate()).model("PARCEL", true).body().toString()).doesNotContain(RESOLVER);
    }

    @Test
    @DisplayName("under aliases the audit names the real sources, and not one the caller may not see")
    void theAuditNamesRealSourcesUnderAliases() {
        CatalogQueries.Outcome outcome =
                new Fixture(estate()).model("PARCEL", false, "ledger-src", "route-src", "depot-src");

        assertThat(outcome.body().get("labels").asString()).isEqualTo("ALIAS");
        assertThat(outcome.sourceSystems()).containsExactlyInAnyOrder("depot-src", "ledger-src", "route-src");
    }

    @Test
    @DisplayName("a real name that has a sensitive shape is scanned and refuses the whole model")
    void aShapedRealNameIsRefused() {
        // A PPSN shape with a deliberately wrong check character.
        List<Source> shaped = List.of(source("org-1234567a", Set.of("PARCEL"), List.of("parcel-ref")),
                source("other-src", Set.of("PARCEL"), List.of("parcel-ref")));

        assertRefused(new Fixture(shaped).model("PARCEL", true), "CATALOG_DESCRIPTION_REFUSED");
    }

    @Test
    @DisplayName("an unknown type and a type only hidden sources serve are one refusal; only the audit differs")
    void unknownAndHiddenTypesAreRefusedAlike() {
        CatalogQueries.Outcome unknown = new Fixture(estate()).model("VEHICLE", true);
        CatalogQueries.Outcome hidden = new Fixture(estate()).model("DEPOT", true, "ledger-src");

        assertRefused(unknown, "CATALOG_UNKNOWN_ENTITY_TYPE");
        assertRefused(hidden, "CATALOG_NO_PERMITTED_SOURCE");
        assertThat(unknown.sourceSystems()).isEmpty();
        assertThat(hidden.sourceSystems()).isEmpty();
    }

    @Test
    @DisplayName("a source that declares no type serves every type")
    void anUndeclaredSourceServesAnyType() {
        List<Source> any = List.of(source("aa-src", Set.of(), List.of("parcel-ref")));

        JsonNode body = new Fixture(any).model("VEHICLE", true).body();

        assertThat(texts(body.get("sources"))).containsExactly("aa-src");
    }

    @Test
    @DisplayName("a source that cannot be described refuses the whole model")
    void aSourceThatCannotBeDescribedRefuses() {
        Fixture empty = new Fixture(estate());
        empty.undescribable = Set.of("scan-src");
        Fixture throwing = new Fixture(estate());
        throwing.describeThrows = true;

        assertRefused(empty.model("PARCEL", true), "CATALOG_DESCRIPTION_FAILED");
        CatalogQueries.Outcome thrown = throwing.model("PARCEL", true);
        assertRefused(thrown, "CATALOG_DESCRIPTION_FAILED");
        assertThat(thrown.toString()).doesNotContain("SECRET-TEXT");
    }

    @Test
    @DisplayName("a body a validator rejects, or cannot judge, is refused whole")
    void theValidatorsDecide() {
        Fixture rejecting = new Fixture(estate());
        rejecting.validators = List.of(new SensitivePatternValidator(), (body, raw, emitted, context) ->
                ValidationResult.failed(List.of(new Violation("$", "X", "test", "PII"))));
        Fixture throwing = new Fixture(estate());
        throwing.validators = List.of((body, raw, emitted, context) -> {
            throw new IllegalStateException("validator down");
        });

        assertRefused(rejecting.model("PARCEL", true), "CATALOG_DESCRIPTION_REFUSED");
        assertRefused(throwing.model("PARCEL", true), "CATALOG_DESCRIPTION_REFUSED");
    }

    @Test
    @DisplayName("under aliases the validators are told exactly the labels this server made")
    void aliasesAreEmittedValues() {
        List<Set<String>> seen = new ArrayList<>();
        Fixture fx = new Fixture(estate());
        fx.validators = List.of((body, raw, emitted, context) -> {
            seen.add(Set.copyOf(emitted));
            return ValidationResult.ok();
        });

        JsonNode body = fx.model("PARCEL", false).body();

        List<String> expected = new ArrayList<>(texts(body.get("keyNamespaces").get(0).get("acceptedBy")));
        expected.addAll(texts(body.get("sources")));
        expected.add("c-1");
        assertThat(seen).hasSize(1);
        assertThat(seen.get(0)).containsExactlyInAnyOrderElementsOf(Set.copyOf(expected));
    }

    @Test
    @DisplayName("a body over a cap of the served schema is refused")
    void theSchemaCapsAreChecked() {
        for (List<Source> over : List.of(
                List.of(source("aa-src", Set.of("PARCEL"), List.of(), chainable("f".repeat(65), "parcel-ref"))),
                List.of(source("aa-src", Set.of("PARCEL"), List.of(), valued("x", Protection.TOKEN, "lower")),
                        source("bb-src", Set.of("PARCEL"), List.of(), valued("x", Protection.TOKEN, "lower"))))) {
            assertThat(new Fixture(over).model("PARCEL", true).refusalCode()).as(over.toString())
                    .isEqualTo("ENTITY_MODEL_NOT_AVAILABLE");
        }
        List<Source> atTheCap =
                List.of(source("aa-src", Set.of("PARCEL"), List.of(), chainable("f".repeat(64), "parcel-ref")));
        assertThat(new Fixture(atTheCap).model("PARCEL", true).refused()).isFalse();
    }

    @Test
    @DisplayName("an entity type outside the schema pattern is refused, not echoed")
    void anEntityTypeOutsideThePatternIsRefused() {
        List<Source> any = List.of(source("aa-src", Set.of(), List.of("parcel-ref")));

        assertThat(new Fixture(any).model("not a type", true).refusalCode())
                .isEqualTo("ENTITY_MODEL_NOT_AVAILABLE");
    }

    @Test
    @DisplayName("no adapter is read, no resolver is called and no context is built")
    void onlyDeclarationsAreRead() {
        Fixture fx = new Fixture(estate());

        fx.model("PARCEL", true);
        fx.model("DEPOT", false);

        assertThat(fx.fetches).hasValue(0);
        assertThat(fx.resolutions).hasValue(0);
        assertThat(fx.builds).hasValue(0);
    }

    @Test
    @DisplayName("a generated estate of 500 sources gives one body that names every producer")
    void aLargeEstate() {
        List<Source> large = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            large.add(source(String.format("src-%03d", i), Set.of("PARCEL"), List.of("parcel-ref"),
                    chainable("parcel", "parcel-ref"), valued("owner", Protection.SYNTHETIC, "PERSON_NAME")));
        }

        JsonNode body = new Fixture(large).model("PARCEL", false).body();

        assertThat(body.get("keyNamespaces").get(0).get("producedBy").size()).isEqualTo(500);
    }
}
