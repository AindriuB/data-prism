package io.github.aindriub.dataprism.core.engine;

import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The one text of a number: what it is compared, tokenised, hashed and, for a configured JSON source, shown as.
 *
 * <p>The plain form has no exponent and no trailing zeros after the point, so equal numbers have equal texts.
 * A number whose plain form is longer than 64 characters keeps its short form, so no exponent is written out.
 *
 * <p>A text written as a decimal number is matched by that same text of its number.
 */
public final class NumberText {

    /** A number with a point or an exponent; digits on one side of the point will do. Possessive: no backtracking. */
    private static final Pattern DECIMAL_TEXT = Pattern.compile(
            "-?(?:\\d++(?:\\.\\d*+(?:[eE][+-]?\\d++)?|[eE][+-]?\\d++)|\\.\\d++(?:[eE][+-]?\\d++)?)");

    /** Longer than any text of a number that Jackson reads, so nothing longer is parsed. */
    private static final int MAX_NUMBER_TEXT = 1_100;

    /** A number whose plain form is longer than this keeps its short form. */
    private static final int MAX_PLAIN = 64;

    /** Any integer with more bits than this has more than {@link #MAX_PLAIN} digits. */
    private static final int MAX_PLAIN_BITS = 213;

    private NumberText() {
    }

    /** The plain form of a number; {@code asString()} for any other node. */
    public static String of(JsonNode value) {
        if (!value.isNumber()) {
            return value.asString();
        }
        if (value.isFloat() || value.isDouble()) {
            if (!Double.isFinite(value.doubleValue())) {
                return value.asString();
            }
            // Through the shortest text of its own width, so that 0.1f is 0.1.
            return of(new BigDecimal(value.isFloat()
                    ? Float.toString(value.floatValue()) : Double.toString(value.doubleValue())));
        }
        if (value.isBigDecimal()) {
            return of(value.decimalValue());
        }
        return plain(value.bigIntegerValue(), 0);
    }

    /** Whether a text is a number written with a point or an exponent. */
    public static boolean writtenAsDecimal(String text) {
        return DECIMAL_TEXT.matcher(text).matches();
    }

    /**
     * The form a text is matched by: the plain form of its number for one written as a decimal, else the text itself,
     * as is one whose exponent is too large to hold. Null for a decimal too long to read, whose value is not known.
     */
    public static String matchForm(String text) {
        if (!writtenAsDecimal(text)) {
            return text;
        }
        if (text.length() > MAX_NUMBER_TEXT) {
            return null;
        }
        BigDecimal number = decimal(text);
        return number == null ? text : of(number);
    }

    /** Null for a text that is not a decimal number, too long to read, or whose exponent is too large to hold. */
    static BigDecimal decimal(String text) {
        if (text.length() > MAX_NUMBER_TEXT || !writtenAsDecimal(text)) {
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * A whole number written as digits alone, too long for a double to be sure to hold; null for any other text.
     */
    static BigDecimal longWhole(String text) {
        int from = text.startsWith("-") ? 1 : 0;
        if (text.length() - from <= 15 || text.length() > MAX_NUMBER_TEXT || text.charAt(from) == '0'
                || !text.chars().skip(from).allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        return new BigDecimal(text);
    }

    private static String of(BigDecimal value) {
        return plain(value.unscaledValue(), value.scale());
    }

    /**
     * The text a reader that held this number as a double wrote for it, {@code Infinity} included. It reads the
     * short form, so a huge exponent costs nothing.
     */
    public static String asDouble(BigDecimal value) {
        return Double.toString(Double.parseDouble(value.toString()));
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
