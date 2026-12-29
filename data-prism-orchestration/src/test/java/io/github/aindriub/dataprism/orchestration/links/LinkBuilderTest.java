package io.github.aindriub.dataprism.orchestration.links;

import io.github.aindriub.dataprism.annotations.Chainable;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.SensitiveObject;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.spi.ChainableField;
import io.github.aindriub.dataprism.core.spi.ChainableView;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.link.FollowPayload;
import io.github.aindriub.dataprism.core.link.LinkBinding;
import io.github.aindriub.dataprism.core.link.LinkCodec;
import io.github.aindriub.dataprism.core.link.LinkKeys;
import io.github.aindriub.dataprism.core.link.LinkOpenResult;
import io.github.aindriub.dataprism.core.link.LinkRelation;
import io.github.aindriub.dataprism.core.link.LinkSettings;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.KeyResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ResolutionContext;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.core.spi.SourceDescription;
import io.github.aindriub.dataprism.orchestration.ContextRequest;
import io.github.aindriub.dataprism.orchestration.ContextResponse;
import io.github.aindriub.dataprism.orchestration.DefaultContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.NamespaceCorrelationService;
import io.github.aindriub.dataprism.orchestration.OrchestrationOptions;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.orchestration.SourceResult;
import io.github.aindriub.dataprism.orchestration.catalog.RealNamesPolicy;
import io.github.aindriub.dataprism.orchestration.catalog.SourceCatalog;
import io.github.aindriub.dataprism.orchestration.catalog.SourceLabels;
import io.github.aindriub.dataprism.orchestration.catalog.SourceVisibility;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.RawValueLeakValidator;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.DecimalNode;
import tools.jackson.databind.node.DoubleNode;
import tools.jackson.databind.node.StringNode;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** What links are built from, toward whom, and in what order. */
public class LinkBuilderTest {

    /** A record carrying chainable keys, as a source model would. */
    public record Parcel(
            @InternalIdentifier @Chainable(keyNamespace = "parcel-ref") String parcel,
            @InternalIdentifier @Chainable(keyNamespace = "depot-ref") List<String> depots,
            List<Route> routes,
            String note) {
    }

    @SensitiveObject
    public record Route(@InternalIdentifier @Chainable(keyNamespace = "depot-ref") String depot) {
    }

    /** A record with nothing chainable. */
    public record Plain(String note) {
    }

    public static final Instant NOW = Instant.parse("2026-10-09T12:00:00Z");
    public static final Instant SCOPE_END = Instant.parse("2030-01-01T00:00:00Z");
    public static final String PRINCIPAL = "investigator-1";
    public static final String SCOPE = "SCOPE-1";

    /** A configurable orchestrator with links on. */
    public static final class Rig {
        public final List<DataSourceAdapter<?>> adapters = new ArrayList<>();
        public final List<String> resolverCalls = new CopyOnWriteArrayList<>();
        public final AtomicInteger fetches = new AtomicInteger();
        public final Map<Metric, AtomicInteger> counters = new java.util.concurrent.ConcurrentHashMap<>();
        public final List<AuditEvent> audit = new CopyOnWriteArrayList<>();
        private final List<KeyResolver> resolvers = new ArrayList<>();
        private final List<LlmResponseValidator> validators = new ArrayList<>(List.of(new SensitivePatternValidator()));
        private SourceVisibility visibility = SourceVisibility.allowAll();
        private int cap = 50;
        private Instant scopeEnd = SCOPE_END;
        private boolean scopeEndKnown = true;
        private boolean enabled = true;
        private int maxResponseBytes = RequestLimits.DEFAULT.maxResponseBytes();
        private Duration lifetime = Duration.ofMinutes(30);
        private int maxLength = 1024;
        private String linkKeyId = "link-key";
        public final StaticSecretKeyProvider keys = StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");
        public final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        public Rig source(String name, Object record, String... inputKeys) {
            return typedSource(name, record, Set.of(), Map.of(), inputKeys);
        }

