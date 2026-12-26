package io.github.aindriub.dataprism.orchestration.truncation;

import io.github.aindriub.dataprism.orchestration.ResponseSize;
import io.github.aindriub.dataprism.orchestration.links.IssuedLink;
import io.github.aindriub.dataprism.orchestration.truncation.SourceTruncation.Bounds;
import io.github.aindriub.dataprism.orchestration.truncation.SourceTruncation.CannotCut;
import io.github.aindriub.dataprism.orchestration.truncation.SourceTruncation.Cut;
import io.github.aindriub.dataprism.orchestration.truncation.SourceTruncation.Fits;
import io.github.aindriub.dataprism.orchestration.truncation.SourceTruncation.NoSuchArray;
import io.github.aindriub.dataprism.orchestration.truncation.SourceTruncation.Page;
import io.github.aindriub.dataprism.orchestration.truncation.SourceTruncation.Truncated;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;

class SourceTruncationTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final int LINK = 8;
    private static final int ROOMY = 1_000_000;

    private static Bounds bounds(int records, int bytes) {
        return new Bounds(records, bytes, "carrier", LINK, path -> true);
    }

    private static ObjectNode json(String text) {
        return (ObjectNode) MAPPER.readTree(text);
    }

    private static int length(Object value) {
        return MAPPER.writeValueAsString(value).getBytes(StandardCharsets.UTF_8).length;
    }

    /** {@code {"ref":"R","a":[{"n":0},..],..}} with one array per count. */
    private static ObjectNode arrays(int... counts) {
        ObjectNode root = json("{\"ref\":\"R\"}");
        for (int a = 0; a < counts.length; a++) {
            ArrayNode array = root.putArray(String.valueOf((char) ('a' + a)));
            for (int i = 0; i < counts[a]; i++) array.addObject().put("n", i);
        }
        return root;
    }

    private static Truncated truncated(ObjectNode tree, Bounds bounds) {
        var result = SourceTruncation.cut(tree, bounds);
        assertThat(result).isInstanceOf(Truncated.class);
        return (Truncated) result;
    }

    /** The serialised length of the entity plus the markers, each with a link of the longest length. */
    private static int measured(ObjectNode entity, List<Cut> cuts) {
        if (cuts.isEmpty()) return length(entity);
        var markers = cuts.stream().map(cut -> cut.marker(new IssuedLink("page", "carrier", cut.path(), null, null,
                "x".repeat(LINK), "9999-12-31T23:59:59.999999999Z"))).toList();
        return length(entity) + length(markers);
    }

    @Test
    void aTreeWithinBothCapsIsReturnedUntouched() {
        ObjectNode tree = arrays(3);

        var result = SourceTruncation.cut(tree, bounds(4, length(tree)));

        assertThat(((Fits) result).entity()).isSameAs(tree);
        assertThat(tree).isEqualTo(arrays(3));
    }

    @Test
    void oneRecordOverTheCapIsCut() {
        var result = truncated(arrays(3), bounds(3, ROOMY));

        assertThat(result.entity()).isEqualTo(arrays(2));
        assertThat(result.cuts()).containsExactly(new Cut("a", 2, 1, TruncationReason.RECORD_CAP));
    }

    @Test
    void oneByteOverTheCapIsCut() {
        ObjectNode tree = arrays(60);

        var result = truncated(tree, bounds(100, length(tree) - 1));

        assertThat(result.cuts()).singleElement().satisfies(cut -> {
            assertThat(cut.reason()).isEqualTo(TruncationReason.SIZE_CAP);
            assertThat(cut.kept()).isPositive();
            assertThat(cut.kept() + cut.omitted()).isEqualTo(60);
        });
    }

    @Test
    void theReasonIsTheRecordCapWhenBothCapsApply() {
        ObjectNode tree = arrays(30);
        int bytes = measured(arrays(10), List.of(new Cut("a", 30, 30, TruncationReason.RECORD_CAP)));

        var result = truncated(tree, bounds(11, bytes));

        assertThat(result.cuts()).containsExactly(new Cut("a", 10, 20, TruncationReason.RECORD_CAP));
    }

    @Test
    void scalarsScalarArraysAndNestedObjectsAreNeverChanged() {
        ObjectNode tree = json("{\"note\":\"" + "n".repeat(300) + "\",\"tags\":[\"a\",\"b\",\"c\",\"d\",\"e\"],"
                + "\"where\":{\"town\":\"T\",\"codes\":[1,2,3,4]},\"mixed\":[1,\"x\"],\"empty\":[],"
                + "\"scans\":[{\"n\":1},{\"n\":2},{\"n\":3}]}");

        var result = truncated(tree, bounds(2, ROOMY));

        ObjectNode expected = tree.deepCopy();
        ((ArrayNode) expected.get("scans")).remove(2);
        ((ArrayNode) expected.get("scans")).remove(1);
        assertThat(result.entity()).isEqualTo(expected);
        assertThat(MAPPER.writeValueAsString(result.entity())).isEqualTo(MAPPER.writeValueAsString(expected));
    }

    @Test
    void anArrayInsideANestedObjectIsCutUnderItsDottedPath() {
        ObjectNode tree = json("{\"detail\":{\"label\":\"L\",\"events\":[{\"n\":1},{\"n\":2}]}}");

        var result = truncated(tree, bounds(2, ROOMY));

        assertThat(result.entity()).isEqualTo(json("{\"detail\":{\"label\":\"L\",\"events\":[{\"n\":1}]}}"));
        assertThat(result.cuts()).extracting(Cut::path).containsExactly("detail.events");
    }

    @Test
    void arraysShareTheCapInTurn() {
        for (int cap = 2; cap <= 21; cap++) {
            var result = truncated(arrays(10, 10, 1), bounds(cap, ROOMY));

            int a = result.entity().get("a").size();
            int b = result.entity().get("b").size();
            assertThat(Math.abs(a - b)).as("cap %s", cap).isLessThanOrEqualTo(1);
            assertThat(a + b + result.entity().get("c").size()).isEqualTo(cap - 1);
        }
    }

    @Test
    void nestedArraysOpenUnderTheirIndexedPathAndMarkersAreInPathOrder() {
        ObjectNode tree = json("{\"z\":[{\"n\":1},{\"n\":2},{\"n\":3}],\"routes\":["
                + "{\"id\":1,\"stops\":[{\"s\":1},{\"s\":2},{\"s\":3}]},{\"id\":2,\"stops\":[{\"s\":4}]}]}");

        var result = truncated(tree, bounds(6, ROOMY));

        assertThat(result.entity()).isEqualTo(json("{\"z\":[{\"n\":1},{\"n\":2}],\"routes\":["
                + "{\"id\":1,\"stops\":[{\"s\":1}]},{\"id\":2,\"stops\":[]}]}"));
        assertThat(result.cuts()).extracting(Cut::path)
                .containsExactly("routes[0].stops", "routes[1].stops", "z");
    }

    @Test
    void theMarkersCountAgainstTheSizeCap() {
        ObjectNode tree = arrays(40, 40);

        for (int bytes = 400; bytes < length(tree); bytes += 7) {
            var result = truncated(tree, bounds(500, bytes));
            assertThat(measured(result.entity(), result.cuts())).as("cap %s", bytes).isLessThanOrEqualTo(bytes);
        }
    }

    @Test
    void everyCutKeepsAPrefixAndStaysWithinBothCaps() {
        // Fixed seed, so that a failing case is reproducible.
        var random = new Random(338);
        int cut = 0;
        for (int i = 0; i < 600; i++) {
            ObjectNode tree = record(random, 3);
            ObjectNode original = tree.deepCopy();
            int records = 1 + random.nextInt(30);
            int bytes = 100 + random.nextInt(2000);

            var result = SourceTruncation.cut(tree, bounds(records, bytes));

            assertThat(tree).isEqualTo(original);
            if (result instanceof Truncated(var entity, var cuts)) {
                cut++;
                assertThat(measured(entity, cuts)).isLessThanOrEqualTo(bytes);
                assertThat(records(entity)).isLessThanOrEqualTo(records);
                Map<String, Cut> byPath = new HashMap<>();
                cuts.forEach(c -> byPath.put(c.path(), c));
                assertThat(cuts).extracting(Cut::path).isSorted();
                assertPrefix(original, entity, "", byPath);
                assertThat(byPath).isEmpty();
            }
        }
        assertThat(cut).isGreaterThan(100);
    }

    private static int records(JsonNode node) {
        int records = 0;
        for (JsonNode child : node) records += records(child) + (node.isArray() && child.isObject() ? 1 : 0);
        return node.has("root") ? records + 1 : records;
    }

    private static void assertPrefix(JsonNode original, JsonNode kept, String path, Map<String, Cut> cuts) {
        assertThat(kept.propertyNames()).containsExactlyElementsOf(original.propertyNames());
        for (var field : original.properties()) {
            String at = path.isEmpty() ? field.getKey() : path + "." + field.getKey();
            JsonNode before = field.getValue();
            JsonNode after = kept.get(field.getKey());
            if (before.isArray() && !before.isEmpty() && before.get(0).isObject()) {
                assertThat(after.size()).isLessThanOrEqualTo(before.size());
                for (int i = 0; i < after.size(); i++) {
                    assertPrefix(before.get(i), after.get(i), at + "[" + i + "]", cuts);
                }
                if (after.size() < before.size()) {
                    Cut cut = cuts.remove(at);
                    assertThat(cut).as(at).isNotNull();
                    assertThat(cut.kept()).isEqualTo(after.size());
                    assertThat(cut.kept() + cut.omitted()).isEqualTo(before.size());
                }
            } else if (before.isObject()) {
                assertPrefix(before, after, at, cuts);
            } else {
                assertThat(after).isEqualTo(before);
            }
        }
    }

    private static ObjectNode record(Random random, int depth) {
        ObjectNode record = json("{}").put("id", random.nextInt(1000));
        if (depth == 3) record.put("root", true);
        if (random.nextBoolean()) record.putArray("tags").add("t").add(random.nextInt(9));
        if (random.nextInt(4) == 0) {
            ObjectNode meta = record.putObject("meta").put("m", "v");
            if (depth > 0) {
                ArrayNode notes = meta.putArray("notes");
                for (int i = random.nextInt(3); i > 0; i--) notes.add(record(random, 0));
            }
        }
        for (int a = depth == 0 ? 0 : random.nextInt(3); a > 0; a--) {
            ArrayNode array = record.putArray("list" + a);
            for (int i = random.nextInt(depth == 3 ? 12 : 4); i > 0; i--) array.add(record(random, depth - 1));
        }
        return record;
    }

    private static void assertCannotCut(ObjectNode tree, Bounds bounds, String code) {
        assertThat(SourceTruncation.cut(tree, bounds)).isEqualTo(new CannotCut(code));
    }

    @Test
    void aTopLevelOwnPartOverACapCannotBeCut() {
        assertCannotCut(json("{\"note\":\"" + "n".repeat(300) + "\"}"), bounds(10, 200), "RESPONSE_TOO_LARGE");
        // Objects in a mixed array are records that belong to the top level and cannot be removed.
        assertCannotCut(json("{\"mixed\":[{},{},1]}"), bounds(2, ROOMY), "TOO_MANY_RECORDS");
    }

    @Test
    void aPathOverSixtyFourBytesCannotBeMarked() {
        String longest = "p".repeat(64);
        String over = "é".repeat(32) + "p";
        assertThat(truncated(json("{\"" + longest + "\":[{},{}]}"), bounds(2, ROOMY)).cuts())
                .extracting(Cut::path).containsExactly(longest);

        assertCannotCut(json("{\"" + over + "\":[{},{}]}"), bounds(2, ROOMY), "RESPONSE_TOO_LARGE");
    }

    @Test
    void aLongPathThatNeedsNoMarkerIsNoObstacle() {
        String over = "p".repeat(65);
        var result = truncated(json("{\"" + over + "\":[{}],\"z\":[{},{},{}]}"), bounds(3, ROOMY));

        assertThat(result.cuts()).extracting(Cut::path).containsExactly("z");
    }

    @Test
    void aPathThatMayNotBeShownCannotBeMarked() {
        var hidden = new Bounds(2, ROOMY, "carrier", LINK, path -> !path.equals("a"));

        assertCannotCut(arrays(3), hidden, "RESPONSE_TOO_LARGE");
    }

    @Test
    void twoArraysUnderOnePathCannotBeMarked() {
        assertCannotCut(json("{\"a.b\":[{},{}],\"a\":{\"b\":[{},{}]}}"), bounds(2, ROOMY), "RESPONSE_TOO_LARGE");
    }

    @Test
    void aPageHoldsOnlyTheArrayFromTheOffset() {
        ObjectNode tree = arrays(10, 3);

        var page = (Page) SourceTruncation.page(tree, "a", 2, 3, bounds(100, ROOMY));

        assertThat(page.entity()).isEqualTo(json("{\"a\":[{\"n\":2},{\"n\":3},{\"n\":4}]}"));
        assertThat(page.kept()).isEqualTo(3);
        assertThat(page.last()).isFalse();
        assertThat(page.cuts()).containsExactly(new Cut("a", 3, 5, TruncationReason.RECORD_CAP));
    }

    @Test
    void theLastPageSaysThatNothingRemains() {
        var page = (Page) SourceTruncation.page(arrays(5), "a", 3, 3, bounds(100, ROOMY));

        assertThat(page.entity()).isEqualTo(json("{\"a\":[{\"n\":3},{\"n\":4}]}"));
        assertThat(page.last()).isTrue();
        assertThat(page.cuts()).isEmpty();
        assertThat(SourceTruncation.page(arrays(5), "a", 9, 3, bounds(100, ROOMY)))
                .isEqualTo(new Page(json("{\"a\":[]}"), 0, true, List.of()));
    }

    @Test
    void aPageOfANestedArrayKeepsOneElementPerAncestor() {
        ObjectNode tree = json("{\"ref\":\"R\",\"routes\":[{\"id\":0},{\"id\":1,\"leg\":{\"x\":1,"
                + "\"stops\":[{\"s\":1},{\"s\":2},{\"s\":3}]},\"other\":[{}]}]}");

        var page = (Page) SourceTruncation.page(tree, "routes[1].leg.stops", 1, 5, bounds(100, ROOMY));

        assertThat(page.entity()).isEqualTo(json("{\"routes\":[{\"leg\":{\"stops\":[{\"s\":2},{\"s\":3}]}}]}"));
        assertThat(page.kept()).isEqualTo(2);
    }

    @Test
    void aPageStaysWithinTheSizeCapWithItsMarker() {
        ObjectNode tree = arrays(60);
        for (int bytes = 200; bytes < 500; bytes += 13) {
            var page = (Page) SourceTruncation.page(tree, "a", 1, 60, bounds(100, bytes));

            assertThat(page.kept()).isPositive();
            assertThat(measured(page.entity(), page.cuts())).isLessThanOrEqualTo(bytes);
            assertThat(page.cuts()).extracting(Cut::reason).containsExactly(TruncationReason.SIZE_CAP);
        }
    }

    @Test
    void aPageStaysWithinTheRecordCap() {
        var page = (Page) SourceTruncation.page(arrays(9), "a", 0, 9, bounds(4, ROOMY));

        assertThat(page.kept()).isEqualTo(3);
    }

    @Test
    void aPageThatCannotAdvanceCannotBeCut() {
        ObjectNode tree = json("{\"a\":[{\"v\":\"" + "v".repeat(300) + "\"},{}]}");

        assertThat(SourceTruncation.page(tree, "a", 0, 5, bounds(100, 200)))
                .isEqualTo(new CannotCut("RESPONSE_TOO_LARGE"));
        assertThat(SourceTruncation.page(tree, "a", 0, 5, bounds(1, ROOMY)))
                .isEqualTo(new CannotCut("TOO_MANY_RECORDS"));
        assertThat(SourceTruncation.page(tree, "a", 0, 5,
                new Bounds(100, ROOMY, "carrier", LINK, path -> false)))
                .isEqualTo(new CannotCut("RESPONSE_TOO_LARGE"));
    }

    @Test
    void aLastPageThatFitsOnlyWithoutAMarkerIsNotTruncated() {
        ObjectNode expected = json("{\"a\":[{\"n\":3},{\"n\":4}]}");

        var page = SourceTruncation.page(arrays(5), "a", 3, 3, bounds(100, length(expected)));

        assertThat(page).isEqualTo(new Page(expected, 2, true, List.of()));
    }

    @Test
    void aCompletedArrayGivesItsMarkerRoomToTheOthers() {
        ObjectNode tree = arrays(1, 60);
        ObjectNode expected = arrays(1, 20);
        var reserved = new Cut("b", 60, 60, TruncationReason.RECORD_CAP);
        // The size with b's marker at its longest and none for the finished a.
        int bytes = measured(expected, List.of(reserved));

        var result = truncated(tree, bounds(500, bytes));

        assertThat(result.entity()).isEqualTo(expected);
    }

    @Test
    void aSourceWhoseArraysNeedMoreMarkerRoomThanThereIsIsRefused() {
        ObjectNode tree = arrays(1, 1, 1, 1, 1, 1);
        tree.putArray("z").addObject().put("v", "v".repeat(900));

        // Every array but z would fit whole; the refusal is kept all the same.
        assertCannotCut(tree, bounds(100, 800), "RESPONSE_TOO_LARGE");
    }

    @Test
    void aFirstRecordThatDoesNotFitWholeIsReturnedAloneAndCut() {
        ObjectNode tree = json("{\"routes\":[{\"id\":0},{\"id\":1,\"stops\":[{\"s\":1},{\"s\":2},{\"s\":3}]},"
                + "{\"id\":2}]}");

        var page = SourceTruncation.page(tree, "routes", 1, 5, bounds(3, ROOMY));

        assertThat(page).isEqualTo(new Page(json("{\"routes\":[{\"id\":1,\"stops\":[{\"s\":1}]}]}"), 1, false,
                List.of(new Cut("routes", 1, 1, TruncationReason.RECORD_CAP),
                        new Cut("routes[1].stops", 1, 2, TruncationReason.RECORD_CAP))));
    }

    @Test
    void aCutRecordThatEndsItsArrayIsTheLastPage() {
        ObjectNode tree = json("{\"routes\":[{\"stops\":[{\"s\":1},{\"s\":2}]}]}");

        var page = (Page) SourceTruncation.page(tree, "routes", 0, 5, bounds(3, ROOMY));

        assertThat(page.last()).isTrue();
        assertThat(page.cuts()).extracting(Cut::path).containsExactly("routes[0].stops");
    }

    @Test
    void anUnmeasurableValueNeverPassesTheSizeCap() {
        ObjectNode records = json("{}");
        ArrayNode array = records.putArray("a");
        for (int i = 0; i < 3; i++) array.addObject().putPOJO("scan", new byte[100_000]);
        ObjectNode own = arrays(3);
        own.putPOJO("scan", new byte[100_000]);

        assertThat(truncated(records, bounds(100, 5000)).entity()).isEqualTo(json("{\"a\":[]}"));
        assertThat(SourceTruncation.page(records, "a", 0, 9, bounds(100, 5000)))
                .isEqualTo(new CannotCut("RESPONSE_TOO_LARGE"));
        assertCannotCut(own, bounds(100, 5000), "RESPONSE_TOO_LARGE");
    }

    @Test
    void followingEveryMarkerGivesEveryRecordBackOnceAndInOrder() {
        long seed = ThreadLocalRandom.current().nextLong();
        try {
            var random = new Random(seed);
            int completed = 0;
            int nestedThroughAPage = 0;
            for (int i = 0; i < 600; i++) {
                ObjectNode tree = record(random, 3);
                Bounds bounds = bounds(4 + random.nextInt(20), 400 + random.nextInt(2000));
                if (!(SourceTruncation.cut(tree, bounds) instanceof Truncated(var entity, var cuts))) continue;
                var pending = new ArrayDeque<Follow>();
                cuts.forEach(cut -> pending.add(new Follow(cut.path(), cut.kept())));
                boolean refused = false;
                for (int step = 0; !pending.isEmpty() && !refused; step++) {
                    assertThat(step).isLessThan(2000);
                    Follow follow = pending.removeFirst();
                    var slice = SourceTruncation.page(tree, follow.path(), follow.offset(),
                            1 + random.nextInt(5), bounds);
                    if (!(slice instanceof Page page)) {
                        assertThat(slice).isInstanceOf(CannotCut.class);
                        refused = true;
                        continue;
                    }
                    assertThat(measured(page.entity(), page.cuts())).isLessThanOrEqualTo(bounds.maxBytes());
                    assertThat(ResponseSize.records(page.entity())).isLessThanOrEqualTo(bounds.maxRecords());
                    assertThat(page.kept()).isPositive();
                    assertThat(page.cuts()).extracting(Cut::path).isSorted();
                    ArrayNode into = arrayAt(entity, follow.path());
                    assertThat(into.size()).isEqualTo(follow.offset());
                    into.addAll(arrayAt(page.entity(), unindexed(follow.path())));
                    boolean remains = false;
                    for (Cut cut : page.cuts()) {
                        if (cut.path().equals(follow.path())) {
                            remains = true;
                            pending.add(new Follow(cut.path(), follow.offset() + cut.kept()));
                        } else {
                            assertThat(cut.path()).startsWith(follow.path() + "[" + follow.offset() + "].");
                            nestedThroughAPage++;
                            pending.add(new Follow(cut.path(), cut.kept()));
                        }
                    }
                    assertThat(page.last()).isEqualTo(!remains);
                }
                if (!refused) {
                    completed++;
                    assertThat(entity).isEqualTo(tree);
                }
            }
            assertThat(completed).isGreaterThan(50);
            assertThat(nestedThroughAPage).isGreaterThan(20);
        } catch (AssertionError | RuntimeException failure) {
            throw new AssertionError("seed " + seed + ": " + failure.getMessage(), failure);
        }
    }

    private record Follow(String path, int offset) { }

    /** The same path into a page, which holds one element per ancestor. */
    private static String unindexed(String path) {
        return path.replaceAll("\\[\\d+]", "[0]");
    }

    private static ArrayNode arrayAt(ObjectNode root, String path) {
        JsonNode node = root;
        for (String step : path.split("\\.")) {
            int bracket = step.indexOf('[');
            node = bracket < 0 ? node.get(step)
                    : node.get(step.substring(0, bracket))
                            .get(Integer.parseInt(step.substring(bracket + 1, step.length() - 1)));
        }
        return (ArrayNode) node;
    }

    @Test
    void aPathThatNamesNoArrayOfObjectsIsAnsweredAsSuch() {
        ObjectNode tree = json("{\"tags\":[\"a\"],\"a\":[{\"n\":1}]}");
        List<String> paths = new ArrayList<>(List.of("tags", "b", "a[0]", "a[1].x"));

        for (String path : paths) {
            assertThat(SourceTruncation.page(tree, path, 0, 1, bounds(100, ROOMY))).isEqualTo(new NoSuchArray());
        }
    }
}
