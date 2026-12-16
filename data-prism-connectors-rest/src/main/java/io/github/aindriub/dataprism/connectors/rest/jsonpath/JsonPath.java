package io.github.aindriub.dataprism.connectors.rest.jsonpath;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A restricted JSONPath: {@code $}, child steps ({@code .name} or {@code ['odd key']}) and
 * {@code [*]}. {@code [*]} matches the elements of an array only, never the members of an object.
 * Keys compare exactly, with no case folding or Unicode normalisation.
 *
 * <p>Parsing never throws for user input; a refused path comes back as a
 * {@link ParseResult.Refused}. The {@link Reason} names an enum constant that must not reach a
 * log, response or exception message: use {@link ParseResult.Refused#message()}.
 */
public final class JsonPath {

    /** One step of a path. */
    public sealed interface Step {
        /** A child step by exact key. */
        record Key(String name) implements Step {
            public Key {
                Objects.requireNonNull(name, "name");
            }
        }

        /** {@code [*]}: every element of an array. */
        enum Wildcard implements Step {
            INSTANCE
        }
    }

    /** Why a path was refused: one reason per refused construct. */
    public enum Reason {
        MISSING_ROOT("the path must start with $"),
        RECURSIVE_DESCENT("recursive descent (..) is not supported"),
        FILTER("filters are not supported"),
        UNION("unions are not supported"),
        INDEX("array indexes are not supported, use [*]"),
        NEGATIVE_INDEX("negative indexes are not supported"),
        SLICE("slices are not supported"),
        FUNCTION_CALL("functions are not supported"),
        EMPTY_STEP("a step is empty"),
        INVALID_NAME_CHARACTER("a dotted name may only use letters, digits and underscore, and must not start with a digit; quote any other key"),
        UNTERMINATED_QUOTE("a quoted key is not closed"),
        UNTERMINATED_BRACKET("a bracket is not closed"),
        BAD_ESCAPE("a quoted key may only escape a quote or a backslash"),
        UNEXPECTED_CHARACTER("unexpected character");

        private final String text;

        Reason(String text) {
            this.text = text;
        }

        String text() {
            return text;
        }
    }

    /** The outcome of {@link #parse}. */
    public sealed interface ParseResult {
        /** A valid path. */
        record Parsed(JsonPath path) implements ParseResult {
        }

        /** A refused path: the reason and the zero-based character position it was found at. */
        record Refused(Reason reason, int position) implements ParseResult {
            /** Fixed text for the reason and the position. It never echoes the path or an enum name. */
            public String message() {
                return "restricted JSONPath refused at position " + position + ": " + reason.text();
            }
        }
    }

    private final List<Step> steps;

    private JsonPath(List<Step> steps) {
        this.steps = List.copyOf(steps);
    }

    /** The steps after {@code $}, in order. */
    public List<Step> steps() {
        return steps;
    }

    /** The normalised text: dotted where the key allows it, quoted otherwise, {@code [*]} for a wildcard. */
    public String canonical() {
        StringBuilder out = new StringBuilder("$");
        for (Step step : steps) {
            if (step instanceof Step.Key key) {
                appendKey(out, key.name());
            } else {
                out.append("[*]");
            }
        }
        return out.toString();
    }

    static void appendKey(StringBuilder out, String name) {
        if (isDottedName(name)) {
            out.append('.').append(name);
            return;
        }
        out.append("['");
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '\'' || c == '\\') {
                out.append('\\');
            }
            out.append(c);
        }
        out.append("']");
    }

    static void appendWildcard(StringBuilder out) {
        out.append("[*]");
    }

    private static boolean isDottedName(String name) {
        if (name.isEmpty() || !isNameStart(name.charAt(0))) {
            return false;
        }
        for (int i = 1; i < name.length(); i++) {
            if (!isNamePart(name.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNameStart(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_';
    }

    private static boolean isNamePart(char c) {
        return isNameStart(c) || c >= '0' && c <= '9';
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof JsonPath path && steps.equals(path.steps);
    }

    @Override
    public int hashCode() {
        return steps.hashCode();
    }

    @Override
    public String toString() {
        return canonical();
    }

    /** Parses one path. Never throws for user input. */
    public static ParseResult parse(String text) {
        return new Parser(text).run();
    }

    private static final class Parser {
        private final String s;
        private final List<Step> steps = new ArrayList<>();
        private int i = 1;

        Parser(String s) {
            this.s = Objects.requireNonNull(s, "text");
        }

        private ParseResult refuse(Reason reason, int position) {
            return new ParseResult.Refused(reason, position);
        }

        private boolean at(char c) {
            return i < s.length() && s.charAt(i) == c;
        }

        ParseResult run() {
            if (!at0('$')) {
                return refuse(Reason.MISSING_ROOT, 0);
            }
            while (i < s.length()) {
                ParseResult refused = s.charAt(i) == '.' ? dotted() : s.charAt(i) == '[' ? bracketed()
                        : refuse(Reason.UNEXPECTED_CHARACTER, i);
                if (refused != null) {
                    return refused;
                }
            }
            return new ParseResult.Parsed(new JsonPath(steps));
        }

        private boolean at0(char c) {
            return !s.isEmpty() && s.charAt(0) == c;
        }

        /** Returns a refusal, or null after consuming one step. */
        private ParseResult dotted() {
            i++;
            if (at('.')) {
                return refuse(Reason.RECURSIVE_DESCENT, i - 1);
            }
            int start = i;
            if (i >= s.length() || s.charAt(i) == '[') {
                return refuse(Reason.EMPTY_STEP, i);
            }
            if (!isNameStart(s.charAt(i))) {
                return refuse(Reason.INVALID_NAME_CHARACTER, i);
            }
            while (i < s.length() && isNamePart(s.charAt(i))) {
                i++;
            }
            if (at('(')) {
                return refuse(Reason.FUNCTION_CALL, i);
            }
            if (i < s.length() && s.charAt(i) != '.' && s.charAt(i) != '[') {
                return refuse(Reason.INVALID_NAME_CHARACTER, i);
            }
            steps.add(new Step.Key(s.substring(start, i)));
            return null;
        }

        private ParseResult bracketed() {
            i++;
            if (i >= s.length()) {
                return refuse(Reason.UNTERMINATED_BRACKET, i);
            }
            char c = s.charAt(i);
            if (c == '*') {
                i++;
                ParseResult closed = close();
                if (closed == null) {
                    steps.add(Step.Wildcard.INSTANCE);
                }
                return closed;
            }
            if (c == '\'') {
                return quoted();
            }
            if (c == '?') {
                return refuse(Reason.FILTER, i);
            }
            if (c == '-') {
                return refuse(Reason.NEGATIVE_INDEX, i);
            }
            if (c == ':') {
                return refuse(Reason.SLICE, i);
            }
            if (c >= '0' && c <= '9') {
                int start = i;
                while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
                    i++;
                }
                if (at(':')) {
                    return refuse(Reason.SLICE, i);
                }
                return refuse(at(',') ? Reason.UNION : Reason.INDEX, at(',') ? i : start);
            }
            return refuse(Reason.UNEXPECTED_CHARACTER, i);
        }

        /** Consumes the closing bracket, or returns the refusal for what is there instead. */
        private ParseResult close() {
            if (i >= s.length()) {
                return refuse(Reason.UNTERMINATED_BRACKET, i);
            }
            if (s.charAt(i) == ',') {
                return refuse(Reason.UNION, i);
            }
            if (s.charAt(i) != ']') {
                return refuse(Reason.UNEXPECTED_CHARACTER, i);
            }
            i++;
            return null;
        }

        private ParseResult quoted() {
            i++;
            StringBuilder key = new StringBuilder();
            while (true) {
                if (i >= s.length()) {
                    return refuse(Reason.UNTERMINATED_QUOTE, i);
                }
                char c = s.charAt(i);
                if (c == '\'') {
                    break;
                }
                if (c == '\\') {
                    if (i + 1 >= s.length()) {
                        return refuse(Reason.UNTERMINATED_QUOTE, i + 1);
                    }
                    char escaped = s.charAt(i + 1);
                    if (escaped != '\'' && escaped != '\\') {
                        return refuse(Reason.BAD_ESCAPE, i + 1);
                    }
                    key.append(escaped);
                    i += 2;
                } else {
                    key.append(c);
                    i++;
                }
            }
            i++;
            ParseResult closed = close();
            if (closed == null) {
                steps.add(new Step.Key(key.toString()));
            }
            return closed;
        }
    }
}
