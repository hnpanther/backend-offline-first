package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The server's value of every calculated field in one answer map (roadmap §64 D3, D4).
 *
 * <p><b>The server is the only writer.</b> Whatever a client sent under a calculated key is
 * discarded — not refused, so an older tablet that drew the key as a text box still delivers its
 * round — and the value is computed again from the operands in the same map and the formula
 * frozen in the definitions. The result is a typed value:
 *
 * <pre>{"type": "calculated", "value": "0.85", "state": "OK", "formulaHash": "sha256:…"}
 * {"type": "calculated", "state": "UNAVAILABLE", "reason": "MISSING_OPERAND", "formulaHash": "sha256:…"}</pre>
 *
 * <p>It is a function of the operands and the frozen formula only, so an unchanged re-save writes
 * the same bytes and therefore no revision and no change of authorship. When no field operand is
 * answered there is nothing to compute and the key is absent, so an untouched asset stays
 * {@code {}}; once one is answered and another is not, the value is {@code UNAVAILABLE}: missing
 * is never zero.
 *
 * <p>Applied on every write path before severity and before a signature's hash, which leaves
 * calculated fields out ({@link SignatureValues}): they are a function of answers it already covers.
 */
public final class CalculatedValues {

    public static final String KEY_VALUE = "value";
    public static final String KEY_STATE = "state";
    public static final String KEY_REASON = "reason";
    public static final String KEY_HASH = "formulaHash";
    public static final String STATE_OK = "OK";
    public static final String STATE_UNAVAILABLE = "UNAVAILABLE";

    private CalculatedValues() {
    }

    /** Whether {@code value} is a stamped calculated value. */
    public static boolean isStamp(Object value) {
        return value instanceof Map<?, ?> m && CalculationSpec.TYPE_VALUE.equals(m.get("type"));
    }

    /** The stamped number, or null when the value is unavailable or not a stamp. */
    public static BigDecimal numberOf(Object value) {
        if (!isStamp(value)) return null;
        Map<?, ?> m = (Map<?, ?>) value;
        if (!STATE_OK.equals(m.get(KEY_STATE)) || m.get(KEY_VALUE) == null) return null;
        try {
            return new BigDecimal(String.valueOf(m.get(KEY_VALUE)));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** What a reader shows: the number, or «—» with the reason. */
    public static String display(Object value) {
        // Anything under a calculated key that the server did not stamp is a device's text, never
        // the computed value — so it is never shown as one.
        if (!isStamp(value)) return value == null ? "" : "—";
        Map<?, ?> m = (Map<?, ?>) value;
        if (STATE_OK.equals(m.get(KEY_STATE)) && m.get(KEY_VALUE) != null) {
            return String.valueOf(m.get(KEY_VALUE));
        }
        try {
            return "— (" + CalculationSpec.Reason.valueOf(String.valueOf(m.get(KEY_REASON))).labelFa() + ")";
        } catch (IllegalArgumentException e) {
            return "—";
        }
    }

    /**
     * Strips client values under calculated keys and stamps the server's. A line-group column
     * cannot be calculated ({@code LineGroups.COLUMN_TYPES}), so only top-level keys are stamped.
     *
     * @return a new map; {@code formData} is not modified
     */
    public static Map<String, Object> stamp(Map<String, Object> formData, Collection<FieldDefinition> defs) {
        if (formData == null || defs == null || defs.isEmpty()) return formData;
        if (defs.stream().noneMatch(CalculationSpec::isCalculated)) return formData;

        Map<String, Object> out = new LinkedHashMap<>(formData);
        Map<String, String> typeByKey = new LinkedHashMap<>();
        for (FieldDefinition def : defs) {
            if (def != null && def.getKey() != null) typeByKey.put(def.getKey(), def.getDataType());
        }
        for (FieldDefinition def : defs) {
            if (CalculationSpec.isCalculated(def)) {
                stampKey(out, def.getKey(), CalculationSpec.of(def), typeByKey);
            }
        }
        return out;
    }

    /**
     * The arithmetic on raw answers: the operation over {@code rawOperands} in order, where a
     * constant is already a {@link BigDecimal}, an unanswered operand is missing and anything this
     * arithmetic does not read as a number is invalid. Missing wins over invalid; both win over
     * the operation. The fixture {@code calculation-vectors.json} is run through this.
     */
    public static CalculationArithmetic.Result compute(CalculationSpec.Op op, int scale, List<Object> rawOperands) {
        boolean missing = false;
        boolean invalid = false;
        List<BigDecimal> values = new ArrayList<>();
        for (Object raw : rawOperands) {
            if (!FormDataValidationSupport.isAnswered(raw)) {
                missing = true;
                continue;
            }
            BigDecimal v = CalculationArithmetic.parseOperand(raw);
            if (v == null) invalid = true;
            else values.add(v);
        }
        if (missing) return CalculationArithmetic.Result.unavailable(CalculationSpec.Reason.MISSING_OPERAND);
        if (invalid) return CalculationArithmetic.Result.unavailable(CalculationSpec.Reason.INVALID_OPERAND);
        return CalculationArithmetic.apply(op, values, scale);
    }

    private static void stampKey(Map<String, Object> data, String key, CalculationSpec spec,
                                 Map<String, String> typeByKey) {
        data.remove(key);
        if (spec == null) return;
        boolean anyAnswered = false;
        boolean wrongType = false;
        List<Object> raw = new ArrayList<>();
        for (CalculationSpec.Operand operand : spec.operands()) {
            if (!operand.isField()) {
                raw.add(operand.constant());
                continue;
            }
            Object answer = data.get(operand.field());
            if (FormDataValidationSupport.isAnswered(answer)) {
                anyAnswered = true;
                // A frozen formula whose operand is no longer a number field (an editor refuses
                // this; a hand-edited snapshot might not) reads nothing from it.
                if (!"number".equalsIgnoreCase(String.valueOf(typeByKey.get(operand.field())).trim())) {
                    wrongType = true;
                }
            }
            raw.add(answer);
        }
        // Nothing to compute from yet: an untouched asset stays {}.
        if (!anyAnswered) return;
        CalculationArithmetic.Result result = wrongType
                ? CalculationArithmetic.Result.unavailable(CalculationSpec.Reason.INVALID_OPERAND)
                : compute(spec.op(), spec.scale(), raw);
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("type", CalculationSpec.TYPE_VALUE);
        if (result.ok()) {
            value.put(KEY_VALUE, result.value());
            value.put(KEY_STATE, STATE_OK);
        } else {
            value.put(KEY_STATE, STATE_UNAVAILABLE);
            value.put(KEY_REASON, result.reason().name());
        }
        value.put(KEY_HASH, spec.hash());
        data.put(key, value);
    }
}
