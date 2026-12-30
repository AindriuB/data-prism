package io.github.aindriub.dataprism.orchestration;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.annotations.SensitiveData;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.link.FollowPayload;
import io.github.aindriub.dataprism.core.link.InMemoryLinkAttemptLimiter;
import io.github.aindriub.dataprism.core.link.LinkAttemptGate;
import io.github.aindriub.dataprism.core.link.LinkBinding;
import io.github.aindriub.dataprism.core.link.LinkCodec;
import io.github.aindriub.dataprism.core.link.LinkKeys;
import io.github.aindriub.dataprism.core.link.LinkRelation;
import io.github.aindriub.dataprism.core.link.LinkSettings;
import io.github.aindriub.dataprism.core.link.SealResult;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.EngineReadRecord;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.core.spi.SourceDescription;
import io.github.aindriub.dataprism.orchestration.batch.BatchRequest;
import io.github.aindriub.dataprism.orchestration.batch.BatchResponse;
import io.github.aindriub.dataprism.orchestration.bulk.BulkFollowRequest;
import io.github.aindriub.dataprism.orchestration.bulk.BulkFollowResponse;
import io.github.aindriub.dataprism.orchestration.links.KeyResolvers;
import io.github.aindriub.dataprism.orchestration.links.ResolverInvoker;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.RawValueLeakValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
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
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Who says which values of a record are sensitive: the class, the engine, or nobody, and what every read does
 * with each answer. All values are invented.
 */
class UnknownRawValuesTest {

    private static final Instant NOW = Instant.parse("2090-01-01T00:00:00Z");
    private static final Instant SCOPE_END = NOW.plus(Duration.ofHours(8));
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String LINK_KEY = "link-key";
    private static final String CLASS_SECRET = "class-secret-7731";
    private static final String ENGINE_SECRET = "engine-secret-4492";
    private static final String CLEAN = "clean-note";

    @LlmExposedModel
    record Row(@NonSensitive(reason = "x") String n) {
    }

    private static List<Row> rows(int count) {
        return java.util.stream.IntStream.range(0, count).mapToObj(i -> new Row("item-" + i)).toList();
    }

    /** A record whose class says nothing about its values. */
    record Marked(String id, String note, List<Row> items) implements EngineReadRecord {
    }

    /** A record whose class classifies one value. */
    @LlmExposedModel
    record Plain(@InternalIdentifier String id,
                 @SensitiveData(classifications = DataClassification.PII,
                         namespace = PrivacyNamespace.PERSON_NAME) String secret,
                 @NonSensitive(reason = "x") String note,
                 @NonSensitive(reason = "x") List<Row> items) {
    }

    enum Call {
        SINGLE, COMPARISON, BATCH, FOLLOW, PAGE_LINK, BULK_FOLLOW
    }

    /** What the engine does when it is asked. */
    enum Engine {
        /** Inherits the default method. */
        SILENT,
        /** Names one value. */
        NAMES,
        THROWS,
        THROWS_A_REFUSAL,
        NULL
    }

    private static class Silent implements ScrubbingEngine {
        @Override
        public ScrubResult scrub(Object record, PrivacyContext context) {
            if (record instanceof Broken) {
                throw new IllegalStateException("scrub broke");
            }
            String note = record instanceof Marked m ? m.note() : ((Plain) record).note();
            List<Row> rows = record instanceof Marked m ? m.items() : ((Plain) record).items();
            ObjectNode tree = JsonMapper.builder().build().createObjectNode();
            tree.put("note", note);
            ArrayNode items = tree.putArray("items");
            rows.forEach(row -> items.addObject().put("n", row.n()));
            return new ScrubResult(tree, Set.of(), Map.of("/note", PrivacyAction.PASS_THROUGH,
                    "/items", PrivacyAction.PASS_THROUGH, "/items/*/n", PrivacyAction.PASS_THROUGH));
        }
    }

    /** A record the scrubber cannot read at all, which ends the evaluation of its call or item. */
    record Broken(String id) implements EngineReadRecord {
    }

