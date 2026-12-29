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
        /** An object where a declared leaf, or a {@code [*]} chain ending in one, expects scalars. */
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

    /**
     * Receives what a walk finds, in document order. Each method returns true to stop the walk. The
     * location is a reused buffer, valid only during the call: copy it to keep it, and a visitor that
     * ignores a kind costs no string for it.
     */
    public interface Visitor {
        /** A scalar or null covered by exactly one path. */
        default boolean covered(CharSequence location, JsonPath path) {
            return false;
        }

        /** A scalar, null or empty container no path covers. */
        default boolean uncovered(CharSequence location) {
            return false;
        }

        /**
         * As {@link #uncovered(CharSequence)}, and says why: {@code underUndeclaredKey} is true when the walk
         * reached the value through a key no path names, and false when it reached it through a position a path
         * declares but in a form that path does not, such as an array where only an object's keys are declared.
         */
        default boolean uncovered(CharSequence location, boolean underUndeclaredKey) {
            return uncovered(location);
        }

        /** A shape that disagrees with a declared path. */
        default boolean mismatch(CharSequence location, Shape shape) {
            return false;
        }

        /** As {@link #uncovered(CharSequence, boolean)}, with the node that is uncovered. */
        default boolean uncovered(CharSequence location, boolean underUndeclaredKey, JsonNode node) {
            return uncovered(location, underUndeclaredKey);
        }

        /** As {@link #mismatch(CharSequence, Shape)}, with the node whose shape disagrees. */
        default boolean mismatch(CharSequence location, Shape shape, JsonNode node) {
            return mismatch(location, shape);
        }
    }

    /** Reports every scalar, null and undeclared empty container once, in document order. */
    public static List<Finding> walk(JsonNode root, JsonPathSet set) {
        List<Finding> out = new ArrayList<>();
        walk(root, set, new Visitor() {
            @Override
            public boolean covered(CharSequence location, JsonPath path) {
                out.add(new Finding.Covered(location.toString(), path));
                return false;
            }

            @Override
            public boolean uncovered(CharSequence location) {
                out.add(new Finding.Uncovered(location.toString()));
                return false;
            }

            @Override
            public boolean mismatch(CharSequence location, Shape shape) {
                out.add(new Finding.ShapeMismatch(location.toString(), shape));
                return false;
            }
        });
        return out;
    }

    /** Walks the tree and hands each finding to the visitor until it asks to stop. */
    public static void walk(JsonNode root, JsonPathSet set, Visitor visitor) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(visitor, "visitor");
        JsonPathSet.Node top = set.root();
        // An empty set declares nothing, so the root is uncovered rather than a shape mismatch.
        boolean declaresAnything = top.leaf != null || top.through != null;
        walk(root, declaresAnything ? top : null, new StringBuilder("$"), visitor, false, !declaresAnything);
    }

    /** A leaf, or a chain of {@code [*]} steps that ends in one: the position holds scalars or arrays of them. */
    private static boolean expectsScalars(JsonPathSet.Node node) {
        for (JsonPathSet.Node at = node; at != null; at = at.wildcard) {
            if (at.leaf != null) {
                return true;
            }
            if (!at.keys.isEmpty()) {
                return false;
            }
        }
        return false;
    }

    private static boolean holdsObject(JsonNode array) {
        for (JsonNode element : array) {
            if (element.isObject() || element.isArray() && holdsObject(element)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param leafChecked an enclosing array under a declared leaf is already known to hold no object, so a
     *                    nested array need not be scanned again
     * @param undeclaredKey the walk got here through a key no path names
     * @return true when the visitor asked to stop
     */
    private static boolean walk(JsonNode node, JsonPathSet.Node declared, StringBuilder location, Visitor visitor,
                                boolean leafChecked, boolean undeclaredKey) {
        if (declared == null && node.isContainer() && node.isEmpty()) {
            // An empty container at an undeclared position is a value the caller must refuse.
            return visitor.uncovered(location, undeclaredKey, node);
        } else if (node.isObject()) {
            if (expectsScalars(declared)) {
                if (visitor.mismatch(location, Shape.OBJECT_WHERE_SCALAR, node)) {
                    return true;
                }
                declared = null;
            }
            for (String name : node.propertyNames()) {
                int mark = location.length();
                JsonPathSet.Node next = declared == null ? null : declared.keys.get(name);
                // A key missing from a position that declares keys is undeclared; a position that declares
                // only array elements has no object form, so its keys are the wrong form, not undeclared.
                boolean undeclared = undeclaredKey || declared != null && next == null && !declared.keys.isEmpty();
                if (next == null) {
                    location.append(".<undeclared>");
                } else {
                    JsonPath.appendKey(location, name);
                }
                boolean stop = walk(node.get(name), next, location, visitor, false, undeclared);
                location.setLength(mark);
                if (stop) {
                    return true;
                }
            }
        } else if (node.isArray()) {
            // A leaf accepts an array with no object at any array depth; its scalars are covered.
            boolean checked = leafChecked;
            if (declared != null && declared.leaf != null && !checked) {
                if (holdsObject(node)) {
                    if (visitor.mismatch(location, Shape.ARRAY_HOLDING_OBJECT, node)) {
                        return true;
                    }
                    declared = null;
                } else {
                    checked = true;
                }
            }
            int mark = location.length();
            JsonPath.appendWildcard(location);
            boolean stop = false;
            for (JsonNode element : node) {
                JsonPathSet.Node next = declared == null ? null : declared.leaf != null ? declared : declared.wildcard;
                if (walk(element, next, location, visitor, checked, undeclaredKey)) {
                    stop = true;
                    break;
                }
            }
            location.setLength(mark);
            return stop;
        } else if (declared == null) {
            return visitor.uncovered(location, undeclaredKey, node);
        } else if (declared.leaf != null) {
            return visitor.covered(location, declared.leaf);
        } else {
            return visitor.mismatch(location,
                    node.isNull() ? Shape.NULL_WHERE_CONTAINER : Shape.SCALAR_WHERE_CONTAINER, node);
        }
        return false;
    }
}
