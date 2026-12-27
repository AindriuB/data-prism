package io.github.aindriub.dataprism.core.engine;

import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The values of one raw record that sources are compared by, and the texts the instruction check reads.
 *
 * <p>The walk goes where the scrubber's type rules go, follows declared fields only, so no key from a payload
 * is ever part of a path, and throws nothing on the shape of the tree. What it returns holds raw values.
 */
public final class ComparableValues {

    /** A number whose plain form is longer than this keeps its short form. */
    private static final int MAX_PLAIN = 64;

    /** Any integer with more bits than this has more than {@link #MAX_PLAIN} digits. */
    private static final int MAX_PLAIN_BITS = 213;

    /**
     * One value at one position. {@code path} is the declared names joined by {@code .}, with one {@code []} per
     * array level.
     *
     * @param text     a text as written, whoever it belongs to; null for a number or a boolean
     * @param compared the form to compare by; null when the value is not compared
     */
    public record Value(String path, PrivacyNamespace namespace, String text, String compared) {

        @Override
        public String toString() {
            return "Value[redacted]";
        }
    }

    private ComparableValues() {
    }

    /**
     * @param tree        the raw record
     * @param type        the type its root fields are read with
     * @param subject     the record's subject where an engine states it; otherwise the root's own
     *                    {@code internalIdentifier()} value is used
     * @param requestedId the id the source was asked for, which is the record's own too; ids are matched as text
     */
    public static List<Value> of(JsonNode tree, Class<?> type, FieldMetadataResolver resolver,
                                 Optional<String> subject, Optional<String> requestedId) {
        List<Value> out = new ArrayList<>();
        if (tree.isObject()) {
            Walk walk = new Walk(resolver, subjectOf(tree, type, resolver, subject), asked(requestedId), out);
            walk.object(tree, type, "", 0, true);
        }
        return out;
    }

    /**
     * The root fields that belong to the record's own subject. One whose type the walk descends into, as an
     * object or a list element, is among them only where this record holds a compared leaf in it and no object.
     * The tree is read only where a field names a sibling or has such a type.
     */
    public static List<FieldMetadata> ownRootFields(Supplier<JsonNode> tree, Class<?> type,
                                                    FieldMetadataResolver resolver, Optional<String> subject,
                                                    Optional<String> requestedId) {
        List<FieldMetadata> fields = resolver.resolve(type);
        Walk types = new Walk(resolver, null, null, new ArrayList<>());
        if (fields.stream().allMatch(md -> md.subjectField().isEmpty() && !types.descends(md))) {
            return fields;
        }
        JsonNode root = tree.get();
        Walk walk = new Walk(resolver, subjectOf(root, type, resolver, subject), asked(requestedId),
                new ArrayList<>());
        Map<String, FieldMetadata> byName = byName(fields);
        return fields.stream()
                .filter(md -> md.subjectField().isEmpty() || walk.namesSubject(root, byName, md.subjectField()))
                .filter(md -> !walk.descends(md)
                        || holdsLeaf(root.get(md.fieldName())) && !holdsObject(root.get(md.fieldName())))
                .toList();
    }

    private static String subjectOf(JsonNode root, Class<?> type, FieldMetadataResolver resolver,
                                    Optional<String> stated) {
        String subject = stated.orElseGet(() -> {
            String field = resolver.internalIdentifierField(type);
            return field == null ? null : scalar(root.get(field));
        });
        return subject == null || subject.isBlank() ? null : subject;
    }

    private static String asked(Optional<String> requestedId) {
        return requestedId.filter(id -> !id.isBlank()).orElse(null);
    }

    /** The text the scrubber reads a subject as; null for anything that is not a scalar. */
    private static String scalar(JsonNode node) {
        return node != null && (node.isString() || node.isNumber() || node.isBoolean()) ? node.asString() : null;
    }

    private static Map<String, FieldMetadata> byName(List<FieldMetadata> fields) {
        return fields.stream().collect(Collectors.toMap(FieldMetadata::fieldName, Function.identity(),
                (first, second) -> first));
    }

    /**
     * {@code own} means the position belongs to the record's subject or to the id asked for. It is inherited, and
     * set again by an object's own identifier and by a field's {@code subjectField}.
     */
    private record Walk(FieldMetadataResolver resolver, String subject, String requested, List<Value> out) {

        private void object(JsonNode node, Class<?> type, String prefix, int depth, boolean own) {
            if (depth > SourceValues.MAX_DEPTH) {
                return;
            }
            List<FieldMetadata> fields = resolver.resolve(type);
            Map<String, FieldMetadata> byName = byName(fields);
            for (FieldMetadata md : fields) {
                JsonNode value = node.get(md.fieldName());
                if (value == null || value.isNull()) {
                    continue;
                }
                boolean owned = md.subjectField().isEmpty() ? own : namesSubject(node, byName, md.subjectField());
                value(value, md, prefix + md.fieldName(), depth, owned, 0);
            }
        }

        private boolean namesSubject(JsonNode node, Map<String, FieldMetadata> siblings, String field) {
            return siblings.containsKey(field) && isOwn(scalar(node.get(field)));
        }

        private boolean isOwn(String id) {
            return id != null && (id.equals(subject) || id.equals(requested));
        }

