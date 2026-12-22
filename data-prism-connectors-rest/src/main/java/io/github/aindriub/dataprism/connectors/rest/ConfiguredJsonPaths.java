package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.connectors.rest.jsonpath.JsonPath;
import io.github.aindriub.dataprism.connectors.rest.jsonpath.JsonPathSet;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import io.github.aindriub.dataprism.core.model.StrictYaml;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Turns a source's {@code fields:} keys into the plan the core engine scrubs by: one marker class per
 * distinct object position, and the field metadata of each position.
 *
 * <p>A key is a restricted JSONPath, or a bare property name, read as {@code $.name}. Every refusal here
 * is a {@link StartupRefusalException} that names the source and the configured key and never a
 * value.
 */
final class ConfiguredJsonPaths {

    static final String NULL_KEY = "JSON_PATH_NULL_KEY";
    static final String MALFORMED = "JSON_PATH_MALFORMED";
    static final String RECURSIVE_DESCENT = "JSON_PATH_RECURSIVE_DESCENT";
    static final String FILTER = "JSON_PATH_FILTER";
    static final String UNION = "JSON_PATH_UNION";
    static final String INDEX = "JSON_PATH_INDEX";
    static final String SLICE = "JSON_PATH_SLICE";
    static final String UNSUPPORTED = "JSON_PATH_UNSUPPORTED";
    static final String DUPLICATE = "JSON_PATH_DUPLICATE";
    static final String LEAF_CROSSED = "JSON_PATH_LEAF_CROSSED";
    static final String NOT_A_FIELD = "JSON_PATH_NOT_A_FIELD";
    static final String OBJECT_IN_NESTED_ARRAY = "JSON_PATH_OBJECT_IN_NESTED_ARRAY";
    static final String MIXED_ARRAY_SHAPE = "JSON_PATH_MIXED_ARRAY_SHAPE";
    static final String TOO_MANY_OBJECTS = "JSON_PATH_TOO_MANY_OBJECTS";
    static final String TOO_DEEP = "JSON_PATH_TOO_DEEP";
    static final String RESERVED_KEY = "JSON_PATH_RESERVED_KEY";
    static final String CHAINABLE_WILDCARD = "JSON_PATH_CHAINABLE_WILDCARD";
    static final String SUBJECT_INVALID = "JSON_SOURCE_SUBJECT_INVALID";

    /**
     * The most steps a path may have after {@code $}; each name and each {@code [*]} is one. The final scan of
     * the whole response gives up on a tree nested deeper than this allows; a test shows the two agree.
     */
    static final int MAX_STEPS = 15;

    /** The root key a nested subject is copied to before scrubbing, so every object inherits it. */
    static final String HOIST_KEY = "$dataprism.subject";

    private static final Pattern BARE_NAME = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

    private ConfiguredJsonPaths() {
    }

    /** One member of an object position: a leaf field, or a container with an object and/or element side. */
    sealed interface Member {
        String name();

        FieldMetadata md();
    }

    /** A scalar field, or an array of scalars; {@code depth} counts its trailing {@code [*]} steps. */
    record Leaf(String name, FieldMetadata md, int depth) implements Member {
    }

    /** A field holding an object, an array of objects or both; either side may be null. */
    record Container(String name, FieldMetadata md, Obj object, Obj element) implements Member {
    }

    /** One object position: its marker class (null for the root) and members in name order. */
    record Obj(Class<?> token, List<Member> members) {
    }

    /**
     * @param root       the root position
     * @param byToken    each non-root position's field metadata, by marker class
     * @param rootFields the root's field metadata, with the hoisted subject when the subject is nested
     * @param subject    the subject's field metadata, as declared
     * @param hoist      whether the subject is nested, so it must be copied to {@link #HOIST_KEY}
     * @param subjectPath the subject's key steps
     * @param set        the path set the coverage walk checks a response against
     */
    record Compiled(Obj root, Map<Class<?>, List<FieldMetadata>> byToken, List<FieldMetadata> rootFields,
                    FieldMetadata subject, boolean hoist, List<String> subjectPath, JsonPathSet set) {
    }

    /**
     * @param where   the source and key, for {@link StartupRefusalException#where}
     * @param subject the same in words, which begins the message
     */
    static StartupRefusalException refusal(String code, String where, String subject, String text) {
        return new StartupRefusalException(code, where, subject + " " + text);
    }

