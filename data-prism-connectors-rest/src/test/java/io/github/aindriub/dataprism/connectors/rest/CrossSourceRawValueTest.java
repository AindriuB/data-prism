package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.SensitiveData;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine;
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
import io.github.aindriub.dataprism.core.policy.PrivacyProfiles;
import io.github.aindriub.dataprism.core.policy.ProfilePrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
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
import io.github.aindriub.dataprism.orchestration.FollowRequest;
import io.github.aindriub.dataprism.orchestration.NamespaceCorrelationService;
import io.github.aindriub.dataprism.orchestration.OrchestrationOptions;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.orchestration.SourceResult;
import io.github.aindriub.dataprism.orchestration.batch.BatchRequest;
import io.github.aindriub.dataprism.orchestration.batch.BatchResponse;
import io.github.aindriub.dataprism.orchestration.bulk.BulkFollowRequest;
import io.github.aindriub.dataprism.orchestration.bulk.BulkFollowResponse;
import io.github.aindriub.dataprism.orchestration.catalog.RealNamesPolicy;
import io.github.aindriub.dataprism.orchestration.links.KeyResolvers;
import io.github.aindriub.dataprism.orchestration.links.ResolverInvoker;
import io.github.aindriub.dataprism.pseudonymisation.HmacSyntheticGenerator;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.Vocabulary;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.VocabularyRegistry;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.RawValueLeakValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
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
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A value one source of a call holds as sensitive is shown by no other source of that call, whether each source
 * is configured or Java-first. The raw-value validator is the only one, so no pattern can cause a refusal. All
 * values are invented.
 */
class CrossSourceRawValueTest {

    private static final Instant NOW = Instant.parse("2090-01-01T00:00:00Z");
    private static final Instant SCOPE_END = NOW.plus(Duration.ofHours(8));
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String LINK_KEY = "link-key";
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("cross-source-test-key-not-for-any-real-data-32bytes");
    private static final Vocabulary VOCABULARY = VocabularyRegistry.withBuiltIns().resolve("und");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private static final String SECRET = "Alder-Vale-Sample";
    private static final String KEY = "KEY-900417";
    private static final long NUMBER = 900412345678L;

    private static final String YAML = """
            json-sources:
              cfg-a:
                base-url: https://a.example.internal
                path: /a/{subject}
                timeout: PT2S
                model-version: a-v1
                subject-json-path: id
                fields:
                  id:
                    identifier: true
                  secret:
                    classifications: [PII]
                    action: REMOVE
                  count:
                    classifications: [PII]
                    action: REMOVE
                  $.holder.alias:
                    classifications: [PII]
                    action: REMOVE
                  note:
                    nonSensitive: "Enumerated label"
              cfg-b:
                base-url: https://b.example.internal
                path: /b/{subject}
                timeout: PT2S
                model-version: b-v1
                subject-json-path: id
                fields:
                  id:
                    identifier: true
                  shown:
                    nonSensitive: "Enumerated label"
                  amount:
                    nonSensitive: "A counter"
                  $.tags[*]:
                    nonSensitive: "Enumerated label"
              cfg-target:
                base-url: https://t.example.internal
                path: /t/{subject}
                timeout: PT2S
                model-version: t-v1
                subject-json-path: id
                fields:
                  id:
                    identifier: true
                  secret:
                    classifications: [PII]
                    action: REMOVE
                  shown:
                    nonSensitive: "Enumerated label"
              cfg-link:
                base-url: https://l.example.internal
                path: /l/{subject}
                timeout: PT2S
                model-version: l-v1
                subject-json-path: parcel
                fields:
                  parcel:
                    identifier: true
                    chainable: true
                    keyNamespace: parcel-ref
                  shown:
                    nonSensitive: "Enumerated label"
            """;

    @LlmExposedModel
    record Holder(@InternalIdentifier String id,
                  @SensitiveData(classifications = DataClassification.PII,
                          suggestedAction = PrivacyAction.REMOVE) String secret,
                  @SensitiveData(classifications = DataClassification.PII,
                          suggestedAction = PrivacyAction.REMOVE) Long count) {
    }

    @LlmExposedModel
    record Shower(@InternalIdentifier String id, @NonSensitive(reason = "x") String shown,
                  @NonSensitive(reason = "x") Long amount) {
    }

    @LlmExposedModel
    record Target(@InternalIdentifier String id,
                  @SensitiveData(classifications = DataClassification.PII,
                          suggestedAction = PrivacyAction.REMOVE) String secret,
                  @NonSensitive(reason = "x") String shown) {
    }

