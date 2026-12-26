package io.github.aindriub.dataprism.orchestration.truncation;

import io.github.aindriub.dataprism.orchestration.ResponseSize;
import io.github.aindriub.dataprism.orchestration.links.IssuedLink;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

import static io.github.aindriub.dataprism.orchestration.ResponseSize.add;

/**
 * Cuts one source's scrubbed tree to its caps, between records and never inside one. A record is the top-level
 * object or an object element of an array; only whole elements of arrays of objects are removed, and what is
 * kept of an array is a prefix. The input is never changed.
 */
public final class SourceTruncation {
    public static final int MAX_PATH_BYTES = 64;

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final String TOO_MANY_RECORDS = "TOO_MANY_RECORDS";
    private static final String RESPONSE_TOO_LARGE = "RESPONSE_TOO_LARGE";
    /** As long as an ISO-8601 instant gets. */
    private static final String LONGEST_EXPIRY = "9999-12-31T23:59:59.999999999Z";

    private SourceTruncation() { }

    /**
     * @param maxRecords    records one source may contribute
     * @param maxBytes      size of {@code entity} plus {@code _truncated}
     * @param target        the source label each {@code next} carries
     * @param maxLinkLength the configured link {@code max-length}, at which each {@code next} is counted
     * @param mayShow       whether an array's path may appear in a result
     */
    public record Bounds(int maxRecords, int maxBytes, String target, int maxLinkLength, Predicate<String> mayShow) {
        public Bounds {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(mayShow, "mayShow");
        }
    }

    /** A marker that still lacks its {@code next}. */
    public record Cut(String path, int kept, int omitted, TruncationReason reason) {
        public TruncationMarker marker(IssuedLink next) {
            return new TruncationMarker(path, kept, omitted, reason, next);
        }
    }

    /** What {@link #cut} answers. */
    public sealed interface Result permits Fits, Truncated, CannotCut { }

    /** What {@link #page} answers. */
    public sealed interface Slice permits Page, NoSuchArray, CannotCut { }

    public record Fits(ObjectNode entity) implements Result { }

    /** @param cuts in ascending path order */
    public record Truncated(ObjectNode entity, List<Cut> cuts) implements Result { }

    /** @param code {@code TOO_MANY_RECORDS} or {@code RESPONSE_TOO_LARGE}; it names no value and no path */
    public record CannotCut(String code) implements Result, Slice { }

    /**
     * @param kept records of the paged array in this page; the next one starts at the offset plus this
     * @param last whether no record of the paged array remains
     * @param cuts in ascending path order: the paged array's when records remain, and one for each array cut
     *             inside a record returned alone
     */
    public record Page(ObjectNode entity, int kept, boolean last, List<Cut> cuts) implements Slice { }

    public record NoSuchArray() implements Slice { }

    /** An array of objects whose records are being taken into {@code into}. */
    private static final class Open {
        private final String path;
        private final JsonNode from;
        private final ArrayNode into;
        private int next;

        private Open(String path, JsonNode from, ArrayNode into) {
            this.path = path;
            this.from = from;
            this.into = into;
        }
    }

    public static Result cut(ObjectNode tree, Bounds bounds) {
        if (ResponseSize.records(tree) <= bounds.maxRecords() && ResponseSize.tree(tree) <= bounds.maxBytes()) {
            return new Fits(tree);
        }
        List<Open> open = new ArrayList<>();
        ObjectNode kept = ownPart(tree, "", open);
        List<Cut> cuts = new ArrayList<>();
        CannotCut refused = fill(open, ResponseSize.records(kept), ResponseSize.tree(kept), 0, 0, cuts, bounds);
        if (refused != null) return refused;
        cuts.sort(Comparator.comparing(Cut::path));
        return new Truncated(kept, List.copyOf(cuts));
    }

