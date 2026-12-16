package io.github.aindriub.dataprism.connectors.rest.jsonpath;

import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Walks a JSON tree against a {@link JsonPathSet} and reports, for every scalar and null, the one
 * path that covers it or that it is uncovered. An empty object or array at an undeclared position
 * is reported once as uncovered, at its own location; at a declared position it reports nothing,
 * except an empty object at a leaf, which is a shape mismatch. A location names a key only where a declared step
 * reaches it; any other key is rendered as {@code <undeclared>}, since it can be personal data.
 * A location never contains a value. Shape mismatches are reported, not thrown.
 */
public final class JsonPathCoverage {

    private JsonPathCoverage() {
    }

    /** How the tree's shape disagrees with a declared path. The name must not reach a message. */
    public enum Shape {
        /** An object where a declared leaf expects a scalar. */
        OBJECT_WHERE_SCALAR("an object where a scalar is declared"),
        /** An array holding an object, at any array depth, where a declared leaf expects scalars. */
        ARRAY_HOLDING_OBJECT("an array holding an object where a scalar is declared"),
        /** A scalar where a declared path needs to descend. */
        SCALAR_WHERE_CONTAINER("a scalar where a declared path descends"),
        /** A null where a declared path needs to descend; kept apart so a caller can accept it. */
        NULL_WHERE_CONTAINER("a null where a declared path descends");

        private final String text;

        Shape(String text) {
            this.text = text;
        }
    }

    /** One report. */
    public sealed interface Finding {
        /** A path-like string of declared keys, {@code <undeclared>} and {@code [*]}, such as {@code $.items[*].id}. */
        String location();

        /** A scalar or null covered by exactly one path. */
        record Covered(String location, JsonPath path) implements Finding {
        }

        /** A scalar, null or empty container no path covers. */
        record Uncovered(String location) implements Finding {
        }

        /**
         * An object, or an array holding an object, where a leaf is declared, or a scalar where a
         * path descends. A scalar is reported here instead of as covered or uncovered; a container's
         * contents are then reported as uncovered.
         */
        record ShapeMismatch(String location, Shape shape) implements Finding {
            /** Names the location and the mismatch, never the enum or a value. */
            public String message() {
                return "unexpected shape at " + location + ": " + shape.text;
            }
        }
    }

    /** Reports every scalar, null and undeclared empty container once, in document order. */
    public static List<Finding> walk(JsonNode root, JsonPathSet set) {
        Objects.requireNonNull(root, "root");
        List<Finding> out = new ArrayList<>();
        JsonPathSet.Node top = set.root();
        // An empty set declares nothing, so the root is uncovered rather than a shape mismatch.
        walk(root, top.leaf != null || top.through != null ? top : null, new StringBuilder("$"), out);
        return out;
    }

    private static boolean holdsObject(JsonNode array) {
        for (JsonNode element : array) {
            if (element.isObject() || element.isArray() && holdsObject(element)) {
                return true;
            }
        }
        return false;
    }

    private static void walk(JsonNode node, JsonPathSet.Node declared, StringBuilder location, List<Finding> out) {
        if (declared == null && node.isContainer() && node.isEmpty()) {
            // An empty container at an undeclared position is a value the caller must refuse.
            out.add(new Finding.Uncovered(location.toString()));
        } else if (node.isObject()) {
            if (declared != null && declared.leaf != null) {
                out.add(new Finding.ShapeMismatch(location.toString(), Shape.OBJECT_WHERE_SCALAR));
                declared = null;
            }
            for (String name : node.propertyNames()) {
                int mark = location.length();
                JsonPathSet.Node next = declared == null ? null : declared.keys.get(name);
                if (next == null) {
                    location.append(".<undeclared>");
                } else {
                    JsonPath.appendKey(location, name);
                }
                walk(node.get(name), next, location, out);
                location.setLength(mark);
            }
        } else if (node.isArray()) {
            // A leaf accepts an array with no object at any array depth; its scalars are covered.
            if (declared != null && declared.leaf != null && holdsObject(node)) {
                out.add(new Finding.ShapeMismatch(location.toString(), Shape.ARRAY_HOLDING_OBJECT));
                declared = null;
            }
            int mark = location.length();
            JsonPath.appendWildcard(location);
            for (JsonNode element : node) {
                JsonPathSet.Node next = declared == null ? null : declared.leaf != null ? declared : declared.wildcard;
                walk(element, next, location, out);
            }
            location.setLength(mark);
        } else if (declared == null) {
            out.add(new Finding.Uncovered(location.toString()));
        } else if (declared.leaf != null) {
            out.add(new Finding.Covered(location.toString(), declared.leaf));
        } else {
            out.add(new Finding.ShapeMismatch(location.toString(),
                    node.isNull() ? Shape.NULL_WHERE_CONTAINER : Shape.SCALAR_WHERE_CONTAINER));
        }
    }
}