        /** A source that declares entity types and which input namespace answers which type. */
        public Rig typedSource(String name, Object record, Set<String> types, Map<KeyNamespace, String> mapping,
                               String... inputKeys) {
            List<KeyNamespace> inputs = new ArrayList<>();
            for (String key : inputKeys) {
                inputs.add(new KeyNamespace(key));
            }
            SourceDescription description = new SourceDescription(types, null, null, inputs, null, null, mapping);
            adapters.add(new DataSourceAdapter<Object>() {
                @Override
                public String sourceName() {
                    return name;
                }

                @Override
                @SuppressWarnings("unchecked")
                public Class<Object> responseType() {
                    return record == null ? (Class<Object>) (Class<?>) Plain.class : (Class<Object>) record.getClass();
                }

                @Override
                public Object fetch(DataRequest request) {
                    fetches.incrementAndGet();
                    return record;
                }

                @Override
                public SourceDescription description() {
                    return description;
                }
            });
            return this;
        }

        public Rig resolver(String name, String from, String to) {
            resolvers.add(new KeyResolver() {
                @Override
                public String name() {
                    return name;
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
                public Resolution resolve(String key, ResolutionContext context, int maxResults) {
                    resolverCalls.add(name);
                    return new Resolution(List.of(), false);
                }
            });
            return this;
        }

        public Rig visibility(SourceVisibility visibility) {
            this.visibility = visibility;
            return this;
        }

        public Rig cap(int cap) {
            this.cap = cap;
            return this;
        }

        public Rig disabled() {
            this.enabled = false;
            return this;
        }

        public Rig maxResponseBytes(int maxResponseBytes) {
            this.maxResponseBytes = maxResponseBytes;
            return this;
        }

        public Rig scopeEnd(Instant scopeEnd) {
            this.scopeEnd = scopeEnd;
            return this;
        }

        public Rig scopeEndUnknown() {
            this.scopeEndKnown = false;
            return this;
        }

        public Rig lifetime(Duration lifetime) {
            this.lifetime = lifetime;
            return this;
        }

        public Rig maxLength(int maxLength) {
            this.maxLength = maxLength;
            return this;
        }

        public Rig linkKeyId(String linkKeyId) {
            this.linkKeyId = linkKeyId;
            return this;
        }

        public Rig validator(LlmResponseValidator validator) {
            validators.add(validator);
            return this;
        }

        public LinkSettings settings() {
            return new LinkSettings(linkKeyId, Optional.of(lifetime), maxLength, true, Duration.ofSeconds(5));
        }

        public LinkCodec codec() {
            LinkKeys linkKeys = new LinkKeys(id -> id.equals(linkKeyId)
                    ? "link-key-material-0123456789abcdef0123456789".getBytes() : keys.secret(id),
                    linkKeyId, "pseudo-key");
            return new LinkCodec(settings(), linkKeys, clock);
        }

        public static LinkBinding binding() {
            return new LinkBinding(SCOPE, PRINCIPAL, SCOPE_END, SCOPE_END);
        }

        public DefaultContextOrchestrator orchestrator() {
            ScrubbingEngine scrubber = (record, ctx) -> {
                String note = record instanceof Parcel p ? p.note() : record instanceof Plain n ? n.note() : null;
                return new ScrubResult(MAPPER.createObjectNode().put("note", note == null ? "n" : note),
                        Set.of(), Map.of("/note", PrivacyAction.PASS_THROUGH));
            };
            PrivacyMetrics metrics = new PrivacyMetrics() {
                @Override
                public void increment(Metric metric) {
                    counters.computeIfAbsent(metric, m -> new AtomicInteger()).incrementAndGet();
                }

                @Override
                public void increment(Metric metric, String sourceName) {
                    increment(metric);
                }

                @Override
                public void record(Metric metric, String sourceName, Duration duration) {
                }
            };
            OrchestrationOptions options = OrchestrationOptions.defaults().withVisibility(visibility);
            if (enabled) {
                options = options.withLinks(new OrchestrationOptions.LinkIssuing(codec(), cap,
                        new KeyResolvers(resolvers), Map.of(), clock));
            }
            var resolver = new DefaultFieldMetadataResolver();
            return new DefaultContextOrchestrator(adapters, scrubber, resolver, validators,
                    (subjectId, namespace, ctx) -> "SUBJ-1", new ParameterFingerprinter(keys),
                    new AuditRecorder(audit::add, clock, "test-1"), new PassThroughIdentityResolver(),
                    new SourceFanOut(SourceCircuitBreaker.disabled(), Clock.systemUTC(), SourceFanOutOptions.defaults()),
                    new InMemoryScopeBudget(), limits(), new NamespaceCorrelationService(resolver),
                    new SourceAliasing(new HmacValueTokenSource(keys)), metrics, options);
        }

        private RequestLimits limits() {
            RequestLimits d = RequestLimits.DEFAULT;
            return new RequestLimits(d.maxSources(), d.maxRecords(), maxResponseBytes, d.perSourceTimeout(),
                    d.maxConcurrency(), d.scopeReadBudget(), d.requestTimeout(), d.scopeTotalReadBudget());
        }

        public ContextResponse run() {
            return orchestrator().buildContext(ContextRequest.of("THING", "1"),
                    scopeEndKnown ? context(scopeEnd) : context(null), caller());
        }

        public int count(Metric metric) {
            AtomicInteger value = counters.get(metric);
            return value == null ? 0 : value.get();
        }
    }

