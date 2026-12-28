package io.github.aindriub.dataprism.validation;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.DecimalNode;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.engine.NumberText;
import io.github.aindriub.dataprism.core.engine.Text;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Refuses a response that still contains a raw value from the source.
 *
 * <p>This is the S0 check, and it is deliberately the strongest one available
 * without pattern matching: it compares against what the source actually held,
 * so it cannot be fooled by a value that happens not to look sensitive. It
 * catches the engine passing a field through, an action silently doing nothing,
 * and a raw DTO being returned in place of a scrubbed tree.
 *
 * <p>Comparison is on canonical text rather than raw bytes. A source that stores
 * "Seań" and a response carrying the precomposed "Seán" are the same name,
 * and an exact byte match would let the second through while reporting the check
 * as passed -- the worst possible outcome for a check whose whole job is to be
 * the last line.
 *
 * <p>What it does not catch is a sensitive value that was never in a classified
 * field — a national identifier sitting in a free-text note, say. That is
 * {@link SensitivePatternValidator}'s job, and the two run together rather than
 * one replacing the other: this check cannot be fooled by an unusual shape, and
 * that one cannot be fooled by a value the source never held.
 */
public final class RawValueLeakValidator implements LlmResponseValidator {

    private static final String KEY_SEGMENT = "<undeclared>";

    /** A number written with a point or an exponent. */
    private static final Pattern DECIMAL_TEXT =
            Pattern.compile("-?\\d+(?:\\.\\d+(?:[eE][+-]?\\d+)?|[eE][+-]?\\d+)");

    /** Longer than any text of a number that Jackson reads, so nothing longer is parsed. */
    private static final int MAX_NUMBER_TEXT = 1_100;

    /** Only asked which names it flags, so a name the pattern scan would flag is redacted here too. */
    private final SensitiveDataScanner nameScanner = new SensitiveDataScanner();

    /**
     * The emitted set is ignored here. A value the engine generated is not a raw
     * source value, so it cannot be in {@code prohibited} in the first place; an
     * allowlist would only be able to hide a genuine leak.
     */
    @Override
    public ValidationResult validate(JsonNode response, Set<String> prohibited, Set<String> emitted,
                                     PrivacyContext context) {
        Set<String> canonical = prohibited.stream()
                .map(Text::canonical)
                .collect(java.util.stream.Collectors.toSet());

        Set<String> decimals = canonical.stream()
                .map(RawValueLeakValidator::plainForm)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());

        List<Violation> violations = new ArrayList<>();
        walk(response, "$", canonical, decimals, violations);
        return violations.isEmpty() ? ValidationResult.ok() : ValidationResult.failed(violations);
    }

    /** The plain form of a text that is a decimal number; null for any other text. */
    private static String plainForm(String text) {
        if (text.length() > MAX_NUMBER_TEXT || !DECIMAL_TEXT.matcher(text).matches()) {
            return null;
        }
        try {
            return NumberText.of(DecimalNode.valueOf(new BigDecimal(text)));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void walk(JsonNode node, String path, Set<String> prohibited, Set<String> decimals,
                      List<Violation> out) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> e : node.properties()) {
                // A property name equal to a prohibited value is a leak too, and the
                // name must not reach the path.
                String key = e.getKey();
                boolean leaked = !key.isBlank() && prohibited.contains(Text.canonical(key));
                if (leaked) {
                    out.add(new Violation(path + "." + KEY_SEGMENT, "RAW_SOURCE_VALUE", "exact-match"));
                }
                boolean redact = leaked || nameScanner.flagsPropertyName(key);
                walk(e.getValue(), path + "." + (redact ? KEY_SEGMENT : key), prohibited, decimals, out);
            }
            return;
        }
        if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                walk(node.get(i), path + "[" + i + "]", prohibited, decimals, out);
            }
            return;
        }
        // By value only for a decimal: an integer 1 is not the text "1.0".
        if (holds(prohibited, node.asString()) || node.isBigDecimal() && heldAsDouble(prohibited, node)
                || node.isFloatingPointNumber() && decimals.contains(NumberText.of(node))) {
            out.add(new Violation(path, "RAW_SOURCE_VALUE", "exact-match"));
        }
    }

    private static boolean holds(Set<String> prohibited, String text) {
        return text != null && !text.isBlank() && prohibited.contains(Text.canonical(text));
    }

    /** Whether an exact number is prohibited in the text a double gave it, as another source may hold it. */
    private static boolean heldAsDouble(Set<String> prohibited, JsonNode number) {
        String read = NumberText.asDouble(number.decimalValue());
        // A BigDecimal holds no sign of zero. A match on "Infinity" is no match on anything a source sent.
        return number.decimalValue().signum() == 0 && holds(prohibited, "-0.0")
                || !read.endsWith("Infinity") && holds(prohibited, read);
    }
}
