package io.github.aindriub.dataprism.validation;

import tools.jackson.databind.JsonNode;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.engine.NumberText;
import io.github.aindriub.dataprism.core.engine.Text;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * <p>A decimal number is matched by its value, whatever form either side is written in. A sensitive text written
 * as a decimal is not matched against a whole number, nor against a text without a point or an exponent.
 *
 * <p>What it does not catch is a sensitive value that was never in a classified
 * field — a national identifier sitting in a free-text note, say. That is
 * {@link SensitivePatternValidator}'s job, and the two run together rather than
 * one replacing the other: this check cannot be fooled by an unusual shape, and
 * that one cannot be fooled by a value the source never held.
 */
public final class RawValueLeakValidator implements LlmResponseValidator {

    private static final String KEY_SEGMENT = "<undeclared>";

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
        List<Violation> violations = new ArrayList<>();
        walk(response, "$", new Prohibited(prohibited), violations);
        return violations.isEmpty() ? ValidationResult.ok() : ValidationResult.failed(violations);
    }

    private void walk(JsonNode node, String path, Prohibited prohibited, List<Violation> out) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> e : node.properties()) {
                // A property name equal to a prohibited value is a leak too, and the
                // name must not reach the path.
                String key = e.getKey();
                String method = prohibited.matches(key);
                if (method != null) {
                    out.add(new Violation(path + "." + KEY_SEGMENT, "RAW_SOURCE_VALUE", method));
                }
                boolean redact = method != null || nameScanner.flagsPropertyName(key);
                walk(e.getValue(), path + "." + (redact ? KEY_SEGMENT : key), prohibited, out);
            }
            return;
        }
        if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                walk(node.get(i), path + "[" + i + "]", prohibited, out);
            }
            return;
        }
        String method = prohibited.matches(node);
        if (method != null) {
            out.add(new Violation(path, "RAW_SOURCE_VALUE", method));
        }
    }

    /**
     * The raw values of one call, by their canonical text and by the form of a decimal. Both validators match
     * property names with it, so that both keep the same names out of their paths.
     */
    static final class Prohibited {

        private static final String EXACT = "exact-match";

        /** A decimal that is too long to read cannot be shown to differ from a raw value. */
        private static final String UNREAD = "number-too-long";

        private final Set<String> texts = new HashSet<>();
        /** Null until a decimal is met: a form costs a parse, and most checks of a lone name meet none. */
        private Set<String> forms;
        /** Whether a raw value is a decimal too long to read; set with {@link #forms}. */
        private boolean unread;

        Prohibited(Set<String> raw) {
            for (String value : raw) {
                texts.add(Text.canonical(value));
            }
        }

        boolean formsMade() {
            return forms != null;
        }

        /** How a text or a property name matches a raw value, or null where it does not. */
        String matches(String text) {
            if (text == null || text.isBlank()) {
                return null;
            }
            String canonical = Text.canonical(text);
            if (texts.contains(canonical)) {
                return EXACT;
            }
            if (!NumberText.writtenAsDecimal(canonical)) {
                return null;
            }
            String form = NumberText.matchForm(canonical);
            return form == null ? UNREAD : matchesForm(form);
        }

        /** As {@link #matches(String)}, for a value node: a decimal number is matched whatever its text. */
        String matches(JsonNode value) {
            if (!value.isFloatingPointNumber()) {
                return matches(value.asString());
            }
            if (texts.contains(Text.canonical(value.asString()))
                    || value.isBigDecimal() && heldAsDouble(value)) {
                return EXACT;
            }
            return matchesForm(NumberText.of(value));
        }

        private String matchesForm(String form) {
            if (forms == null) {
                forms = formsOfTexts();
            }
            if (forms.contains(form)) {
                return EXACT;
            }
            return unread ? UNREAD : null;
        }

        /** An error here leaves {@link #forms} unmade and refuses the response. */
        private Set<String> formsOfTexts() {
            Set<String> out = HashSet.newHashSet(texts.size());
            for (String text : texts) {
                String form = NumberText.matchForm(text);
                if (form == null) {
                    unread = true;
                } else {
                    out.add(form);
                }
            }
            return out;
        }

        /** Whether an exact number is prohibited in the text a double gave it, as another source may hold it. */
        private boolean heldAsDouble(JsonNode number) {
            String read = NumberText.asDouble(number.decimalValue());
            // A match on "Infinity" is no match on anything a source sent.
            return !read.endsWith("Infinity") && texts.contains(read);
        }
    }
}