    public static final JsonMapper MAPPER = JsonMapper.builder().build();

    public static PrivacyContext context() {
        return context(SCOPE_END);
    }

    public static PrivacyContext context(Instant expiresAt) {
        return new PrivacyContext(SCOPE, PrivacyScopeType.CASE, "DEFAULT", "test", expiresAt,
                PseudonymisationVersion.HMAC_SHA256_V1);
    }

    public static InvestigationContext caller() {
        return new InvestigationContext(PRINCIPAL, "client-1", "CASE-1", Set.of(), SourceGrant.of(Set.of("*")));
    }

    private static Rig rig() {
        return new Rig();
    }

    private static SourceResult originOf(ContextResponse response) {
        return response.sources().values().stream().filter(s -> !s.links().isEmpty() || s.linksOmitted() != null)
                .findFirst().orElseThrow();
    }

    private static Parcel parcel() {
        return new Parcel("P-1", List.of("D-1", "D-2"), List.of(new Route("D-9")), "ok");
    }

    @Test
    void directLinkOnAnExactNamespaceMatch() {
        ContextResponse response = rig().source("origin-api", parcel())
                .source("parcel-api", new Plain("a"), "parcel-ref").run();

        List<IssuedLink> links = originOf(response).links();
        assertThat(links).hasSize(1);
        assertThat(links.get(0).rel()).isEqualTo("direct");
        assertThat(links.get(0).field()).isEqualTo("parcel");
        assertThat(links.get(0).namespace()).isEqualTo("parcel-ref");
        assertThat(links.get(0).toNamespace()).isNull();
    }

    @Test
    void translatedLinkThroughExactlyOneDeclaredResolver() {
        Rig rig = rig().source("origin-api", parcel()).source("route-api", new Plain("a"), "route-code")
                .resolver("parcel-to-route", "parcel-ref", "route-code");

        List<IssuedLink> links = originOf(rig.run()).links();

        assertThat(links).hasSize(1);
        assertThat(links.get(0).rel()).isEqualTo("translated");
        assertThat(links.get(0).namespace()).isEqualTo("parcel-ref");
        assertThat(links.get(0).toNamespace()).isEqualTo("route-code");
    }

    @Test
    void aTargetThatIsReachableBothWaysGetsTheDirectLinkOnly() {
        Rig rig = rig().source("origin-api", parcel())
                .source("both-api", new Plain("a"), "route-code", "parcel-ref")
                .resolver("parcel-to-route", "parcel-ref", "route-code");

        List<IssuedLink> links = originOf(rig.run()).links();

        assertThat(links).extracting(IssuedLink::rel).containsExactly("direct");
    }

