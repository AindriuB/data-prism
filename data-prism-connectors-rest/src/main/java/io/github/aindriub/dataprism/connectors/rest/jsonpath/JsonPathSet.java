package io.github.aindriub.dataprism.connectors.rest.jsonpath;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A set of paths that is unambiguous: because {@code [*]} matches array elements only, two paths
 * can match the same value only if they are equal after normalisation, so that and the
 * leaf-crossing rule are the only checks needed.
 */
public final class JsonPathSet {

    /** Why two paths cannot be declared together. The name must not reach a message. */
    public enum Kind {
        /** Equal after normalisation. */
        DUPLICATE,
        /** One path is a strict prefix of the other, so it crosses a field declared as a leaf. */
        LEAF_CROSSED
    }

    /** The outcome of {@link #of}. */
    public sealed interface SetResult {
        /** An unambiguous set. */
        record Accepted(JsonPathSet set) implements SetResult {
        }

        /**
         * Two paths that conflict. For {@link Kind#LEAF_CROSSED}, {@code first} is the leaf and
         * {@code second} a path that goes through it.
         */
        record Conflict(Kind kind, JsonPath first, JsonPath second) implements SetResult {
            /** Names both paths. */
            public String message() {
                return switch (kind) {
                    case DUPLICATE -> "paths " + first.canonical() + " and " + second.canonical()
                            + " are the same path";
                    case LEAF_CROSSED -> "path " + second.canonical() + " crosses " + first.canonical()
                            + ", which is declared as a leaf";
                };
            }
        }
    }

    /** One trie node: the path that ends here, and the first path that passes through. */
    static final class Node {
        final Map<String, Node> keys = new HashMap<>();
        Node wildcard;
        JsonPath leaf;
        JsonPath through;
    }

    private final Node root;

    private JsonPathSet(Node root) {
        this.root = root;
    }

    Node root() {
        return root;
    }

    /** Builds the set, or names the first conflicting pair in input order. */
    public static SetResult of(List<JsonPath> paths) {
        Node root = new Node();
        for (JsonPath path : Objects.requireNonNull(paths, "paths")) {
            Node node = root;
            for (JsonPath.Step step : path.steps()) {
                if (node.leaf != null) {
                    return new SetResult.Conflict(Kind.LEAF_CROSSED, node.leaf, path);
                }
                if (node.through == null) {
                    node.through = path;
                }
                node = step instanceof JsonPath.Step.Key key
                        ? node.keys.computeIfAbsent(key.name(), k -> new Node())
                        : node.wildcard == null ? (node.wildcard = new Node()) : node.wildcard;
            }
            if (node.leaf != null) {
                return new SetResult.Conflict(Kind.DUPLICATE, node.leaf, path);
            }
            if (node.through != null) {
                return new SetResult.Conflict(Kind.LEAF_CROSSED, path, node.through);
            }
            node.leaf = path;
        }
        return new SetResult.Accepted(new JsonPathSet(root));
    }
}