    /** The path a key names: a bare name is {@code $.name}. */
    static JsonPath parse(String sourceName, Object key) {
        return parse(sourceName, key, "field key");
    }

    /** @param what what the key is, for the message */
    static JsonPath parse(String sourceName, Object key, String what) {
        String where = "json source " + StrictYaml.shown(sourceName);
        if (key == null) {
            throw refusal(NULL_KEY, ConfiguredJsonSources.at(sourceName, "fields"), where, "has a " + what + " that is empty; write a path such as $.name");
        }
        String text = String.valueOf(key);
        JsonPath.ParseResult parsed = JsonPath.parse(BARE_NAME.matcher(text).matches() ? "$." + text : text);
        if (parsed instanceof JsonPath.ParseResult.Refused refused) {
            String code = switch (refused.reason()) {
                case RECURSIVE_DESCENT -> RECURSIVE_DESCENT;
                case FILTER -> FILTER;
                case UNION -> UNION;
                case INDEX, NEGATIVE_INDEX -> INDEX;
                case SLICE -> SLICE;
                case FUNCTION_CALL -> UNSUPPORTED;
                default -> MALFORMED;
            };
            // A field key is a name and is repeated; any other path is a configured value and is not.
            boolean fieldKey = what.equals("field key");
            throw refusal(code, ConfiguredJsonSources.at(sourceName, fieldKey ? text : what),
                    where + " " + what + (fieldKey ? " '" + StrictYaml.shown(text) + "'" : ""),
                    "is not a supported path: " + refused.message());
        }
        return ((JsonPath.ParseResult.Parsed) parsed).path();
    }

    /**
     * A subject key in the dotted form a {@code ChainableField} carries ({@code account.ref}), or null when it
     * holds a {@code [*]} or a key the dotted form cannot spell.
     */
    static String chainablePath(String key) {
        JsonPath.ParseResult parsed = JsonPath.parse(BARE_NAME.matcher(key).matches() ? "$." + key : key);
        if (!(parsed instanceof JsonPath.ParseResult.Parsed ok) || !keysOnly(ok.path())) {
            return null;
        }
        List<String> names = names(ok.path());
        return names.stream().allMatch(n -> BARE_NAME.matcher(n).matches()) ? String.join(".", names) : null;
    }

    /** Whether a path has no {@code [*]}. */
    static boolean keysOnly(JsonPath path) {
        return path.steps().stream().allMatch(s -> s instanceof JsonPath.Step.Key);
    }

    private static List<String> names(JsonPath path) {
        return path.steps().stream().map(s -> ((JsonPath.Step.Key) s).name()).toList();
    }

    /** One entry of the trie that groups the paths by position. */
    private static final class Node {
        final Map<String, Node> keys = new TreeMap<>();
        Node wildcard;
        JsonPath path;
        FieldMetadata md;
    }

    private record Entry(String key, JsonPath path, FieldMetadata md) {
    }

    static Compiled compile(String sourceName, Map<String, FieldMetadata> fields, String subjectKey) {
        return compile(sourceName, fields, subjectKey, MAX_STEPS);
    }