    @Test
    void neverThroughTwoResolvers() {
        Rig rig = rig().source("origin-api", parcel()).source("far-api", new Plain("a"), "end-ref")
                .resolver("first", "parcel-ref", "middle-ref").resolver("second", "middle-ref", "end-ref");

        assertThat(rig.run().sources().values()).allMatch(s -> s.links().isEmpty());
    }

    @Test
    void aNearMissNamespaceGivesNoLink() {
        // The flag matters: case-insensitive or prefix matching would link these. Namespaces are lower case
        // by grammar, so the near misses are a prefix, an extension and a different separator.
        Rig rig = rig().source("origin-api", parcel())
                .source("prefix-api", new Plain("a"), "parcel-re")
                .source("longer-api", new Plain("a"), "parcel-ref2")
                .source("other-api", new Plain("a"), "parcel-reference");

        assertThat(rig.run().sources().values()).allMatch(s -> s.links().isEmpty());
    }

    @Test
    void sameKeyAtSeveralIndicesCollapsesToTheFirst() {
        Parcel repeated = new Parcel("P-1", List.of("D-1", "D-2", "D-1"), List.of(new Route("D-2")), "ok");
        Rig rig = rig().source("origin-api", repeated).source("depot-api", new Plain("a"), "depot-ref");

        List<String> fields = originOf(rig.run()).links().stream().map(IssuedLink::field).toList();

        assertThat(fields).containsExactly("depots[0]", "depots[1]");
    }

    @Test
    void aRecordFieldInsideACollectionGetsAnIndexedPath() {
        Parcel nested = new Parcel("P-1", List.of(), List.of(new Route("D-4"), new Route("D-5")), "ok");
        Rig rig = rig().source("origin-api", nested).source("depot-api", new Plain("a"), "depot-ref");

        List<String> fields = originOf(rig.run()).links().stream().map(IssuedLink::field).toList();

        assertThat(fields).containsExactly("routes[0].depot", "routes[1].depot");
    }

    @Test
    void noLinkTowardASourceTheCallerMayNotSee() {
        Rig rig = rig().source("origin-api", parcel()).source("hidden-api", new Plain("a"), "parcel-ref")
                .visibility((caller, name) -> !name.equals("hidden-api"));

        assertThat(rig.run().sources().values()).allMatch(s -> s.links().isEmpty());
    }

    @Test
    void noLinkOnASourceThatDidNotAnswer() {
        Rig rig = rig().source("origin-api", null).source("parcel-api", new Plain("a"), "parcel-ref");

        ContextResponse response = rig.run();

        assertThat(response.sources().values()).allMatch(s -> s.links().isEmpty() && s.linksOmitted() == null);
    }

    @Test
    void aSourceIsNeverLinkedToItself() {
        Rig rig = rig().source("origin-api", parcel(), "parcel-ref");

        assertThat(rig.run().sources().values()).allMatch(s -> s.links().isEmpty());
    }

    @Test
    void aFieldWhoseDeclaredNameIsSensitiveGetsNoLink() {
        // A validator that refuses the declared name "parcel" as a lone value stands for a name that is sensitive.
        LlmResponseValidator refusesTheName = (tree, prohibited, emitted, ctx) ->
                tree.toString().contains("\"field\":\"parcel\"")
                        ? io.github.aindriub.dataprism.validation.ValidationResult.failed(List.of(
                                new io.github.aindriub.dataprism.validation.Violation("$", "NAME", "TEST")))
                        : io.github.aindriub.dataprism.validation.ValidationResult.ok();
        Rig rig = rig().source("origin-api", parcel()).source("parcel-api", new Plain("a"), "parcel-ref")
                .validator(refusesTheName);

        assertThat(rig.run().sources().values()).allMatch(s -> s.links().isEmpty());
    }