    private final Map<String, Object> records = new LinkedHashMap<>();
    private final List<AuditEvent> events = new CopyOnWriteArrayList<>();
    private final List<String> askedNames = new CopyOnWriteArrayList<>();
    private final StaticSecretKeyProvider secrets =
            StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");
    private final LinkKeys keys = new LinkKeys(id -> id.equals(LINK_KEY)
            ? "link-key-material-0123456789abcdef0123456789".getBytes() : secrets.secret(id), LINK_KEY, "pseudo-key");
    private volatile Engine mode = Engine.NAMES;
    /** The one source whose record the engine names the value in; null for every source. */
    private String namesOnlyFor;
    private DefaultContextOrchestrator orchestrator;

    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();

    @BeforeEach
    void captureTheLog() {
        log.start();
        root.addAppender(log);
    }

    @AfterEach
    void releaseTheLog() {
        root.detachAppender(log);
    }

    private final ScrubbingEngine engine = new ScrubbingEngine() {
        private final ScrubbingEngine silent = new Silent();

        @Override
        public ScrubResult scrub(Object record, PrivacyContext context) {
            return silent.scrub(record, context);
        }

        @Override
        public Optional<Set<String>> prohibitedValues(String sourceName, Object record) {
            askedNames.add(sourceName);
            return switch (mode) {
                case SILENT -> silent.prohibitedValues(sourceName, record);
                case NAMES -> Optional.of(namesOnlyFor == null || namesOnlyFor.equals(sourceName)
                        ? Set.of(ENGINE_SECRET) : Set.of());
                case THROWS -> throw new IllegalStateException("engine down for " + record);
                case THROWS_A_REFUSAL -> throw new PrivacyRefusedException("SOURCE_TREE_TOO_LARGE", "$",
                        "the source value has more nodes than the engine reads");
                case NULL -> null;
            };
        }
    };

    private DefaultContextOrchestrator orchestrator() {
        if (orchestrator != null) {
            return orchestrator;
        }
        List<DataSourceAdapter<?>> adapters = new ArrayList<>();
        for (String name : records.keySet()) {
            adapters.add(new DataSourceAdapter<Object>() {
                @Override
                public String sourceName() {
                    return name;
                }

                @Override
                @SuppressWarnings("unchecked")
                public Class<Object> responseType() {
                    return (Class<Object>) records.get(name).getClass();
                }

                @Override
                public Object fetch(DataRequest request) {
                    return records.get(name);
                }

                @Override
                public SourceDescription description() {
                    return new SourceDescription(Set.of(), null, null, List.of(new KeyNamespace("parcel-ref")),
                            null, null, Map.of());
                }
            });
        }
        var metadata = new DefaultFieldMetadataResolver();
        LinkCodec codec = codec();
        KeyResolvers resolvers = new KeyResolvers(List.of());
        OrchestrationOptions options = OrchestrationOptions.defaults()
                .withLinks(new OrchestrationOptions.LinkIssuing(codec, 50, resolvers, Map.of(), CLOCK))
                .withFollow(new OrchestrationOptions.FollowSettings(
                        new LinkAttemptGate(codec, new InMemoryLinkAttemptLimiter(20, Duration.ofMinutes(10), CLOCK)),
                        keys, resolvers, new ResolverInvoker(PrivacyMetrics.none()), 5, Duration.ofSeconds(2), 1));
        RequestLimits limits = new RequestLimits(8, 500, 512 * 1024, Duration.ofSeconds(10), 4, 100,
                Duration.ofSeconds(10), 50_000, 3, 64 * 1024);
        orchestrator = new DefaultContextOrchestrator(adapters, engine, metadata,
                List.of(new RawValueLeakValidator()),
                (subject, namespace, context) -> "SUBJ-1", new ParameterFingerprinter(secrets),
                new AuditRecorder(events::add, CLOCK, "test-1"), new PassThroughIdentityResolver(),
                new SourceFanOut(SourceCircuitBreaker.disabled(), CLOCK, SourceFanOutOptions.defaults()),
                new InMemoryScopeBudget(), limits, new NamespaceCorrelationService(metadata),
                new SourceAliasing(new HmacValueTokenSource(secrets)), PrivacyMetrics.none(), options);
        return orchestrator;
    }

