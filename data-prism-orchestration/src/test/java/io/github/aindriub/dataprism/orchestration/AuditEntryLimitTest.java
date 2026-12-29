package io.github.aindriub.dataprism.orchestration;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.audit.AuditChainKey;
import io.github.aindriub.dataprism.audit.AuditChainMode;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.audit.sink.FileAuditSink;
import io.github.aindriub.dataprism.audit.verify.AuditChainVerifier;
import io.github.aindriub.dataprism.core.correlation.CorrelationIdPolicy;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.KeyResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.orchestration.links.KeyResolvers;
import io.github.aindriub.dataprism.orchestration.links.LinkBuilderTest;
import io.github.aindriub.dataprism.orchestration.links.ResolverInvoker;
import io.github.aindriub.dataprism.core.link.FollowPayload;
import io.github.aindriub.dataprism.core.link.InMemoryLinkAttemptLimiter;
import io.github.aindriub.dataprism.core.link.LinkAttemptGate;
import io.github.aindriub.dataprism.core.link.LinkBinding;
import io.github.aindriub.dataprism.core.link.LinkCodec;
import io.github.aindriub.dataprism.core.link.LinkKeys;
import io.github.aindriub.dataprism.core.link.LinkRelation;
import io.github.aindriub.dataprism.core.link.LinkSettings;
import io.github.aindriub.dataprism.core.link.SealResult;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.ResolutionContext;
import io.github.aindriub.dataprism.core.spi.SourceDescription;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** A call whose audit entry is over the recorder's cap: no data, a code, and a reduced entry (task 356). */
class AuditEntryLimitTest {

    /** Well over a reduced entry, well under a full one. */
    private static final long CAP = 3_000;
    private static final long NO_CAP = 1_000_000;
    private static final String CODE = "AUDIT_ENTRY_TOO_LARGE";
    private static final String MARKER = "REFUSED:" + CODE;

    enum Call { GET, COMPARE, FOLLOW }

    /** Sources and link material; follow and link issuing are on. */
    private static final class Rig {
        final List<DataSourceAdapter<?>> adapters = new ArrayList<>();
        final List<KeyResolver> resolvers = new ArrayList<>();
        final Map<String, Object> records = new LinkedHashMap<>();
        final StaticSecretKeyProvider secrets =
                StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");
        final Clock clock = Clock.systemUTC();
        final LinkKeys keys = new LinkKeys(id -> id.equals("link-key")
                ? "link-key-material-0123456789abcdef0123456789".getBytes() : secrets.secret(id),
                "link-key", "pseudo-key");
        final LinkCodec codec = new LinkCodec(new LinkSettings("link-key", Optional.of(Duration.ofMinutes(30)),
                1024, true, Duration.ofSeconds(5)), keys, clock);
        final Instant scopeEnd = clock.instant().plus(Duration.ofDays(1));
        RequestLimits limits = RequestLimits.DEFAULT;

        void source(String name, Object answer, String inputKey) {
            SourceDescription description = new SourceDescription(Set.of(), null, null,
                    List.of(new KeyNamespace(inputKey)), null, null, Map.of());
            adapters.add(new DataSourceAdapter<Object>() {
                @Override
                public String sourceName() {
                    return name;
                }

                @Override
                @SuppressWarnings("unchecked")
                public Class<Object> responseType() {
                    return (Class<Object>) answer.getClass();
                }

                @Override
                public Object fetch(DataRequest request) {
                    return records.getOrDefault(request.subjectId(), answer);
                }

                @Override
                public SourceDescription description() {
                    return description;
                }
            });
        }