    @Test
    void linksAreOrderedByRelThenTargetThenField() {
        Rig rig = rig().source("origin-api", parcel())
                .source("b-depot-api", new Plain("a"), "depot-ref")
                .source("a-depot-api", new Plain("a"), "depot-ref")
                .source("route-api", new Plain("a"), "route-code")
                .resolver("depot-to-route", "depot-ref", "route-code");
        ContextResponse response = rig.run();

        List<IssuedLink> links = originOf(response).links();

        List<String> keys = links.stream().map(l -> l.rel() + "/" + l.target() + "/" + l.field()).toList();
        assertThat(keys).isSorted();
        assertThat(links).extracting(IssuedLink::rel).contains("direct", "translated");
    }

    @Test
    void expiryIsTheLinkLifetimeAndTheBindingIsTheSessions() {
        Rig rig = rig().source("origin-api", parcel()).source("parcel-api", new Plain("a"), "parcel-ref");
        IssuedLink link = originOf(rig.run()).links().get(0);

        assertThat(link.expiresAt()).isEqualTo("2026-10-09T12:30:00Z");
        LinkOpenResult opened = rig.codec().open(link.link(), Rig.binding(), Set.of(LinkRelation.DIRECT));
        assertThat(opened).isInstanceOf(LinkOpenResult.Opened.class);
        FollowPayload payload = (FollowPayload) ((LinkOpenResult.Opened) opened).payload();
        assertThat(payload.target()).isEqualTo(link.target());
        // Another caller's binding fails: the link is sealed to this session, not to anything in the request.
        LinkBinding other = new LinkBinding(SCOPE, "someone-else", SCOPE_END, SCOPE_END);
        assertThat(rig.codec().open(link.link(), other, Set.of(LinkRelation.DIRECT)))
                .isInstanceOf(LinkOpenResult.Refused.class);
    }

    @Test
    void issuingCallsNoResolverAndNoExtraAdapterRead() {
        Rig rig = rig().source("origin-api", parcel()).source("route-api", new Plain("a"), "route-code")
                .source("depot-api", new Plain("a"), "depot-ref")
                .resolver("parcel-to-route", "parcel-ref", "route-code");

        rig.run();

        assertThat(rig.resolverCalls).isEmpty();
        assertThat(rig.fetches.get()).isEqualTo(3);
    }

    @Test
    void aComparisonCarriesNoLinks() {
        Rig rig = rig().source("origin-api", parcel()).source("parcel-api", new Plain("a"), "parcel-ref");

        ContextResponse response = rig.orchestrator().buildContext(
                ContextRequest.comparison("THING", "1", Set.of(), "compare_entity_sources"), context(), caller());

        assertThat(response.sources().values()).allMatch(s -> s.links().isEmpty() && s.linksOmitted() == null);
        assertThat(rig.count(Metric.LINKS_ISSUED)).isZero();
    }

    private static Rig withRealValidators() {
        return rig().validator(new RawValueLeakValidator());
    }

    @Test
    void anIssuedTokenPassesTheRealValidatorsAsExactValueExemptions() {
        Rig issued = withRealValidators().source("origin-api", parcel())
                .source("parcel-api", new Plain("a"), "parcel-ref");

        ContextResponse response = issued.run();

        assertThat(originOf(response).links()).hasSize(1);
        assertThat(response.sources().values()).extracting(SourceResult::status).doesNotContain("REFUSED");
    }

    /** Shaped like an API secret, which the real pattern validator refuses unless the engine emitted it. */
    private static final String SECRET_SHAPED = "sk-a1B2c3D4e5F6g7H8i9J0";

    @Test
    void theExemptionIsTheExactValueTheEngineEmittedAndNothingNearIt() {
        SensitivePatternValidator real = new SensitivePatternValidator();
        var tree = MAPPER.createObjectNode().put("link", SECRET_SHAPED);

        assertThat(real.validate(tree, Set.of(), Set.of(), context()).violations()).isNotEmpty();
        // Exactly the emitted value is exempt.
        assertThat(real.validate(tree, Set.of(), Set.of(SECRET_SHAPED), context()).violations()).isEmpty();
        // A lookalike is ordinary data: another value, or this one when it was not emitted, is still refused.
        assertThat(real.validate(tree, Set.of(), Set.of(SECRET_SHAPED + "x"), context()).violations()).isNotEmpty();
        assertThat(real.validate(tree, Set.of(), Set.of(SECRET_SHAPED.substring(1)), context()).violations())
                .isNotEmpty();
    }