    /** @param limit the depth bound; only a test passes anything but {@link #MAX_STEPS} */
    static Compiled compile(String sourceName, Map<String, FieldMetadata> fields, String subjectKey, int limit) {
        String where = "json source " + StrictYaml.shown(sourceName);
        List<Entry> entries = new ArrayList<>();
        for (Map.Entry<String, FieldMetadata> e : fields.entrySet()) {
            entries.add(new Entry(e.getKey(), parse(sourceName, e.getKey()), e.getValue()));
        }
        entries.sort(Comparator.comparing((Entry e) -> e.path().canonical()).thenComparing(Entry::key));

        for (Entry e : entries) {
            checkShape(sourceName, e, limit);
        }
        conflicts(sourceName, entries);

        Node top = new Node();
        for (Entry e : entries) {
            Node node = top;
            for (JsonPath.Step step : e.path().steps()) {
                node = step instanceof JsonPath.Step.Key key
                        ? node.keys.computeIfAbsent(key.name(), k -> new Node())
                        : node.wildcard == null ? (node.wildcard = new Node()) : node.wildcard;
            }
            node.path = e.path();
            node.md = e.md();
        }

        String subjectAt = ConfiguredJsonSources.at(sourceName, "subject-json-path");
        String fieldsAt = ConfiguredJsonSources.at(sourceName, "fields");
        JsonPath subject = parse(sourceName, subjectKey, "subject-json-path");
        if (!keysOnly(subject)) {
            throw refusal(SUBJECT_INVALID, subjectAt, where, "subject-json-path must name one value, so it must not contain [*]");
        }
        Entry subjectEntry = entries.stream().filter(e -> e.path().equals(subject)).findFirst().orElse(null);
        if (subjectEntry == null || !subjectEntry.md().internalIdentifier()) {
            throw refusal(SUBJECT_INVALID, subjectAt, where, "subject-json-path must name a field of `fields:` marked"
                    + " identifier: true");
        }
        long identifiers = entries.stream().filter(e -> e.md().internalIdentifier()).count();
        if (identifiers != 1) {
            throw refusal(SUBJECT_INVALID, subjectAt, where, "marks " + identifiers + " fields identifier: true; exactly one"
                    + " is required, and it must be the subject-json-path");
        }

        int[] used = {0};
        Obj root = new Obj(null, members(sourceName, top, used));
        if (used[0] > ConfiguredJsonPathSlots.SIZE) {
            throw refusal(TOO_MANY_OBJECTS, fieldsAt, where, "declares " + used[0] + " distinct object positions in its"
                    + " paths, over this connector's bound of " + ConfiguredJsonPathSlots.SIZE
                    + "; reduce the number of nested objects or model the source Java-first");
        }
        boolean hoist = subject.steps().size() > 1;
        List<FieldMetadata> rootFields = new ArrayList<>(root.members().stream().map(Member::md).toList());
        if (hoist) {
            for (Member m : root.members()) {
                if (m.name().equals(HOIST_KEY)) {
                    throw refusal(RESERVED_KEY, fieldsAt, where, "declares a key this connector reserves");
                }
            }
            rootFields.add(new FieldMetadata(HOIST_KEY, true, FieldMetadata.SELF, List.of(), PrivacyNamespace.NONE,
                    null, "", null, String.class, null));
        }
        Map<Class<?>, List<FieldMetadata>> byToken = new LinkedHashMap<>();
        index(root, byToken);

        List<JsonPath> paths = entries.stream().map(Entry::path).toList();
        JsonPathSet set = ((JsonPathSet.SetResult.Accepted) JsonPathSet.of(paths)).set();
        return new Compiled(root, Map.copyOf(byToken), List.copyOf(rootFields), subjectEntry.md(), hoist,
                names(subject), set);
    }

    private static void checkShape(String sourceName, Entry e, int limit) {
        List<JsonPath.Step> steps = e.path().steps();
        String where = ConfiguredJsonSources.at(sourceName, e.key());
        String at = "json source " + StrictYaml.shown(sourceName) + " field key '" + StrictYaml.shown(e.key()) + "'";
        if (steps.isEmpty() || steps.get(0) instanceof JsonPath.Step.Wildcard) {
            throw refusal(NOT_A_FIELD, where, at, "must start with a named step, since the response is an object");
        }
        for (int i = 1; i + 1 < steps.size(); i++) {
            if (steps.get(i) instanceof JsonPath.Step.Wildcard && steps.get(i + 1) instanceof JsonPath.Step.Wildcard
                    && steps.subList(i + 2, steps.size()).stream().anyMatch(s -> s instanceof JsonPath.Step.Key)) {
                throw refusal(OBJECT_IN_NESTED_ARRAY, where, at, "describes an object inside an array of arrays; this"
                        + " release supports arrays of arrays of scalars only");
            }
        }
        if (steps.size() > limit) {
            throw refusal(TOO_DEEP, where, at, "is nested too deep: a path may have at most " + limit + " steps after $,"
                    + " counting each name and each [*]; limit " + limit);
        }
    }

