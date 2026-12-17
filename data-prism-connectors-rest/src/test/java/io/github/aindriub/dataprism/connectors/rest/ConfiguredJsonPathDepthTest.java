package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.policy.ProfilePrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.policy.PrivacyProfiles;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.pseudonymisation.HmacSyntheticGenerator;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.Vocabulary;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.VocabularyRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A path deeper than core can scrub refuses at startup (task 275, finding f-smhd). The limit is the
 * connector's own {@link ConfiguredJsonPaths#MAX_DEPTH}; the drift tests show the real core engine agrees
 * with it, so neither moves without the other.
 */
class ConfiguredJsonPathDepthTest {

    private static final int LIMIT = ConfiguredJsonPaths.MAX_DEPTH;
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("task-275-path-depth-key-not-for-any-real-data-32bytes");
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Vocabulary VOCABULARY = VocabularyRegistry.withBuiltIns().resolve("und");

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

    /** {@code objects} object steps below the root, then the leaf, each object step optionally an array. */
    private static String path(int objects, boolean arrayObjects, String leaf, int trailing) {
        return "$" + (arrayObjects ? ".a[*]" : ".a").repeat(objects) + "." + leaf + "[*]".repeat(trailing);
    }

    /** A response that carries exactly the shape the path describes, one value at the leaf. */
    private static String body(int objects, boolean arrayObjects, String leaf, int trailing) {
        StringBuilder open = new StringBuilder("{\"id\":\"C-1\",");
        StringBuilder close = new StringBuilder("}");
        for (int i = 0; i < objects; i++) {
            open.append("\"a\":").append(arrayObjects ? "[" : "").append("{");
            close.insert(0, "}" + (arrayObjects ? "]" : ""));
        }
        open.append("\"").append(leaf).append("\":").append("[".repeat(trailing)).append("1")
                .append("]".repeat(trailing));
        return open.append(close).toString();
    }

    private static String yaml(String path) {
        return HEAD + "      " + path + ":\n        nonSensitive: \"Enumerated label\"\n";
    }

    private static ConfiguredJsonSource load(String path) {
        return ConfiguredJsonSources.fromYaml(new ByteArrayInputStream(yaml(path).getBytes(StandardCharsets.UTF_8)))
                .sources().get("shop-api");
    }

    private static void loadsAndScrubs(String path, String body) {
        ConfiguredJsonScrubbingEngine engine = ConfiguredJsonPathScrubbingTest.engine(yaml(path));
        assertThat(ConfiguredJsonPathScrubbingTest.scrub(engine, body).tree().toString()).contains("1");
    }

