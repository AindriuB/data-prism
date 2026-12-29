package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.policy.EffectivePrivacyPolicy;
import io.github.aindriub.dataprism.core.policy.PrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.policy.PrivacyProfiles;
import io.github.aindriub.dataprism.core.policy.ProfilePrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.pseudonymisation.HmacSyntheticGenerator;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.Vocabulary;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.VocabularyRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the configured engine says is sensitive in a response: what its catalogue classifies, and every value at
 * a position whose shape differs from the declared one. All values are invented.
 */
class ConfiguredJsonProhibitedValuesTest {

    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("prohibited-values-test-key-not-for-any-real-data-32b");
    private static final Vocabulary VOCABULARY = VocabularyRegistry.withBuiltIns().resolve("und");

    private static final String YAML = """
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
                  $.secret:
                    classifications: [PII]
                    action: REDACT
                  $.plain:
                    nonSensitive: "Enumerated label"
                  $.dropped:
                    nonSensitive: "Enumerated label"
                  $.holder.alias:
                    classifications: [PII]
                    action: REDACT
                  $.holder.kind:
                    nonSensitive: "Enumerated label"
                  $.tags[*]:
                    nonSensitive: "Enumerated label"
                  $.matrix[*][*]:
                    nonSensitive: "Enumerated label"
                  $.orders[*].sku:
                    nonSensitive: "Catalogue code"
              nested-api:
                base-url: https://shop.example.internal
                path: /nested/{subject}
                timeout: PT2S
                model-version: nested-v1
                subject-json-path: $.customer.id
                fields:
                  $.customer.id:
                    identifier: true
                  $.customer.tier:
                    nonSensitive: "Enumerated label"
            """;

