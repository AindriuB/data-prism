package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.policy.ProfilePrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.policy.PrivacyProfiles;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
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
import io.github.aindriub.dataprism.pseudonymisation.HmacSyntheticGenerator;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.Vocabulary;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.VocabularyRegistry;
import io.github.aindriub.dataprism.validation.RawValueLeakValidator;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A path with more steps than the whole response path accepts refuses at startup (task 275, findings f-smhd and
 * f-axbz). The limit is the connector's own {@link ConfiguredJsonPaths#MAX_STEPS}. The end-to-end tests run a
 * {@link DefaultContextOrchestrator} with the real scrubbing engine and the real leak and pattern validators,
 * so the limit cannot drift from what a deployment answers.
 */
class ConfiguredJsonPathDepthTest {

    private static final int LIMIT = ConfiguredJsonPaths.MAX_STEPS;
    private static final String LEAF_VALUE = "ACTIVE";
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("task-275-path-depth-key-not-for-any-real-data-32bytes");
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Vocabulary VOCABULARY = VocabularyRegistry.withBuiltIns().resolve("und");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    private static final String HEAD = """
            json-sources:
              shop-api:
                base-url: https://shop.example.internal
                path: /shops/{subject}
                timeout: PT2S
                model-version: shop-v1
                subject-json-path: $.id
                fields:
                  $.id:
                    identifier: true
            """;

    private static final PrivacyContext CONTEXT = new PrivacyContext("SCOPE-1", PrivacyScopeType.INVESTIGATION,
            "DEFAULT", "investigation", Instant.parse("2030-01-01T00:00:00Z"),
            PseudonymisationVersion.HMAC_SHA256_V1.withKey("v1").withVocabulary(VOCABULARY.id()));

    /** The four shapes of the depth table; each builds the path steps for a given number of steps. */
    enum Shape {
        NAMES, ARRAYS_OF_OBJECTS, TRAILING_ARRAYS, MIXED;

        List<String> steps(int steps) {
            List<String> out = new ArrayList<>();
            switch (this) {
                case NAMES -> {
                    out.addAll(Collections.nCopies(steps - 1, ".a"));
                    out.add(".x");
                }
                case ARRAYS_OF_OBJECTS -> {
                    for (int i = 0; i < (steps - 1) / 2; i++) {
                        out.add(".a");
                        out.add("[*]");
                    }
                    out.add(".x");
                    if ((steps - 1) % 2 == 1) {
                        out.add("[*]");
                    }
                }
                case TRAILING_ARRAYS -> {
                    out.add(".m");
                    out.addAll(Collections.nCopies(steps - 1, "[*]"));
                }
                case MIXED -> {
                    out.addAll(Collections.nCopies(steps - 3, ".a"));
                    out.add(".m");
                    out.add("[*]");
                    out.add("[*]");
                }
            }
            return out;
        }
    }

    private static String path(List<String> steps) {
        return "$" + String.join("", steps);
    }

    /** A response that carries exactly the shape the steps describe, one value at the leaf. */
    private static String body(List<String> steps) {
        return "{\"id\":\"C-1\",\"" + steps.get(0).substring(1) + "\":" + nest(steps, 1) + "}";
    }

    private static String nest(List<String> steps, int i) {
        if (i == steps.size()) {
            return "\"" + LEAF_VALUE + "\"";
        }
        String step = steps.get(i);
        return step.equals("[*]") ? "[" + nest(steps, i + 1) + "]"
                : "{\"" + step.substring(1) + "\":" + nest(steps, i + 1) + "}";
    }

    private static String yaml(String path) {
        return HEAD + "      " + path + ":\n        nonSensitive: \"Enumerated label\"\n";
    }

    private static ConfiguredJsonSource load(String path) {
        return ConfiguredJsonSources.fromYaml(new ByteArrayInputStream(yaml(path).getBytes(StandardCharsets.UTF_8)))
                .sources().get("shop-api");
    }

    // The whole response path: the orchestrator's final scan runs over the scrubbed tree.

    private static DefaultContextOrchestrator orchestrator(ScrubbingEngine engine, String body) {
        ObjectNode tree = (ObjectNode) JSON.readTree(body);
        DataSourceAdapter<ConfiguredJsonPayload> adapter = new DataSourceAdapter<>() {
            @Override public String sourceName() { return "shop-api"; }
            @Override public Class<ConfiguredJsonPayload> responseType() { return ConfiguredJsonPayload.class; }
            @Override public ConfiguredJsonPayload fetch(DataRequest request) {
                return new ConfiguredJsonPayload("shop-api", tree.deepCopy());
            }
        };
        FieldMetadataResolver resolver = new DefaultFieldMetadataResolver();
        HmacSyntheticGenerator synthetics = new HmacSyntheticGenerator(KEYS, VOCABULARY);
        HmacValueTokenSource tokens = new HmacValueTokenSource(KEYS);
        return new DefaultContextOrchestrator(List.of(adapter), engine, resolver,
                List.of(new RawValueLeakValidator(), new SensitivePatternValidator()), synthetics,
                new ParameterFingerprinter(KEYS), new AuditRecorder(event -> { }, CLOCK, "test-275"),
                new PassThroughIdentityResolver(),
                new SourceFanOut(SourceCircuitBreaker.disabled(), CLOCK, SourceFanOutOptions.defaults()),
                new InMemoryScopeBudget(), RequestLimits.DEFAULT, new NamespaceCorrelationService(resolver),
                new SourceAliasing(tokens), PrivacyMetrics.none(), OrchestrationOptions.defaults());
    }