    @Test
    void anEmittedTokenNeverLaundersARawValue() {
        var tree = MAPPER.createObjectNode().put("link", SECRET_SHAPED);

        assertThat(new RawValueLeakValidator().validate(tree, Set.of(SECRET_SHAPED), Set.of(SECRET_SHAPED), context())
                .violations()).isNotEmpty();
    }

    @Test
    void aRecordValueThatLooksLikeASecretStillWithholdsItsSourceWhileOtherSourcesKeepTheirLinks() {
        Rig rig = withRealValidators()
                .source("bad-api", new Parcel("P-1", List.of(), List.of(), SECRET_SHAPED))
                .source("good-api", new Parcel("P-2", List.of(), List.of(), "ok"))
                .source("parcel-api", new Plain("a"), "parcel-ref");

        ContextResponse response = rig.run();

        // The call's own tokens are exempt, but a record cannot pre-supply one: it cannot know this call's
        // random tokens, and its own secret-shaped value is not among them.
        assertThat(response.sources().values()).extracting(SourceResult::status).contains("REFUSED");
        assertThat(response.sources().values()).filteredOn(s -> !"REFUSED".equals(s.status()))
                .anyMatch(s -> !s.links().isEmpty());
        assertThat(response.sources().values()).filteredOn(s -> "REFUSED".equals(s.status()))
                .allMatch(s -> s.links().isEmpty());
    }

    @Test
    void theFinalValidationPassSeesEveryIssuedTokenAmongTheEmittedValues() {
        List<Set<String>> emittedPerPass = new ArrayList<>();
        List<String> treePerPass = new ArrayList<>();
        LlmResponseValidator recorder = (tree, prohibited, emitted, ctx) -> {
            emittedPerPass.add(Set.copyOf(emitted));
            treePerPass.add(tree.toString());
            return io.github.aindriub.dataprism.validation.ValidationResult.ok();
        };
        Rig rig = withRealValidators().validator(recorder).source("origin-api", parcel())
                .source("parcel-api", new Plain("a"), "parcel-ref");

        List<IssuedLink> links = originOf(rig.run()).links();

        assertThat(links).isNotEmpty();
        int last = emittedPerPass.size() - 1;
        for (IssuedLink link : links) {
            assertThat(treePerPass.get(last)).contains(link.link());
            assertThat(emittedPerPass.get(last)).contains(link.link());
        }
    }

    @Test
    void twoResolversToOneSourceWithDifferentTargetNamespacesIssueBothLinks() {
        Rig rig = rig().source("origin-api", parcel()).source("both-api", new Plain("a"), "route-code", "zone-code")
                .resolver("a-parcel-route", "parcel-ref", "route-code")
                .resolver("b-parcel-zone", "parcel-ref", "zone-code");

        List<IssuedLink> links = originOf(rig.run()).links();

        assertThat(links).extracting(IssuedLink::rel).containsOnly("translated");
        assertThat(links).extracting(IssuedLink::toNamespace).containsExactlyInAnyOrder("route-code", "zone-code");
    }

    @Test
    void whenTheScopeEndsBeforeTheLifetimeTheLinkEndsWithTheScopeAndIsBoundToIt() {
        Instant scopeEnd = NOW.plus(Duration.ofMinutes(10));
        Rig rig = rig().scopeEnd(scopeEnd).source("origin-api", parcel())
                .source("parcel-api", new Plain("a"), "parcel-ref");

        IssuedLink link = originOf(rig.run()).links().get(0);

        assertThat(link.expiresAt()).isEqualTo("2026-10-09T12:10:00Z");
        LinkBinding sessions = new LinkBinding(SCOPE, PRINCIPAL, scopeEnd, scopeEnd);
        assertThat(rig.codec().open(link.link(), sessions, Set.of(LinkRelation.DIRECT)))
                .isInstanceOf(LinkOpenResult.Opened.class);
    }

