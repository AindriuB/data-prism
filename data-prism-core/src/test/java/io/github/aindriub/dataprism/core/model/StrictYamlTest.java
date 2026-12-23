package io.github.aindriub.dataprism.core.model;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.policy.GeneralizationRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayInputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StrictYamlTest {

    @Test
    @DisplayName("case and surrounding whitespace are tolerated")
    void toleratesCaseAndWhitespace() {
        assertThat(StrictYaml.enumValue(PrivacyAction.class, " redact ", "x.y"))
                .isEqualTo(PrivacyAction.REDACT);
    }

    @Test
    @DisplayName("an unknown enum constant names the enum, the value and the offending key")
    void unknownConstantFails() {
        assertThatThrownBy(() -> StrictYaml.enumValue(DataClassification.class, "PIII", "Some.Type.field"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DataClassification")
                .hasMessageContaining("PIII")
                .hasMessageContaining("Some.Type.field");
    }

    @Test
    @DisplayName("an unknown namespace fails the same way")
    void unknownNamespaceFails() {
        assertThatThrownBy(() -> StrictYaml.enumValue(PrivacyNamespace.class, "NOWHERE", "P.generalization.NOWHERE"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PrivacyNamespace")
                .hasMessageContaining("NOWHERE");
    }

    @Test
    @DisplayName("an unknown precision fails the same way")
    void unknownPrecisionFails() {
        assertThatThrownBy(() ->
                StrictYaml.enumValue(GeneralizationRule.Precision.class, "DECADE", "P.generalization.X.precision"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Precision")
                .hasMessageContaining("DECADE");
    }

    @Test
    @DisplayName("a null raw value is not silently accepted: it fails like any other unresolvable value")
    void nullRawValueFails() {
        // Both callers guard every call site with `== null` before reaching this
        // helper, so it was never actually invoked with null before this
        // extraction. What is preserved here is that guard's effect: a null
        // still cannot resolve to an enum constant, and still fails loudly
        // naming the offending key, rather than being accepted as a default.
        assertThatThrownBy(() -> StrictYaml.enumValue(PrivacyAction.class, null, "x.y"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PrivacyAction")
                .hasMessageContaining("x.y");
    }

    private static Map<String, Object> read(String yaml) {
        return StrictYaml.readMapping(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)), "test doc");
    }

    @Test
    @DisplayName("a document reads as nested maps, lists and typed scalars in file order")
    void readsATypedTree() {
        Map<String, Object> root = read("a: 1\nb: [x, true, 2.5]\nc:\n  d: ~\n  e:\n");

        assertThat(root).containsExactly(
                Map.entry("a", 1), Map.entry("b", List.of("x", true, 2.5)),
                Map.entry("c", root.get("c")));
        @SuppressWarnings("unchecked")
        Map<String, Object> c = (Map<String, Object>) root.get("c");
        assertThat(c).containsEntry("d", "~").containsEntry("e", null);
    }

    @Test
    @DisplayName("an empty document reads as null")
    void emptyDocumentIsNull() {
        assertThat(read("")).isNull();
        assertThat(read("# nothing\n")).isNull();
    }

    @Test
    @DisplayName("a duplicate key is DUPLICATE_CONFIG_KEY at the top level, in a nested map, in a list item and in a flow map")
    void duplicateKeyAtAnyDepth() {
        assertThatThrownBy(() -> read("a: 1\na: 2\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("DUPLICATE_CONFIG_KEY: test doc has a duplicate key 'a'");
        assertThatThrownBy(() -> read("x:\n  y:\n    k: 1\n    k: 2\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("DUPLICATE_CONFIG_KEY: test doc has a duplicate key 'k' in x.y");
        assertThatThrownBy(() -> read("x:\n  - k: 1\n    k: 2\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("DUPLICATE_CONFIG_KEY: test doc has a duplicate key 'k' in x[0]");
        assertThatThrownBy(() -> read("x: {k: 1, k: 2}\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("DUPLICATE_CONFIG_KEY: test doc has a duplicate key 'k' in x");
    }

    @Test
    @DisplayName("the same key in two different maps is not a duplicate")
    void sameKeyInDifferentMapsIsFine() {
        assertThat(read("a:\n  k: 1\nb:\n  k: 2\n")).containsKeys("a", "b");
    }

    @Test
    @DisplayName("a second document, or a bare trailing --- , is TRAILING_CONFIG_CONTENT; a ... end marker is not")
    void trailingContent() {
        assertThatThrownBy(() -> read("a: 1\n---\nb: 2\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("TRAILING_CONFIG_CONTENT: test doc ");
        assertThatThrownBy(() -> read("a: 1\n---\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("TRAILING_CONFIG_CONTENT: test doc ");
        assertThatThrownBy(() -> read("a: 1\n---\n: : :\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("TRAILING_CONFIG_CONTENT: test doc ");
        assertThat(read("a: 1\n...\n")).containsKey("a");
    }

    @Test
    @DisplayName("text that is not YAML, or whose root is not a mapping, is 'could not be read'")
    void unreadableDocument() {
        assertThatThrownBy(() -> read("- 1\n")).isInstanceOf(UncheckedIOException.class)
                .hasMessage("test doc could not be read");
        assertThatThrownBy(() -> read("a: [1\n")).isInstanceOf(UncheckedIOException.class)
                .hasMessage("test doc could not be read");
    }

    @Test
    @DisplayName("an unknown key is UNKNOWN_CONFIG_KEY, with the key cut to 64 characters and control characters replaced")
    void unknownKeyIsNamedSafely() {
        assertThatThrownBy(() -> StrictYaml.requireOnlyKeys(Set.of("ok", "x"), Set.of("ok"), "thing"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("UNKNOWN_CONFIG_KEY: thing has an unknown key 'x'");
        assertThatThrownBy(() -> StrictYaml.requireOnlyKeys(Set.of("a".repeat(80)), Set.of(), "thing"))
                .hasMessage("UNKNOWN_CONFIG_KEY: thing has an unknown key '" + "a".repeat(64) + "'");
        assertThatThrownBy(() -> StrictYaml.requireOnlyKeys(Set.of("a\nb"), Set.of(), "thing"))
                .hasMessage("UNKNOWN_CONFIG_KEY: thing has an unknown key 'a?b'");
        StrictYaml.requireOnlyKeys(Set.of("ok"), Set.of("ok", "also"), "thing");
    }

    @Test
    @DisplayName("a string field refuses a boolean, a number and an empty value without echoing it")
    void textRefusesNonStrings() {
        for (Object raw : new Object[] {true, 12345, 1.5, null}) {
            assertThatThrownBy(() -> StrictYaml.text(raw, "doc a.b"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("NON_STRING_CONFIG_SCALAR: doc a.b must be a quoted string");
        }
        assertThat(StrictYaml.text("010", "doc a.b")).isEqualTo("010");
    }

    @Test
    @DisplayName("a boolean field accepts only true and false")
    void booleanOnlyTrueOrFalse() {
        assertThat(StrictYaml.optionalBoolean(Map.of("k", true), "k", "doc")).isTrue();
        assertThat(StrictYaml.optionalBoolean(Map.of("k", "false"), "k", "doc")).isFalse();
        assertThat(StrictYaml.optionalBoolean(Map.of(), "k", "doc")).isNull();
        for (Object raw : new Object[] {"yes", "no", "on", "off", "True", "FALSE", 1, 0, ""}) {
            assertThatThrownBy(() -> StrictYaml.optionalBoolean(Map.of("k", raw), "k", "doc"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("INVALID_CONFIG_BOOLEAN: doc.k must be exactly true or false");
        }
        assertThatThrownBy(() -> StrictYaml.optionalBoolean(java.util.Collections.singletonMap("k", null), "k", "doc"))
                .hasMessageStartingWith("INVALID_CONFIG_BOOLEAN: ");
    }

    @Test
    @DisplayName("a number written with a leading zero is LEADING_ZERO_CONFIG_NUMBER; 0, 0.5 and -0.5 are fine")
    void leadingZeroNumbers() {
        for (String raw : new String[] {"010", "0777", "00", "-01", "+07", "00.5"}) {
            assertThatThrownBy(() -> StrictYaml.decimal(raw, "doc bounds[1]"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("LEADING_ZERO_CONFIG_NUMBER: doc bounds[1] must not be written with a leading zero");
            assertThatThrownBy(() -> StrictYaml.integer(raw, "doc version"))
                    .hasMessageStartingWith("LEADING_ZERO_CONFIG_NUMBER: ");
        }
        assertThat(StrictYaml.decimal(0, "doc")).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(StrictYaml.decimal(0.5, "doc")).isEqualByComparingTo("0.5");
        assertThat(StrictYaml.decimal("-0.5", "doc")).isEqualByComparingTo("-0.5");
        assertThat(StrictYaml.integer(7, "doc")).isEqualTo(7);
        assertThat(StrictYaml.integer("7", "doc")).isEqualTo(7);
    }

    @Test
    @DisplayName("an enum written as a boolean or number is NON_STRING_CONFIG_SCALAR; an explicit empty value is too")
    void enumRefusesNonStrings() {
        assertThatThrownBy(() -> StrictYaml.enumValue(PrivacyAction.class, true, "x.y"))
                .hasMessage("NON_STRING_CONFIG_SCALAR: x.y must be a quoted string");
        assertThatThrownBy(() -> StrictYaml.optionalEnum(PrivacyAction.class,
                java.util.Collections.singletonMap("action", null), "action", "x.y.action"))
                .hasMessage("NON_STRING_CONFIG_SCALAR: x.y.action must be a quoted string");
        assertThat(StrictYaml.optionalEnum(PrivacyAction.class, Map.of(), "action", "x.y.action")).isNull();
    }

    @Test
    @DisplayName("an alias is UNSUPPORTED_CONFIG_YAML, not the text of its anchor")
    void aliasRefused() {
        assertThatThrownBy(() -> read("b: *r\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("UNSUPPORTED_CONFIG_YAML: test doc uses an alias at b; only plain YAML is accepted");
    }

    @Test
    @DisplayName("an anchor on a mapping or a list is UNSUPPORTED_CONFIG_YAML")
    void anchorRefused() {
        assertThatThrownBy(() -> read("a: &r\n  k: 1\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("UNSUPPORTED_CONFIG_YAML: test doc uses an anchor at a; only plain YAML is accepted");
        assertThatThrownBy(() -> read("a: &l [1]\n")).hasMessageStartingWith("UNSUPPORTED_CONFIG_YAML: ");
    }

    @Test
    @DisplayName("an explicit tag, custom or standard, is UNSUPPORTED_CONFIG_YAML")
    void tagRefused() {
        assertThatThrownBy(() -> read("a: !custom x\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("UNSUPPORTED_CONFIG_YAML: test doc uses an explicit tag at a; only plain YAML is accepted");
        assertThatThrownBy(() -> read("a: !!int 010\n")).hasMessageStartingWith("UNSUPPORTED_CONFIG_YAML: ");
        assertThatThrownBy(() -> read("a: !!str 5\n")).hasMessageStartingWith("UNSUPPORTED_CONFIG_YAML: ");
        assertThatThrownBy(() -> read("!!map\na: 1\n")).hasMessageStartingWith("UNSUPPORTED_CONFIG_YAML: ");
        assertThatThrownBy(() -> read("a:\n  - !custom\n    k: v\n")).hasMessageStartingWith("UNSUPPORTED_CONFIG_YAML: ");
    }

    @Test
    @DisplayName("no value is echoed by an unsupported-YAML refusal")
    void unsupportedYamlNeverEchoesValue() {
        assertThatThrownBy(() -> read("a: !custom s3cr3t\n")).hasMessageNotContaining("s3cr3t").hasMessageNotContaining("custom");
    }

    @Test
    @DisplayName("every parent segment of a path is cut to 64 characters and has control characters replaced")
    void pathSegmentsAreSanitised() {
        assertThatThrownBy(() -> read("\"a\\nb\":\n  " + "x".repeat(100) + ":\n    k: 1\n    k: 2\n"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("DUPLICATE_CONFIG_KEY: test doc has a duplicate key 'k' in a?b." + "x".repeat(64));
    }

    @Test
    @DisplayName("null-like text in a string field is NULL_LIKE_CONFIG_SCALAR")
    void nullLikeTextRefused() {
        for (String raw : new String[] {"~", "null", "Null", "NULL"}) {
            assertThatThrownBy(() -> StrictYaml.text(raw, "doc a.b")).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("NULL_LIKE_CONFIG_SCALAR: doc a.b must not be null-like text (~, null, Null, NULL)");
        }
        assertThat(StrictYaml.text("nullable", "doc")).isEqualTo("nullable");
    }

    @Test
    @DisplayName("a present section of the wrong shape is INVALID_CONFIG_SHAPE, including an empty one")
    void wrongShapeRefused() {
        assertThatThrownBy(() -> StrictYaml.optionalMapping(Map.of("s", List.of()), "s", "doc p"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("INVALID_CONFIG_SHAPE: doc p.s must be a mapping");
        assertThatThrownBy(() -> StrictYaml.optionalMapping(java.util.Collections.singletonMap("s", null), "s", "doc p"))
                .hasMessageStartingWith("INVALID_CONFIG_SHAPE: ");
        assertThatThrownBy(() -> StrictYaml.optionalList(Map.of("s", Map.of()), "s", "doc p"))
                .hasMessage("INVALID_CONFIG_SHAPE: doc p.s must be a list");
        assertThat(StrictYaml.optionalMapping(Map.of(), "s", "doc p")).isNull();
        assertThat(StrictYaml.optionalList(Map.of("s", List.of(1)), "s", "doc p")).containsExactly(1);
    }

    @Test
    @DisplayName("an anchor on a key is UNSUPPORTED_CONFIG_YAML")
    void keyAnchorRefused() {
        assertThatThrownBy(() -> read("&a key: v\nb: x\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("UNSUPPORTED_CONFIG_YAML: test doc uses an anchor; only plain YAML is accepted");
        assertThatThrownBy(() -> read("x:\n  &a k: v\n"))
                .hasMessage("UNSUPPORTED_CONFIG_YAML: test doc uses an anchor at x; only plain YAML is accepted");
    }

    @Test
    @DisplayName("a tag on a key is not visible to the parser and leaves the key as its plain text")
    void keyTagLeavesPlainText() {
        assertThat(read("!!str key: v\n")).containsOnlyKeys("key");
        assertThat(read("!custom key: v\n")).containsOnlyKeys("key");
    }

    /** What the reader hands over for {@code yaml}, once per call, with the message it then throws. */
    private static List<String> refusedAt(String yaml) {
        List<String> out = new ArrayList<>();
        assertThatThrownBy(() -> StrictYaml.readMapping(
                new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)), "test doc", out::add))
                .satisfies(e -> assertThatThrownBy(() -> read(yaml)).hasSameClassAs(e).hasMessage(e.getMessage()));
        return out;
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "duplicate key at the root|a: 1\\na: PLANTED\\n|a",
            "duplicate key in a nested map|x:\\n  y:\\n    k: 1\\n    k: PLANTED\\n|x.y.k",
            "duplicate key in a list item|x:\\n  - k: 1\\n  - k: 1\\n    k: PLANTED\\n|x[1].k",
            "alias|a:\\n  b: *PLANTED\\n|a.b",
            "alias in a list|a: [x, *PLANTED]\\n|a[1]",
            "explicit tag|a:\\n  b: !PLANTED x\\n|a.b",
            "anchor on a mapping|a: &PLANTED\\n  k: 1\\n|a",
            "anchor on a list|a: &PLANTED [1]\\n|a",
            "anchor on a key|x:\\n  j: 1\\n  &PLANTED k: v\\n|x.k",
            "anchor on a key at the root|&PLANTED key: v\\n|key",
            "anchor on the root mapping|&PLANTED\\na: 1\\n|''"})
    @DisplayName("a refused key or construct is handed over as a path, with the refusal unchanged")
    void refusedPathIsHandedOver(String name, String yaml, String path) {
        assertThat(refusedAt(yaml.replace("\\n", "\n"))).containsExactly(path);
    }

    @Test
    @DisplayName("every name in a path that is handed over is cut to 64 characters and has control characters replaced")
    void refusedPathIsSanitised() {
        String key = "\"a\\nb" + "x".repeat(100) + "\"";
        String shown = "a?b" + "x".repeat(61);
        assertThat(refusedAt(key + ":\n  " + key + ": 1\n  " + key + ": 2\n")).containsExactly(shown + "." + shown);
        assertThat(refusedAt(key + ":\n  &r " + key + ": 1\n")).containsExactly(shown + "." + shown);
    }

    @Test
    @DisplayName("a refusal that is about no key hands nothing over")
    void refusalOfTheDocumentHandsNothingOver() {
        assertThat(refusedAt("a: 1\n---\nb: 2\n")).isEmpty();
        assertThat(refusedAt("a: [1\n")).isEmpty();
        assertThat(refusedAt("- 1\n")).isEmpty();
    }

    static Stream<Arguments> anchoredScalars() {
        return Stream.of(
                Arguments.of("plain", "a: &r x\n", "a"),
                Arguments.of("double-quoted", "a: &r \"x\"\n", "a"),
                Arguments.of("literal block", "a: &r |\n  x\n", "a"),
                Arguments.of("boolean", "a: &r true\n", "a"),
                Arguments.of("number", "a: &r 1\n", "a"),
                Arguments.of("empty", "a: &r\nb: 1\n", "a"),
                Arguments.of("on the line after its key", "a:\n  &r x\n", "a"),
                Arguments.of("in a block list", "a:\n  - &r x\n", "a[0]"),
                Arguments.of("in a flow list", "a: [x, &r y]\n", "a[1]"),
                Arguments.of("in a flow mapping", "a: {k: &r x}\n", "a.k"),
                Arguments.of("in a nested mapping", "a:\n  b:\n    c: &r x\n", "a.b.c"));
    }

    static Stream<Arguments> anchoredScalarsFurtherIn() {
        return Stream.of(
                Arguments.of("after a byte-order mark and a CRLF line", "\uFEFFa: 1\r\nb: &r x\r\n", "b"),
                Arguments.of("after a character outside the BMP", "a: \uD83D\uDE00\nb: &r x\n", "b"),
                Arguments.of("after more than 8192 characters", "a: " + "y".repeat(9000) + "\nb: &r x\n", "b"));
    }

    static Stream<Arguments> anchoredAndTagged() {
        return Stream.of(
                Arguments.of("anchor then tag", "a: &r !t x\n", "a"),
                Arguments.of("tag then anchor", "a: !!str &r x\n", "a"),
                Arguments.of("tag, comment line, anchor", "a: !\n  # c\n  &r x\n", "a"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource({"anchoredScalars", "anchoredScalarsFurtherIn", "anchoredAndTagged"})
    @DisplayName("an anchor on a scalar value is UNSUPPORTED_CONFIG_YAML, showing neither the anchor nor the value")
    void scalarAnchorRefused(String name, String yaml, String path) {
        assertThatThrownBy(() -> read(yaml)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("UNSUPPORTED_CONFIG_YAML: test doc uses an anchor at " + path
                        + "; only plain YAML is accepted");
    }

    static Stream<Arguments> ampersandsInText() {
        return Stream.of(
                Arguments.of("inside a plain scalar", "a: a&b\n", "a&b"),
                Arguments.of("in quotes", "a: \"&r x\"\n", "&r x"),
                Arguments.of("starting a block scalar", "a: |-\n  &r x\n", "&r x"),
                Arguments.of("in a comment", "a: x # &r\n", "x"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ampersandsInText")
    @DisplayName("an ampersand that is not an anchor still reads as text")
    void ampersandInTextIsKept(String name, String yaml, String value) {
        assertThat(read(yaml)).containsExactly(Map.entry("a", value));
    }

    @Test
    @DisplayName("bytes that are not well-formed UTF-8 are 'could not be read', so they cannot shift an anchor out of sight")
    void malformedUtf8Refused() {
        // C1 81 is an overlong 'A', which the YAML decoder alone would take as one character.
        byte[] yaml = "a: ??\nb: &r x\n".getBytes(StandardCharsets.US_ASCII);
        yaml[3] = (byte) 0xC1;
        yaml[4] = (byte) 0x81;

        assertThatThrownBy(() -> StrictYaml.readMapping(yaml, "test doc")).isInstanceOf(UncheckedIOException.class)
                .hasMessage("test doc could not be read");
    }
}
