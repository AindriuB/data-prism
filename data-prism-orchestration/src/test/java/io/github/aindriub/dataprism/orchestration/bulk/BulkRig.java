package io.github.aindriub.dataprism.orchestration.bulk;

import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.audit.AuditChainMode;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.correlation.CorrelationMdc;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.link.CollectionPagePayload;
import io.github.aindriub.dataprism.core.link.FollowPayload;
import io.github.aindriub.dataprism.core.link.InMemoryLinkAttemptLimiter;
import io.github.aindriub.dataprism.core.link.LinkAttemptGate;
import io.github.aindriub.dataprism.core.link.LinkAttemptLimiter;
import io.github.aindriub.dataprism.core.link.LinkBinding;
import io.github.aindriub.dataprism.core.link.LinkCodec;
import io.github.aindriub.dataprism.core.link.LinkKeys;
import io.github.aindriub.dataprism.core.link.LinkPayload;
import io.github.aindriub.dataprism.core.link.LinkRelation;
import io.github.aindriub.dataprism.core.link.LinkSettings;
import io.github.aindriub.dataprism.core.link.SealResult;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.KeyResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ResolutionContext;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.core.spi.SourceDescription;
import io.github.aindriub.dataprism.orchestration.ContextResponse;
import io.github.aindriub.dataprism.orchestration.DefaultContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.FollowRequest;
import io.github.aindriub.dataprism.orchestration.NamespaceCorrelationService;
import io.github.aindriub.dataprism.orchestration.OrchestrationOptions;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.orchestration.links.KeyResolvers;
import io.github.aindriub.dataprism.orchestration.links.ResolverInvoker;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * A real orchestrator with follow on, over invented sources. A record is one string; what it says decides what
 * the pipeline does with it: see {@link #scrub}.
 */
final class BulkRig {

    static final Instant START = Instant.parse("2090-01-01T00:00:00Z");
    static final Instant SCOPE_END = START.plus(Duration.ofHours(8));
    static final String SCOPE = "scope-1";
    static final String PRINCIPAL = "investigator-1";
    private static final String LINK_KEY = "link-key";

    /** A clock that moves only when a test moves it. */
    static final class SteppedClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(START);
        private final AtomicBoolean failNext = new AtomicBoolean();

        /** The next read of the time throws. */
        void failOnce() {
            failNext.set(true);
        }

        void advance(Duration by) {
            now.updateAndGet(at -> at.plus(by));
        }

        @Override
        public Instant instant() {
            if (failNext.getAndSet(false)) {
                throw new IllegalStateException("clock down");
            }
            return now.get();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    public record Note(String note) {
    }

    final SteppedClock clock = new SteppedClock();
    final StaticSecretKeyProvider secrets =
            StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");
    final LinkKeys keys = new LinkKeys(id -> id.equals(LINK_KEY)
            ? "link-key-material-0123456789abcdef0123456789".getBytes() : secrets.secret(id), LINK_KEY, "pseudo-key");
    final List<String> reads = new CopyOnWriteArrayList<>();
    final List<String> resolverCalls = new CopyOnWriteArrayList<>();
    final List<String> pseudonyms = new CopyOnWriteArrayList<>();
    final List<AuditEvent> events = new CopyOnWriteArrayList<>();
    final AtomicInteger validations = new AtomicInteger();
    /** Links the orchestrator sealed: the sealing key is looked up once for each. */
    final AtomicInteger seals = new AtomicInteger();
    /** Half-open trials show only with a breaker that opens. */
    SourceCircuitBreaker breaker = SourceCircuitBreaker.disabled();
    Consumer<String> onPseudonym = key -> { };
    /** Opened on each call's thread: one that fails leaves the source uncalled. */
    CorrelationMdc mdc = CorrelationMdc.off();
    final Map<Metric, AtomicInteger> metrics = new ConcurrentHashMap<>();
    final InMemoryScopeBudget budget = new InMemoryScopeBudget();
    /** The record each source holds for a key; a key that starts with {@code nodata} has none. */
    BiConsumer<String, String> onFetch = (source, key) -> { };
    Function<String, String> noteFor = key -> "note-of-" + key;
    /** Runs after each validation: the point where a key's read is done. */
    Runnable onValidated = () -> { };
    Predicate<AuditEvent> auditFails = event -> false;
    long maxAuditEntryBytes = 4L * 1024 * 1024;
    LinkAttemptLimiter limiter = new InMemoryLinkAttemptLimiter(20, Duration.ofMinutes(10),
            Clock.fixed(START, ZoneOffset.UTC));
    Set<String> hidden = ConcurrentHashMap.newKeySet();
    List<String> sourceNames = new ArrayList<>(List.of("parcel-api", "depot-api"));
    final List<KeyResolver> resolvers = new ArrayList<>();
    BulkSettings bulk = BulkSettings.defaults();
    boolean followEnabled = true;
    boolean linksEnabled = true;
    Instant scopeEnd = SCOPE_END;
    int subjectBudget = 100;
    int scopeTotalBudget = 50_000;
    int maxRecords = 500;
    int maxResponseBytes = 512 * 1024;
    int recordsPerSource = 60;
    int bytesPerSource = 64 * 1024;
    int maxConcurrency = 4;
    Duration requestTimeout = Duration.ofSeconds(10);
    private DefaultContextOrchestrator orchestrator;

    static SourceDescription description() {
        return new SourceDescription(Set.of(), null, null,
                List.of(new KeyNamespace("parcel-ref"), new KeyNamespace("route-code")), null, null, Map.of());
    }

    BulkRig resolver(String name, Function<String, KeyResolver.Resolution> behaviour) {
        resolvers.add(new KeyResolver() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public KeyNamespace from() {
                return new KeyNamespace("order-ref");
            }

            @Override
            public KeyNamespace to() {
                return new KeyNamespace("route-code");
            }

            @Override
            public Resolution resolve(String key, ResolutionContext context, int maxResults) {
                resolverCalls.add(key);
                return behaviour.apply(key);
            }
        });
        return this;
    }

    static KeyResolver.Resolution keys(String... keys) {
        return new KeyResolver.Resolution(List.of(keys), false);
    }

    LinkCodec codec() {
        return new LinkCodec(new LinkSettings(LINK_KEY, Optional.of(Duration.ofMinutes(30)), 1024, true,
                Duration.ofSeconds(5)), keys, clock);
    }

    /** The codec the orchestrator seals with, over keys of its own so that its seals can be counted. */
    private LinkCodec issuingCodec() {
        LinkKeys counted = new LinkKeys(id -> {
            if (id.equals(LINK_KEY)) {
                seals.incrementAndGet();
            }
            return keys.currentKeyId().equals(id)
                    ? "link-key-material-0123456789abcdef0123456789".getBytes() : secrets.secret(id);
        }, LINK_KEY, "pseudo-key");
        // Building the keys looks the key up too.
        seals.set(0);
        return new LinkCodec(new LinkSettings(LINK_KEY, Optional.of(Duration.ofMinutes(30)), 1024, true,
                Duration.ofSeconds(5)), counted, clock);
    }

    PrivacyContext context() {
        return new PrivacyContext(SCOPE, PrivacyScopeType.CASE, "DEFAULT", "test", scopeEnd,
                PseudonymisationVersion.HMAC_SHA256_V1);
    }

    static InvestigationContext caller() {
        return new InvestigationContext(PRINCIPAL, "client-1", "CASE-1", Set.of(), SourceGrant.of(Set.of("*")));
    }

    String label(String source) {
        return new SourceAliasing(new HmacValueTokenSource(secrets)).aliasFor(source, context());
    }

    private String seal(LinkPayload payload) {
        SealResult sealed = codec().sealDetailed(payload,
                new LinkBinding(SCOPE, PRINCIPAL, SCOPE_END, SCOPE_END));
        return ((SealResult.Issued) sealed).link().token();
    }

    String direct(String source, String key) {
        return seal(new FollowPayload(new byte[8], clock.instant(), "parcel-ref", Optional.empty(),
                key.getBytes(StandardCharsets.UTF_8), label(source), LinkRelation.DIRECT));
    }

    String translated(String source, String resolver, String key) {
        return seal(new FollowPayload(new byte[8], clock.instant(), "order-ref", Optional.of(resolver),
                key.getBytes(StandardCharsets.UTF_8), label(source), LinkRelation.TRANSLATED));
    }

    String page(String source, String key) {
        return seal(new CollectionPagePayload(new byte[8], clock.instant(), label(source), "PARCEL",
                key.getBytes(StandardCharsets.UTF_8), "parcel-ref", "items", 1, new byte[12], 10));
    }

    /** A token of the right shape whose tag does not verify. */
    String forged(int n) {
        char[] chars = direct("parcel-api", "F-" + n).toCharArray();
        int at = chars.length - 3;
        chars[at] = chars[at] == 'A' ? 'B' : 'A';
        return new String(chars);
    }

    /**
     * {@code refuse} in a record refuses the scrub, {@code invalid} fails validation, {@code list-n} holds an array
     * of n records, {@code broken} breaks the scrubber.
     */
    private static ScrubResult scrub(Object record) {
        String note = ((Note) record).note();
        if (note.contains("refuse")) {
            throw new PrivacyRefusedException("UNCLASSIFIED_FIELD", "$", "refused");
        }
        if (note.contains("broken")) {
            throw new IllegalStateException("detail of " + note);
        }
        ObjectNode tree = JsonMapper.builder().build().createObjectNode();
        if (note.startsWith("list-")) {
            var array = tree.putArray("items");
            for (int i = 0; i < Integer.parseInt(note.substring(5)); i++) {
                array.addObject().put("n", i);
            }
        } else {
            tree.put("note", note);
        }
        Map<String, PrivacyAction> dispositions = new LinkedHashMap<>();
        dispositions.put("/note", PrivacyAction.PASS_THROUGH);
        dispositions.put("/items", PrivacyAction.PASS_THROUGH);
        dispositions.put("/items/*/n", PrivacyAction.PASS_THROUGH);
        if (note.equals("fat")) {
            for (int i = 0; i < 200; i++) {
                dispositions.put("/field" + i, PrivacyAction.REDACT);
            }
        }
        return new ScrubResult(tree, Set.of(), dispositions);
    }

    DefaultContextOrchestrator orchestrator() {
        if (orchestrator != null) {
            return orchestrator;
        }
        List<DataSourceAdapter<?>> adapters = new ArrayList<>();
        for (String name : sourceNames) {
            adapters.add(new DataSourceAdapter<Note>() {
                @Override
                public String sourceName() {
                    return name;
                }

                @Override
                public Class<Note> responseType() {
                    return Note.class;
                }

                @Override
                public Note fetch(DataRequest request) {
                    reads.add(name + " " + request.subjectId());
                    onFetch.accept(name, request.subjectId());
                    return request.subjectId().startsWith("nodata") ? null
                            : new Note(noteFor.apply(request.subjectId()));
                }

                @Override
                public SourceDescription description() {
                    return BulkRig.description();
                }
            });
        }
        PrivacyMetrics counting = new PrivacyMetrics() {
            @Override
            public void increment(Metric metric) {
                metrics.computeIfAbsent(metric, m -> new AtomicInteger()).incrementAndGet();
            }

            @Override
            public void increment(Metric metric, String sourceName) {
                increment(metric);
            }

            @Override
            public void record(Metric metric, String sourceName, Duration duration) {
            }
        };
        LlmResponseValidator counted = (response, prohibited, emitted, context) -> {
            validations.incrementAndGet();
            onValidated.run();
            return response.toString().contains("invalid")
                    ? ValidationResult.failed(List.of(new Violation("$", "CUSTOM_RULE", "test")))
                    : ValidationResult.ok();
        };
        RequestLimits limits = new RequestLimits(8, maxRecords, maxResponseBytes, requestTimeout, maxConcurrency,
                subjectBudget, requestTimeout, scopeTotalBudget, Math.min(recordsPerSource, maxRecords),
                Math.min(bytesPerSource, maxResponseBytes));
        OrchestrationOptions options = OrchestrationOptions.defaults().withBulk(bulk)
                .withVisibility((caller, source) -> !hidden.contains(source));
        KeyResolvers declared = new KeyResolvers(resolvers);
        if (linksEnabled) {
            options = options.withLinks(new OrchestrationOptions.LinkIssuing(issuingCodec(), 50, declared, Map.of(), clock));
        }
        if (followEnabled) {
            options = options.withFollow(new OrchestrationOptions.FollowSettings(
                    new LinkAttemptGate(codec(), limiter), keys, declared,
                    new ResolverInvoker(counting),
                    5, Duration.ofSeconds(2), 1));
        }
        var metadata = new DefaultFieldMetadataResolver();
        ScrubbingEngine scrubber = (record, context) -> scrub(record);
        AuditRecorder recorder = new AuditRecorder(event -> {
            if (auditFails.test(event)) {
                throw new IllegalStateException("sink down");
            }
            events.add(event);
        }, clock, "test-1", null, null, AuditChainMode.unkeyed(), maxAuditEntryBytes);
        orchestrator = new DefaultContextOrchestrator(adapters, scrubber, metadata, List.of(counted),
                (subjectId, namespace, context) -> {
                    onPseudonym.accept(subjectId);
                    pseudonyms.add(subjectId);
                    return "SUBJ-" + Integer.toHexString(subjectId.hashCode());
                },
                new ParameterFingerprinter(secrets), recorder, new PassThroughIdentityResolver(),
                new SourceFanOut(breaker, clock, SourceFanOutOptions.defaults()
                        .withMetrics(counting).withMdc(mdc)),
                budget, limits, new NamespaceCorrelationService(metadata),
                new SourceAliasing(new HmacValueTokenSource(secrets)), counting, options);
        return orchestrator;
    }

    BulkFollowResponse run(BulkFollowRequest request) {
        return orchestrator().followBulk(request, context(), caller());
    }

    BulkFollowResponse run(List<String> links) {
        return run(BulkFollowRequest.of(links));
    }

    BulkFollowResponse run(String... links) {
        return run(List.of(links));
    }

    ContextResponse follow(String link) {
        return orchestrator().follow(FollowRequest.of(link), context(), caller());
    }

    int charged(String key) {
        return budget.reads(SCOPE, key);
    }

    int count(Metric metric) {
        AtomicInteger value = metrics.get(metric);
        return value == null ? 0 : value.get();
    }

    /** The counts of one source's target. */
    Map<String, Integer> counts(BulkFollowResponse response, String source) {
        return response.targets().get(label(source)).counts();
    }
}