    /**
     * Takes records into the open arrays in turn until each is complete or closed, and adds a cut for each
     * closed one. This is the only place that decides what closes an array inside a record.
     *
     * @param records        records already in the result
     * @param bytes          their size
     * @param reservedCount  markers already needed for arrays outside {@code open}
     * @param reservedBytes  the size of those markers
     * @return why nothing can be returned, or {@code null}
     */
    private static CannotCut fill(List<Open> open, long records, long bytes, long reservedCount, long reservedBytes,
                                  List<Cut> cuts, Bounds bounds) {
        // Every array with records left has its marker's size reserved, at the longest it can be.
        long markers = reservedCount + open.size();
        long markerBytes = reservedBytes;
        Map<String, Integer> paths = new HashMap<>();
        for (Open array : open) {
            markerBytes += markerBytes(array.path, array.from.size(), bounds);
            paths.merge(array.path, 1, Integer::sum);
        }
        if (records > bounds.maxRecords()) return new CannotCut(TOO_MANY_RECORDS);
        if (add(bytes, arrayBytes(markers, markerBytes)) > bounds.maxBytes()) return new CannotCut(RESPONSE_TOO_LARGE);

        while (!open.isEmpty()) {
            List<Open> round = new ArrayList<>(open);
            round.sort(Comparator.comparing(array -> array.path));
            for (Open array : round) {
                List<Open> children = new ArrayList<>();
                ObjectNode record = ownPart(array.from.get(array.next), array.path + "[" + array.next + "]",
                        children);
                long nextRecords = records + ResponseSize.records(record);
                long nextBytes = add(add(bytes, ResponseSize.tree(record)), array.next > 0 ? 1 : 0);
                boolean last = array.next + 1 == array.from.size();
                long nextMarkers = markers + children.size() - (last ? 1 : 0);
                long nextMarkerBytes = markerBytes - (last ? markerBytes(array.path, array.from.size(), bounds) : 0);
                for (Open child : children) {
                    nextMarkerBytes += markerBytes(child.path, child.from.size(), bounds);
                }
                if (nextRecords > bounds.maxRecords()
                        || add(nextBytes, arrayBytes(nextMarkers, nextMarkerBytes)) > bounds.maxBytes()) {
                    // Closed for good, so what was taken stays a prefix.
                    cuts.add(new Cut(array.path, array.next, array.from.size() - array.next,
                            nextRecords > bounds.maxRecords()
                                    ? TruncationReason.RECORD_CAP : TruncationReason.SIZE_CAP));
                    open.remove(array);
                    continue;
                }
                array.into.add(record);
                array.next++;
                records = nextRecords;
                bytes = nextBytes;
                markers = nextMarkers;
                markerBytes = nextMarkerBytes;
                if (last) open.remove(array);
                for (Open child : children) {
                    open.add(child);
                    paths.merge(child.path, 1, Integer::sum);
                }
            }
        }
        for (Cut cut : cuts) {
            if (paths.get(cut.path()) > 1 || !showable(cut.path(), bounds)) return new CannotCut(RESPONSE_TOO_LARGE);
        }
        return null;
    }

    /**
     * The records of one array from {@code offset}, under their ancestors and with no sibling field. They are
     * whole, except that a first record that does not fit is returned alone and cut.
     *
     * @param pageSize the most records of this array to return; the bounds apply too
     */
    public static Slice page(ObjectNode tree, String path, int offset, int pageSize, Bounds bounds) {
        if (offset < 0 || pageSize < 1) {
            throw new IllegalArgumentException("offset is never negative and pageSize is positive");
        }
        List<List<Object>> found = new ArrayList<>();
        List<JsonNode> arrays = new ArrayList<>();
        find(tree, "", path, new ArrayDeque<>(), found, arrays);
        if (found.isEmpty()) return new NoSuchArray();
        if (found.size() > 1 || !showable(path, bounds)) return new CannotCut(RESPONSE_TOO_LARGE);

        JsonNode from = arrays.getFirst();
        ObjectNode entity = NODES.objectNode();
        ArrayNode into = skeleton(entity, found.getFirst());
        long records = ResponseSize.records(entity);
        long bytes = ResponseSize.tree(entity);
        if (records > bounds.maxRecords()) return new CannotCut(TOO_MANY_RECORDS);
        if (bytes > bounds.maxBytes()) return new CannotCut(RESPONSE_TOO_LARGE);

        int start = Math.min(offset, from.size());
        int end = (int) Math.min((long) start + pageSize, from.size());
        // With nothing left over there is no marker to make room for.
        if (end == from.size()) {
            long allRecords = records;
            long allBytes = add(bytes, Math.max(0, end - start - 1));
            for (int i = start; i < end; i++) {
                allRecords += ResponseSize.records(from.get(i));
                allBytes = add(allBytes, ResponseSize.tree(from.get(i)));
            }
            if (allRecords <= bounds.maxRecords() && allBytes <= bounds.maxBytes()) {
                for (int i = start; i < end; i++) into.add(from.get(i).deepCopy());
                return new Page(entity, end - start, true, List.of());
            }
        }
        long markerBytes = markerBytes(path, from.size(), bounds);
        long marker = arrayBytes(1, markerBytes);
        TruncationReason reason = TruncationReason.RECORD_CAP;
        int next = start;
        for (; next < end; next++) {
            JsonNode record = from.get(next);
            long nextRecords = records + ResponseSize.records(record);
            long nextBytes = add(add(bytes, ResponseSize.tree(record)), next > start ? 1 : 0);
            if (nextRecords > bounds.maxRecords()) break;
            if (add(nextBytes, marker) > bounds.maxBytes()) {
                reason = TruncationReason.SIZE_CAP;
                break;
            }
            into.add(record.deepCopy());
            records = nextRecords;
            bytes = nextBytes;
        }
        List<Cut> cuts = new ArrayList<>();
        if (next == start && start < from.size()) {
            // The first record does not fit whole: it goes alone, cut as cut() does.
            List<Open> open = new ArrayList<>();
            ObjectNode record = ownPart(from.get(start), path + "[" + start + "]", open);
            next = start + 1;
            boolean remains = next < from.size();
            CannotCut refused = fill(open, records + ResponseSize.records(record),
                    add(bytes, ResponseSize.tree(record)), remains ? 1 : 0, remains ? markerBytes : 0, cuts, bounds);
            if (refused != null) return refused;
            into.add(record);
        }
        boolean last = next >= from.size();
        if (!last) cuts.add(new Cut(path, next - start, from.size() - next, reason));
        cuts.sort(Comparator.comparing(Cut::path));
        return new Page(entity, next - start, last, List.copyOf(cuts));
    }

