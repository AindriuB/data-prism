package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.core.model.FieldProtection;
import io.github.aindriub.dataprism.core.model.FieldProtection.Protection;
import io.github.aindriub.dataprism.core.model.ModelDescription;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.VocabularyRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Every path a scrubbed path-keyed response contains is described with the protection it was scrubbed under. */
class ConfiguredJsonPathDescribeTest {

    private static PrivacyContext context(String profile) {
        return new PrivacyContext("SCOPE-1", PrivacyScopeType.INVESTIGATION, profile, "investigation",
                Instant.parse("2030-01-01T00:00:00Z"), PseudonymisationVersion.HMAC_SHA256_V1.withKey("v1")
                        .withVocabulary(VocabularyRegistry.withBuiltIns().resolve("und").id()));
    }

    private static void leaves(JsonNode node, String path, List<String> into) {
        if (node.isObject()) {
            node.properties().forEach(e -> leaves(e.getValue(), path.isEmpty() ? e.getKey() : path + "." + e.getKey(),
                    into));
        } else if (node.isArray()) {
            node.forEach(element -> leaves(element, path + "[]", into));
        } else {
            into.add(path);
        }
    }

    private static String path(String pointer) {
        StringBuilder out = new StringBuilder();
        for (String segment : pointer.substring(1).split("/")) {
            if (segment.equals("*")) {
                out.append("[]");
            } else {
                out.append(out.isEmpty() ? "" : ".").append(segment);
            }
        }
        return out.toString();
    }

    private static Protection protection(PrivacyAction action) {
        return switch (action) {
            case PASS_THROUGH -> Protection.VERBATIM;
            case SYNTHESIZE -> Protection.SYNTHETIC;
            case TOKENIZE, HASH -> Protection.TOKEN;
            case REDACT -> Protection.MARKER;
            case GENERALIZE -> Protection.BUCKET;
            case REMOVE -> Protection.ABSENT;
        };
    }

    @Test
    @DisplayName("a nested subject, an array of objects and an array of arrays are described as scrubbed, under both profiles")
    void conforms() {
        var engine = ConfiguredJsonPathScrubbingTest.engine(ConfiguredJsonPathScrubbingTest.HEAD
                + ConfiguredJsonPathScrubbingTest.FIELDS);
        for (String profile : new String[] {"DEFAULT", "STRICT"}) {
            PrivacyContext context = context(profile);
            ScrubResult scrubbed = engine.scrub(new ConfiguredJsonPayload("shop-api",
                    (tools.jackson.databind.node.ObjectNode) tools.jackson.databind.json.JsonMapper.builder().build()
                            .readTree(ConfiguredJsonPathScrubbingTest.BODY)), context);
            ModelDescription description = engine.describe("shop-api", context, true).orElseThrow();
            Map<String, FieldProtection> byPath = new HashMap<>();
            description.fields().forEach(f -> byPath.put(f.path(), f));
            Map<String, PrivacyAction> actions = new HashMap<>();
            scrubbed.dispositions().forEach((pointer, action) -> actions.put(path(pointer), action));

            List<String> emitted = new ArrayList<>();
            leaves(scrubbed.tree(), "", emitted);
            assertThat(emitted).contains("customer.contact.email", "orders[].sku", "grid[][]", "tags[]", "account.holder");
            for (String leaf : emitted) {
                assertThat(byPath).as("path %s under %s", leaf, profile).containsKey(leaf);
                PrivacyAction action = actions.get(leaf.replaceAll("(\\[\\])+$", ""));
                assertThat(byPath.get(leaf).protection()).as("protection of %s under %s", leaf, profile)
                        .isEqualTo(protection(action));
            }
            // A removed root leaf is not described, and the hoisted subject key is never described.
            assertThat(byPath).doesNotContainKey("audit");
            assertThat(byPath.keySet()).noneMatch(p -> p.contains(ConfiguredJsonPaths.HOIST_KEY));
        }
    }

    @Test
    @DisplayName("the nested subject's chainable path is described with its key namespace only while links are enabled")
    void chainableNestedSubject() {
        String yaml = ConfiguredJsonPathScrubbingTest.HEAD + ConfiguredJsonPathScrubbingTest.FIELDS
                .replace("identifier: true\n", "identifier: true\n        chainable: true\n        keyNamespace: shop-ref\n");
        var engine = ConfiguredJsonPathScrubbingTest.engine(yaml);
        ModelDescription linked = engine.describe("shop-api", context("DEFAULT"), true).orElseThrow();
        assertThat(linked.fields()).filteredOn(f -> f.keyNamespace() != null)
                .containsExactly(new FieldProtection("customer.id", Protection.ABSENT, null, "shop-ref"));
        assertThat(engine.describe("shop-api", context("DEFAULT"), false).orElseThrow().fields())
                .noneMatch(f -> f.keyNamespace() != null);
    }
}
