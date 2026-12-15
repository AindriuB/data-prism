package io.github.aindriub.dataprism.connectors.rest.jsonpath;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JsonPathSetTest {

    static JsonPathSet.SetResult of(String... paths) {
        List<JsonPath> parsed = new ArrayList<>();
        for (String p : paths) {
            parsed.add(((JsonPath.ParseResult.Parsed) JsonPath.parse(p)).path());
        }
        return JsonPathSet.of(parsed);
    }

    @Test
    void disjointAndSiblingPathsAreAccepted() {
        assertThat(of("$.a.b", "$.a.c")).isInstanceOf(JsonPathSet.SetResult.Accepted.class);
        assertThat(of("$.items[*].id", "$.items[*].name")).isInstanceOf(JsonPathSet.SetResult.Accepted.class);
        assertThat(of("$.a", "$.b[*]", "$.c[*][*]")).isInstanceOf(JsonPathSet.SetResult.Accepted.class);
        assertThat(of()).isInstanceOf(JsonPathSet.SetResult.Accepted.class);
        assertThat(of("$")).isInstanceOf(JsonPathSet.SetResult.Accepted.class);
        assertThat(of("$.a", "$['a b']")).isInstanceOf(JsonPathSet.SetResult.Accepted.class);
    }

    @Test
    void pathsEqualAfterNormalisationAreRefusedNamingBoth() {
        for (String[] pair : new String[][] {
                {"$.a", "$['a']"}, {"$.items[*].id", "$.items[*]['id']"}, {"$", "$"}, {"$.a[*]", "$.a[*]"}}) {
            var conflict = (JsonPathSet.SetResult.Conflict) of(pair);
            assertThat(conflict.kind()).isEqualTo(JsonPathSet.Kind.DUPLICATE);
            assertThat(conflict.first().canonical()).isEqualTo(of1(pair[0]));
            assertThat(conflict.second().canonical()).isEqualTo(of1(pair[1]));
            assertThat(conflict.message()).contains(conflict.first().canonical()).contains(conflict.second().canonical());
        }
    }

    private static String of1(String text) {
        return ((JsonPath.ParseResult.Parsed) JsonPath.parse(text)).path().canonical();
    }

    @Test
    void aStrictPrefixCrossesALeafInEitherOrder() {
        for (String[] pair : new String[][] {
                {"$.a", "$.a.b"}, {"$.a.b", "$.a"}, {"$.a", "$.a[*]"}, {"$.a[*]", "$.a"}, {"$", "$.a"}, {"$.a", "$"},
                {"$.a.b", "$.c", "$.a"}, {"$.a.b.c", "$.a.d", "$.a.b"}}) {
            var conflict = (JsonPathSet.SetResult.Conflict) of(pair);
            assertThat(conflict.kind()).isEqualTo(JsonPathSet.Kind.LEAF_CROSSED);
            int n = conflict.first().steps().size();
            assertThat(conflict.second().steps().size()).isGreaterThan(n);
            assertThat(conflict.second().steps().subList(0, n)).isEqualTo(conflict.first().steps());
            assertThat(conflict.message()).contains(conflict.first().canonical()).contains(conflict.second().canonical());
        }
    }

    @Test
    void conflictMessageNamesPathsNotTheEnum() {
        var conflict = (JsonPathSet.SetResult.Conflict) of("$.a", "$.a.b");
        assertThat(conflict.message()).doesNotContain("LEAF_CROSSED").doesNotContain("DUPLICATE");
        var duplicate = (JsonPathSet.SetResult.Conflict) of("$.a", "$.a");
        assertThat(duplicate.message()).isNotEqualTo(conflict.message().replace("$.a.b", "$.a"));
        assertThat(duplicate.message()).doesNotContain("DUPLICATE");
    }
}