    private static boolean showable(String path, Bounds bounds) {
        return path.getBytes(StandardCharsets.UTF_8).length <= MAX_PATH_BYTES && bounds.mayShow().test(path);
    }

    /** The size of a {@code _truncated} array of {@code count} markers of {@code bytes} in all. */
    private static long arrayBytes(long count, long bytes) {
        return count == 0 ? 0 : add(1 + count, bytes);
    }

    private static long markerBytes(String path, int records, Bounds bounds) {
        var next = new IssuedLink("page", bounds.target(), path, null, null, "x".repeat(bounds.maxLinkLength()),
                LONGEST_EXPIRY);
        var longest = new TruncationMarker(path, records, records, TruncationReason.RECORD_CAP, next);
        return ResponseSize.truncated(List.of(longest)) - 2;
    }

    private static boolean isRecordArray(JsonNode node) {
        if (!node.isArray() || node.isEmpty()) return false;
        for (JsonNode element : node) {
            if (!element.isObject()) return false;
        }
        return true;
    }

    private static String child(String path, String name) {
        return path.isEmpty() ? name : path + "." + name;
    }

    /** A copy of the record with each of its arrays of objects empty and listed in {@code open}. */
    private static ObjectNode ownPart(JsonNode record, String path, List<Open> open) {
        ObjectNode copy = NODES.objectNode();
        for (var field : record.properties()) {
            String at = child(path, field.getKey());
            JsonNode value = field.getValue();
            if (isRecordArray(value)) {
                open.add(new Open(at, value, copy.putArray(field.getKey())));
            } else if (value.isObject()) {
                copy.set(field.getKey(), ownPart(value, at, open));
            } else {
                copy.set(field.getKey(), value.deepCopy());
            }
        }
        return copy;
    }

    /** Collects the steps (field names and element indexes) to every array of objects at {@code wanted}. */
    private static void find(JsonNode record, String path, String wanted, Deque<Object> steps,
                             List<List<Object>> found, List<JsonNode> arrays) {
        for (var field : record.properties()) {
            String at = child(path, field.getKey());
            JsonNode value = field.getValue();
            steps.addLast(field.getKey());
            if (isRecordArray(value)) {
                if (at.equals(wanted)) {
                    found.add(List.copyOf(steps));
                    arrays.add(value);
                }
                for (int i = 0; i < value.size(); i++) {
                    steps.addLast(i);
                    find(value.get(i), at + "[" + i + "]", wanted, steps, found, arrays);
                    steps.removeLast();
                }
            } else if (value.isObject()) {
                find(value, at, wanted, steps, found, arrays);
            }
            steps.removeLast();
        }
    }

    /** Builds the ancestors along {@code steps} into {@code root} and returns the empty array at their end. */
    private static ArrayNode skeleton(ObjectNode root, List<Object> steps) {
        ObjectNode object = root;
        for (int i = 0; i < steps.size() - 1; i++) {
            String name = (String) steps.get(i);
            if (steps.get(i + 1) instanceof Integer) {
                object = object.putArray(name).addObject();
                i++;
            } else {
                object = object.putObject(name);
            }
        }
        return object.putArray((String) steps.getLast());
    }
}