    private static void refusesAtStartup(String path) {
        assertThatThrownBy(() -> load(path)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_TOO_DEEP: ")
                .hasMessageContaining("shop-api")
                // The message shows a long key cut short, so the start of it is what names it.
                .hasMessageContaining(path.substring(0, 24))
                .hasMessageContaining("limit " + LIMIT);
    }

    // Row bodies: objects nest through "a"; the leaf is "x" (or "m" when it carries the arrays).

    @Test
    @DisplayName("objects only: the limit loads and scrubs, one more refuses at startup")
    void objectsRow() {
        loadsAndScrubs(path(LIMIT, false, "x", 0), body(LIMIT, false, "x", 0));
        refusesAtStartup(path(LIMIT + 1, false, "x", 0));
    }

    @Test
    @DisplayName("an array of objects at every step counts like an object, and one trailing [*] is free")
    void arrayOfObjectsRows() {
        loadsAndScrubs(path(LIMIT, true, "x", 1), body(LIMIT, true, "x", 1));
        refusesAtStartup(path(LIMIT + 1, true, "x", 0));
    }

    @Test
    @DisplayName("arrays directly inside arrays: the limit loads, one more refuses")
    void trailingArraysRow() {
        loadsAndScrubs(path(0, false, "m", LIMIT), body(0, false, "m", LIMIT));
        refusesAtStartup(path(0, false, "m", LIMIT + 1));
    }

    @Test
    @DisplayName("objects and trailing arrays together: depth plus arrays is what counts")
    void combinedRows() {
        loadsAndScrubs(path(LIMIT - 2, false, "m", 2), body(LIMIT - 2, false, "m", 2));
        refusesAtStartup(path(LIMIT - 1, false, "m", 2));
    }

    @Test
    @DisplayName("the check reads the path's shape, not the action: a too-deep REMOVE path refuses")
    void removeRefuses() {
        String deep = path(LIMIT + 1, false, "x", 0);
        String text = HEAD + "      " + deep + ":\n        classifications: [PII]\n        action: REMOVE\n";
        assertThatThrownBy(() -> ConfiguredJsonSources
                .fromYaml(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))))
                .hasMessageStartingWith("JSON_PATH_TOO_DEEP: ");
    }

    @Test
    @DisplayName("a response nested deeper than its loaded path still refuses TOO_DEEP in core")
    void deeperResponseRefusesInCore() {
        ConfiguredJsonScrubbingEngine engine =
                ConfiguredJsonPathScrubbingTest.engine(yaml(path(LIMIT, false, "x", 0)));
        assertThatThrownBy(() -> ConfiguredJsonPathScrubbingTest.scrub(engine, body(LIMIT + 1, false, "x", 0)))
                .isInstanceOf(PrivacyRefusedException.class);
    }

    // Drift: core, driven without the startup check, accepts the limit and refuses one more.

    private static JsonTreeScrubbingEngine core(String path) {
        Map<String, FieldMetadata> shallow = ConfiguredJsonSources.fromYaml(new ByteArrayInputStream(
                (HEAD + "      x:\n        nonSensitive: \"Enumerated label\"\n")
                        .getBytes(StandardCharsets.UTF_8))).sources().get("shop-api").fields();
        Map<String, FieldMetadata> fields = new LinkedHashMap<>();
        fields.put("$.id", shallow.get("$.id"));
        fields.put(path, shallow.get("x"));
        ConfiguredJsonPaths.Compiled plan = ConfiguredJsonPaths.compile("shop-api", fields, "$.id", Integer.MAX_VALUE);
        try (var in = ConfiguredJsonPathDepthTest.class.getResourceAsStream("/privacy-profiles-default.yaml")) {
            return new JsonTreeScrubbingEngine(new ConfiguredJsonFieldMetadataResolver(plan),
                    new ProfilePrivacyPolicyResolver(PrivacyProfiles.fromYaml(in)),
                    new HmacSyntheticGenerator(KEYS, VOCABULARY), new HmacValueTokenSource(KEYS));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void coreAccepts(String path, String body) {
        ObjectNode tree = (ObjectNode) JSON.readTree(body);
        JsonNode scrubbed = core(path).scrub(tree, CONTEXT).tree();
        assertThat(scrubbed.toString()).contains("1");
    }

    private static void coreRefuses(String path, String body) {
        ObjectNode tree = (ObjectNode) JSON.readTree(body);
        assertThatThrownBy(() -> core(path).scrub(tree, CONTEXT))
                .isInstanceOf(PrivacyRefusedException.class)
                .extracting(e -> ((PrivacyRefusedException) e).code()).isEqualTo("TOO_DEEP");
    }

    @Test
    @DisplayName("drift, objects: core accepts the connector's limit and refuses one object more")
    void driftObjects() {
        coreAccepts(path(LIMIT, false, "x", 0), body(LIMIT, false, "x", 0));
        coreRefuses(path(LIMIT + 1, false, "x", 0), body(LIMIT + 1, false, "x", 0));
    }

    @Test
    @DisplayName("drift, objects in arrays: the same limit, and one trailing array is free")
    void driftArrayObjects() {
        coreAccepts(path(LIMIT, true, "x", 1), body(LIMIT, true, "x", 1));
        coreRefuses(path(LIMIT + 1, true, "x", 0), body(LIMIT + 1, true, "x", 0));
    }

    @Test
    @DisplayName("drift, trailing arrays: core accepts the connector's limit and refuses one array more")
    void driftTrailingArrays() {
        coreAccepts(path(0, false, "m", LIMIT), body(0, false, "m", LIMIT));
        coreRefuses(path(0, false, "m", LIMIT + 1), body(0, false, "m", LIMIT + 1));
    }

    @Test
    @DisplayName("drift, combined: core accepts depth plus arrays at the limit and refuses one more")
    void driftCombined() {
        coreAccepts(path(LIMIT - 2, false, "m", 2), body(LIMIT - 2, false, "m", 2));
        coreRefuses(path(LIMIT - 1, false, "m", 2), body(LIMIT - 1, false, "m", 2));
    }
}
