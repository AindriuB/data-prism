package io.github.aindriub.dataprism.connectors.rest.jsonpath;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class JsonPathParseTest {

    private static JsonPath.Step key(String name) {
        return new JsonPath.Step.Key(name);
    }

    private static final JsonPath.Step ALL = JsonPath.Step.Wildcard.INSTANCE;

    @Test
    void allowedFormsParseToTheExpectedSteps() {
        Map<String, List<JsonPath.Step>> cases = new LinkedHashMap<>();
        cases.put("$", List.of());
        cases.put("$.a", List.of(key("a")));
        cases.put("$['a b']", List.of(key("a b")));
        cases.put("$.a[*].b", List.of(key("a"), ALL, key("b")));
        cases.put("$[*]", List.of(ALL));
        cases.put("$.a[*][*]", List.of(key("a"), ALL, ALL));
        cases.put("$['it\\'s']", List.of(key("it's")));
        cases.put("$['back\\\\slash']", List.of(key("back\\slash")));
        cases.put("$['']", List.of(key("")));
        cases.put("$['a'].b_1['c']", List.of(key("a"), key("b_1"), key("c")));
        cases.put("$._x9", List.of(key("_x9")));
        cases.put("$['*']", List.of(key("*")));
        cases.put("$['a.b']['0']", List.of(key("a.b"), key("0")));
        cases.put("$.az.AZ.a09.z9.Z0._", List.of(key("az"), key("AZ"), key("a09"), key("z9"), key("Z0"), key("_")));

        cases.forEach((text, steps) -> {
            var result = JsonPath.parse(text);
            assertThat(result).as(text).isInstanceOf(JsonPath.ParseResult.Parsed.class);
            assertThat(((JsonPath.ParseResult.Parsed) result).path().steps()).as(text).isEqualTo(steps);
        });
    }

    @Test
    void equivalentSpellingsAreEqualAndShareACanonicalForm() {
        JsonPath dot = parsed("$.items[*].id");
        JsonPath bracket = parsed("$.items[*]['id']");
        assertThat(dot).isEqualTo(bracket).hasSameHashCodeAs(bracket);
        assertThat(parsed("$.a").hashCode()).isNotEqualTo(parsed("$.b").hashCode());
        assertThat(dot.canonical()).isEqualTo("$.items[*].id").isEqualTo(dot.toString());
        assertThat(parsed("$['a b'].c").canonical()).isEqualTo("$['a b'].c");
        assertThat(parsed("$['it\\'s\\\\']").canonical()).isEqualTo("$['it\\'s\\\\']");
        assertThat(parsed("$['a']")).isNotEqualTo(parsed("$['b']")).isNotEqualTo(parsed("$[*]"));
        assertThat(parsed("$")).isNotEqualTo(parsed("$.a")).isNotEqualTo("$");
        assertThat(parsed("$['a-b']").canonical()).isEqualTo("$['a-b']");
        assertThat(parsed("$['1a']").canonical()).isEqualTo("$['1a']");
        assertThat(parsed("$['']").canonical()).isEqualTo("$['']");
        assertThat(parsed("$['A_z']").canonical()).isEqualTo("$.A_z");
        assertThat(parsed("$['_']").canonical()).isEqualTo("$._");
    }

    @Test
    void keysAreComparedExactly() {
        assertThat(parsed("$.Name")).isNotEqualTo(parsed("$.name"));
        assertThat(parsed("$['é']")).isNotEqualTo(parsed("$['é']"));
    }

    private static JsonPath parsed(String text) {
        return ((JsonPath.ParseResult.Parsed) JsonPath.parse(text)).path();
    }

    private record Refusal(String text, JsonPath.Reason reason, int position) {
    }

    @Test
    void everyRefusedFormGivesItsOwnReasonAndPosition() {
        List<Refusal> cases = List.of(
                new Refusal("$..a", JsonPath.Reason.RECURSIVE_DESCENT, 1),
                new Refusal("$.a[?(@.b)]", JsonPath.Reason.FILTER, 4),
                new Refusal("$['a','b']", JsonPath.Reason.UNION, 5),
                new Refusal("$.a[0]", JsonPath.Reason.INDEX, 4),
                new Refusal("$.a[12,3]", JsonPath.Reason.UNION, 6),
                new Refusal("$.a[0:2]", JsonPath.Reason.SLICE, 5),
                new Refusal("$.a[:2]", JsonPath.Reason.SLICE, 4),
                new Refusal("$.a[-1]", JsonPath.Reason.NEGATIVE_INDEX, 4),
                new Refusal("a.b", JsonPath.Reason.MISSING_ROOT, 0),
                new Refusal("", JsonPath.Reason.MISSING_ROOT, 0),
                new Refusal("$.", JsonPath.Reason.EMPTY_STEP, 2),
                new Refusal("$.a.", JsonPath.Reason.EMPTY_STEP, 4),
                new Refusal("$.a.[*]", JsonPath.Reason.EMPTY_STEP, 4),
                new Refusal("$.a..", JsonPath.Reason.RECURSIVE_DESCENT, 3),
                new Refusal("$['a", JsonPath.Reason.UNTERMINATED_QUOTE, 4),
                new Refusal("$['a\\", JsonPath.Reason.UNTERMINATED_QUOTE, 5),
                new Refusal("$['a'", JsonPath.Reason.UNTERMINATED_BRACKET, 5),
                new Refusal("$[", JsonPath.Reason.UNTERMINATED_BRACKET, 2),
                new Refusal("$[*", JsonPath.Reason.UNTERMINATED_BRACKET, 3),
                new Refusal("$['a\\n']", JsonPath.Reason.BAD_ESCAPE, 5),
                new Refusal("$.a b", JsonPath.Reason.INVALID_NAME_CHARACTER, 3),
                new Refusal("$.1a", JsonPath.Reason.INVALID_NAME_CHARACTER, 2),
                new Refusal("$.*", JsonPath.Reason.INVALID_NAME_CHARACTER, 2),
                new Refusal("$.length()", JsonPath.Reason.FUNCTION_CALL, 8),
                new Refusal("$['a'x]", JsonPath.Reason.UNEXPECTED_CHARACTER, 5),
                new Refusal("$[*x]", JsonPath.Reason.UNEXPECTED_CHARACTER, 3),
                new Refusal("$[*,'a']", JsonPath.Reason.UNION, 3),
                new Refusal("$[\"a\"]", JsonPath.Reason.UNEXPECTED_CHARACTER, 2),
                new Refusal("$a", JsonPath.Reason.UNEXPECTED_CHARACTER, 1),
                new Refusal("$.a ", JsonPath.Reason.INVALID_NAME_CHARACTER, 3),
                new Refusal("$.@", JsonPath.Reason.INVALID_NAME_CHARACTER, 2),
                new Refusal("$.`", JsonPath.Reason.INVALID_NAME_CHARACTER, 2),
                new Refusal("$.{", JsonPath.Reason.INVALID_NAME_CHARACTER, 2),
                new Refusal("$.a@", JsonPath.Reason.INVALID_NAME_CHARACTER, 3),
                new Refusal("$.a`", JsonPath.Reason.INVALID_NAME_CHARACTER, 3),
                new Refusal("$.a{", JsonPath.Reason.INVALID_NAME_CHARACTER, 3),
                new Refusal("$.a/", JsonPath.Reason.INVALID_NAME_CHARACTER, 3),
                new Refusal("$.a:", JsonPath.Reason.INVALID_NAME_CHARACTER, 3),
                new Refusal("$[0]", JsonPath.Reason.INDEX, 2),
                new Refusal("$[12", JsonPath.Reason.INDEX, 2),
                new Refusal("$[9]", JsonPath.Reason.INDEX, 2),
                new Refusal("$[/]", JsonPath.Reason.UNEXPECTED_CHARACTER, 2),
                new Refusal("$[00,1]", JsonPath.Reason.UNION, 4),
                new Refusal("$[99,1]", JsonPath.Reason.UNION, 4),
                new Refusal("$[09:1]", JsonPath.Reason.SLICE, 4),
                new Refusal("$[90:1]", JsonPath.Reason.SLICE, 4),
                new Refusal("$[1/,2]", JsonPath.Reason.INDEX, 2),
                new Refusal("$[1:,2]", JsonPath.Reason.SLICE, 3),
                new Refusal("$[.a]", JsonPath.Reason.UNEXPECTED_CHARACTER, 2),
                new Refusal("$[*.a]", JsonPath.Reason.UNEXPECTED_CHARACTER, 3),
                new Refusal("$['a'.b]", JsonPath.Reason.UNEXPECTED_CHARACTER, 5),
                new Refusal("$[*[*]", JsonPath.Reason.UNEXPECTED_CHARACTER, 3),
                new Refusal("$ .a", JsonPath.Reason.UNEXPECTED_CHARACTER, 1));

        for (Refusal expected : cases) {
            var result = JsonPath.parse(expected.text());
            assertThat(result).as(expected.text()).isInstanceOf(JsonPath.ParseResult.Refused.class);
            var refused = (JsonPath.ParseResult.Refused) result;
            assertThat(refused.reason()).as(expected.text()).isEqualTo(expected.reason());
            assertThat(refused.position()).as(expected.text()).isEqualTo(expected.position());
        }
    }

    @Test
    void messagesAreDistinctPerReasonAndNeverUseTheEnumName() {
        var messages = new java.util.HashSet<String>();
        for (JsonPath.Reason reason : JsonPath.Reason.values()) {
            String message = new JsonPath.ParseResult.Refused(reason, 7).message();
            assertThat(message).as(reason.name()).doesNotContain(reason.name()).contains("7");
            assertThat(message).doesNotContain("_");
            messages.add(message);
        }
        assertThat(messages).hasSize(JsonPath.Reason.values().length);
    }

    @Test
    void refusalNeverEchoesThePathItself() {
        var refused = (JsonPath.ParseResult.Refused) JsonPath.parse("$['sentinel-key'x]");
        assertThat(refused.message()).doesNotContain("sentinel");
    }
}
