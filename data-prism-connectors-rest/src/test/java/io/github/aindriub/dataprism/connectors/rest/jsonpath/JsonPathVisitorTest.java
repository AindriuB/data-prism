package io.github.aindriub.dataprism.connectors.rest.jsonpath;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JsonPathVisitorTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private static JsonPathSet set(String... paths) {
        return ((JsonPathSet.SetResult.Accepted) JsonPathSetTest.of(paths)).set();
    }

    @Test
    void theWalkStopsWhereTheVisitorSaysSo() {
        List<String> seen = new ArrayList<>();
        JsonPathCoverage.walk(JSON.readTree("{\"a\":{\"x\":1},\"b\":{\"y\":2},\"c\":3}"), set("$.a", "$.b", "$.c"),
                new JsonPathCoverage.Visitor() {
                    @Override
                    public boolean mismatch(CharSequence location, JsonPathCoverage.Shape shape) {
                        seen.add(location + " " + shape);
                        return true;
                    }
                });
        assertThat(seen).containsExactly("$.a OBJECT_WHERE_SCALAR");
    }

    @Test
    void aVisitorThatIgnoresAKindIsNeverGivenALocationForIt() {
        int[] uncovered = {0};
        List<String> mismatches = new ArrayList<>();
        JsonNode tree = JSON.readTree("{\"a\":1,\"stray\":[1,2,3],\"c\":{\"k\":1}}");
        JsonPathCoverage.walk(tree, set("$.a", "$.c"), new JsonPathCoverage.Visitor() {
            @Override
            public boolean uncovered(CharSequence location) {
                uncovered[0]++;
                return false;
            }

            @Override
            public boolean mismatch(CharSequence location, JsonPathCoverage.Shape shape) {
                mismatches.add(location.toString());
                return false;
            }
        });
        assertThat(uncovered[0]).isEqualTo(4);
        assertThat(mismatches).containsExactly("$.c");
    }

    @Test
    void anObjectWhereAChainOfWildcardsEndsInALeafIsAShapeMismatch() {
        List<String> found = JsonPathCoverage.walk(JSON.readTree("{\"tags\":{\"k\":\"v\"}}"), set("$.tags[*]"))
                .stream().map(f -> f.getClass().getSimpleName() + " " + f.location()).toList();
        assertThat(found).containsExactly("ShapeMismatch $.tags", "Uncovered $.tags.<undeclared>");
    }
}
