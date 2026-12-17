package io.github.aindriub.dataprism.connectors.rest;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The startup refusals and token allocation of path-keyed catalogues (task 275). */
class ConfiguredJsonPathKeysTest {

    private static final String REASON = "SENTINEL-REASON-3382";

    private static String yaml(String subject, String fields) {
        return """
                json-sources:
                  shop-api:
                    base-url: https://shop.example.internal
                    path: /shops/{subject}
                    timeout: PT2S
                    model-version: shop-v1
                    subject-json-path: %s
                    fields:
                """.formatted(subject) + fields.indent(6);
    }

    private static final String ID = "$.customer.id:\n  identifier: true\n";

    private static String leaf(String key) {
        return "\"" + key.replace("\\", "\\\\").replace("\"", "\\\"") + "\":\n  nonSensitive: \"" + REASON + "\"\n";
    }

    private static ConfiguredJsonSource load(String yaml) {
        return ConfiguredJsonSources.fromYaml(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)))
                .sources().get("shop-api");
    }

    private static ConfiguredJsonSource loadWith(String... keys) {
        StringBuilder fields = new StringBuilder(ID);
        for (String key : keys) {
            fields.append(leaf(key));
        }
        return load(yaml("$.customer.id", fields.toString()));
    }

    @ParameterizedTest(name = "{0} refuses with {1}")
    @CsvSource(delimiter = '|', value = {
            "$..name           | JSON_PATH_RECURSIVE_DESCENT",
            "$.a[?(@.b)]       | JSON_PATH_FILTER",
            "$.a[0,1]          | JSON_PATH_UNION",
            "$.a[0]            | JSON_PATH_INDEX",
            "$.a[-1]           | JSON_PATH_INDEX",
            "$.a[1:2]          | JSON_PATH_SLICE",
            "$.a.length()      | JSON_PATH_UNSUPPORTED",
            "customer.name     | JSON_PATH_MALFORMED",
            "$.a['unclosed     | JSON_PATH_MALFORMED",
            "$[*].a            | JSON_PATH_NOT_A_FIELD",
            "$                 | JSON_PATH_NOT_A_FIELD",
            "$.rows[*][*].name | JSON_PATH_OBJECT_IN_NESTED_ARRAY"})
    @DisplayName("each refused path form has its own code, naming the source and the key, never a value")
    void refusedForms(String key, String code) {
        assertThatThrownBy(() -> loadWith(key.strip()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith(code + ": json source shop-api ")
                .hasMessageContaining("'" + key.strip().replace("\\", "\\\\") + "'")
                .hasMessageNotContaining(REASON);
    }

    @Test
    @DisplayName("a null key refuses with its own code before it is parsed, and a YAML ~ key is a coded refusal")
    void nullKey() {
        assertThatThrownBy(() -> ConfiguredJsonPaths.parse("shop-api", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_NULL_KEY: json source shop-api ");
        // The YAML reader hands keys over as text, so ~ reaches the parser as the text "~".
        String yaml = yaml("$.customer.id", ID + "~:\n  nonSensitive: \"" + REASON + "\"\n");
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_MALFORMED: json source shop-api ")
                .hasMessageNotContaining(REASON);
    }

    @Test
    @DisplayName("two keys that are one path after normalisation refuse, naming both configured keys")
    void duplicateAfterNormalisation() {
        assertThatThrownBy(() -> loadWith("status", "$.status"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_DUPLICATE: json source shop-api ")
                .hasMessageContaining("'$.status' and 'status'")
                .hasMessageNotContaining(REASON);
        assertThatThrownBy(() -> loadWith("$['status']", "$.status"))
                .hasMessageStartingWith("JSON_PATH_DUPLICATE:")
                .hasMessageContaining("'$.status'").hasMessageContaining("'$['status']'");
    }

    @Test
    @DisplayName("a path through a declared leaf refuses, naming both keys")
    void leafCrossing() {
        assertThatThrownBy(() -> loadWith("$.address", "$.address.city"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_LEAF_CROSSED: json source shop-api ")
                .hasMessageContaining("'$.address'").hasMessageContaining("'$.address.city'")
                .hasMessageNotContaining(REASON);
    }

    @Test
    @DisplayName("scalars and objects declared at one array position refuse, since one position holds one")
    void mixedArrayShape() {
        assertThatThrownBy(() -> loadWith("$.rows[*]", "$.rows[*].name"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_LEAF_CROSSED:");
        assertThatThrownBy(() -> loadWith("$.rows.name", "$.rows[*]"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_MIXED_ARRAY_SHAPE: json source shop-api field key 'rows'");
        assertThatThrownBy(() -> loadWith("$.rows[*].name", "$.rows[*][*]"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_MIXED_ARRAY_SHAPE:");
    }

    @Test
    @DisplayName("arrays of arrays of scalars stay supported")
    void arraysOfArraysOfScalarsAccepted() {
        assertThat(loadWith("$.grid[*][*]", "$.m[*][*][*]").fields()).hasSize(3);
    }

    @Test
    @DisplayName("a configured key may not use the key reserved for the hoisted subject")
    void reservedKeyCannotBeDeclared() {
        assertThatThrownBy(() -> loadWith("$['" + ConfiguredJsonPaths.HOIST_KEY + "']"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_RESERVED_KEY: json source shop-api ");
    }

    @Test
    @DisplayName("subject-json-path accepts a nested path")
    void subjectAcceptsAPath() {
        assertThat(loadWith("status").subjectField()).isEqualTo("$.customer.id");
    }

    @Test
    @DisplayName("subject-json-path refuses [*], an undeclared path and a non-identifier, each coded")
    void subjectRefusals() {
        String fields = ID + leaf("$.orders[*].sku");
        assertThatThrownBy(() -> load(yaml("$.orders[*].sku", fields)))
                .hasMessageStartingWith("JSON_SOURCE_SUBJECT_INVALID: json source shop-api ")
                .hasMessageContaining("[*]");
        assertThatThrownBy(() -> load(yaml("$.nowhere.id", fields)))
                .hasMessageStartingWith("JSON_SOURCE_SUBJECT_INVALID: json source shop-api ");
        assertThatThrownBy(() -> load(yaml("$.customer.id", ID + "$.orders[*].sku:\n  identifier: true\n")))
                .hasMessageStartingWith("JSON_SOURCE_SUBJECT_INVALID: json source shop-api ");
        assertThatThrownBy(() -> load(yaml("$.status", fields + leaf("$.status"))))
                .hasMessageStartingWith("JSON_SOURCE_SUBJECT_INVALID: json source shop-api ")
                .hasMessageContaining("identifier: true");
        assertThatThrownBy(() -> load(yaml("$..id", fields)))
                .hasMessageStartingWith("JSON_PATH_RECURSIVE_DESCENT: json source shop-api subject-json-path '$..id'");
    }

    @Test
    @DisplayName("a missing timeout is a coded refusal")
    void missingTimeoutIsCoded() {
        assertThatThrownBy(() -> load(yaml("$.customer.id", ID).replace("    timeout: PT2S\n", "")))
                .hasMessageStartingWith("JSON_SOURCE_TIMEOUT_INVALID: json source shop-api has no timeout");
    }

    private static String objectPositions(int n) {
        StringBuilder out = new StringBuilder(ID);
        IntStream.range(0, n).forEach(i -> out.append(leaf("$.o" + i + ".x")));
        return out.toString();
    }

    @Test
    @DisplayName("a source may declare 64 object positions and refuses 65, naming the source, the count and the bound")
    void objectPositionBound() {
        // $.customer is one position, so 63 more reach the bound exactly.
        assertThat(load(yaml("$.customer.id", objectPositions(63))).fields()).hasSize(64);
        assertThatThrownBy(() -> load(yaml("$.customer.id", objectPositions(64))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("JSON_PATH_TOO_MANY_OBJECTS: json source shop-api ")
                .hasMessageContaining("declares 65 distinct object positions")
                .hasMessageContaining("bound of 64");
        assertThatThrownBy(() -> load(yaml("$.customer.id", objectPositions(69))))
                .hasMessageContaining("declares 70 distinct object positions");
    }

    /** The marker class of each root container, in name order, for one key order. */
    private static List<String> tokenNames(List<String> keys) {
        StringBuilder fields = new StringBuilder(ID);
        keys.forEach(k -> fields.append(leaf(k)));
        var plan = new ConfiguredJsonFieldMetadataResolver(load(yaml("$.customer.id", fields.toString()))).compiled();
        List<String> names = new ArrayList<>();
        for (var member : plan.root().members()) {
            if (member instanceof ConfiguredJsonPaths.Container c) {
                names.add(member.name() + "=" + (c.object() == null ? "-" : c.object().token().getName())
                        + "/" + (c.element() == null ? "-" : c.element().token().getName()));
            }
        }
        return names;
    }

    @Test
    @DisplayName("marker classes follow canonical path order, not the order the YAML lists the keys in")
    void ordinalsDoNotDependOnYamlOrder() {
        List<String> keys = List.of("$.zeta.a", "$.alpha[*].b", "$.alpha.c", "$.mid.d.e", "$.mid.f");
        List<String> forward = tokenNames(keys);
        assertThat(tokenNames(keys.reversed())).isEqualTo(forward);
        assertThat(tokenNames(List.of(keys.get(2), keys.get(4), keys.get(0), keys.get(3), keys.get(1))))
                .isEqualTo(forward);
        // alpha has an object side and an element side, each its own marker class; names are stable text.
        assertThat(forward.stream().filter(n -> n.startsWith("alpha=")).findFirst().orElseThrow())
                .matches("alpha=.*Slot\\d+/.*Slot\\d+")
                .doesNotContain("0x");
        assertThat(forward).allMatch(n -> !n.contains("@") && !n.contains("/-/"));
    }
}