    private static ContextResponse ask(DefaultContextOrchestrator orchestrator) {
        return orchestrator.buildContext(ContextRequest.of("SHOP", "C-1"), CONTEXT,
                new InvestigationContext("investigator-1", "client-1", "CASE-1", Set.of(),
                        SourceGrant.of(Set.of("*"))));
    }

    private static String answer(ContextResponse response) {
        return response.sources().values().stream().filter(SourceResult::isAnswered)
                .map(r -> r.entity().toString()).collect(Collectors.joining());
    }

    /** The connector's real engine over a catalogue the startup check accepted. */
    private static ContextResponse answerThroughTheConnector(List<String> steps) {
        ConfiguredJsonSource source = load(path(steps));
        ConfiguredJsonScrubbingEngine engine = new ConfiguredJsonScrubbingEngine(
                (o, c) -> { throw new AssertionError("java-first delegate must not be reached"); },
                Map.of("shop-api", source), policy(), new HmacSyntheticGenerator(KEYS, VOCABULARY),
                new HmacValueTokenSource(KEYS));
        return ask(orchestrator(engine, body(steps)));
    }

    /** Core's scrubber over a plan the startup check never saw, then the same orchestrator and validators. */
    private static void refusedByTheScanWithoutTheStartupCheck(List<String> steps) {
        Map<String, FieldMetadata> shallow = load("x").fields();
        Map<String, FieldMetadata> fields = new LinkedHashMap<>();
        fields.put("$.id", shallow.get("$.id"));
        fields.put(path(steps), shallow.get("x"));
        ConfiguredJsonPaths.Compiled plan = ConfiguredJsonPaths.compile("shop-api", fields, "$.id", Integer.MAX_VALUE);
        JsonTreeScrubbingEngine core = new JsonTreeScrubbingEngine(new ConfiguredJsonFieldMetadataResolver(plan),
                policy(), new HmacSyntheticGenerator(KEYS, VOCABULARY), new HmacValueTokenSource(KEYS));
        ScrubbingEngine engine = new ScrubbingEngine() {
            @Override
            public ScrubResult scrub(Object source, PrivacyContext context) {
                return core.scrub(((ConfiguredJsonPayload) source).body(), context);
            }

            @Override
            public Optional<Set<String>> prohibitedValues(String sourceName, Object record) {
                return Optional.of(Set.of());
            }
        };
        assertThatThrownBy(() -> ask(orchestrator(engine, body(steps))))
                .isInstanceOfSatisfying(PrivacyRefusedException.class,
                        e -> assertThat(e.code()).isEqualTo("VALIDATION_FAILED"))
                .hasMessageContaining(SensitivePatternValidator.SCAN_INCOMPLETE);
    }

    private static ProfilePrivacyPolicyResolver policy() {
        try (var in = ConfiguredJsonPathDepthTest.class.getResourceAsStream("/privacy-profiles-default.yaml")) {
            return new ProfilePrivacyPolicyResolver(PrivacyProfiles.fromYaml(in));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @ParameterizedTest
    @EnumSource(Shape.class)
    @DisplayName("a path at the limit loads and its value is in the answer through the whole response path")
    void atTheLimitTheValueIsAnswered(Shape shape) {
        assertThat(answer(answerThroughTheConnector(shape.steps(LIMIT)))).contains(LEAF_VALUE);
    }

    @ParameterizedTest
    @EnumSource(Shape.class)
    @DisplayName("a path one step over the limit refuses at startup, naming the source, the key and the limit")
    void oneOverRefusesAtStartup(Shape shape) {
        String path = path(shape.steps(LIMIT + 1));
        assertThatThrownBy(() -> load(path)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_TOO_DEEP: ")
                .hasMessageContaining("shop-api")
                // The message shows a long key cut short, so the start of it is what names it.
                .hasMessageContaining(path.substring(0, 24))
                .hasMessageContaining("limit " + LIMIT);
    }

    @ParameterizedTest
    @EnumSource(Shape.class)
    @DisplayName("drift: one step over the limit is refused by the final scan, so the limit is not too high")
    void oneOverIsRefusedByTheScan(Shape shape) {
        refusedByTheScanWithoutTheStartupCheck(shape.steps(LIMIT + 1));
    }

    @Test
    @DisplayName("the check reads the path's shape, not the action: a too-deep REMOVE path refuses")
    void removeRefuses() {
        String deep = path(Shape.NAMES.steps(LIMIT + 1));
        String text = HEAD + "      " + deep + ":\n        classifications: [PII]\n        action: REMOVE\n";
        assertThatThrownBy(() -> ConfiguredJsonSources
                .fromYaml(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))))
                .hasMessageStartingWith("JSON_PATH_TOO_DEEP: ");
    }

    @Test
    @DisplayName("a leaf that receives more nested arrays than core accepts refuses TOO_DEEP in core")
    void deeperResponseRefusesInCore() {
        ConfiguredJsonScrubbingEngine engine =
                ConfiguredJsonPathScrubbingTest.engine(yaml(path(Shape.TRAILING_ARRAYS.steps(LIMIT))));
        String tooMany = "[".repeat(40) + "\"" + LEAF_VALUE + "\"" + "]".repeat(40);
        assertThatThrownBy(() -> ConfiguredJsonPathScrubbingTest.scrub(engine,
                "{\"id\":\"C-1\",\"m\":" + tooMany + "}"))
                .isInstanceOfSatisfying(PrivacyRefusedException.class,
                        e -> assertThat(e.code()).isEqualTo("TOO_DEEP"));
    }
}
