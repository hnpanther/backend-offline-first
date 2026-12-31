package com.hnp.backendofflinefirst.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * The one arithmetic of a calculated field (roadmap §64 D5), in decimal and never in floating point.
 *
 * <p>The PWA computes the same result in {@code src/utils/calculation.ts} for its offline preview.
 * Both run {@code src/test/resources/calculation-vectors.json}: a second arithmetic that disagreed
 * by one digit would show the operator one number and store another.
 *
 * <ul>
 *   <li>An operand is at most 15 significant digits with at most 6 decimals. Persian and Arabic
 *       digits, the Arabic decimal separator «٫» and a leading «−» are read as their ASCII forms.</li>
 *   <li>{@code sum}, {@code subtract} and {@code multiply} are exact. {@code divide} is computed to
 *       12 decimals, {@code HALF_UP}, and so is the division in {@code average}. {@code min} and
 *       {@code max} compare exactly.</li>
 *   <li>The result is rounded <b>once</b> to the field's scale, {@code HALF_UP}, and written as a
 *       plain decimal string with exactly that many decimals; {@code -0} is written {@code 0}.</li>
 *   <li>More than 15 digits before the point is {@code OVERFLOW}; a zero divisor is
 *       {@code DIVIDE_BY_ZERO}. Neither is ever written as a number.</li>
 * </ul>
 */
public final class CalculationArithmetic {

    public static final int MAX_SIGNIFICANT_DIGITS = 15;
    public static final int MAX_SCALE = 6;
    public static final int DIVISION_SCALE = 12;
    public static final int MAX_INTEGER_DIGITS = 15;

    /** A computed value, or the reason there is none. Exactly one of the two is set. */
    public record Result(String value, CalculationSpec.Reason reason) {
        public static Result of(String value) {
            return new Result(value, null);
        }

        public static Result unavailable(CalculationSpec.Reason reason) {
            return new Result(null, reason);
        }

        public boolean ok() {
            return value != null;
        }
    }

    private CalculationArithmetic() {
    }

    /**
     * Reads an operand: a number, or a string of digits in any of the three scripts.
     *
     * @return the value, or null when it is not a number this arithmetic accepts
     */
    public static BigDecimal parseOperand(Object raw) {
        if (raw == null || raw instanceof Boolean) {
            return null;
        }
        String text;
        if (raw instanceof BigDecimal d) {
            text = d.toPlainString();
        } else if (raw instanceof Number n) {
            if (raw instanceof Double || raw instanceof Float) {
                double v = n.doubleValue();
                if (Double.isNaN(v) || Double.isInfinite(v)) return null;
                // The shortest decimal that reads back as this double — what JSON wrote.
                text = BigDecimal.valueOf(v).toPlainString();
            } else {
                text = n.toString();
            }
        } else if (raw instanceof String s) {
            text = normaliseDigits(s);
        } else {
            return null;
        }
        if (!text.matches("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)")) {
            return null;
        }
        BigDecimal value;
        try {
            value = new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
        value = stripTrailingZeros(value);
        if (value.scale() > MAX_SCALE || value.precision() > MAX_SIGNIFICANT_DIGITS) {
            return null;
        }
        return value;
    }

    /** Persian and Arabic-Indic digits to ASCII, «٫» and «،» kept apart: only «٫» is a decimal point. */
    public static String normaliseDigits(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (char c : s.trim().toCharArray()) {
            if (c >= '۰' && c <= '۹') out.append((char) ('0' + (c - '۰')));
            else if (c >= '٠' && c <= '٩') out.append((char) ('0' + (c - '٠')));
            else if (c == '٫') out.append('.');
            else if (c == '−') out.append('-');
            else out.append(c);
        }
        return out.toString();
    }

    /** Whether {@code op} cannot be worked out: a zero divisor. */
    static boolean dividesByZero(CalculationSpec.Op op, List<BigDecimal> operands) {
        return op == CalculationSpec.Op.DIVIDE && operands.get(1).signum() == 0;
    }

    /** {@code op} over operands already read, not rounded to a scale: a group's value (roadmap §85). */
    static BigDecimal combine(CalculationSpec.Op op, List<BigDecimal> operands) {
        BigDecimal result;
        switch (op) {
            case SUM -> result = operands.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            case SUBTRACT -> result = operands.get(0).subtract(operands.get(1));
            case MULTIPLY -> result = operands.stream().reduce(BigDecimal.ONE, BigDecimal::multiply);
            case DIVIDE -> result = operands.get(0).divide(operands.get(1), DIVISION_SCALE, RoundingMode.HALF_UP);
            case AVERAGE -> result = operands.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(operands.size()), DIVISION_SCALE, RoundingMode.HALF_UP);
            case MIN -> result = operands.stream().reduce(BigDecimal::min).orElseThrow();
            case MAX -> result = operands.stream().reduce(BigDecimal::max).orElseThrow();
            default -> throw new IllegalStateException("Unknown operation " + op);
        }
        return result;
    }

    /** The one rounding: to the field's own decimals, at the very end. */
    static Result round(BigDecimal result, int scale) {
        BigDecimal rounded = result.setScale(scale, RoundingMode.HALF_UP);
        if (rounded.precision() - rounded.scale() > MAX_INTEGER_DIGITS) {
            return Result.unavailable(CalculationSpec.Reason.OVERFLOW);
        }
        if (rounded.signum() == 0) {
            rounded = BigDecimal.ZERO.setScale(scale, RoundingMode.UNNECESSARY);
        }
        return Result.of(rounded.toPlainString());
    }

    private static BigDecimal stripTrailingZeros(BigDecimal v) {
        if (v.signum() == 0) return BigDecimal.ZERO;
        BigDecimal s = v.stripTrailingZeros();
        // stripTrailingZeros of 100 is 1E+2: keep a non-negative scale so precision counts digits.
        return s.scale() < 0 ? s.setScale(0, RoundingMode.UNNECESSARY) : s;
    }
}