    private static void conflicts(String sourceName, List<Entry> entries) {
        List<JsonPath> paths = entries.stream().map(Entry::path).toList();
        if (!(JsonPathSet.of(paths) instanceof JsonPathSet.SetResult.Conflict conflict)) {
            return;
        }
        Entry first = entries.stream().filter(e -> e.path().equals(conflict.first())).findFirst().orElseThrow();
        Entry second = entries.stream().filter(e -> e != first && e.path().equals(conflict.second())).findFirst()
                .orElseThrow();
        boolean duplicate = conflict.kind() == JsonPathSet.Kind.DUPLICATE;
        throw refusal(duplicate ? DUPLICATE : LEAF_CROSSED, ConfiguredJsonSources.at(sourceName, first.key()),
                "json source " + StrictYaml.shown(sourceName), "field keys '" + StrictYaml.shown(first.key())
                + "' and '" + StrictYaml.shown(second.key()) + "' "
                + (duplicate ? "are the same path" : "overlap: one is declared as a leaf and the other goes through it"));
    }

    /** The leaf at the end of a chain of {@code [*]} steps, or null when the chain does not end in one. */
    private static Node leafEnd(Node node) {
        Node at = node;
        while (at != null) {
            if (at.path != null) {
                return at;
            }
            if (!at.keys.isEmpty()) {
                return null;
            }
            at = at.wildcard;
        }
        return null;
    }

    private static int wildcards(Node node, Node end) {
        int n = 0;
        for (Node at = node; at != end; at = at.wildcard) {
            n++;
        }
        return n;
    }

    private static Obj object(String sourceName, Node holder, Class<?> token, int[] used) {
        return new Obj(token, members(sourceName, holder, used));
    }

    private static List<Member> members(String sourceName, Node holder, int[] used) {
        List<Member> out = new ArrayList<>();
        for (Map.Entry<String, Node> e : holder.keys.entrySet()) {
            String name = e.getKey();
            Node child = e.getValue();
            Node leaf = leafEnd(child);
            if (leaf != null) {
                FieldMetadata md = leaf.md;
                out.add(new Leaf(name, rename(name, md), wildcards(child, leaf)));
                continue;
            }
            if (!child.keys.isEmpty() && child.wildcard != null && leafEnd(child.wildcard) != null
                    || child.wildcard != null && !child.wildcard.keys.isEmpty()
                    && child.wildcard.wildcard != null && leafEnd(child.wildcard.wildcard) != null) {
                throw refusal(MIXED_ARRAY_SHAPE, ConfiguredJsonSources.at(sourceName, name), "json source "
                        + StrictYaml.shown(sourceName) + " field key '" + StrictYaml.shown(name) + "'", "declares both objects and scalars at one position;"
                        + " a position holds one or the other");
            }
            Obj object = null;
            Obj element = null;
            if (!child.keys.isEmpty()) {
                object = object(sourceName, child, token(used), used);
            }
            if (child.wildcard != null) {
                element = object(sourceName, child.wildcard, token(used), used);
            }
            Class<?> value = object != null ? object.token() : element.token();
            Class<?> elements = element != null ? element.token() : object.token();
            FieldMetadata md = new FieldMetadata(name, false, null, List.of(), PrivacyNamespace.NONE, null, "",
                    "object position of a configured JSON path", value, elements);
            out.add(new Container(name, md, object, element));
        }
        return out;
    }

    /** The next marker class; past the pool it counts on, so the refusal can name the total. */
    private static Class<?> token(int[] used) {
        int next = used[0]++;
        return next < ConfiguredJsonPathSlots.SIZE ? ConfiguredJsonPathSlots.POOL.get(next) : Object.class;
    }

    private static FieldMetadata rename(String name, FieldMetadata md) {
        return new FieldMetadata(name, md.identifier(), md.subjectRole(), md.classifications(), md.namespace(),
                md.suggestedAction(), md.subjectField(), md.nonSensitiveReason(), md.valueType(), md.elementType());
    }

    private static void index(Obj obj, Map<Class<?>, List<FieldMetadata>> byToken) {
        if (obj.token() != null) {
            byToken.put(obj.token(), obj.members().stream().map(Member::md).toList());
        }
        for (Member m : obj.members()) {
            if (m instanceof Container c) {
                if (c.object() != null) {
                    index(c.object(), byToken);
                }
                if (c.element() != null) {
                    index(c.element(), byToken);
                }
            }
        }
    }
}
