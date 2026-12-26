package com.hnp.backendofflinefirst.domain;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/**
 * What counts as a number somebody recorded (R-60): the decimal spellings a keyboard, a browser or
 * JSON writes, and nothing else Java happens to parse.
 *
 * <p>{@code Double.parseDouble} also reads {@code NaN}, {@code Infinity}, {@code 1d} and hexadecimal,
 * none of which can be compared with a band: such an answer was stored and judged normal. And it reads
 * {@code 1e-999999999} as zero while {@code BigDecimal} keeps the exponent, so writing that value out
 * in full takes a gigabyte. The length and exponent limits are the ones the SQL reports' function
 * {@code report.answer_number} has, so both sides agree on what is a number.
 */
public final class DecimalText {

    private static final int MAX_LENGTH = 60;
    private static final Pattern DECIMAL =
            Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]{1,3})?");

    private DecimalText() {
    }

    /** The number, or null when the value is not one. */
    public static BigDecimal parse(Object value) {
        if (value == null || value instanceof Boolean) {
            return null;
        }
        String text = value.toString().trim();
        if (text.length() > MAX_LENGTH || !DECIMAL.matcher(text).matches()) {
            return null;
        }
        return new BigDecimal(text);
    }

    /** The number as a double, or null when it is not one or is too large to be held as one. */
    public static Double toDouble(Object value) {
        BigDecimal number = parse(value);
        double parsed = number == null ? Double.NaN : number.doubleValue();
        return Double.isFinite(parsed) ? parsed : null;
    }
}