    // ------------------------------------------------------------------ the rig

    private static ProfilePrivacyPolicyResolver policy() {
        try (var in = CrossSourceRawValueTest.class.getResourceAsStream("/privacy-profiles-default.yaml")) {
            return new ProfilePrivacyPolicyResolver(PrivacyProfiles.fromYaml(in));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ScrubbingEngine engine() {
        Map<String, ConfiguredJsonSource> sources = ConfiguredJsonSources
                .fromYaml(new ByteArrayInputStream(YAML.getBytes(StandardCharsets.UTF_8)), true).sources();
        HmacSyntheticGenerator synthetics = new HmacSyntheticGenerator(KEYS, VOCABULARY);
        HmacValueTokenSource tokens = new HmacValueTokenSource(KEYS);
        return new ConfiguredJsonScrubbingEngine(
                new JsonTreeScrubbingEngine(new DefaultFieldMetadataResolver(), policy(), synthetics, tokens),
                sources, policy(), synthetics, tokens);
    }

    private static DataSourceAdapter<?> adapter(String name, Class<?> type, Function<DataRequest, Object> answer) {
        return new DataSourceAdapter<Object>() {
            @Override
            public String sourceName() {
                return name;
            }

            @Override
            @SuppressWarnings("unchecked")
            public Class<Object> responseType() {
                return (Class<Object>) type;
            }

            @Override
            public Object fetch(DataRequest request) {
                return answer.apply(request);
            }

            @Override
            public SourceDescription description() {
                return new SourceDescription(Set.of(), null, null,
                        List.of(new KeyNamespace("parcel-ref"), new KeyNamespace("route-code")), null, null,
                        Map.of());
            }
        };
    }

    private static DataSourceAdapter<?> configured(String name, String body) {
        ObjectNode tree = (ObjectNode) JSON.readTree(body);
        return adapter(name, ConfiguredJsonPayload.class,
                request -> new ConfiguredJsonPayload(name, tree.deepCopy()));
    }

    private static DataSourceAdapter<?> javaFirst(String name, Object record) {
        return adapter(name, record.getClass(), request -> record);
    }

    private static final class Rig {
        final List<AuditEvent> events = new CopyOnWriteArrayList<>();
        final LinkKeys linkKeys = new LinkKeys(id -> id.equals(LINK_KEY)
                ? "link-key-material-0123456789abcdef0123456789".getBytes() : KEYS.secret(id), LINK_KEY,
                "pseudo-key");
        final List<KeyResolver> resolvers = new ArrayList<>();
        final List<LlmResponseValidator> validators = new ArrayList<>(List.of(new RawValueLeakValidator()));
        ScrubbingEngine engine = engine();
        final DataSourceAdapter<?>[] adapters;
        private DefaultContextOrchestrator orchestrator;

        Rig(DataSourceAdapter<?>... adapters) {
            this.adapters = adapters;
        }

        LinkCodec codec() {
            return new LinkCodec(new LinkSettings(LINK_KEY, Optional.of(Duration.ofMinutes(30)), 1024, true,
                    Duration.ofSeconds(5)), linkKeys, CLOCK);
        }

        DefaultContextOrchestrator orchestrator() {
            if (orchestrator != null) {
                return orchestrator;
            }
            LinkCodec codec = codec();
            KeyResolvers declared = new KeyResolvers(resolvers);
            OrchestrationOptions options = OrchestrationOptions.defaults()
                    .withRealNames(new RealNamesPolicy(List.of("SCOPE-1")))
                    .withLinks(new OrchestrationOptions.LinkIssuing(codec, 50, declared, Map.of(), CLOCK))
                    .withFollow(new OrchestrationOptions.FollowSettings(new LinkAttemptGate(codec,
                            new InMemoryLinkAttemptLimiter(20, Duration.ofMinutes(10), CLOCK)), linkKeys, declared,
                            new ResolverInvoker(PrivacyMetrics.none()), 5, Duration.ofSeconds(2), 1));
            var resolver = new DefaultFieldMetadataResolver();
            orchestrator = new DefaultContextOrchestrator(List.of(adapters), engine, resolver, validators,
                    new HmacSyntheticGenerator(KEYS, VOCABULARY), new ParameterFingerprinter(KEYS),
                    new AuditRecorder(events::add, CLOCK, "test-405"), new PassThroughIdentityResolver(),
                    new SourceFanOut(SourceCircuitBreaker.disabled(), CLOCK, SourceFanOutOptions.defaults()),
                    new InMemoryScopeBudget(), RequestLimits.DEFAULT, new NamespaceCorrelationService(resolver),
                    new SourceAliasing(new HmacValueTokenSource(KEYS)), PrivacyMetrics.none(), options);
            return orchestrator;
        }

        ContextResponse ask(ContextRequest request) {
            return orchestrator().buildContext(request, context(), caller());
        }

        ContextResponse ask() {
            return ask(ContextRequest.of("THING", "1"));
        }

        BatchResponse batch(List<String>... targets) {
            List<ContextRequest> items = new ArrayList<>();
            for (List<String> target : targets) {
                items.add(ContextRequest.of("THING", "1").withTargetSources(target));
            }
            return orchestrator().buildContexts(BatchRequest.of(items), context(), caller());
        }
    }

    private static PrivacyContext context() {
        return new PrivacyContext("SCOPE-1", PrivacyScopeType.CASE, "DEFAULT", "test", SCOPE_END,
                PseudonymisationVersion.HMAC_SHA256_V1.withKey("v1").withVocabulary(VOCABULARY.id()));
    }

    private static InvestigationContext caller() {
        return new InvestigationContext("investigator-1", "client-1", "CASE-1",
                Set.of(Capability.EXPOSE_SOURCE_NAMES), SourceGrant.of(Set.of("*")));
    }

    private static String json(Object response) {
        return JSON.writeValueAsString(response);
    }

    private static String status(ContextResponse response, String source) {
        return response.sources().get(source).status();
    }

    // ------------------------------------------------------------------ the matrix

    enum Pair {
        CONFIGURED_CONFIGURED(true, true), CONFIGURED_JAVA(true, false),
        JAVA_CONFIGURED(false, true), JAVA_JAVA(false, false);

        final boolean configuredA;
        final boolean configuredB;

        Pair(boolean configuredA, boolean configuredB) {
            this.configuredA = configuredA;
            this.configuredB = configuredB;
        }
    }

    enum Value {
        TEXT, KEY_VALUE, NUMBER_VALUE
    }

    enum Call {
        SINGLE, COMPARISON, BATCH_ONE_ITEM, BATCH_A_FIRST, BATCH_B_FIRST
    }

    static Stream<Arguments> matrix() {
        return Stream.of(Pair.values()).flatMap(pair -> Stream.of(Value.values())
                .flatMap(value -> Stream.of(Call.values()).map(call -> Arguments.of(pair, value, call))));
    }

    private static DataSourceAdapter<?> sourceA(boolean isConfigured, String id, String secret, long count) {
        return isConfigured
                ? configured("cfg-a", "{\"id\":\"" + id + "\",\"secret\":\"" + secret
                        + "\",\"count\":" + count + "}")
                : javaFirst("java-a", new Holder(id, secret, count));
    }

    private static DataSourceAdapter<?> sourceB(boolean isConfigured, String shown, long amount) {
        return isConfigured
                ? configured("cfg-b", "{\"id\":\"B-1\",\"shown\":\"" + shown + "\",\"amount\":" + amount + "}")
                : javaFirst("java-b", new Shower("B-1", shown, amount));
    }

    /**
     * A holds {@code holds} values; B shows the one of {@code value} that the refused case gives A. So the same B
     * answers when A holds others.
     */
    private static void run(Pair pair, Value value, Call call, boolean holds) {
        String shown = value == Value.TEXT ? SECRET : value == Value.KEY_VALUE ? KEY : "clean";
        long amount = value == Value.NUMBER_VALUE ? NUMBER : 7L;
        DataSourceAdapter<?> a = sourceA(pair.configuredA, holds ? KEY : "KEY-000001",
                holds ? SECRET : "Birch-Ford-Sample", holds ? NUMBER : 11L);
        DataSourceAdapter<?> b = sourceB(pair.configuredB, shown, amount);
        String nameA = a.sourceName();
        String nameB = b.sourceName();
        Rig rig = new Rig(a, b);
        String body;
        boolean refused;
        switch (call) {
            case SINGLE, COMPARISON -> {
                ContextResponse response = rig.ask(call == Call.SINGLE ? ContextRequest.of("THING", "1")
                        : ContextRequest.comparison("THING", "1", Set.of(), "compare_entity_sources"));
                body = json(response);
                refused = "REFUSED".equals(status(response, nameB));
                assertThat(status(response, nameA)).isEqualTo("ANSWERED");
            }
            case BATCH_ONE_ITEM -> {
                BatchResponse response = rig.batch(List.of(nameA, nameB));
                body = json(response);
                refused = "REFUSED".equals(response.results().get(0).sources().get(nameB).status());
            }
            case BATCH_A_FIRST, BATCH_B_FIRST -> {
                boolean first = call == Call.BATCH_A_FIRST;
                BatchResponse response = first ? rig.batch(List.of(nameA), List.of(nameB))
                        : rig.batch(List.of(nameB), List.of(nameA));
                body = json(response);
                refused = response.results().get(first ? 1 : 0).outcome() == BatchResponse.Outcome.REFUSED;
                assertThat(response.results().get(first ? 0 : 1).outcome()).isEqualTo(BatchResponse.Outcome.DONE);
            }
            default -> throw new AssertionError(call);
        }

        assertThat(refused).as("B refused while A holds " + (holds ? "the value" : "another")).isEqualTo(holds);
        if (holds) {
            assertThat(body).doesNotContain(value == Value.TEXT ? SECRET
                    : value == Value.KEY_VALUE ? KEY : Long.toString(NUMBER));
        }
    }

    @ParameterizedTest(name = "{0} {1} {2}")
    @MethodSource("matrix")
    @DisplayName("a value A holds as sensitive is refused in B, and B answers when A holds another")
    void aSensitiveValueOfOneSourceIsRefusedInAnother(Pair pair, Value value, Call call) {
        run(pair, value, call, true);
        run(pair, value, call, false);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "1200.50 | \"amount\":1200.5",
            "1200.5  | \"amount\":1200.50",
            "1200.50 | \"shown\":\"1200.5\"",
            "12E2    | \"amount\":1200"})
    @DisplayName("a number is refused under another spelling of it")
    void aNumberIsRefusedUnderAnotherSpelling(String held, String shown) {
        Rig rig = new Rig(configured("cfg-a", "{\"id\":\"A-1\",\"secret\":" + held + "}"),
                configured("cfg-b", "{\"id\":\"B-1\"," + shown + "}"));

        assertThat(status(rig.ask(), "cfg-b")).isEqualTo("REFUSED");

        Rig control = new Rig(configured("cfg-a", "{\"id\":\"A-1\",\"secret\":15}"),
                configured("cfg-b", "{\"id\":\"B-1\"," + shown + "}"));
        assertThat(status(control.ask(), "cfg-b")).isEqualTo("ANSWERED");
    }

    @Test
    @DisplayName("an engine that wraps the configured one and passes nothing on gets the call refused")
    void aWrapperThatPassesNothingOnIsRefused() {
        Rig rig = new Rig(configured("cfg-b", "{\"id\":\"B-1\",\"shown\":\"clean\"}"));
        ScrubbingEngine wrapped = rig.engine;
        rig.engine = wrapped::scrub;

        assertThatThrownBy(rig::ask).isInstanceOfSatisfying(PrivacyRefusedException.class,
                e -> assertThat(e.code()).isEqualTo("RAW_VALUES_UNKNOWN"));
    }

    // ------------------------------------------------------------------ follow

    /** A follow of one order key that reads two keys of one target, in the order the holder is served. */
    private static Rig followRig(boolean isConfigured, boolean holderFirst, String held, String first, String second,
                                 List<String> served) {
        String name = isConfigured ? "cfg-target" : "java-target";
        Function<DataRequest, Object> answer = request -> {
            boolean holder = served.isEmpty() == holderFirst;
            served.add(holder ? "holder" : "shower");
            String secret = holder ? held : "Cedar-Mill-Sample";
            String shown = holder ? "clean" : SECRET;
            if (!isConfigured) {
                return new Target(request.subjectId(), secret, shown);
            }
            ObjectNode body = JSON.createObjectNode().put("id", request.subjectId()).put("secret", secret)
                    .put("shown", shown);
            return new ConfiguredJsonPayload(name, body);
        };
        Rig rig = new Rig(adapter(name, isConfigured ? ConfiguredJsonPayload.class : Target.class, answer));
        rig.resolvers.add(new KeyResolver() {
            @Override
            public String name() {
                return "routes";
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
                return new Resolution(List.of(first, second), false);
            }
        });
        return rig;
    }

    private static String translated(Rig rig) {
        String label = rig.adapters[0].sourceName();
        SealResult sealed = rig.codec().sealDetailed(new FollowPayload(new byte[8], NOW, "order-ref",
                        Optional.of("routes"), "ORDER-1".getBytes(StandardCharsets.UTF_8), label,
                        LinkRelation.TRANSLATED),
                new LinkBinding("SCOPE-1", "investigator-1", SCOPE_END, SCOPE_END));
        return ((SealResult.Issued) sealed).link().token();
    }

    @ParameterizedTest
    @CsvSource({
            "true,  true,  ROUTE-11, ROUTE-22", "true,  true,  ROUTE-33, ROUTE-44",
            "true,  false, ROUTE-11, ROUTE-22", "true,  false, ROUTE-33, ROUTE-44",
            "false, true,  ROUTE-11, ROUTE-22", "false, true,  ROUTE-33, ROUTE-44",
            "false, false, ROUTE-11, ROUTE-22", "false, false, ROUTE-33, ROUTE-44"})
    @DisplayName("a follow of two keys of one target never returns a value the other record holds as sensitive")
    void followNeverReturnsTheOtherRecordsValue(boolean isConfigured, boolean holderFirst, String first,
                                                String second) {
        List<String> served = new ArrayList<>();
        Rig rig = followRig(isConfigured, holderFirst, SECRET, first, second, served);
        String name = rig.adapters[0].sourceName();
        if (holderFirst) {
            SourceResult result = rig.orchestrator().follow(FollowRequest.of(translated(rig)), context(), caller())
                    .sources().get(name);
            assertThat(result.items()).hasSize(1);
            assertThat(json(result)).doesNotContain(SECRET);
        } else {
            assertThatThrownBy(() -> rig.orchestrator().follow(FollowRequest.of(translated(rig)), context(), caller()))
                    .isInstanceOfSatisfying(PrivacyRefusedException.class, e -> {
                        assertThat(e.code()).isEqualTo("VALIDATION_FAILED");
                        assertThat(e.getMessage()).doesNotContain(SECRET);
                    });
        }
        assertThat(served).containsExactlyElementsOf(
                holderFirst ? List.of("holder", "shower") : List.of("shower", "holder"));
        assertThat(rig.events.toString()).doesNotContain(SECRET);

        served.clear();
        BulkFollowResponse bulk = rig.orchestrator()
                .followBulk(BulkFollowRequest.of(List.of(translated(rig))), context(), caller());
        assertThat(bulk.targets().get(name).counts()).containsExactlyInAnyOrderEntriesOf(
                holderFirst ? Map.of("ANSWERED", 1, "REFUSED", 1) : Map.of("REFUSED", 2));
        assertThat(served).containsExactlyElementsOf(
                holderFirst ? List.of("holder", "shower") : List.of("shower", "holder"));

        Rig control = followRig(isConfigured, holderFirst, "Birch-Ford-Sample", first, second, new ArrayList<>());
        assertThat(control.orchestrator().follow(FollowRequest.of(translated(control)), context(), caller())
                .sources().get(name).items()).hasSize(2);
    }

    // ------------------------------------------------------------------ a refused A

    enum Refusal {
        CHANGED_SHAPE, VALIDATOR
    }

    private static Rig refusedA(Refusal how, boolean configuredB, String held) {
        String a = how == Refusal.CHANGED_SHAPE
                // The value sits where an object is declared, so only the shape walk holds it.
                ? "{\"id\":\"A-1\",\"holder\":\"" + held + "\"}"
                : "{\"id\":\"A-1\",\"secret\":\"" + held + "\",\"note\":\"forbidden-word\"}";
        Rig rig = new Rig(configured("cfg-a", a), sourceB(configuredB, SECRET, 7L),
                javaFirst("java-c", new Target("C-1", "unrelated", "clean")));
        rig.validators.add((tree, prohibited, emitted, context) -> tree.toString().contains("forbidden-word")
                ? ValidationResult.failed(List.of(new Violation("$", "CUSTOM_RULE", "test")))
                : ValidationResult.ok());
        return rig;
    }

    @ParameterizedTest
    @CsvSource({"CHANGED_SHAPE, true", "CHANGED_SHAPE, false", "VALIDATOR, true", "VALIDATOR, false"})
    @DisplayName("a refused A keeps its values prohibited in a single call")
    void aRefusedSourceKeepsItsValuesInASingleCall(Refusal how, boolean configuredB) {
        Rig rig = refusedA(how, configuredB, SECRET);
        String b = rig.adapters[1].sourceName();

        ContextResponse response = rig.ask();

        assertThat(status(response, "cfg-a")).isEqualTo("REFUSED");
        assertThat(status(response, b)).isEqualTo("REFUSED");
        assertThat(status(response, "java-c")).isEqualTo("ANSWERED");
        assertThat(json(response)).doesNotContain(SECRET);

        ContextResponse control = refusedA(how, configuredB, "Birch-Ford-Sample").ask();
        assertThat(status(control, "cfg-a")).isEqualTo("REFUSED");
        assertThat(status(control, b)).isEqualTo("ANSWERED");
    }

    @ParameterizedTest
    @CsvSource({"CHANGED_SHAPE, true", "CHANGED_SHAPE, false", "VALIDATOR, true", "VALIDATOR, false"})
    @DisplayName("a refused item of A keeps its values prohibited in a batch")
    void aRefusedItemKeepsItsValuesInABatch(Refusal how, boolean configuredB) {
        Rig rig = refusedA(how, configuredB, SECRET);
        String b = rig.adapters[1].sourceName();

        BatchResponse response = rig.batch(List.of("cfg-a"), List.of(b));

        assertThat(response.results()).extracting(BatchResponse.ItemResult::outcome)
                .containsExactly(BatchResponse.Outcome.REFUSED, BatchResponse.Outcome.REFUSED);
        assertThat(json(response)).doesNotContain(SECRET);

        BatchResponse control = refusedA(how, configuredB, "Birch-Ford-Sample").batch(List.of("cfg-a"), List.of(b));
        assertThat(control.results()).extracting(BatchResponse.ItemResult::outcome)
                .containsExactly(BatchResponse.Outcome.REFUSED, BatchResponse.Outcome.DONE);
    }

    // ------------------------------------------------------------------ over the caps

    private static DataSourceAdapter<?> overTheCap(String code) {
        ObjectNode body = JSON.createObjectNode().put("id", "B-1");
        ArrayNode tags = body.putArray("tags");
        if ("TOO_DEEP".equals(code)) {
            ArrayNode at = tags;
            for (int i = 0; i < 70; i++) {
                at = at.addArray();
            }
        } else {
            for (int i = 0; i < 1_000_000; i++) {
                tags.add("t");
            }
        }
        return adapter("cfg-b", ConfiguredJsonPayload.class, request -> new ConfiguredJsonPayload("cfg-b", body));
    }

    @ParameterizedTest
    @CsvSource({"SOURCE_TREE_TOO_LARGE, false", "SOURCE_TREE_TOO_LARGE, true", "TOO_DEEP, false", "TOO_DEEP, true"})
    @DisplayName("a configured response over a cap refuses the whole call, although another source answered")
    void aResponseOverACapRefusesTheWholeCall(String code, boolean batch) {
        Rig rig = new Rig(sourceA(true, "A-1", SECRET, 11L), overTheCap(code));

        assertThatThrownBy(() -> {
            if (batch) {
                rig.batch(List.of("cfg-a"), List.of("cfg-b"));
            } else {
                rig.ask();
            }
        }).isInstanceOfSatisfying(PrivacyRefusedException.class, e -> assertThat(e.code()).isEqualTo(code));
        assertThat(rig.events).extracting(AuditEvent::policyDecision).containsOnly("DENY:" + code);

        Rig control = new Rig(sourceA(true, "A-1", SECRET, 11L), sourceB(true, "clean", 7L));
        assertThat(status(control.ask(), "cfg-b")).isEqualTo("ANSWERED");
    }

    // ------------------------------------------------------------------ link names

    @ParameterizedTest
    @CsvSource({"true", "false"})
    @DisplayName("a link of B whose field name is a sensitive value of A is not issued")
    void aLinkNamedAfterASensitiveValueIsNotIssued(boolean configuredA) {
        Function<String, Rig> with = secret -> new Rig(sourceA(configuredA, "A-1", secret, 11L),
                configured("cfg-link", "{\"parcel\":\"P-1\",\"shown\":\"clean\"}"));

        SourceResult withheld = with.apply("parcel").ask().sources().get("cfg-link");
        SourceResult issued = with.apply("Birch-Ford-Sample").ask().sources().get("cfg-link");

        assertThat(withheld.status()).isEqualTo("ANSWERED");
        assertThat(withheld.links()).isEmpty();
        assertThat(issued.links()).extracting(link -> link.field()).contains("parcel");
    }
}