    @Test
    void noLinkIsIssuedWhenTheScopeEndIsUnknown() {
        Rig rig = rig().scopeEndUnknown().source("origin-api", parcel())
                .source("parcel-api", new Plain("a"), "parcel-ref");

        ContextResponse response = rig.run();

        assertThat(response.sources().values()).allMatch(s -> s.links().isEmpty() && s.linksOmitted() == null);
        assertThat(rig.count(Metric.LINKS_ISSUED)).isZero();
    }

    @Test
    void aMultiTypeTargetWithNoTypeForTheNamespaceGetsNoLinkAndCountsAsOmitted() {
        Rig rig = rig().source("origin-api", parcel()).typedSource("hub-api", new Plain("a"),
                Set.of("DEPOT", "PARCEL"), Map.of(), "depot-code", "parcel-ref");

        ContextResponse response = rig.run();

        SourceResult origin = response.sources().values().stream().filter(s -> s.linksOmitted() != null)
                .findFirst().orElseThrow();
        assertThat(origin.links()).isEmpty();
        assertThat(origin.linksOmitted()).isEqualTo(1);
    }

    // ---- links that follow what the engine says about the record (task 301) ----

    /** One class that stands for the response of every configured source. */
    public record Blob(String note) {
    }

    private static Optional<ChainableView> viewOf(String field, String namespace, String value) {
        return Optional.of(new ChainableView(List.of(new ChainableField(field, new KeyNamespace(namespace), false)),
                MAPPER.createObjectNode().put(field, value)));
    }

    private static LinkBuilder.Result buildWith(Rig rig, BiFunction<String, Object, Optional<ChainableView>> views,
                                                String... origins) {
        LinkBuilder builder = new LinkBuilder(rig.codec(), 50, new KeyResolvers(List.of()), Map.of(), rig.clock, views);
        SourceLabels labels = SourceLabels.forRequest(SourceCatalog.build(rig.adapters, Map.of()),
                SourceVisibility.allowAll(), new SourceAliasing(new HmacValueTokenSource(rig.keys)),
                RealNamesPolicy.none(), caller(), context());
        List<LinkBuilder.Origin> answered = new ArrayList<>();
        for (String origin : origins) {
            answered.add(new LinkBuilder.Origin(origin, labels.labelOf(origin), new Blob("x")));
        }
        return builder.build(answered, labels, Rig.binding(), name -> true);
    }

    @Test
    void twoSourcesSharingOneRecordClassEachIssueLinksFromTheirOwnDeclaredField() {
        Rig rig = rig().source("a-origin", new Blob("x")).source("b-origin", new Blob("x"))
                .source("parcel-api", new Plain("p"), "parcel-ref").source("depot-api", new Plain("d"), "depot-ref");
        BiFunction<String, Object, Optional<ChainableView>> views = (name, record) ->
                name.equals("a-origin") ? viewOf("parcel", "parcel-ref", "P-1") : viewOf("depot", "depot-ref", "D-1");

        LinkBuilder.Result result = buildWith(rig, views, "a-origin", "b-origin");

        String parcelLabel = new SourceAliasing(new HmacValueTokenSource(rig.keys)).aliasFor("parcel-api", context());
        String depotLabel = new SourceAliasing(new HmacValueTokenSource(rig.keys)).aliasFor("depot-api", context());
        List<IssuedLink> fromA = result.bySource().values().stream().flatMap(l -> l.links().stream())
                .filter(l -> l.field().equals("parcel")).toList();
        List<IssuedLink> fromB = result.bySource().values().stream().flatMap(l -> l.links().stream())
                .filter(l -> l.field().equals("depot")).toList();
        assertThat(result.issued()).isEqualTo(2);
        assertThat(fromA).extracting(IssuedLink::target).containsExactly(parcelLabel);
        assertThat(fromB).extracting(IssuedLink::target).containsExactly(depotLabel);
    }