    private static ProfilePrivacyPolicyResolver defaultPolicy() {
        try (var in = ConfiguredJsonProhibitedValuesTest.class.getResourceAsStream("/privacy-profiles-default.yaml")) {
            return new ProfilePrivacyPolicyResolver(PrivacyProfiles.fromYaml(in));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, ConfiguredJsonSource> sources() {
        return ConfiguredJsonSources.fromYaml(new ByteArrayInputStream(YAML.getBytes(StandardCharsets.UTF_8)))
                .sources();
    }

    private static ConfiguredJsonScrubbingEngine engine(ScrubbingEngine javaFirst, PrivacyPolicyResolver policy) {
        return new ConfiguredJsonScrubbingEngine(javaFirst, sources(), policy,
                new HmacSyntheticGenerator(KEYS, VOCABULARY), new HmacValueTokenSource(KEYS));
    }

    private static ConfiguredJsonScrubbingEngine engine() {
        return engine((o, c) -> {
            throw new AssertionError("java-first delegate must not be reached");
        }, defaultPolicy());
    }

    private static ObjectNode json(String text) {
        return (ObjectNode) JsonMapper.builder().build().readTree(text);
    }

    private static Set<String> values(String body) {
        return values(engine(), "shop-api", body);
    }

    private static Set<String> values(ConfiguredJsonScrubbingEngine engine, String source, String body) {
        return engine.prohibitedValues(source, new ConfiguredJsonPayload(source, json(body))).orElseThrow();
    }

    @Test
    @DisplayName("what the catalogue classifies is held, in the forms of its number, and a declared label is not")
    void theCataloguesValues() {
        assertThat(values("{\"id\":\"C-1\",\"secret\":1200.50,\"plain\":\"label\",\"holder\":"
                + "{\"alias\":\"al-9\",\"kind\":\"k\"},\"tags\":[\"t\"],\"matrix\":[[1]],\"orders\":[{\"sku\":\"S\"}]}"))
                .contains("C-1", "1200.5", "al-9").doesNotContain("label", "k", "t", "1", "S");
    }

    @Test
    @DisplayName("an object where a scalar is declared is held")
    void anObjectWhereAScalarIsDeclared() {
        assertThat(values("{\"id\":\"C-1\",\"plain\":{\"x\":\"v-x\",\"deep\":{\"y\":7}}}"))
                .containsExactlyInAnyOrder("C-1", "v-x", "7");
    }

    @Test
    @DisplayName("an array of objects where a scalar is declared is held whole")
    void anArrayOfObjectsWhereAScalarIsDeclared() {
        assertThat(values("{\"id\":\"C-1\",\"plain\":[{\"x\":\"v-x\"},\"v-s\"]}"))
                .containsExactlyInAnyOrder("C-1", "v-x", "v-s");
    }

    @Test
    @DisplayName("a scalar where an object is declared is held")
    void aScalarWhereAnObjectIsDeclared() {
        assertThat(values("{\"id\":\"C-1\",\"holder\":\"v-h\",\"orders\":\"v-o\"}"))
                .containsExactlyInAnyOrder("C-1", "v-h", "v-o");
    }

    @Test
    @DisplayName("an object where only [*] is declared is held")
    void anObjectWhereOnlyElementsAreDeclared() {
        assertThat(values("{\"id\":\"C-1\",\"tags\":{\"a\":\"v-t\"},\"orders\":{\"sku\":\"v-o\"}}"))
                .containsExactlyInAnyOrder("C-1", "v-t", "v-o");
    }

    @Test
    @DisplayName("an array where only an object's keys are declared is held, undeclared keys in it too")
    void anArrayWhereOnlyKeysAreDeclared() {
        assertThat(values("{\"id\":\"C-1\",\"holder\":[{\"alias\":\"al\",\"extra\":\"v-e\"},\"v-s\"]}"))
                .containsExactlyInAnyOrder("C-1", "al", "v-e", "v-s");
    }

    @Test
    @DisplayName("an object in an array of arrays is held")
    void anObjectInAnArrayOfArrays() {
        assertThat(values("{\"id\":\"C-1\",\"matrix\":[[{\"a\":\"v-m\"}]],\"orders\":[[{\"sku\":\"v-o\"}]]}"))
                .containsExactlyInAnyOrder("C-1", "v-m", "v-o");
    }

    @Test
    @DisplayName("a root field that the profile removes is walked like any other: an object in it is held")
    void aRemovedRootFieldThatHoldsAnObject() {
        PrivacyPolicyResolver bundled = defaultPolicy();
        PrivacyPolicyResolver removing = (field, context) -> "dropped".equals(field.fieldName())
                ? new EffectivePrivacyPolicy(PrivacyAction.REMOVE, field.namespace(), true, "DEFAULT",
                EffectivePrivacyPolicy.Decided.PROFILE_RULE)
                : bundled.resolve(field, context);
        ConfiguredJsonScrubbingEngine engine = engine((o, c) -> null, removing);
        String body = "{\"id\":\"C-1\",\"dropped\":{\"x\":\"v-d\"}}";
        PrivacyContext context = new PrivacyContext("SCOPE-1", PrivacyScopeType.INVESTIGATION, "DEFAULT",
                "investigation", Instant.parse("2030-01-01T00:00:00Z"),
                PseudonymisationVersion.HMAC_SHA256_V1.withKey("v1").withVocabulary(VOCABULARY.id()));

        // The scrub drops the field and accepts the response, so only the set keeps the value in.
        assertThat(engine.scrub(new ConfiguredJsonPayload("shop-api", json(body)), context).tree().has("dropped"))
                .isFalse();
        assertThat(values(engine, "shop-api", body)).containsExactlyInAnyOrder("C-1", "v-d");
    }

    @Test
    @DisplayName("a nested subject is held, and its declared neighbour is not")
    void aNestedSubject() {
        assertThat(values(engine(), "nested-api", "{\"customer\":{\"id\":\"C-9\",\"tier\":\"gold\"}}"))
                .containsExactly("C-9");
    }

    @Test
    @DisplayName("with no catalogue for the payload's name, every scalar of the body is held")
    void noCatalogue() {
        assertThat(values(engine(), "ghost-api",
                "{\"id\":\"C-1\",\"a\":{\"b\":[\"v-a\",5,true,null]},\"c\":null}"))
                .containsExactlyInAnyOrder("C-1", "v-a", "5", "true");
    }

    @Test
    @DisplayName("the catalogue is the one the payload names, also when the adapter has another name")
    void anAdapterWithAnotherName() {
        ConfiguredJsonPayload payload =
                new ConfiguredJsonPayload("shop-api", json("{\"id\":\"C-1\",\"plain\":\"label\"}"));

        assertThat(engine().prohibitedValues("mismatch-api", payload)).contains(Set.of("C-1"));
    }

    @Test
    @DisplayName("a null is never held")
    void aNullIsNeverHeld() {
        assertThat(values("{\"id\":\"C-1\",\"secret\":null,\"holder\":null,\"tags\":[null],\"plain\":{\"x\":null},"
                + "\"matrix\":[[null]]}"))
                .containsExactly("C-1");
    }

    @Test
    @DisplayName("an undeclared key is not held at the root or below a declared object, and is held below a "
            + "position whose shape changed")
    void undeclaredKeys() {
        assertThat(values("{\"id\":\"C-1\",\"stray\":\"v-root\",\"nest\":{\"a\":\"v-nest\"},\"holder\":"
                + "{\"other\":\"v-under\",\"deeper\":{\"b\":\"v-deep\"}},\"orders\":[{\"extra\":\"v-item\"}]}"))
                .containsExactly("C-1");
        assertThat(values("{\"id\":\"C-1\",\"plain\":{\"stray\":\"v-changed\"}}"))
                .containsExactlyInAnyOrder("C-1", "v-changed");
        // The walk goes on past an undeclared key.
        assertThat(values("{\"id\":\"C-1\",\"stray\":\"v-root\",\"holder\":[{\"extra\":\"v-after\"}]}"))
                .containsExactlyInAnyOrder("C-1", "v-after");
    }

    @Test
    @DisplayName("a record that is not a configured payload is the delegate's to answer for, under the same name")
    void anyOtherRecordGoesToTheDelegate() {
        List<String> asked = new ArrayList<>();
        ScrubbingEngine delegate = new ScrubbingEngine() {
            @Override
            public ScrubResult scrub(Object source, PrivacyContext context) {
                throw new AssertionError("not scrubbed here");
            }

            @Override
            public Optional<Set<String>> prohibitedValues(String sourceName, Object record) {
                asked.add(sourceName + " " + record);
                return Optional.of(Set.of("from-delegate"));
            }
        };

        assertThat(engine(delegate, defaultPolicy()).prohibitedValues("java-api", "a record"))
                .contains(Set.of("from-delegate"));
        assertThat(asked).containsExactly("java-api a record");
        assertThat(engine((o, c) -> null, defaultPolicy()).prohibitedValues("java-api", "a record")).isEmpty();
    }

    private static void refused(ObjectNode body, String source, String code) {
        assertThatThrownBy(() -> engine().prohibitedValues(source, new ConfiguredJsonPayload(source, body)))
                .isInstanceOfSatisfying(PrivacyRefusedException.class, e -> {
                    assertThat(e.code()).isEqualTo(code);
                    assertThat(e.path()).isEqualTo("$");
                    assertThat(e.getMessage()).doesNotContain("v-cap", source);
                });
    }

    @Test
    @DisplayName("a response over the node cap has no complete set: it is refused, with or without a catalogue")
    void overTheNodeCap() {
        ObjectNode body = json("{\"id\":\"v-cap\"}");
        ArrayNode tags = body.putArray("tags");
        for (int i = 0; i < 1_000_000; i++) {
            tags.add(1);
        }

        refused(body, "shop-api", "SOURCE_TREE_TOO_LARGE");
        refused(body, "ghost-api", "SOURCE_TREE_TOO_LARGE");
    }

    @Test
    @DisplayName("a response over the unit cap is refused")
    void overTheUnitCap() {
        ObjectNode body = json("{\"id\":\"v-cap\"}");
        body.put("plain", "x".repeat(67_108_865));

        refused(body, "shop-api", "SOURCE_TREE_TOO_LARGE");
    }

    @Test
    @DisplayName("a response over the depth cap is refused")
    void overTheDepthCap() {
        ObjectNode body = json("{\"id\":\"v-cap\"}");
        ArrayNode at = body.putArray("tags");
        for (int i = 0; i < 70; i++) {
            at = at.addArray();
        }
        at.add("v-cap");

        refused(body, "shop-api", "TOO_DEEP");
    }
}
