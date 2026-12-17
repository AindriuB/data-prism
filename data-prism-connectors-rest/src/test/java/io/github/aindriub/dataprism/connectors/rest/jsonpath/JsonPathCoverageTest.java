package io.github.aindriub.dataprism.connectors.rest.jsonpath;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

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
                .containsExactly("mismatch $.m OBJECT_WHERE_SCALAR", "uncovered $.m.<undeclared>",
                        "uncovered $.m.<undeclared>");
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
        assertThat(described(walk("{\"a\":{},\"b\":[],\"c\":[[],{}]}", "$.a.x", "$.b[*]", "$.c[*][*]", "$.d")))
                .containsExactly("mismatch $.c[*] OBJECT_WHERE_SCALAR");
        assertThat(walk("{\"a\":{},\"b\":[]}", "$.a", "$.b")).extracting(JsonPathCoverageTest::describe)
                .containsExactly("mismatch $.a OBJECT_WHERE_SCALAR");
        assertThat(described(walk("{}"))).containsExactly("uncovered $");
        assertThat(described(walk("[]"))).containsExactly("uncovered $");
    }

    /** One row per cell of amendment 4's table: node kind, column, tree, paths, expected reports. */
    static Stream<Arguments> tableCells() {
        String[] none = {};
        return Stream.of(
                // scalar
                row("scalar/leaf", "{\"x\":5}", new String[] {"$.x"}, "covered $.x by $.x"),
                row("scalar/descends", "{\"x\":5}", new String[] {"$.x.y"}, "mismatch $.x SCALAR_WHERE_CONTAINER"),
                row("scalar/undeclared", "{\"x\":5}", new String[] {"$.z"}, "uncovered $.<undeclared>"),
                // null
                row("null/leaf", "{\"x\":null}", new String[] {"$.x"}, "covered $.x by $.x"),
                row("null/descends", "{\"x\":null}", new String[] {"$.x.y"}, "mismatch $.x NULL_WHERE_CONTAINER"),
                row("null/undeclared", "{\"x\":null}", new String[] {"$.z"}, "uncovered $.<undeclared>"),
                // empty object
                row("emptyObject/leaf", "{\"x\":{}}", new String[] {"$.x"}, "mismatch $.x OBJECT_WHERE_SCALAR"),
                row("emptyObject/descends", "{\"x\":{}}", new String[] {"$.x.y"}),
                row("emptyObject/undeclared", "{\"x\":{}}", new String[] {"$.z"}, "uncovered $.<undeclared>"),
                // object with members
                row("object/leaf", "{\"x\":{\"y\":1}}", new String[] {"$.x"},
                        "mismatch $.x OBJECT_WHERE_SCALAR", "uncovered $.x.<undeclared>"),
                row("object/descends", "{\"x\":{\"y\":1,\"w\":2}}", new String[] {"$.x.y"},
                        "covered $.x.y by $.x.y", "uncovered $.x.<undeclared>"),
                row("object/undeclared", "{\"x\":{\"y\":1}}", new String[] {"$.z"}, "uncovered $.<undeclared>.<undeclared>"),
                // empty array
                row("emptyArray/leaf", "{\"x\":[]}", new String[] {"$.x"}),
                row("emptyArray/descends", "{\"x\":[]}", new String[] {"$.x[*].y"}),
                row("emptyArray/undeclared", "{\"x\":[]}", new String[] {"$.z"}, "uncovered $.<undeclared>"),
                // array holding no object
                row("array/leaf", "{\"x\":[1,2]}", new String[] {"$.x"}, "covered $.x[*] by $.x", "covered $.x[*] by $.x"),
                row("array/descends", "{\"x\":[1,2]}", new String[] {"$.x[*]"},
                        "covered $.x[*] by $.x[*]", "covered $.x[*] by $.x[*]"),
                row("array/undeclared", "{\"x\":[1,2]}", new String[] {"$.z"},
                        "uncovered $.<undeclared>[*]", "uncovered $.<undeclared>[*]"),
                // array holding an object
                row("arrayWithObject/leaf", "{\"x\":[1,{\"k\":2}]}", new String[] {"$.x"},
                        "mismatch $.x ARRAY_HOLDING_OBJECT", "uncovered $.x[*]", "uncovered $.x[*].<undeclared>"),
                row("arrayWithObject/descends", "{\"x\":[1,{\"k\":2}]}", new String[] {"$.x[*].k"},
                        "mismatch $.x[*] SCALAR_WHERE_CONTAINER", "covered $.x[*].k by $.x[*].k"),
                row("arrayWithObject/undeclared", "{\"x\":[1,{\"k\":2}]}", new String[] {"$.z"},
                        "uncovered $.<undeclared>[*]", "uncovered $.<undeclared>[*].<undeclared>"),
                row("emptyObject/rootOfEmptySet", "{}", none, "uncovered $"),
                row("emptyArray/rootOfEmptySet", "[]", none, "uncovered $"));
    }

    private static Arguments row(String name, String json, String[] paths, String... expected) {
        return Arguments.of(name, json, paths, expected);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tableCells")
    void everyCellOfTheContractTableGivesItsReports(String name, String json, String[] paths, String[] expected) {
        assertThat(described(walk(json, paths))).as(name).containsExactly(expected);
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

    /** A declared path with the number of its steps consumed on the way to a position. */
    private record Progress(JsonPath path, int consumed) {
        boolean atLeaf() {
            return consumed == path.steps().size();
        }

        /** Only {@code [*]} steps remain, so the position holds scalars or arrays of scalars. */
        boolean expectsScalars() {
            return path.steps().subList(consumed, path.steps().size()).stream()
                    .allMatch(s -> s instanceof JsonPath.Step.Wildcard);
        }

        /** Some key follows only {@code [*]} steps, so the position also holds objects. */
        boolean wildcardsThenKey() {
            for (var step : path.steps().subList(consumed, path.steps().size())) {
                if (step instanceof JsonPath.Step.Key) {
                    return true;
                }
            }
            return false;
        }

        Progress through(Object step) {
            if (atLeaf()) {
                return null;
            }
            var next = path.steps().get(consumed);
            boolean ok = next instanceof JsonPath.Step.Key k ? step instanceof String s && s.equals(k.name())
                    : step instanceof Integer;
            return ok ? new Progress(path, consumed + 1) : null;
        }
    }

    private static boolean holdsObject(JsonNode n) {
        for (JsonNode child : n) {
            if (child.isObject() || child.isArray() && holdsObject(child)) {
                return true;
            }
        }
        return false;
    }

    private static List<Progress> step(List<Progress> state, Object step) {
        List<Progress> out = new ArrayList<>();
        for (Progress p : state) {
            Progress next = p.through(step);
            if (next != null) {
                out.add(next);
            }
        }
        return out;
    }

    /** The undeclared keys found by the oracle, as the half-open range of reports at or below each. */
    private record Range(int from, int to) {
    }

    /**
     * Independent oracle for amendment 4's table, working on declared paths and positions only.
     * Appends the expected report kinds in document order and the report range of every undeclared key.
     */
    private static void expect(JsonNode n, List<Progress> state, List<String> out, List<Range> undeclaredKeys) {
        boolean leaf = state.stream().anyMatch(Progress::atLeaf);
        boolean undeclared = state.isEmpty();
        boolean scalars = state.stream().anyMatch(Progress::expectsScalars)
                && state.stream().noneMatch(Progress::wildcardsThenKey);
        if (n.isObject()) {
            if (n.isEmpty()) {
                if (undeclared) {
                    out.add("U");
                } else if (scalars) {
                    out.add("M OBJECT_WHERE_SCALAR");
                }
                return;
            }
            if (scalars) {
                out.add("M OBJECT_WHERE_SCALAR");
            }
            for (String name : n.propertyNames()) {
                List<Progress> next = scalars ? List.of() : step(state, name);
                int from = out.size();
                expect(n.get(name), next, out, undeclaredKeys);
                if (next.isEmpty()) {
                    undeclaredKeys.add(new Range(from, out.size()));
                }
            }
        } else if (n.isArray()) {
            if (n.isEmpty()) {
                if (undeclared) {
                    out.add("U");
                }
                return;
            }
            boolean holdsObject = leaf && holdsObject(n);
            if (holdsObject) {
                out.add("M ARRAY_HOLDING_OBJECT");
            }
            for (int i = 0; i < n.size(); i++) {
                List<Progress> next = holdsObject ? List.of() : leaf ? state : step(state, i);
                expect(n.get(i), next, out, undeclaredKeys);
            }
        } else if (undeclared) {
            out.add("U");
        } else if (leaf) {
            out.add("C " + state.stream().filter(Progress::atLeaf).findFirst().orElseThrow().path().canonical());
        } else {
            out.add(n.isNull() ? "M NULL_WHERE_CONTAINER" : "M SCALAR_WHERE_CONTAINER");
        }
    }

    private static String kind(JsonPathCoverage.Finding f) {
        return switch (f) {
            case JsonPathCoverage.Finding.Covered c -> "C " + c.path().canonical();
            case JsonPathCoverage.Finding.Uncovered u -> "U";
            case JsonPathCoverage.Finding.ShapeMismatch m -> "M " + m.shape();
        };
    }

    @Test
    void everyScalarIsReportedExactlyOnceOverAllSmallTrees() {
        List<String> trees = trees(2);
        assertThat(trees.size()).isGreaterThan(500);
        for (String[] paths : PATH_SETS) {
            JsonPathSet set = set(paths);
            List<Progress> start = new ArrayList<>();
            for (String p : paths) {
                start.add(new Progress(((JsonPath.ParseResult.Parsed) JsonPath.parse(p)).path(), 0));
            }
            for (String text : trees) {
                JsonNode tree = JSON.readTree(text);
                List<String> actual = JsonPathCoverage.walk(tree, set).stream()
                        .map(JsonPathCoverageTest::kind).toList();
                List<String> expected = new ArrayList<>();
                List<Range> undeclaredKeys = new ArrayList<>();
                expect(tree, start, expected, undeclaredKeys);
                String context = String.join(",", paths) + " over " + text;
                assertThat(actual).as(context).isEqualTo(expected);
                // No response with an undeclared key gives only covered reports.
                for (Range r : undeclaredKeys) {
                    assertThat(actual.subList(r.from(), r.to())).as(context)
                            .isNotEmpty().anyMatch(k -> !k.startsWith("C "));
                }
            }
        }
    }
}
