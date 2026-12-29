package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.policy.EffectivePrivacyPolicy;
import io.github.aindriub.dataprism.core.policy.PrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.policy.PrivacyProfile;
import io.github.aindriub.dataprism.core.policy.PrivacyProfiles;
import io.github.aindriub.dataprism.core.policy.ProfilePrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.pseudonymisation.HmacSyntheticGenerator;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.Vocabulary;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.VocabularyRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A catalogue keyed by restricted JSONPath, scrubbed under the bundled DEFAULT profile (task 275): one test
 * per shape, then the refusals, the exemption and the subject hoist.
 */
class ConfiguredJsonPathScrubbingTest {

    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("task-275-path-scrubbing-key-not-for-any-real-data-32b");
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Vocabulary VOCABULARY = VocabularyRegistry.withBuiltIns().resolve("und");
    private static final String SENTINEL = "SENTINEL-VALUE-4471";

    static final String HEAD = """
            json-sources:
              shop-api:
                base-url: https://shop.example.internal
                path: /shops/{subject}
                timeout: PT2S
                model-version: shop-v1
                subject-json-path: $.customer.id
                fields:
            """;

    /** A two-level object, an array of objects, an array of arrays, an array of scalars and a removed root leaf. */
    static final String FIELDS = """
                  $.customer.id:
                    identifier: true
                  $.customer.name:
                    classifications: [PII]
                    namespace: PERSON_NAME
                    action: SYNTHESIZE
                  $.customer.contact.email:
                    classifications: [CONTACT]
                    namespace: EMAIL
                    action: REDACT
                  $.account.holder:
                    classifications: [PII]
                    namespace: PERSON_NAME
                    action: SYNTHESIZE
                  $.orders[*].sku:
                    nonSensitive: "Catalogue code, no free text"
                  $.orders[*].comment:
                    classifications: [PII]
                    action: REDACT
                  $.grid[*][*]:
                    classifications: [PII]
                    action: REDACT
                  $.tags[*]:
                    nonSensitive: "Enumerated label"
                  $.status:
                    nonSensitive: "Enumerated lifecycle state"
                  $.audit:
                    classifications: [PII]
                    action: REMOVE
            """;

    static final String BODY = """
            {"customer":{"id":"C-1","name":"Alice Example","contact":{"email":"alice@example.invalid"}},
             "account":{"holder":"Alice Example"},
             "orders":[{"sku":"S1","comment":"leave at door"},{"sku":"S2","comment":null}],
             "grid":[[1,2],[3]],"tags":["red","blue"],"status":"ACTIVE","audit":{"x":[{"y":1}]}}""";

    static ConfiguredJsonScrubbingEngine engine(String yaml) {
        return engine(yaml, defaultPolicy());
    }

    private static ProfilePrivacyPolicyResolver defaultPolicy() {
        try (var in = ConfiguredJsonPathScrubbingTest.class.getResourceAsStream("/privacy-profiles-default.yaml")) {
            return new ProfilePrivacyPolicyResolver(PrivacyProfiles.fromYaml(in));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ProfilePrivacyPolicyResolver passThroughPolicy() {
        PrivacyProfile profile = new PrivacyProfile("DEFAULT", PrivacyProfile.UnclassifiedBehaviour.PASS_THROUGH_UNSAFE,
                Map.of(DataClassification.PII, PrivacyProfile.ClassificationRule.of(PrivacyAction.SYNTHESIZE)));
        return new ProfilePrivacyPolicyResolver(Map.of("DEFAULT", profile));
    }

    private static ConfiguredJsonScrubbingEngine engine(String yaml, PrivacyPolicyResolver policy) {
        ConfiguredJsonSource source = ConfiguredJsonSources
                .fromYaml(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)))
                .sources().get("shop-api");
        return new ConfiguredJsonScrubbingEngine((o, c) -> {
            throw new AssertionError("java-first delegate must not be reached");
        }, Map.of("shop-api", source), policy, new HmacSyntheticGenerator(KEYS, VOCABULARY),
                new HmacValueTokenSource(KEYS));
    }

    private static PrivacyContext context() {
        return new PrivacyContext("SCOPE-1", PrivacyScopeType.INVESTIGATION, "DEFAULT", "investigation",
                Instant.parse("2030-01-01T00:00:00Z"),
                PseudonymisationVersion.HMAC_SHA256_V1.withKey("v1").withVocabulary(VOCABULARY.id()));
    }

