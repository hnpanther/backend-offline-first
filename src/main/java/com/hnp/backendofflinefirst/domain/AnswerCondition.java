package com.hnp.backendofflinefirst.domain;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One question about one answer: «وضعیت پمپ» is one of «روشن». The same closed operators as a state
 * gate ({@link FieldGateOperators}) and judged by the same code, so a button's condition, a dependent
 * field and a gated band cannot read one answer in three ways.
 *
 * <p>The answer is read as a person reads it: a calculated field as its number, a reference-list
 * answer as its code, a unit as its id, an empty photograph as no answer. A condition that cannot be read does not hold.
 */
public record AnswerCondition(String field, String op, List<String> values, Double value) {

    public static final String KEY_FIELD = FieldValidationSupport.KEY_GATE_FIELD;
    public static final String KEY_OP = FieldValidationSupport.KEY_GATE_OP;
    public static final String KEY_VALUES = FieldValidationSupport.KEY_GATE_VALUES;
    public static final String KEY_VALUE = FieldValidationSupport.KEY_GATE_VALUE;
    public static final int MAX_VALUES = 30;
    public static final int MAX_VALUE_LENGTH = 200;

    public AnswerCondition {
        field = field == null ? "" : field.trim();
        op = op == null ? "" : op.trim();
        values = values == null ? List.of()
                : values.stream().filter(v -> v != null && !v.isBlank()).map(String::trim).distinct().toList();
    }

    /** Refuses a condition nobody could read; messages are shown to the administrator as they are. */
    public AnswerCondition requireReadable(String what) {
        if (field.isEmpty()) {
            throw new IllegalArgumentException("فیلد شرط «" + what + "» را انتخاب کنید.");
        }
        if (!FieldGateOperators.isValid(op)) {
            throw new IllegalArgumentException("نوع مقایسهٔ شرط «" + what + "» را انتخاب کنید.");
        }
        if (FieldGateOperators.takesOptions(op)) {
            if (values.isEmpty()) {
                throw new IllegalArgumentException("مقدار شرط «" + what + "» را بنویسید.");
            }
            if (values.size() > MAX_VALUES || values.stream().anyMatch(v -> v.length() > MAX_VALUE_LENGTH)) {
                throw new IllegalArgumentException("شرط «" + what + "» حداکثر ۳۰ مقدار دارد، هر کدام تا ۲۰۰ نویسه.");
            }
        }
        if (FieldGateOperators.takesNumber(op) && (value == null || value.isNaN() || value.isInfinite())) {
            throw new IllegalArgumentException("عدد شرط «" + what + "» را بنویسید.");
        }
        return this;
    }

    public static AnswerCondition parse(Object raw) {
        if (!(raw instanceof Map<?, ?> m)) {
            return null;
        }
        List<String> values = m.get(KEY_VALUES) instanceof Collection<?> c
                ? c.stream().map(String::valueOf).toList() : List.of();
        Double value = number(m.get(KEY_VALUE));
        return new AnswerCondition(text(m.get(KEY_FIELD)), text(m.get(KEY_OP)), values, value);
    }

    /** The stored form: only what the operator uses. */
    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(KEY_FIELD, field);
        out.put(KEY_OP, op);
        if (FieldGateOperators.takesOptions(op) || FieldGateOperators.SEVERITY.equals(op)) {
            out.put(KEY_VALUES, values);
        }
        if (FieldGateOperators.takesNumber(op)) {
            out.put(KEY_VALUE, value);
        }
        return out;
    }

    public boolean holds(Map<String, Object> answers) {
        return FieldValidationSupport.gateMatches(toMap(), readable(answers, field));
    }

    /** «وضعیت پمپ یکی از: روشن» with the field's own label. */
    public String describe(String fieldLabel) {
        return describe(fieldLabel, value -> value);
    }

    /** @param valueOf the words for a compared value that is an id */
    public String describe(String fieldLabel, java.util.function.UnaryOperator<String> valueOf) {
        Map<String, Object> worded = new AnswerCondition(field, op, values.stream().map(valueOf).toList(), value).toMap();
        worded.put(KEY_FIELD, fieldLabel == null || fieldLabel.isBlank() ? field : fieldLabel);
        return FieldValidationSupport.gateSummaryFa(worded);
    }

    /** The one answer the condition asks about, in the shape a comparison reads. */
    private static Map<String, Object> readable(Map<String, Object> answers, String field) {
        if (answers == null) {
            return Map.of();
        }
        Object raw = answers.get(field);
        if (raw == null) {
            String wanted = field.toLowerCase(Locale.ROOT);
            for (Map.Entry<String, Object> e : answers.entrySet()) {
                if (e.getKey() != null && e.getKey().toLowerCase(Locale.ROOT).equals(wanted)) {
                    raw = e.getValue();
                    break;
                }
            }
        }
        if (!FormDataValidationSupport.isAnswered(raw)) {
            return Map.of();
        }
        if (CalculatedValues.isStamp(raw)) {
            raw = CalculatedValues.numberOf(raw);
        } else if (UnitValues.isStamp(raw)) {
            // By id: a unit's code and name may change, and the condition must go on meaning the same unit.
            raw = String.valueOf(UnitValues.idOf(raw));
        } else if (raw instanceof Map<?, ?> || raw instanceof Collection<?>) {
            List<String> codes = LookupValues.codesOf(raw);
            if (!codes.isEmpty()) {
                raw = codes;
            }
        }
        return raw == null ? Map.of() : Map.of(field, raw);
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Double number(Object value) {
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return value == null ? null : Double.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
