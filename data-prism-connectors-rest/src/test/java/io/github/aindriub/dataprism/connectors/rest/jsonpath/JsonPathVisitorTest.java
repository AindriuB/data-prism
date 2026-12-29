package io.github.aindriub.dataprism.connectors.rest.jsonpath;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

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
    void everyReportIsGivenTheSameBufferSoNoStringIsBuiltPerValue() {
        Set<CharSequence> buffers = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        int[] calls = {0};
        JsonNode tree = JSON.readTree("{\"a\":1,\"stray\":[1,2,3],\"c\":{\"k\":1}}");
        JsonPathCoverage.walk(tree, set("$.a", "$.c"), new JsonPathCoverage.Visitor() {
            @Override
            public boolean covered(CharSequence location, JsonPath path) {
                calls[0]++;
                buffers.add(location);
                return false;
            }

            @Override
            public boolean uncovered(CharSequence location) {
                calls[0]++;
                buffers.add(location);
                return false;
            }

            @Override
            public boolean mismatch(CharSequence location, JsonPathCoverage.Shape shape) {
                calls[0]++;
                buffers.add(location);
                return false;
            }
        });
        assertThat(calls[0]).isEqualTo(6);
        assertThat(buffers).hasSize(1);
    }

    /** An array that counts how often its elements are iterated. */
    private static final class CountingArray extends ArrayNode {
        int scans;

        CountingArray() {
            super(JsonNodeFactory.instance);
        }

        @Override
        public Collection<JsonNode> values() {
            scans++;
            return super.values();
        }
    }

    @Test
    void anArrayUnderADeclaredLeafIsScannedOncePerPassNotOncePerLevel() {
        List<CountingArray> levels = new ArrayList<>();
        CountingArray outer = new CountingArray();
        CountingArray at = outer;
        levels.add(at);
        for (int i = 0; i < 60; i++) {
            at.add(1);
            CountingArray inner = new CountingArray();
            at.add(inner);
            levels.add(inner);
            at = inner;
        }
        at.add(1);
        ObjectNode root = JSON.createObjectNode();
        root.set("tags", outer);

        JsonPathCoverage.walk(root, set("$.tags"), new JsonPathCoverage.Visitor() { });

        // One scan to check for an object, one for the walk itself, however deep the nesting.
        assertThat(levels).allSatisfy(level -> assertThat(level.scans).isLessThanOrEqualTo(2));
    }

    @Test
    void anObjectFormWhereOnlyElementsAreDeclaredIsNotReportedAsAnUndeclaredKey() {
        boolean[] byUndeclaredKey = {true};
        JsonPathCoverage.walk(JSON.readTree("{\"a\":{\"x\":1}}"), set("$.a[*].x"), new JsonPathCoverage.Visitor() {
            @Override
            public boolean uncovered(CharSequence location, boolean underUndeclaredKey) {
                byUndeclaredKey[0] = underUndeclaredKey;
                return true;
            }
        });
        assertThat(byUndeclaredKey[0]).isFalse();
    }

    @Test
    void anObjectWhereAChainOfWildcardsEndsInALeafIsAShapeMismatch() {
        List<String> found = JsonPathCoverage.walk(JSON.readTree("{\"tags\":{\"k\":\"v\"}}"), set("$.tags[*]"))
                .stream().map(f -> f.getClass().getSimpleName() + " " + f.location()).toList();
        assertThat(found).containsExactly("ShapeMismatch $.tags", "Uncovered $.tags.<undeclared>");
    }
    @Test
    void theVisitorIsGivenTheNodeThatIsUncoveredOrWhoseShapeDisagrees() {
        List<String> seen = new ArrayList<>();
        JsonPathCoverage.walk(JSON.readTree("{\"a\":{\"x\":1},\"b\":[{\"y\":2}],\"c\":3,\"stray\":[]}"),
                set("$.a", "$.b", "$.c.d"), new JsonPathCoverage.Visitor() {
                    @Override
                    public boolean mismatch(CharSequence location, JsonPathCoverage.Shape shape, JsonNode node) {
                        seen.add(shape + " " + node);
                        return false;
                    }

                    @Override
                    public boolean uncovered(CharSequence location, boolean underUndeclaredKey, JsonNode node) {
                        seen.add("uncovered " + node);
                        return false;
                    }
                });
        assertThat(seen).containsExactly("OBJECT_WHERE_SCALAR {\"x\":1}", "uncovered 1",
                "ARRAY_HOLDING_OBJECT [{\"y\":2}]", "uncovered 2", "SCALAR_WHERE_CONTAINER 3", "uncovered []");
    }

}
