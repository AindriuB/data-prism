package io.github.aindriub.dataprism.core.engine;

import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * The one text of a number: what it is compared, tokenised, hashed and, for a configured JSON source, shown as.
 *
 * <p>The plain form has no exponent and no trailing zeros after the point, so equal numbers have equal texts.
 * A number whose plain form is longer than 64 characters keeps its short form, so no exponent is written out.
 */
public final class NumberText {

    /** A number whose plain form is longer than this keeps its short form. */
    private static final int MAX_PLAIN = 64;

    /** Any integer with more bits than this has more than {@link #MAX_PLAIN} digits. */
    private static final int MAX_PLAIN_BITS = 213;

    /** Longer than any text {@link Double#toString(double)} writes. */
    private static final int MAX_DOUBLE_TEXT = 26;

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

    /** The plain form of a text a double was written as, such as {@code 4200.0}; null for any other text. */
    static String ofDoubleText(String text) {
        if (text.length() > MAX_DOUBLE_TEXT || !(text.startsWith("-") || Character.isDigit(text.charAt(0)))) {
            return null;
        }
        try {
            double number = Double.parseDouble(text);
            return Double.isFinite(number) && Double.toString(number).equals(text) ? of(new BigDecimal(text)) : null;
        } catch (NumberFormatException e) {
            return null;
        }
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