    @Test
    void aViewThatThrowsGivesNoLinkAndNoException() {
        Rig rig = rig().source("a-origin", new Blob("x")).source("parcel-api", new Plain("p"), "parcel-ref");

        LinkBuilder.Result result = buildWith(rig, (name, record) -> {
            throw new IllegalStateException("boom");
        }, "a-origin");

        assertThat(result.issued()).isZero();
        assertThat(result.bySource()).isEmpty();
    }

    @Test
    void anEmptyViewFallsBackToTheClassPath() {
        Rig rig = rig().source("parcel-api", new Plain("p"), "parcel-ref");
        rig.source("origin-api", parcel());
        LinkBuilder builder = new LinkBuilder(rig.codec(), 50, new KeyResolvers(List.of()), Map.of(), rig.clock,
                (name, record) -> Optional.empty());
        SourceLabels labels = SourceLabels.forRequest(SourceCatalog.build(rig.adapters, Map.of()),
                SourceVisibility.allowAll(), new SourceAliasing(new HmacValueTokenSource(rig.keys)),
                RealNamesPolicy.none(), caller(), context());

        LinkBuilder.Result result = builder.build(
                List.of(new LinkBuilder.Origin("origin-api", labels.labelOf("origin-api"), parcel())), labels,
                Rig.binding(), name -> true);

        assertThat(result.issued()).isEqualTo(1);
    }

    // The table of OD-403-1: a JSON number is a DecimalNode as parsed, a Java-first one is stripped of its zeros.
    static Stream<Arguments> numberKeys() {
        return Stream.of(
                Arguments.of("JSON 1.0E7", json("1.0E7"), "10000000"),
                Arguments.of("JSON 10000000.0", json("10000000.0"), "10000000.0"),
                Arguments.of("JSON 1200.50", json("1200.50"), "1200.50"),
                Arguments.of("JSON 1200.0", json("1200.0"), "1200.0"),
                Arguments.of("Java-first BigDecimal 1200",
                        DecimalNode.valueOf(new BigDecimal("1200").stripTrailingZeros()), "1200"),
                Arguments.of("Java-first double 1.0E7", DoubleNode.valueOf(1.0E7), "10000000"),
                Arguments.of("a text is sealed as sent", StringNode.valueOf("1.0E7"), "1.0E7"),
                Arguments.of("an exponent of a billion", json("1E1000000000"), "1E+1000000000"));
    }

    private static JsonNode json(String number) {
        return JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES).build().readTree(number);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("numberKeys")
    void aChainedNumberIsSealedWithoutAnExponent(String kind, JsonNode key, String sealed) {
        Rig rig = rig().source("a-origin", new Blob("x")).source("parcel-api", new Plain("p"), "parcel-ref");

        LinkBuilder.Result result = assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> buildWith(rig, (name, record) -> keys(key), "a-origin"));

        assertThat(sealedKeys(rig, result)).containsExactly(sealed);
    }

    @Test
    void twoSpellingsOfOneNumberGiveOneLink() {
        Rig rig = rig().source("a-origin", new Blob("x")).source("parcel-api", new Plain("p"), "parcel-ref");

        LinkBuilder.Result result = buildWith(rig, (name, record) ->
                keys(json("1.0E7"), json("1E7"), json("10000000")), "a-origin");

        assertThat(sealedKeys(rig, result)).containsExactly("10000000");
    }

    private static Optional<ChainableView> keys(JsonNode... values) {
        var tree = MAPPER.createObjectNode();
        var array = tree.putArray("parcels");
        for (JsonNode value : values) {
            array.add(value);
        }
        return Optional.of(new ChainableView(
                List.of(new ChainableField("parcels[]", new KeyNamespace("parcel-ref"), false)), tree));
    }

    private static List<String> sealedKeys(Rig rig, LinkBuilder.Result result) {
        return result.bySource().values().stream().flatMap(l -> l.links().stream()).map(link -> {
            LinkOpenResult opened = rig.codec().open(link.link(), Rig.binding(), Set.of(LinkRelation.DIRECT));
            FollowPayload payload = (FollowPayload) ((LinkOpenResult.Opened) opened).payload();
            return new String(payload.chainedKey(), StandardCharsets.UTF_8);
        }).toList();
    }
}