    static ScrubResult scrub(ConfiguredJsonScrubbingEngine engine, String body) {
        return engine.scrub(new ConfiguredJsonPayload("shop-api", parse(body)), context());
    }

    private static ObjectNode parse(String body) {
        return (ObjectNode) JSON.readTree(body);
    }

    private static PrivacyRefusedException refused(ConfiguredJsonScrubbingEngine engine, String body) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> scrub(engine, body));
        assertThat(thrown).isInstanceOf(PrivacyRefusedException.class);
        return (PrivacyRefusedException) thrown;
    }

    private static ConfiguredJsonScrubbingEngine shop() {
        return engine(HEAD + FIELDS);
    }

    @Test
    @DisplayName("a two-level nested object: every value takes the policy of its one covering path")
    void twoLevelNestedObject() {
        ScrubResult result = scrub(shop(), BODY);

        assertThat(result.tree().at("/customer/contact/email").asString()).isEqualTo("[REDACTED]");
        assertThat(result.tree().at("/customer/name").asString()).isNotBlank().isNotEqualTo("Alice Example");
        assertThat(result.tree().at("/status").asString()).isEqualTo("ACTIVE");
        assertThat(result.tree().toString()).doesNotContain("alice@example.invalid", "Alice Example");
    }

    @Test
    @DisplayName("an array of objects is scrubbed element by element, a null element value is kept")
    void arrayOfObjects() {
        ScrubResult result = scrub(shop(), BODY);

        assertThat(result.tree().at("/orders/0/sku").asString()).isEqualTo("S1");
        assertThat(result.tree().at("/orders/1/sku").asString()).isEqualTo("S2");
        assertThat(result.tree().at("/orders/0/comment").asString()).isEqualTo("[REDACTED]");
        assertThat(result.tree().at("/orders/1/comment").isNull()).isTrue();
        assertThat(result.dispositions()).containsEntry("/orders/*/sku", PrivacyAction.PASS_THROUGH)
                .containsEntry("/orders/*/comment", PrivacyAction.REDACT);
    }

    @Test
    @DisplayName("an array of arrays of scalars takes the leaf's policy at every depth, arrays of scalars too")
    void arrayOfArrays() {
        ScrubResult result = scrub(shop(), BODY);

        assertThat(result.tree().get("grid").toString()).isEqualTo("[[\"[REDACTED]\",\"[REDACTED]\"],[\"[REDACTED]\"]]");
        assertThat(result.tree().get("tags").toString()).isEqualTo("[\"red\",\"blue\"]");
    }

    @Test
    @DisplayName("a null where a path descends is accepted, and so is an absent or empty one")
    void nullWhereAContainerIsDeclared() {
        ScrubResult result = scrub(shop(), """
                {"customer":{"id":"C-1","name":null,"contact":null},"account":null,"orders":null,"grid":[],
                 "status":"ACTIVE"}""");

        assertThat(result.tree().at("/customer/contact").isNull()).isTrue();
        assertThat(result.tree().get("orders").isNull()).isTrue();
        assertThat(result.tree().get("grid")).isEmpty();
    }

    @Test
    @DisplayName("UNKNOWN_FIELD: an uncovered value refuses at any depth, naming no key")
    void uncoveredValueRefuses() {
        for (String body : new String[] {
                "{\"customer\":{\"id\":\"C-1\"},\"stray\":\"" + SENTINEL + "\"}",
                "{\"customer\":{\"id\":\"C-1\",\"contact\":{\"phone\":\"" + SENTINEL + "\"}}}",
                "{\"customer\":{\"id\":\"C-1\"},\"orders\":[{\"sku\":\"S\",\"extra\":\"" + SENTINEL + "\"}]}"}) {
            PrivacyRefusedException refused = refused(shop(), body);
            assertThat(refused.code()).isEqualTo("UNKNOWN_FIELD");
            assertThat(refused.path()).doesNotContain(SENTINEL).contains("<undeclared>");
            assertThat(refused.getMessage()).doesNotContain(SENTINEL);
        }
    }

    @Test
    @DisplayName("a declared leaf that receives an object, or an array holding one at any depth, refuses with the shape code")
    void leafReceivingAStructureRefuses() {
        for (String value : new String[] {
                "{\"k\":\"" + SENTINEL + "\"}", "[\"a\",{\"k\":\"" + SENTINEL + "\"}]",
                "[[\"a\",[{\"k\":\"" + SENTINEL + "\"}]]]"}) {
            for (String leaf : new String[] {
                    "{\"customer\":{\"id\":\"C-1\",\"name\":" + value + "}}",
                    "{\"customer\":{\"id\":\"C-1\"},\"status\":" + value + "}",
                    "{\"customer\":{\"id\":\"C-1\"},\"tags\":" + value + "}"}) {
                PrivacyRefusedException refused = refused(shop(), leaf);
                assertThat(refused.code()).as(leaf).isEqualTo("NESTED_LEAF_NOT_SCALAR");
                assertThat(refused.path()).startsWith("$.").doesNotContain(SENTINEL);
                assertThat(refused.getMessage()).doesNotContain(SENTINEL);
            }
        }
    }

    @Test
    @DisplayName("a declared object or array of objects that receives a scalar refuses, even under a pass-through profile")
    void containerReceivingAScalarRefuses() {
        for (String body : new String[] {
                "{\"customer\":\"" + SENTINEL + "\"}",
                "{\"customer\":{\"id\":\"C-1\",\"contact\":\"" + SENTINEL + "\"}}",
                "{\"customer\":{\"id\":\"C-1\"},\"orders\":\"" + SENTINEL + "\"}",
                "{\"customer\":{\"id\":\"C-1\"},\"orders\":[\"" + SENTINEL + "\"]}",
                "{\"customer\":{\"id\":\"C-1\"},\"account\":[\"" + SENTINEL + "\"]}"}) {
            for (var engine : new ConfiguredJsonScrubbingEngine[] {
                    shop(), engine(HEAD + FIELDS, passThroughPolicy())}) {
                PrivacyRefusedException refused = refused(engine, body);
                assertThat(refused.code()).isEqualTo("NESTED_FIELD_NOT_STRUCTURED");
                assertThat(refused.path()).doesNotContain(SENTINEL);
                assertThat(refused.getMessage()).doesNotContain(SENTINEL);
            }
        }
    }

    @Test
    @DisplayName("an object inside an array of arrays refuses even under a profile that passes unclassified data through")
    void objectInsideAnArrayOfArraysRefusesUnderPassThrough() {
        // Core gives such an object no type, so it would take the unclassified path and pass through.
        for (String body : new String[] {
                "{\"customer\":{\"id\":\"C-1\"},\"orders\":[[{\"sku\":\"" + SENTINEL + "\"}]]}",
                "{\"customer\":{\"id\":\"C-1\"},\"grid\":[[1,{\"k\":\"" + SENTINEL + "\"}]]}"}) {
            PrivacyRefusedException refused = refused(engine(HEAD + FIELDS, passThroughPolicy()), body);
            assertThat(refused.getMessage()).doesNotContain(SENTINEL);
            assertThat(refused.code()).isIn("NESTED_FIELD_NOT_STRUCTURED", "NESTED_LEAF_NOT_SCALAR");
        }
    }

    @Test
    @DisplayName("a leaf directly under the root that the profile removes drops whatever it receives")
    void rootLeafRemoveExemption() {
        ScrubResult result = scrub(shop(), BODY.replace("\"audit\":{\"x\":[{\"y\":1}]}", "\"audit\":[{\"y\":\"" + SENTINEL + "\"}]"));

        assertThat(result.tree().has("audit")).isFalse();
        assertThat(result.tree().toString()).doesNotContain(SENTINEL);
    }

    @Test
    @DisplayName("a removed leaf below the root has no exemption")
    void nestedRemovedLeafHasNoExemption() {
        String yaml = HEAD + FIELDS + """
                  $.customer.secret:
                    classifications: [PII]
                    action: REMOVE
                """.indent(4);
        PrivacyRefusedException refused = refused(engine(yaml),
                "{\"customer\":{\"id\":\"C-1\",\"secret\":{\"k\":\"" + SENTINEL + "\"}}}");
        assertThat(refused.code()).isEqualTo("NESTED_LEAF_NOT_SCALAR");
    }

    @Test
    @DisplayName("the subject nested below the root reaches fields outside its object, and its reserved key never leaves")
    void nestedSubjectIsHoistedAndNeverEmitted() {
        ScrubResult result = scrub(shop(), BODY);

        // $.account.holder sits outside $.customer, so only the hoisted subject lets it synthesise.
        String holder = result.tree().at("/account/holder").asString();
        assertThat(holder).isNotBlank().isNotEqualTo("Alice Example");
        assertThat(result.tree().toString()).doesNotContain(ConfiguredJsonPaths.HOIST_KEY, "C-1");
        assertThat(result.dispositions().keySet()).noneMatch(k -> k.contains(ConfiguredJsonPaths.HOIST_KEY));
        assertThat(result.dispositions().toString()).doesNotContain("C-1");
    }

    @Test
    @DisplayName("the hoisted subject is dropped from the result even under a policy that would let it through")
    void hoistedKeyIsDroppedWhateverThePolicySays() {
        ProfilePrivacyPolicyResolver profiles = defaultPolicy();
        PrivacyPolicyResolver lax = (field, context) -> ConfiguredJsonPaths.HOIST_KEY.equals(field.fieldName())
                ? new EffectivePrivacyPolicy(PrivacyAction.PASS_THROUGH, field.namespace(), true, "DEFAULT",
                        EffectivePrivacyPolicy.Decided.ANNOTATION)
                : profiles.resolve(field, context);

        ScrubResult result = scrub(engine(HEAD + FIELDS, lax), BODY);

        assertThat(result.tree().has(ConfiguredJsonPaths.HOIST_KEY)).isFalse();
        assertThat(result.dispositions().keySet()).noneMatch(k -> k.contains(ConfiguredJsonPaths.HOIST_KEY));
        assertThat(result.tree().toString()).doesNotContain("C-1");
    }

    @Test
    @DisplayName("a body that already carries the reserved key is refused without naming it or its value")
    void reservedKeyIsRefused() {
        PrivacyRefusedException refused = refused(shop(),
                "{\"customer\":{\"id\":\"C-1\"},\"" + ConfiguredJsonPaths.HOIST_KEY + "\":\"" + SENTINEL + "\"}");

        assertThat(refused.code()).isEqualTo("CONFIGURED_JSON_RESERVED_KEY");
        assertThat(refused.path()).isEqualTo("$");
        assertThat(refused.path()).doesNotContain(ConfiguredJsonPaths.HOIST_KEY, SENTINEL);
        assertThat(refused.getMessage()).doesNotContain(ConfiguredJsonPaths.HOIST_KEY, SENTINEL);
    }

    @Test
    @DisplayName("a refusal path, message and describe never carry the reserved key")
    void hoistKeyNeverReachesADescription() {
        var description = shop().describe("shop-api", context(), true).orElseThrow();
        assertThat(description.toString()).doesNotContain(ConfiguredJsonPaths.HOIST_KEY);
    }

    private static String small(String... paths) {
        StringBuilder out = new StringBuilder(HEAD).append("      $.customer.id:\n        identifier: true\n");
        for (String path : paths) {
            out.append("      ").append(path).append(":\n        nonSensitive: \"Enumerated label\"\n");
        }
        return out.toString();
    }

    @Test
    @DisplayName("a path covers only the form it declares: the other form of the same position refuses")
    void aPositionDeclaredInOneFormRefusesTheOther() {
        String object = "{\"customer\":{\"id\":\"C-1\"},\"a\":{\"x\":\"" + SENTINEL + "\"}}";
        String array = "{\"customer\":{\"id\":\"C-1\"},\"a\":[{\"x\":\"" + SENTINEL + "\"}]}";
        String emptyElement = "{\"customer\":{\"id\":\"C-1\"},\"a\":[{}]}";
        assertThat(refused(engine(small("$.a.x")), array).code()).isEqualTo("NESTED_FIELD_NOT_STRUCTURED");
        assertThat(refused(engine(small("$.a.x")), emptyElement).code()).isEqualTo("NESTED_FIELD_NOT_STRUCTURED");
        assertThat(refused(engine(small("$.a[*].x")), object).code()).isEqualTo("NESTED_FIELD_NOT_STRUCTURED");
        for (String body : new String[] {object, array}) {
            assertThat(scrub(engine(small("$.a.x", "$.a[*].x")), body).tree().toString()).contains(SENTINEL);
        }
    }

    @Test
    @DisplayName("a declared key spelled like the undeclared marker does not hide an undeclared form")
    void aKeySpelledLikeTheMarkerStillRefuses() {
        PrivacyRefusedException refused = refused(engine(small("$['<undeclared>'].x")),
                "{\"customer\":{\"id\":\"C-1\"},\"<undeclared>\":[\"" + SENTINEL + "\"]}");
        assertThat(refused.code()).isEqualTo("NESTED_FIELD_NOT_STRUCTURED");
        assertThat(refused.getMessage()).doesNotContain(SENTINEL);
    }

    @Test
    @DisplayName("an undeclared key inside a declared position is still left to core")
    void anUndeclaredKeyInsideADeclaredPositionIsCoresToRefuse() {
        PrivacyRefusedException refused = refused(engine(small("$.a.x")),
                "{\"customer\":{\"id\":\"C-1\"},\"a\":{\"x\":\"v\",\"y\":\"" + SENTINEL + "\"}}");
        assertThat(refused.code()).isEqualTo("UNKNOWN_FIELD");
    }

    @Test
    @DisplayName("a refusal for a wide undeclared response allocates only core's per-element cost, not a report per value")
    void wideUndeclaredTreeAllocatesLittle() {
        StringBuilder wide = new StringBuilder("{\"customer\":{\"id\":\"C-1\"},\"stray\":[");
        wide.append("1,".repeat(300_000)).append("1]}");
        ObjectNode body = parse(wide.toString());
        ConfiguredJsonScrubbingEngine engine = shop();
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        // Warm up, so one-off class loading is not counted.
        refused(engine, "{\"customer\":{\"id\":\"C-1\"},\"stray\":[1,2]}");
        long before = threads.getCurrentThreadAllocatedBytes();
        assertThatThrownBy(() -> engine.scrub(new ConfiguredJsonPayload("shop-api", body), context()))
                .isInstanceOf(PrivacyRefusedException.class);
        // Measured at 300,000 elements: the connector's own walk allocates about 160 bytes in total, and core
        // and Jackson about 23 bytes per element (6.8 MB). A finding per value adds at least 80 more, so the
        // limit (16 MB, about 53 per element) sits roughly twice clear of both.
        assertThat(threads.getCurrentThreadAllocatedBytes() - before).isLessThan(16_000_000L);
    }

    @Test
    @DisplayName("a wide undeclared response refuses promptly instead of building a report per value")
    void wideUndeclaredTreeRefusesPromptly() {
        StringBuilder wide = new StringBuilder("{\"customer\":{\"id\":\"C-1\"},\"stray\":");
        int depth = 12;
        for (int i = 0; i < depth; i++) {
            wide.append("{\"a\":[").append("1,".repeat(20_000));
        }
        wide.append("1");
        wide.append("]}".repeat(depth));
        wide.append("}");
        long start = System.nanoTime();
        PrivacyRefusedException refused = refused(shop(), wide.toString());
        assertThat(refused.code()).isEqualTo("UNKNOWN_FIELD");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    @DisplayName("a long chain of arrays under a declared leaf is checked in one pass, then refused by core's depth limit")
    void deepArrayUnderALeafIsLinear() {
        int depth = 450;
        String nested = "[".repeat(depth) + "1" + "]".repeat(depth);
        long start = System.nanoTime();
        PrivacyRefusedException refused = refused(shop(), "{\"customer\":{\"id\":\"C-1\"},\"tags\":" + nested + "}");
        assertThat(refused.code()).isEqualTo("TOO_DEEP");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    @DisplayName("every shape refusal carries only declared segments, never a value")
    void sentinelNeverAppears() {
        assertThatThrownBy(() -> scrub(shop(), "{\"customer\":{\"id\":\"C-1\",\"name\":{\"" + SENTINEL + "\":1}}}"))
                .isInstanceOf(PrivacyRefusedException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage()).doesNotContain(SENTINEL);
                    assertThat(((PrivacyRefusedException) e).path()).doesNotContain(SENTINEL);
                });
    }
}