    private LinkCodec codec() {
        return new LinkCodec(new LinkSettings(LINK_KEY, Optional.of(Duration.ofMinutes(30)), 1024, true,
                Duration.ofSeconds(5)), keys, CLOCK);
    }

    private static PrivacyContext context() {
        return new PrivacyContext("scope-1", PrivacyScopeType.CASE, "DEFAULT", "test", SCOPE_END,
                PseudonymisationVersion.HMAC_SHA256_V1);
    }

    private static InvestigationContext caller() {
        return new InvestigationContext("investigator-1", "client-1", "CASE-1", Set.of(Capability.FOLLOW),
                SourceGrant.of(Set.of("*")));
    }

    private String followLink(String source) {
        String label = new SourceAliasing(new HmacValueTokenSource(secrets)).aliasFor(source, context());
        SealResult sealed = codec().sealDetailed(new FollowPayload(new byte[8], NOW, "parcel-ref", Optional.empty(),
                        "KEY-1".getBytes(StandardCharsets.UTF_8), label, LinkRelation.DIRECT),
                new LinkBinding("scope-1", "investigator-1", SCOPE_END, SCOPE_END));
        return ((SealResult.Issued) sealed).link().token();
    }

    /** What a call did: {@code ANSWERED} or a code, and everything that left it. */
    private record Outcome(String code, String left) {
    }

    private static ContextRequest item(boolean comparison) {
        return comparison ? ContextRequest.comparison("THING", "1", Set.of(), "compare_entity_sources")
                : ContextRequest.of("THING", "1");
    }

    private static Outcome thrown(PrivacyRefusedException refused) {
        return new Outcome(refused.code(), String.valueOf(refused.getMessage()) + refused.path());
    }

    private static String json(Object response) {
        return JsonMapper.builder().build().writeValueAsString(response);
    }

    private Outcome run(Call call) {
        try {
            switch (call) {
                case SINGLE, COMPARISON -> {
                    return new Outcome("ANSWERED", json(orchestrator()
                            .buildContext(item(call == Call.COMPARISON), context(), caller())));
                }
                case BATCH -> {
                    BatchResponse response = orchestrator()
                            .buildContexts(BatchRequest.of(List.of(item(false))), context(), caller());
                    BatchResponse.ItemResult only = response.results().get(0);
                    return new Outcome(only.outcome() == BatchResponse.Outcome.DONE ? "ANSWERED" : only.code(),
                            json(response));
                }
                case FOLLOW -> {
                    return new Outcome("ANSWERED", json(orchestrator()
                            .follow(FollowRequest.of(followLink(records.keySet().iterator().next())), context(),
                                    caller())));
                }
                case BULK_FOLLOW -> {
                    BulkFollowResponse response = orchestrator().followBulk(BulkFollowRequest.of(List.of(
                            followLink(records.keySet().iterator().next()))), context(), caller());
                    String decision = events.get(0).policyDecision();
                    Map<String, Integer> counts = response.targets().values().iterator().next().counts();
                    assertThat(counts).containsOnlyKeys("ALLOW".equals(decision) ? "ANSWERED" : "REFUSED");
                    return new Outcome("ALLOW".equals(decision) ? "ANSWERED" : decision.replace("DENY:", ""),
                            json(response));
                }
                case PAGE_LINK -> {
                    // The first read issues the next link while the engine is well; the page read is the test.
                    Engine asked = mode;
                    mode = Engine.NAMES;
                    String next = orchestrator().buildContext(item(false), context(), caller()).sources()
                            .values().iterator().next().truncated().get(0).next().link();
                    mode = asked;
                    events.clear();
                    askedNames.clear();
                    return new Outcome("ANSWERED", json(orchestrator()
                            .follow(FollowRequest.of(next), context(), caller())));
                }
            }
        } catch (PrivacyRefusedException refused) {
            return thrown(refused);
        }
        throw new AssertionError(call);
    }