        void resolver(String name, String from, String to, List<String> answer) {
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
                    return new Resolution(answer, false);
                }
            });
        }

        PrivacyContext context() {
            return new PrivacyContext("SCOPE-1", PrivacyScopeType.CASE, "DEFAULT", "test", scopeEnd,
                    PseudonymisationVersion.HMAC_SHA256_V1);
        }

        InvestigationContext caller() {
            return new InvestigationContext("investigator-1", "client-1", "CASE-1", Set.of(),
                    SourceGrant.of(Set.of("*")));
        }

        String token(String target, LinkRelation relation, String resolver) {
            String label = new SourceAliasing(new HmacValueTokenSource(secrets)).aliasFor(target, context());
            SealResult sealed = codec.sealDetailed(new FollowPayload(new byte[8], clock.instant(), "parcel-ref",
                    Optional.ofNullable(resolver), "P-1".getBytes(StandardCharsets.UTF_8), label, relation),
                    new LinkBinding("SCOPE-1", "investigator-1", scopeEnd, scopeEnd));
            return ((SealResult.Issued) sealed).link().token();
        }
    }

    /** One source that answers with chainable keys, one the scrub refuses, one that can be linked to. */
    private static final class Fixture {
        final Rig rig = new Rig();
        final List<AuditEvent> events = new ArrayList<>();
        final Map<Metric, Integer> counters = new LinkedHashMap<>();

        Fixture() {
            rig.source("alpha-api", new LinkBuilderTest.Parcel("P-9", List.of("D-9"), List.of(), "answer"),
                    "parcel-ref");
            rig.source("withheld-api", new LinkBuilderTest.Plain("refuse-me"), "other-ref");
            rig.source("depot-api", new LinkBuilderTest.Plain("depot"), "depot-ref");
        }

        DefaultContextOrchestrator orchestrator(AuditRecorder recorder) {
            ScrubbingEngine scrubber = (record, context) -> {
                String note = record instanceof LinkBuilderTest.Parcel p ? p.note()
                        : ((LinkBuilderTest.Plain) record).note();
                if (note.equals("refuse-me")) {
                    throw new PrivacyRefusedException("FIXTURE_REFUSED", "$", "withheld");
                }
                Map<String, PrivacyAction> dispositions = new LinkedHashMap<>();
                for (int i = 0; i < 200; i++) {
                    dispositions.put("/secretfield-" + i, PrivacyAction.PASS_THROUGH);
                }
                return new ScrubResult(JsonMapper.builder().build().createObjectNode().put("note", note),
                        Set.of(), dispositions);
            };
            PrivacyMetrics metrics = new PrivacyMetrics() {
                @Override
                public void increment(Metric metric) {
                    counters.merge(metric, 1, Integer::sum);
                }

                @Override
                public void increment(Metric metric, String sourceName) {
                    increment(metric);
                }

                @Override
                public void record(Metric metric, String sourceName, Duration duration) {
                }
            };
            OrchestrationOptions options = OrchestrationOptions.defaults()
                    .withLinks(new OrchestrationOptions.LinkIssuing(rig.codec, 50,
                            new KeyResolvers(rig.resolvers), Map.of(), rig.clock))
                    .withFollow(new OrchestrationOptions.FollowSettings(
                            new LinkAttemptGate(rig.codec,
                                    new InMemoryLinkAttemptLimiter(3, Duration.ofMinutes(10), rig.clock)), rig.keys,
                            new KeyResolvers(rig.resolvers),
                            new ResolverInvoker(metrics, ResolverInvoker.DEFAULT_MAX_CONCURRENT_CALLS),
                            5, Duration.ofSeconds(2), 1));
            var resolver = new DefaultFieldMetadataResolver();
            return new DefaultContextOrchestrator(rig.adapters, scrubber, resolver, List.of(new SensitivePatternValidator()),
                    (subjectId, namespace, context) -> "SUBJ-1", new ParameterFingerprinter(rig.secrets), recorder,
                    new PassThroughIdentityResolver(),
                    new SourceFanOut(SourceCircuitBreaker.disabled(), Clock.systemUTC(),
                            SourceFanOutOptions.defaults()),
                    new InMemoryScopeBudget(), rig.limits, new NamespaceCorrelationService(resolver),
                    new SourceAliasing(new HmacValueTokenSource(rig.secrets)), metrics, options);
        }

        AuditRecorder recorder(long cap) {
            return recorder(events::add, AuditChainMode.unkeyed(), cap);
        }

        AuditRecorder recorder(AuditSink sink, AuditChainMode mode, long cap) {
            return new AuditRecorder(sink, Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC), "test-1", null, null,
                    mode, cap);
        }

        ContextResponse call(DefaultContextOrchestrator orchestrator, Call call) {
            return switch (call) {
                case GET -> orchestrator.buildContext(ContextRequest.of("PARCEL", "fixture-1"), rig.context(),
                        rig.caller());
                case COMPARE -> orchestrator.buildContext(ContextRequest.comparison("PARCEL", "fixture-1", Set.of(),
                        "compare_entity_sources"), rig.context(), rig.caller());
                case FOLLOW -> orchestrator.follow(
                        FollowRequest.of(rig.token("alpha-api", LinkRelation.DIRECT, null)), rig.context(), rig.caller());
            };
        }

        Throwable thrown(Call call, long cap) {
            return catchThrowable(() -> call(orchestrator(recorder(cap)), call));
        }

        int count(Metric metric) {
            return counters.getOrDefault(metric, 0);
        }

        /**
         * Makes every call a denial that happens after the dispositions exist. At 60 bytes each source passes
         * the cap alone and the response as a whole does not; a source over it alone is only refused alone.
         */
        void denyOnSize() {
            rig.limits = TestLimits.defaults().maxResponseBytes(60).build();
        }
    }

    private static void assertRefused(Throwable thrown, String code, AuditEvent event) {
        assertThat(thrown).isInstanceOf(AuditedRefusalException.class);
        AuditedRefusalException refused = (AuditedRefusalException) thrown;
        assertThat(refused.code()).isEqualTo(code);
        assertThat(refused.correlationId()).isEqualTo(event.correlationId());
        assertThat(event.policyDecision()).isEqualTo("DENY:" + code);
        assertThat(event.fieldDispositions()).containsEntry("entry", MARKER);
        assertThat(event.fieldDispositions().keySet()).noneMatch(key -> key.contains("secretfield"));
    }

    @ParameterizedTest(name = "{0} keyed={1}")
    @CsvSource({"GET, false", "GET, true", "COMPARE, false", "COMPARE, true", "FOLLOW, false", "FOLLOW, true"})
    void anAllowedCallOverTheCapReturnsNoDataAndTheFileVerifies(Call call, boolean keyed, @TempDir Path dir)
            throws IOException {
        Fixture fixture = new Fixture();
        AuditChainKey key = new AuditChainKey("k1", new byte[32]);
        AuditChainMode mode = keyed ? AuditChainMode.keyed(key) : AuditChainMode.unkeyed();
        Path file = dir.resolve("audit.log");
        List<AuditEvent> written = new ArrayList<>();
        Throwable thrown;
        try (FileAuditSink sink = new FileAuditSink(file)) {
            AuditRecorder recorder = fixture.recorder(event -> {
                sink.record(event);
                written.add(event);
            }, mode, CAP);
            thrown = catchThrowable(() -> fixture.call(fixture.orchestrator(recorder), call));
        }

        assertThat(written).hasSize(1);
        assertRefused(thrown, CODE, written.get(0));
        assertThat(Files.readAllLines(file)).hasSize(1);
        AuditChainVerifier.VerificationReport report = AuditChainVerifier.verify(file, null,
                AuditChainVerifier.DEFAULT_MINIMUM_RETENTION, keyed ? List.of(key) : List.of(), false);
        assertThat(report.hasBreak()).isFalse();
        assertThat(report.hasStructuralAnomaly()).isFalse();
    }

    @Test
    void theReducedEntryHoldsTheFixedFieldsSourcesAndOnlyTheWholeCallKeys() {
        // Every optional field non-empty, so that one the reduced entry drops cannot compare equal.
        ContextRequest request = new ContextRequest("PARCEL", "fixture-1", Set.of("scope_id"),
                ContextRequest.DEFAULT_TOOL_NAME, false, "approval-1", "approver-1",
                CorrelationIdPolicy.opaque(CorrelationIdPolicy.DEFAULT_OPAQUE_PATTERN)
                        .validate("0f8fad5b-d9cb-469f-a165-70867728950e"), "PARCEL");
        Fixture full = new Fixture();
        full.orchestrator(full.recorder(NO_CAP)).buildContext(request, full.rig.context(), full.rig.caller());
        AuditEvent whole = full.events.get(0);
        Fixture fixture = new Fixture();
        catchThrowable(() -> fixture.orchestrator(fixture.recorder(CAP))
                .buildContext(request, fixture.rig.context(), fixture.rig.caller()));

        AuditEvent reduced = fixture.events.get(0);
        assertThat(reduced.fieldDispositions()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "names", whole.fieldDispositions().get("names"),
                "withheld-api:<refused>", "REFUSED:FIXTURE_REFUSED",
                "entry", MARKER));
        assertThat(reduced.sourceSystems()).isEqualTo(whole.sourceSystems())
                .contains("alpha-api:ANSWERED", "withheld-api:REFUSED");
        assertThat(reduced).usingRecursiveComparison()
                .ignoringFields("eventId", "correlationId", "instanceId", "eventHash", "policyDecision",
                        "fieldDispositions")
                .isEqualTo(whole);
        assertThat(reduced.entityType()).isEqualTo("PARCEL");
        assertThat(reduced.rejectedArguments()).containsExactly("scope_id");
        assertThat(reduced.approvalId()).isEqualTo("approval-1");
        assertThat(reduced.approverId()).isEqualTo("approver-1");
        assertThat(reduced.externalCorrelationId()).isEqualTo("0f8fad5b-d9cb-469f-a165-70867728950e");
    }

    @Test
    void aFollowKeepsTheKeyOfARefusedItem() {
        Fixture fixture = new Fixture();
        fixture.rig.records.put("R-1", new LinkBuilderTest.Plain("refuse-me"));
        fixture.rig.records.put("R-2", new LinkBuilderTest.Plain("answer"));
        fixture.rig.source("hub-api", new LinkBuilderTest.Plain("answer"), "route-ref");
        fixture.rig.resolver("p-to-r", "parcel-ref", "route-ref", List.of("R-1", "R-2"));
        String link = fixture.rig.token("hub-api", LinkRelation.TRANSLATED, "p-to-r");

        Throwable thrown = catchThrowable(() -> fixture.orchestrator(fixture.recorder(CAP))
                .follow(FollowRequest.of(link), fixture.rig.context(), fixture.rig.caller()));

        AuditEvent reduced = fixture.events.get(0);
        assertRefused(thrown, CODE, reduced);
        assertThat(reduced.fieldDispositions().keySet()).hasSize(3).contains("names", "entry")
                .anyMatch(key -> key.matches("hub-api\\[\\d]:<refused>"));
        assertThat(fixture.count(Metric.PRIVACY_SOURCE_WITHHELD)).isZero();
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    void aDeniedCallOverTheCapKeepsItsCodeAndGainsOnlyTheMarker(Call call) {
        Fixture full = new Fixture();
        full.denyOnSize();
        full.thrown(call, NO_CAP);
        Map<String, String> expected = new LinkedHashMap<>(full.events.get(0).fieldDispositions());
        expected.keySet().removeIf(key -> key.contains("secretfield"));
        expected.put("entry", MARKER);
        Fixture fixture = new Fixture();
        fixture.denyOnSize();

        Throwable thrown = fixture.thrown(call, CAP);

        assertThat(fixture.events).hasSize(1);
        assertRefused(thrown, "RESPONSE_TOO_LARGE", fixture.events.get(0));
        assertThat(fixture.events.get(0).fieldDispositions()).isEqualTo(expected).containsKey("merged:<refused>");
        assertThat(fixture.count(Metric.AUDIT_ENTRY_TOO_LARGE)).isEqualTo(1);
        assertThat(fixture.count(Metric.PRIVACY_FAILCLOSED)).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0} denied={1}")
    @CsvSource({"GET, false", "GET, true", "COMPARE, false", "COMPARE, true", "FOLLOW, false", "FOLLOW, true"})
    void aReducedEntryTheSinkRefusesAnswersAuditUnavailable(Call call, boolean denied) {
        Fixture fixture = new Fixture();
        if (denied) {
            fixture.denyOnSize();
        }
        List<AuditEvent> offered = new ArrayList<>();
        AuditRecorder failing = fixture.recorder(event -> {
            offered.add(event);
            throw new IllegalStateException("sink down");
        }, AuditChainMode.unkeyed(), CAP);

        Throwable thrown = catchThrowable(() -> fixture.call(fixture.orchestrator(failing), call));

        assertThat(thrown).isInstanceOf(DenialAuditFailedException.class);
        // The sink saw the reduced entry: the failure is its own, not the cap's.
        assertThat(offered).singleElement()
                .satisfies(event -> assertThat(event.fieldDispositions()).containsEntry("entry", MARKER));
        assertThat(fixture.count(Metric.AUDIT_ENTRY_TOO_LARGE)).isZero();
    }

    @ParameterizedTest(name = "denied={0}")
    @CsvSource({"false", "true"})
    void aCapBelowTheReducedEntryAnswersAuditUnavailable(boolean denied) {
        Fixture fixture = new Fixture();
        if (denied) {
            fixture.denyOnSize();
        }

        Throwable thrown = fixture.thrown(Call.GET, 100);

        assertThat(thrown).isInstanceOf(DenialAuditFailedException.class);
        assertThat(fixture.events).isEmpty();
        assertThat(fixture.count(Metric.AUDIT_ENTRY_TOO_LARGE)).isZero();
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    void theNextCallIsAuditedNormally(Call call) {
        Fixture fixture = new Fixture();
        AuditRecorder recorder = fixture.recorder(CAP);
        DefaultContextOrchestrator orchestrator = fixture.orchestrator(recorder);
        catchThrowable(() -> fixture.call(orchestrator, call));

        // Too long a list of fields is what made the first call large; a sourceless one is not.
        catchThrowable(() -> orchestrator.follow(FollowRequest.of("not-a-link"), fixture.rig.context(),
                fixture.rig.caller()));

        AuditEvent first = fixture.events.get(0);
        AuditEvent next = fixture.events.get(1);
        assertThat(first.fieldDispositions()).containsEntry("entry", MARKER);
        assertThat(next.sequence()).isEqualTo(first.sequence() + 1);
        assertThat(next.previousHash()).isEqualTo(first.eventHash());
        assertThat(next.fieldDispositions()).containsKey("link").doesNotContainKey("entry");
    }

    @Test
    void theReadsStayCharged() {
        Fixture fixture = new Fixture();
        RequestLimits d = RequestLimits.DEFAULT;
        // Room for one call's three reads and no second one.
        fixture.rig.limits = new RequestLimits(d.maxSources(), d.maxRecords(), d.maxResponseBytes(),
                d.perSourceTimeout(), d.maxConcurrency(), 3, d.requestTimeout(), d.scopeTotalReadBudget());
        DefaultContextOrchestrator orchestrator = fixture.orchestrator(fixture.recorder(CAP));
        Throwable first = catchThrowable(() -> fixture.call(orchestrator, Call.GET));
        assertRefused(first, CODE, fixture.events.get(0));

        Throwable second = catchThrowable(() -> fixture.call(orchestrator, Call.GET));

        assertThat(((PrivacyRefusedException) second).code()).isEqualTo("SCOPE_READ_BUDGET");
    }

    @Test
    void onlyTheReducedEntryIsCountedAndNoLinkOrWithheldSourceIs() {
        Fixture allowed = new Fixture();
        allowed.call(allowed.orchestrator(allowed.recorder(NO_CAP)), Call.GET);
        assertThat(allowed.count(Metric.LINKS_ISSUED)).isPositive();
        assertThat(allowed.count(Metric.PRIVACY_SOURCE_WITHHELD)).isEqualTo(1);
        assertThat(allowed.count(Metric.AUDIT_ENTRY_TOO_LARGE)).isZero();
        Fixture fixture = new Fixture();

        fixture.thrown(Call.GET, CAP);

        assertThat(fixture.count(Metric.AUDIT_ENTRY_TOO_LARGE)).isEqualTo(1);
        assertThat(fixture.count(Metric.PRIVACY_FAILCLOSED)).isEqualTo(1);
        assertThat(fixture.count(Metric.LINKS_ISSUED)).isZero();
        assertThat(fixture.count(Metric.PRIVACY_SOURCE_WITHHELD)).isZero();
    }

    @Test
    void aFollowOverTheCapCountsNoLink() {
        Fixture allowed = new Fixture();
        allowed.call(allowed.orchestrator(allowed.recorder(NO_CAP)), Call.FOLLOW);
        assertThat(allowed.count(Metric.LINKS_ISSUED)).isPositive();
        Fixture fixture = new Fixture();

        assertRefused(fixture.thrown(Call.FOLLOW, CAP), CODE, fixture.events.get(0));

        assertThat(fixture.count(Metric.LINKS_ISSUED)).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = Call.class, names = {"GET", "FOLLOW"})
    void oneWarningNamesTheSizesAndTheCorrelationIdAndNothingOfTheEntry(Call call) {
        Fixture fixture = new Fixture();
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        Throwable thrown;
        try {
            thrown = fixture.thrown(call, CAP);
        } finally {
            root.detachAppender(appender);
        }

        List<ILoggingEvent> warnings = appender.list.stream()
                .filter(line -> line.getLevel().isGreaterOrEqual(Level.WARN)).toList();
        assertThat(warnings).hasSize(1);
        String warning = warnings.get(0).getFormattedMessage();
        assertThat(warning).contains(CODE, "cap of " + CAP + " bytes", fixture.events.get(0).correlationId());
        Matcher size = Pattern.compile("entry is (\\d+) bytes").matcher(warning);
        assertThat(size.find()).isTrue();
        assertThat(Long.parseLong(size.group(1))).isGreaterThan(CAP);
        List<String> texts = new ArrayList<>();
        appender.list.forEach(line -> {
            texts.add(line.getFormattedMessage());
            if (line.getThrowableProxy() != null) {
                texts.add(line.getThrowableProxy().getMessage());
            }
        });
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            texts.add(t.toString());
        }
        assertThat(texts).allSatisfy(text -> assertThat(text)
                .doesNotContain("secretfield", "alpha-api", "withheld-api", "depot-api", "SUBJ-1", "investigator-1",
                        "client-1", "CASE-1", "SCOPE-1", fixture.events.get(0).parameterFingerprint()));
    }
}
