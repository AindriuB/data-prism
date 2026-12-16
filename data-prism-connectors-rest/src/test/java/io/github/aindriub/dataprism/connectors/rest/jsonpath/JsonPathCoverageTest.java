package io.github.aindriub.dataprism.connectors.rest.jsonpath;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JsonPathCoverageTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private static JsonPathSet set(String... paths) {
        return ((JsonPathSet.SetResult.Accepted) JsonPathSetTest.of(paths)).set();
    }

    private static List<JsonPathCoverage.Finding> walk(String json, String... paths) {
        return JsonPathCoverage.walk(JSON.readTree(json), set(paths));
    }

    private static String describe(JsonPathCoverage.Finding f) {
        return switch (f) {
            case JsonPathCoverage.Finding.Covered c -> "covered " + c.location() + " by " + c.path().canonical();
            case JsonPathCoverage.Finding.Uncovered u -> "uncovered " + u.location();
            case JsonPathCoverage.Finding.ShapeMismatch m -> "mismatch " + m.location() + " " + m.shape();
        };
    }

    private static List<String> described(List<JsonPathCoverage.Finding> findings) {
        return findings.stream().map(JsonPathCoverageTest::describe).toList();
    }

    @Test
    void fixtureTreeReportsEveryValueOnce() {
        String json = """
                {"name":"Example One","note":null,
                 "address":{"city":"Exampleton","geo":{"lat":1}},
                 "orders":[{"id":1,"sku":"x"},{"id":2,"sku":null}],
                 "grid":[[1,2],[3]],
                 "tags":["red","blue"],
                 "extra":"stray",
                 "it's":true}
                """;
        var findings = walk(json, "$.name", "$.note", "$.address.city", "$.orders[*].id", "$.orders[*].sku",
                "$.grid[*][*]", "$['it\\'s']");
        assertThat(described(findings)).containsExactly(
                "covered $.name by $.name",
                "covered $.note by $.note",
                "covered $.address.city by $.address.city",
                "uncovered $.address.<undeclared>.<undeclared>",
                "covered $.orders[*].id by $.orders[*].id",
                "covered $.orders[*].sku by $.orders[*].sku",
                "covered $.orders[*].id by $.orders[*].id",
                "covered $.orders[*].sku by $.orders[*].sku",
                "covered $.grid[*][*] by $.grid[*][*]",
                "covered $.grid[*][*] by $.grid[*][*]",
                "covered $.grid[*][*] by $.grid[*][*]",
                "uncovered $.<undeclared>[*]",
                "uncovered $.<undeclared>[*]",
                "uncovered $.<undeclared>",
                "covered $['it\\'s'] by $['it\\'s']");
    }

    @Test
    void wildcardNeverMatchesObjectMembers() {
        assertThat(described(walk("{\"m\":{\"a\":1,\"b\":2}}", "$.m[*]")))
                .containsExactly("uncovered $.m.<undeclared>", "uncovered $.m.<undeclared>");
    }

    @Test
    void namedStepNeverMatchesArrayElements() {
        assertThat(described(walk("{\"m\":[1,2]}", "$.m.a"))).containsExactly("uncovered $.m[*]", "uncovered $.m[*]");
    }

    @Test
    void keysAreMatchedExactly() {
        assertThat(described(walk("{\"Name\":1}", "$.name"))).containsExactly("uncovered $.<undeclared>");
    }

    @Test
    void shapeMismatchesAreReportedNotThrown() {
        assertThat(described(walk("{\"a\":{\"x\":1}}", "$.a")))
                .containsExactly("mismatch $.a OBJECT_WHERE_SCALAR", "uncovered $.a.<undeclared>");
        assertThat(described(walk("{\"a\":[1,{\"x\":2}]}", "$.a")))
                .containsExactly("mismatch $.a ARRAY_HOLDING_OBJECT", "uncovered $.a[*]", "uncovered $.a[*].<undeclared>");
        assertThat(described(walk("{\"a\":5}", "$.a.b"))).containsExactly("mismatch $.a SCALAR_WHERE_CONTAINER");
        assertThat(described(walk("{\"a\":null,\"b\":[null]}", "$.a[*]", "$.b[*].c")))
                .containsExactly("mismatch $.a NULL_WHERE_CONTAINER", "mismatch $.b[*] NULL_WHERE_CONTAINER");
        assertThat(described(walk("{\"a\":null}", "$.a.b"))).containsExactly("mismatch $.a NULL_WHERE_CONTAINER");
        assertThat(described(walk("{\"a\":5}", "$.a[*]"))).containsExactly("mismatch $.a SCALAR_WHERE_CONTAINER");
        assertThat(described(walk("{\"a\":[1]}", "$.a[*][*]"))).containsExactly("mismatch $.a[*] SCALAR_WHERE_CONTAINER");
        assertThat(described(walk("{\"a\":{\"b\":[1]}}", "$.a.b", "$.c[*]")))
                .containsExactly("covered $.a.b[*] by $.a.b");
    }

    @Test
    void theRootIsReportedLikeAnyOtherPosition() {
        assertThat(described(walk("5", "$"))).containsExactly("covered $ by $");
        assertThat(described(walk("null"))).containsExactly("uncovered $");
        assertThat(described(walk("{\"a\":1}", "$"))).containsExactly("mismatch $ OBJECT_WHERE_SCALAR", "uncovered $.<undeclared>");
        assertThat(described(walk("[1,2]", "$[*]"))).containsExactly("covered $[*] by $[*]", "covered $[*] by $[*]");
        assertThat(described(walk("7", "$[*]"))).containsExactly("mismatch $ SCALAR_WHERE_CONTAINER");
        assertThat(described(walk("null", "$[*]"))).containsExactly("mismatch $ NULL_WHERE_CONTAINER");
    }

    @Test
    void emptyContainersAndMissingMembersReportNothing() {
        assertThat(walk("{\"a\":{},\"b\":[],\"c\":[[],{}]}", "$.a.x", "$.b[*]", "$.c[*][*]", "$.d")).isEmpty();
        assertThat(walk("{\"a\":{},\"b\":[]}", "$.a", "$.b")).extracting(JsonPathCoverageTest::describe)
                .containsExactly("mismatch $.a OBJECT_WHERE_SCALAR");
        assertThat(walk("{}")).isEmpty();
    }

    @Test
    void aLeafAcceptsAnArrayThatHoldsNoObject() {
        assertThat(described(walk("{\"tags\":[\"a\",[\"b\",null]]}", "$.tags"))).containsExactly(
                "covered $.tags[*] by $.tags", "covered $.tags[*][*] by $.tags", "covered $.tags[*][*] by $.tags");
        assertThat(walk("{\"t\":[]}", "$.t")).isEmpty();
        assertThat(walk("{\"t\":[[],[[]]]}", "$.t")).isEmpty();
        assertThat(described(walk("{\"t\":[1,{\"k\":2}]}", "$.t")))
                .containsExactly("mismatch $.t ARRAY_HOLDING_OBJECT", "uncovered $.t[*]", "uncovered $.t[*].<undeclared>");
        assertThat(described(walk("{\"t\":[1,[2,{\"k\":3}]]}", "$.t")))
                .containsExactly("mismatch $.t ARRAY_HOLDING_OBJECT", "uncovered $.t[*]", "uncovered $.t[*][*]",
                        "uncovered $.t[*][*].<undeclared>");
        assertThat(described(walk("{\"t\":[[1],[2]]}", "$.t[*]")))
                .containsExactly("covered $.t[*][*] by $.t[*]", "covered $.t[*][*] by $.t[*]");
        assertThat(described(walk("{\"t\":[[1,{\"k\":2}]]}", "$.t[*]")))
                .containsExactly("mismatch $.t[*] ARRAY_HOLDING_OBJECT", "uncovered $.t[*][*]",
                        "uncovered $.t[*][*].<undeclared>");
    }

    @Test
    void declaredOddKeysAreEscapedAndUndeclaredKeysAreHidden() {
        assertThat(described(walk("{\"a b\":1,\"x\\\\y\":2,\"1\":3,\"<undeclared>\":4,\"other\":5}",
                "$['a b']", "$['x\\\\y']", "$['1']", "$['<undeclared>']")))
                .containsExactly("covered $['a b'] by $['a b']", "covered $['x\\\\y'] by $['x\\\\y']",
                        "covered $['1'] by $['1']", "covered $['<undeclared>'] by $['<undeclared>']",
                        "uncovered $.<undeclared>");
    }

    @Test
    void undeclaredKeysNeverAppearInAnyOutput() {
        String json = """
                {"KEYROOT":1,
                 "cust":{"KEYBELOW":{"KEYDEEP":2},"id":3},
                 "items":[{"KEYELEM":[4],"id":5}],
                 "leaf":{"KEYUNDERLEAF":{"KEYUNDERLEAF2":6}},
                 "elsewhere":7}
                """;
        var findings = walk(json, "$.cust.id", "$.items[*].id", "$.leaf", "$.other.elsewhere", "$.cust.KEYROOT");
        List<String> locations = findings.stream().map(JsonPathCoverage.Finding::location).toList();
        assertThat(locations).containsExactly(
                "$.<undeclared>",
                "$.cust.<undeclared>.<undeclared>",
                "$.cust.id",
                "$.items[*].<undeclared>[*]",
                "$.items[*].id",
                "$.leaf",
                "$.leaf.<undeclared>.<undeclared>",
                "$.<undeclared>");
        List<String> output = new ArrayList<>();
        for (var f : findings) {
            output.add(f.toString());
            output.add(f.location());
            output.add(describe(f));
            if (f instanceof JsonPathCoverage.Finding.ShapeMismatch m) {
                output.add(m.message());
            }
        }
        assertThat(findings).anyMatch(f -> f instanceof JsonPathCoverage.Finding.ShapeMismatch);
        for (String s : output) {
            assertThat(s).doesNotContain("KEY").doesNotContain("elsewhere");
        }
    }

    @Test
    void noOutputStringCarriesAValueFromTheTree() {
        String json = """
                {"s":"SENTINEL-string","n":"SENTINEL-null-neighbour","o":{"k":"SENTINEL-obj"},
                 "a":["SENTINEL-arr",{"z":"SENTINEL-deep"}],"num":987654321,"bool":true,"c":"SENTINEL-leaf"}
                """;
        var findings = walk(json, "$.c", "$.s.x", "$.o", "$.a[*]");
        assertThat(findings).isNotEmpty();
        List<String> output = new ArrayList<>();
        for (var f : findings) {
            output.add(f.toString());
            output.add(f.location());
            output.add(describe(f));
            if (f instanceof JsonPathCoverage.Finding.ShapeMismatch m) {
                output.add(m.message());
            }
        }
        for (String s : output) {
            assertThat(s).doesNotContain("SENTINEL").doesNotContain("987654321");
        }
        assertThat(String.join("|", output)).contains("$.c").doesNotContain("true");
    }

    @Test
    void mismatchMessagesNameTheLocationNotTheEnum() {
        for (JsonPathCoverage.Shape shape : JsonPathCoverage.Shape.values()) {
            String message = new JsonPathCoverage.Finding.ShapeMismatch("$.a", shape).message();
            assertThat(message).contains("$.a").doesNotContain(shape.name()).doesNotContain("_");
        }
        assertThat(new JsonPathCoverage.Finding.ShapeMismatch("$.a", JsonPathCoverage.Shape.OBJECT_WHERE_SCALAR).message())
                .isNotEqualTo(new JsonPathCoverage.Finding.ShapeMismatch("$.a", JsonPathCoverage.Shape.ARRAY_HOLDING_OBJECT).message())
                .isNotEqualTo(new JsonPathCoverage.Finding.ShapeMismatch("$.a", JsonPathCoverage.Shape.SCALAR_WHERE_CONTAINER).message());
        assertThat(new JsonPathCoverage.Finding.ShapeMismatch("$.a", JsonPathCoverage.Shape.NULL_WHERE_CONTAINER).message())
                .isNotEqualTo(new JsonPathCoverage.Finding.ShapeMismatch("$.a", JsonPathCoverage.Shape.SCALAR_WHERE_CONTAINER).message());
    }

    // ---- exhaustive generated trees ------------------------------------------------------

    private static final String[] KEYS = {"a", "b"};

    /** Every tree up to the given depth: scalars, null, empty and one- or two-slot containers. */
    private static List<String> trees(int depth) {
        List<String> out = new ArrayList<>(List.of("1", "null", "[]", "{}"));
        if (depth == 0) {
            return out;
        }
        List<String> below = trees(depth - 1);
        for (String x : below) {
            out.add("[" + x + "]");
            for (String k : KEYS) {
                out.add("{\"" + k + "\":" + x + "}");
            }
        }
        for (String x : below) {
            for (String y : below) {
                if (x.length() + y.length() > 40) {
                    continue;
                }
                out.add("[" + x + "," + y + "]");
                out.add("{\"a\":" + x + ",\"b\":" + y + "}");
            }
        }
        return out;
    }

    private static final List<String[]> PATH_SETS = List.of(
            new String[] {},
            new String[] {"$"},
            new String[] {"$[*]"},
            new String[] {"$.a"},
            new String[] {"$.a", "$.b"},
            new String[] {"$.a[*]", "$.b.a"},
            new String[] {"$[*][*]"},
            new String[] {"$.a[*].b", "$.a[*][*]"},
            new String[] {"$[*].a", "$[*].b"},
            new String[] {"$.a.a", "$.a.b", "$.b[*][*]"});

    private static int scalars(JsonNode n) {
        if (n.isObject() || n.isArray()) {
            int sum = 0;
            for (JsonNode child : n) {
                sum += scalars(child);
            }
            return sum;
        }
        return 1;
    }

    /** Independent oracle: the number of declared paths that match a concrete scalar position. */
    private static int matches(JsonPath path, List<Object> position, JsonNode tree) {
        var steps = path.steps();
        if (steps.size() > position.size()) {
            return 0;
        }
        JsonNode at = tree;
        for (int i = 0; i < position.size(); i++) {
            Object here = position.get(i);
            if (i >= steps.size()) {
                // Below the leaf only array indexes, and only if the leaf's array holds no object.
                if (!(here instanceof Integer) || holdsObject(at)) {
                    return 0;
                }
                continue;
            }
            boolean ok = steps.get(i) instanceof JsonPath.Step.Key k
                    ? here instanceof String s && s.equals(k.name())
                    : here instanceof Integer;
            if (!ok) {
                return 0;
            }
            at = here instanceof String s ? at.get(s) : at.get((Integer) here);
        }
        return 1;
    }

    private static boolean holdsObject(JsonNode n) {
        if (n.isObject()) {
            return true;
        }
        for (JsonNode child : n.isArray() ? n : List.<JsonNode>of()) {
            if (holdsObject(child)) {
                return true;
            }
        }
        return false;
    }

    private static void collect(JsonNode n, List<Object> position, List<List<Object>> out) {
        if (n.isObject()) {
            for (String name : n.propertyNames()) {
                position.add(name);
                collect(n.get(name), position, out);
                position.removeLast();
            }
        } else if (n.isArray()) {
            for (int i = 0; i < n.size(); i++) {
                position.add(i);
                collect(n.get(i), position, out);
                position.removeLast();
            }
        } else {
            out.add(new ArrayList<>(position));
        }
    }

    @Test
    void everyScalarIsReportedExactlyOnceOverAllSmallTrees() {
        List<String> trees = trees(2);
        assertThat(trees.size()).isGreaterThan(500);
        for (String[] paths : PATH_SETS) {
            JsonPathSet set = set(paths);
            List<JsonPath> declared = new ArrayList<>();
            for (String p : paths) {
                declared.add(((JsonPath.ParseResult.Parsed) JsonPath.parse(p)).path());
            }
            for (String text : trees) {
                JsonNode tree = JSON.readTree(text);
                var findings = JsonPathCoverage.walk(tree, set);
                List<List<Object>> positions = new ArrayList<>();
                collect(tree, new ArrayList<>(), positions);

                // A container reported as a mismatch is not a value; a scalar reported as one is.
                List<JsonPathCoverage.Finding> values = findings.stream()
                        .filter(f -> !(f instanceof JsonPathCoverage.Finding.ShapeMismatch m)
                                || m.shape() == JsonPathCoverage.Shape.SCALAR_WHERE_CONTAINER
                                || m.shape() == JsonPathCoverage.Shape.NULL_WHERE_CONTAINER).toList();
                String context = String.join(",", paths) + " over " + text;
                assertThat(values).as(context).hasSize(scalars(tree)).hasSize(positions.size());
                for (int i = 0; i < positions.size(); i++) {
                    int covering = 0;
                    JsonPath coveringPath = null;
                    for (JsonPath p : declared) {
                        int m = matches(p, positions.get(i), tree);
                        covering += m;
                        coveringPath = m == 1 ? p : coveringPath;
                    }
                    assertThat(covering).as(context).isLessThanOrEqualTo(1);
                    var finding = values.get(i);
                    if (coveringPath == null) {
                        assertThat(finding).as(context)
                                .isNotInstanceOf(JsonPathCoverage.Finding.Covered.class);
                    } else {
                        assertThat(finding).as(context).isInstanceOf(JsonPathCoverage.Finding.Covered.class);
                        assertThat(((JsonPathCoverage.Finding.Covered) finding).path()).as(context).isEqualTo(coveringPath);
                    }
                }
            }
        }
    }
}