    private static Stream<String> thrownMessages(IThrowableProxy thrown) {
        if (thrown == null) {
            return Stream.empty();
        }
        return Stream.concat(Stream.of(String.valueOf(thrown.getMessage())), thrownMessages(thrown.getCause()));
    }

    private void nothingOfTheRecordLeft(Outcome outcome, String... values) {
        String logged = log.list.stream()
                .flatMap(e -> Stream.concat(Stream.of(e.getFormattedMessage()),
                        thrownMessages(e.getThrowableProxy())))
                .collect(Collectors.joining("\n"));
        for (String value : values) {
            assertThat(outcome.left()).doesNotContain(value);
            assertThat(events.toString()).doesNotContain(value);
            assertThat(logged).doesNotContain(value);
        }
    }

    /** A page read needs a record with more items than the per-source limit of three. */
    private static int items(Call call) {
        return call == Call.PAGE_LINK ? 8 : 0;
    }

    private void single(Object record) {
        records.clear();
        records.put("alpha-api", record);
    }

    /** A call in which alpha-api's record shows {@code shown}. A page link is issued before the record does. */
    private Outcome showing(Call call, Engine as, String shown) {
        UnknownRawValuesTest fresh = new UnknownRawValuesTest();
        fresh.mode = as;
        if (call != Call.PAGE_LINK) {
            fresh.single(new Plain("p-1", CLASS_SECRET, shown, rows(0)));
            return fresh.run(call);
        }
        fresh.single(new Plain("p-1", CLASS_SECRET, CLEAN, rows(8)));
        String next = fresh.orchestrator().buildContext(item(false), context(), caller()).sources().values()
                .iterator().next().truncated().get(0).next().link();
        fresh.single(new Plain("p-1", CLASS_SECRET, shown, rows(8)));
        try {
            return new Outcome("ANSWERED",
                    json(fresh.orchestrator().follow(FollowRequest.of(next), context(), caller())));
        } catch (PrivacyRefusedException refused) {
            return thrown(refused);
        }
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    @DisplayName("the engine gives a set: a value the class names and one the engine names are both refused")
    void theSetIsTheUnionOfTheClassAndTheEngine(Call call) {
        assertThat(showing(call, Engine.NAMES, CLEAN).code()).isEqualTo("ANSWERED");
        for (String shown : List.of(CLASS_SECRET, ENGINE_SECRET)) {
            Outcome outcome = showing(call, Engine.NAMES, shown);

            assertThat(outcome.code()).as(shown).isEqualTo("VALIDATION_FAILED");
            assertThat(outcome.left()).doesNotContain(shown);
        }
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    @DisplayName("the engine is asked by the source's real name, never its alias")
    void theEngineIsAskedByTheRealName(Call call) {
        single(new Plain("p-1", CLASS_SECRET, CLEAN, rows(items(call))));

        assertThat(run(call).code()).isEqualTo("ANSWERED");

        assertThat(askedNames).isNotEmpty().containsOnly("alpha-api");
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    @DisplayName("the engine says nothing and the record has no marker: the set by class, as before")
    void silentWithoutTheMarkerKeepsTheSetByClass(Call call) {
        assertThat(showing(call, Engine.SILENT, ENGINE_SECRET).code()).isEqualTo("ANSWERED");

        assertThat(showing(call, Engine.SILENT, CLASS_SECRET).code()).isEqualTo("VALIDATION_FAILED");
    }

    private void refusedWhole(Call call, Engine as, String code) {
        single(new Marked("m-1", CLASS_SECRET, rows(items(call))));
        mode = as;

        Outcome outcome = run(call);

        assertThat(outcome.code()).isEqualTo(code);
        nothingOfTheRecordLeft(outcome, CLASS_SECRET, "m-1", "item-0");
        // A bulk call answers: its one link is denied, and the envelope is allowed.
        List<String> decisions = events.stream().map(AuditEvent::policyDecision).toList();
        if (call == Call.BULK_FOLLOW) {
            assertThat(decisions).containsExactly("DENY:" + code, "ALLOW");
        } else {
            assertThat(decisions).isNotEmpty().containsOnly("DENY:" + code);
        }
        if (call == Call.BATCH) {
            assertThat(events).hasSize(2);
            assertThat(events).extracting(AuditEvent::subjectPseudonym).containsExactly("SUBJ-1", "");
        }
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    @DisplayName("the engine says nothing and the record has the marker: the whole call is refused")
    void silentWithTheMarkerRefusesTheCall(Call call) {
        refusedWhole(call, Engine.SILENT, "RAW_VALUES_UNKNOWN");
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    @DisplayName("the engine throws: the whole call is refused")
    void aThrowRefusesTheCall(Call call) {
        refusedWhole(call, Engine.THROWS, "REQUEST_FAILED");
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    @DisplayName("the engine throws a refusal: the whole call is refused with its code")
    void aRefusalFromTheEngineRefusesTheCall(Call call) {
        refusedWhole(call, Engine.THROWS_A_REFUSAL, "SOURCE_TREE_TOO_LARGE");
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    @DisplayName("the engine returns null: the whole call is refused")
    void aNullAnswerRefusesTheCall(Call call) {
        refusedWhole(call, Engine.NULL, "REQUEST_FAILED");
    }

    @Test
    @DisplayName("the path of the refusal for a silent engine is the root, and it names no source")
    void theRefusalIsAtTheRoot() {
        mode = Engine.SILENT;
        single(new Marked("m-1", CLEAN, rows(0)));

        Outcome outcome = run(Call.SINGLE);

        assertThat(outcome.left()).endsWith("$").doesNotContain("alpha-api");
    }

    @Test
    @DisplayName("one item whose record nobody can speak for refuses the whole batch, after another item was fine")
    void oneUncollectedItemRefusesTheBatch() {
        records.put("alpha-api", new Plain("p-1", CLASS_SECRET, CLEAN, rows(0)));
        records.put("beta-api", new Marked("m-1", CLEAN, rows(0)));
        mode = Engine.SILENT;
        ContextRequest fine = item(false).withTargetSources(List.of(label("alpha-api")));
        ContextRequest unknown = item(false).withTargetSources(List.of(label("beta-api")));

        String code;
        try {
            orchestrator().buildContexts(BatchRequest.of(List.of(fine, unknown)), context(), caller());
            code = "ANSWERED";
        } catch (PrivacyRefusedException refused) {
            code = refused.code();
        }

        assertThat(code).isEqualTo("RAW_VALUES_UNKNOWN");
        assertThat(events).extracting(AuditEvent::policyDecision).containsExactly("DENY:RAW_VALUES_UNKNOWN",
                "DENY:RAW_VALUES_UNKNOWN", "DENY:RAW_VALUES_UNKNOWN");
    }

    private String label(String source) {
        return new SourceAliasing(new HmacValueTokenSource(secrets)).aliasFor(source, context());
    }

    @Test
    @DisplayName("a batch collects from every source of every item, past an item whose scrub broke")
    void theBatchCollectsBeforeAnyItemIsEvaluated() {
        // The value is named in beta's record only, and alpha's scrub ends the item before beta's is reached.
        namesOnlyFor = "beta-api";
        records.put("alpha-api", new Broken("b-1"));
        records.put("beta-api", new Plain("p-1", CLASS_SECRET, CLEAN, rows(0)));
        records.put("gamma-api", new Plain("p-2", "other-secret", ENGINE_SECRET, rows(0)));
        ContextRequest holder = item(false).withTargetSources(List.of(label("alpha-api"), label("beta-api")));
        ContextRequest shower = item(false).withTargetSources(List.of(label("gamma-api")));

        BatchResponse response = orchestrator()
                .buildContexts(BatchRequest.of(List.of(holder, shower)), context(), caller());

        assertThat(response.results().get(0).code()).isEqualTo("REQUEST_FAILED");
        assertThat(response.results().get(1).outcome()).isEqualTo(BatchResponse.Outcome.REFUSED);
        assertThat(json(response)).doesNotContain(ENGINE_SECRET);
        assertThat(askedNames).containsOnly("alpha-api", "beta-api", "gamma-api");
    }
}