        /** @param arrays how many arrays deep the value sits under its field */
        private void value(JsonNode value, FieldMetadata md, String path, int depth, boolean own, int arrays) {
            if (value.isObject()) {
                Class<?> nested = nested(md, arrays);
                if (nested != null) {
                    object(value, nested, path + ".", depth + 1, belongs(value, nested, own));
                }
            } else if (value.isArray()) {
                if (arrays > 0 && depth + arrays + 1 > SourceValues.MAX_DEPTH) {
                    return;
                }
                for (JsonNode element : value) {
                    value(element, md, path + "[]", depth, own, arrays + 1);
                }
            } else {
                leaf(value, md, path, own);
            }
        }

        /** The type an object this many arrays deep is walked with; null where the walk does not descend. */
        private Class<?> nested(FieldMetadata md, int arrays) {
            // The scrubber has no type for an object in an array inside an array.
            Class<?> nested = arrays > 1 ? null : SourceValues.nestedType(md, arrays == 1);
            return nested != null && resolver.descendable(nested) ? nested : null;
        }

        /** Whether the walk descends into this field's type, as an object or as a list element. */
        private boolean descends(FieldMetadata md) {
            return nested(md, 0) != null || nested(md, 1) != null;
        }

        private boolean belongs(JsonNode node, Class<?> type, boolean inherited) {
            String field = resolver.internalIdentifierField(type);
            JsonNode id = field == null ? null : node.get(field);
            if (id == null || id.isNull()) {
                return inherited;
            }
            return isOwn(scalar(id));
        }

        private void leaf(JsonNode value, FieldMetadata md, String path, boolean own) {
            String text = null;
            String form;
            if (value.isString()) {
                text = value.asString();
                if (text.isBlank()) {
                    return;
                }
                form = text;
            } else if (value.isNumber()) {
                form = number(value);
            } else if (value.isBoolean()) {
                form = value.asString();
            } else {
                return;
            }
            boolean compared = own && md.namespace() != PrivacyNamespace.NONE && !md.identifier();
            if (compared || text != null) {
                out.add(new Value(path, md.namespace(), text, compared ? form : null));
            }
        }
    }

    /** A text that is not blank, a number or a boolean, itself or in a list. */
    private static boolean holdsLeaf(JsonNode value) {
        if (value == null) {
            return false;
        }
        if (value.isArray()) {
            return value.valueStream().anyMatch(ComparableValues::holdsLeaf);
        }
        return value.isString() ? !value.asString().isBlank() : value.isNumber() || value.isBoolean();
    }

    /** An object, itself or anywhere in a list. */
    private static boolean holdsObject(JsonNode value) {
        return value != null
                && (value.isObject() || value.isArray() && value.valueStream().anyMatch(ComparableValues::holdsObject));
    }

    private static String number(JsonNode value) {
        if (value.isFloat() || value.isDouble()) {
            if (!Double.isFinite(value.doubleValue())) {
                return value.asString();
            }
            // Through the shortest text of its own width, so that 0.1f is 0.1.
            BigDecimal decimal = new BigDecimal(value.isFloat()
                    ? Float.toString(value.floatValue()) : Double.toString(value.doubleValue()));
            return plain(decimal.unscaledValue(), decimal.scale());
        }
        if (value.isBigDecimal()) {
            BigDecimal decimal = value.decimalValue();
            return plain(decimal.unscaledValue(), decimal.scale());
        }
        return plain(value.bigIntegerValue(), 0);
    }

    /**
     * {@code unscaled * 10^-scale} with no exponent and no trailing zeros after the point. The length is worked
     * out before any digit of an exponent is written, so a huge one costs nothing.
     */
    private static String plain(BigInteger unscaled, long scale) {
        if (unscaled.signum() == 0) {
            return "0";
        }
        // Trailing zeros are removed by powers 10, 10^2, 10^4 and so on, up and then down.
        List<BigInteger> powers = new ArrayList<>(List.of(BigInteger.TEN));
        BigInteger digits = unscaled;
        long places = scale;
        int top = 0;
        for (BigInteger[] split = digits.divideAndRemainder(powers.get(0)); split[1].signum() == 0;
                split = digits.divideAndRemainder(powers.get(top))) {
            digits = split[0];
            places -= 1L << top;
            powers.add(powers.get(top).multiply(powers.get(top)));
            top++;
        }
        for (int i = top - 1; i >= 0; i--) {
            BigInteger[] split = digits.divideAndRemainder(powers.get(i));
            if (split[1].signum() == 0) {
                digits = split[0];
                places -= 1L << i;
            }
        }
        if (digits.bitLength() <= MAX_PLAIN_BITS) {
            String written = digits.abs().toString();
            int length = written.length();
            long size = (digits.signum() < 0 ? 1 : 0)
                    + (places <= 0 ? length - places : length > places ? length + 1 : places + 2);
            if (size <= MAX_PLAIN) {
                return new BigDecimal(digits, (int) places).toPlainString();
            }
        }
        // A scale past an int cannot be a BigDecimal; its short form is written out as digits and exponent.
        return places == (int) places ? new BigDecimal(digits, (int) places).toString() : digits + "E" + -places;
    }
}
