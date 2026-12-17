package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.CalculationSpec;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The formula block of a field editor ({@code fragments/field-validation-blocks :: calculation}),
 * read the same way by every editor that offers the {@code calculated} type (roadmap §64).
 *
 * <p>The block posts eight operand rows as parallel lists: {@code calcOperand} — a field key, the
 * marker {@link #CONSTANT}, or blank for an unused row — and {@code calcConstant}, read only on a
 * row whose operand is the marker. A blank row is skipped, so the order of the rows that are used
 * is the order of the operands.
 */
public final class CalculatedFieldForm {

    /** The operand select's value for «a constant number». Never a field key: keys cannot start with '#'. */
    public static final String CONSTANT = "#const";

    private CalculatedFieldForm() {
    }

    /**
     * Reads, checks and stores the formula: {@code validation} as {@code build} returned it, with
     * {@code validation.calculation} added for a calculated field. Any other type is returned
     * unchanged, so a hidden block left filled after a type change stores nothing.
     *
     * @param siblings the other fields of the same owner — the operands must be number fields among them
     * @throws IllegalArgumentException a formula the server would not compute, in words the panel translates
     */
    public static Map<String, Object> apply(Map<String, Object> validation, String dataType, boolean required,
                                            String op, String scale, List<String> operands,
                                            List<String> constants, String ownKey,
                                            Collection<CalculatedFieldGuard.Field> siblings) {
        if (!CalculationSpec.isCalculated(dataType)) {
            return validation;
        }
        if (required) {
            // The operator cannot fill it; a required calculated field could only ever block.
            throw new IllegalArgumentException("A calculated field cannot be required.");
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("v", 1);
        raw.put("op", op);
        raw.put("scale", scale);
        List<Object> items = new ArrayList<>();
        List<String> names = operands == null ? List.of() : operands;
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i) == null ? "" : names.get(i).trim();
            if (name.isEmpty()) {
                continue;
            }
            if (CONSTANT.equals(name)) {
                String constant = constants != null && i < constants.size() ? constants.get(i) : null;
                items.add(Map.of("const", constant == null ? "" : constant.trim()));
            } else {
                items.add(Map.of("field", name));
            }
        }
        raw.put("operands", items);
        CalculationSpec spec = CalculationSpec.parse(raw);
        Map<String, String> typeByKey = new LinkedHashMap<>();
        if (siblings != null) {
            for (CalculatedFieldGuard.Field s : siblings) {
                if (s != null && s.key() != null && !s.disabled()) typeByKey.put(s.key(), s.dataType());
            }
        }
        spec.validateForTypes(ownKey, typeByKey);
        return FieldValidationSupport.withCalculation(validation, dataType, spec);
    }

    /** The stored formula's operand rows for the edit form: eight rows, used ones first. */
    public static List<Map<String, String>> rows(Map<String, Object> validation) {
        List<Map<String, String>> rows = new ArrayList<>();
        CalculationSpec spec = null;
        if (validation != null) {
            try {
                spec = CalculationSpec.parse(validation.get(CalculationSpec.VALIDATION_KEY));
            } catch (IllegalArgumentException ignored) {
                spec = null;
            }
        }
        if (spec != null) {
            for (CalculationSpec.Operand o : spec.operands()) {
                rows.add(o.isField()
                        ? Map.of("operand", o.field(), "constant", "")
                        : Map.of("operand", CONSTANT, "constant", o.constant().toPlainString()));
            }
        }
        while (rows.size() < CalculationSpec.MAX_OPERANDS) {
            rows.add(Map.of("operand", "", "constant", ""));
        }
        return rows;
    }

    /** The stored operation code, or {@code subtract} for a new field. */
    public static String op(Map<String, Object> validation) {
        Object raw = validation == null ? null : validation.get(CalculationSpec.VALIDATION_KEY);
        if (raw instanceof Map<?, ?> m && m.get("op") != null) {
            return String.valueOf(m.get("op"));
        }
        return CalculationSpec.Op.SUBTRACT.code();
    }

    /** The stored number of decimals, or 2 for a new field. */
    public static int scale(Map<String, Object> validation) {
        Object raw = validation == null ? null : validation.get(CalculationSpec.VALIDATION_KEY);
        if (raw instanceof Map<?, ?> m && m.get("scale") instanceof Number n) {
            return n.intValue();
        }
        return 2;
    }

    /** «فرمول: اختلاف = خروجی − ورودی» for a list row; empty for any other field. */
    public static String sentence(FieldDefinition field, Collection<FieldDefinition> siblings) {
        CalculationSpec spec = CalculationSpec.of(field);
        if (spec == null) {
            return "";
        }
        Map<String, String> labels = new LinkedHashMap<>();
        if (siblings != null) {
            for (FieldDefinition s : siblings) {
                if (s != null && s.getKey() != null) {
                    labels.put(s.getKey(), s.getLabel() == null ? s.getKey() : s.getLabel());
                }
            }
        }
        return spec.sentenceFa(null, labels);
    }
}
