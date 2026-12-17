package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The retired nested-catalogue fixtures, rewritten in path form, scrub every recorded response to the
 * byte-identical output the old grammar produced, pseudonyms included (task 275, OD-275-1 (a)).
 *
 * <p>{@code golden/legacy-outputs.json} was recorded by running {@code legacy/*.yaml} (the old grammar) and
 * the same {@code *.bodies.json} through the engine at the commit before this task, under the DEFAULT and
 * STRICT profiles, with the key and context used here.
 */
class ConfiguredJsonPathGoldenTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Vocabulary VOCABULARY = VocabularyRegistry.withBuiltIns().resolve("und");
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("task-275-golden-key-not-for-any-real-data-32bytes-x");

    private static InputStream resource(String name) {
        return ConfiguredJsonPathGoldenTest.class.getResourceAsStream("/jsonpath-sources/" + name);
    }

    @Test
    @DisplayName("path-form fixtures scrub every recorded response byte-identically to the old grammar")
    void pathFormMatchesTheRecordedOldOutput() throws IOException {
        JsonNode golden = JSON.readTree(resource("golden/legacy-outputs.json"));
        ProfilePrivacyPolicyResolver policy;
        try (InputStream in = getClass().getResourceAsStream("/privacy-profiles-default.yaml")) {
            policy = new ProfilePrivacyPolicyResolver(PrivacyProfiles.fromYaml(in));
        }
        int compared = 0;
        for (String name : new String[] {"customer-address", "parcels"}) {
            ConfiguredJsonSource source;
            try (InputStream in = resource(name + ".yaml")) {
                source = ConfiguredJsonSources.fromYaml(in).sources().values().iterator().next();
            }
            var engine = new ConfiguredJsonScrubbingEngine((o, c) -> {
                throw new AssertionError("java-first delegate must not be reached");
            }, Map.of(source.transport().name(), source), policy, new HmacSyntheticGenerator(KEYS, VOCABULARY),
                    new HmacValueTokenSource(KEYS));
            JsonNode bodies = JSON.readTree(resource(name + ".bodies.json"));
            for (String profile : new String[] {"DEFAULT", "STRICT"}) {
                PrivacyContext context = new PrivacyContext("SCOPE-1", PrivacyScopeType.INVESTIGATION, profile,
                        "investigation", Instant.parse("2030-01-01T00:00:00Z"),
                        PseudonymisationVersion.HMAC_SHA256_V1.withKey("v1").withVocabulary(VOCABULARY.id()));
                for (var body : bodies.properties()) {
                    String id = name + "/" + body.getKey() + "/" + profile;
                    JsonNode expected = golden.get(id);
                    assertThat(expected).as(id).isNotNull();
                    Map<String, Object> actual = new TreeMap<>();
                    try {
                        ScrubResult result = engine.scrub(new ConfiguredJsonPayload(source.transport().name(),
                                (ObjectNode) body.getValue()), context);
                        actual.put("tree", result.tree());
                        Map<String, String> dispositions = new TreeMap<>();
                        result.dispositions().forEach((k, v) -> dispositions.put(k, v.name()));
                        actual.put("dispositions", dispositions);
                    } catch (PrivacyRefusedException e) {
                        actual.put("refused", e.code());
                    }
                    assertThat(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(actual))
                            .as(id).isEqualTo(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(expected));
                    compared++;
                }
            }
        }
        assertThat(compared).isEqualTo(golden.size());
    }

    @Test
    @DisplayName("each old-grammar fixture refuses at startup with the retirement code")
    void legacyFixturesAreRetired() throws IOException {
        for (String name : new String[] {"customer-address", "parcels"}) {
            try (InputStream in = resource("legacy/" + name + ".yaml")) {
                assertThatThrownBy(() -> ConfiguredJsonSources.fromYaml(in))
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageStartingWith("JSON_SOURCE_NESTED_CATALOGUE_RETIRED: json source ");
            }
        }
    }
}
