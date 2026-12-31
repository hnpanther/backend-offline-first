package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.CalculationSpec;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The formula block of a field editor ({@code fragments/field-validation-blocks :: calculation}),
 * read the same way by every editor that offers the {@code calculated} type (roadmap §64).
 *
 * <p>The block posts eight operand rows as parallel lists: {@code calcOperand} — a field key, the
 * marker {@link #CONSTANT}, or blank for an unused row — and {@code calcConstant}, read only on a
 * row whose operand is the marker. A blank row is skipped, so the order of the rows that are used
 * is the order of the operands. A row may instead name one of the three groups ({@code #g1} …),
 * whose own operation and rows are read from {@link CalculationInput}'s group lists.
 */
public final class CalculatedFieldForm {

    /** The operand select's value for «a constant number». Never a field key: keys cannot start with '#'. */
    public static final String CONSTANT = "#const";
    /** The operand select's value for a group, followed by its number from 1. */
    public static final String GROUP = "#g";
    /** The formula itself among the owners of a «leave out empty inputs» tick. */
    private static final String TOP = "top";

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
                                            CalculationInput input, String ownKey,
                                            Collection<CalculatedFieldGuard.Field> siblings) {
        if (!CalculationSpec.isCalculated(dataType)) {
            return validation;
        }
        if (required) {
            // The operator cannot fill it; a required calculated field could only ever block.
            throw new IllegalArgumentException("A calculated field cannot be required.");
        }
        CalculationSpec spec = CalculationSpec.parse(read(input == null ? new CalculationInput() : input));
        Map<String, String> typeByKey = new LinkedHashMap<>();
        if (siblings != null) {
            for (CalculatedFieldGuard.Field s : siblings) {
                if (s != null && s.key() != null && !s.disabled()) typeByKey.put(s.key(), s.dataType());
            }
        }
        spec.validateForTypes(ownKey, typeByKey);
        return FieldValidationSupport.withCalculation(validation, dataType, spec);
    }

    /** The posted rows as a formula in the second form; {@link CalculationSpec} writes a plain one in the first. */
    private static Map<String, Object> read(CalculationInput in) {
        Set<Integer> used = new LinkedHashSet<>();
        Map<String, Object> expr = operation(in, TOP, in.getCalcOp(), 0,
                operands(in.getCalcOperand(), in.getCalcConstant(), 0, Integer.MAX_VALUE, name -> {
                    int group = name.startsWith(GROUP) && name.length() == GROUP.length() + 1
                            ? name.charAt(GROUP.length()) - '0' : 0;
                    if (group < 1 || group > CalculationSpec.MAX_GROUPS) return null;
                    used.add(group);
                    return Map.of("group", group(in, group));
                }));
        for (int group = 1; group <= CalculationSpec.MAX_GROUPS; group++) {
            if (!used.contains(group) && !groupOperands(in, group).isEmpty()) {
                throw new IllegalArgumentException("A filled group is not used in the formula.");
            }
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("v", 2);
        raw.put("op", CalculationSpec.GROUPED);
        raw.put("scale", in.getCalcScale());
        raw.put("expr", expr);
        return raw;
    }

    private static Map<String, Object> group(CalculationInput in, int group) {
        return operation(in, "g" + group, at(in.getCalcGroupOp(), group - 1), group, groupOperands(in, group));
    }

    private static List<Object> groupOperands(CalculationInput in, int group) {
        int from = (group - 1) * CalculationSpec.MAX_OPERANDS;
        return operands(in.getCalcGroupOperand(), in.getCalcGroupConstant(), from,
                from + CalculationSpec.MAX_OPERANDS, name -> null);
    }

    /** A tick left behind by an operation that cannot leave inputs out is not read, like any hidden control. */
    private static Map<String, Object> operation(CalculationInput in, String owner, String op, int position,
                                                 List<Object> operands) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("op", op);
        out.put("operands", operands);
        CalculationSpec.Op parsed = CalculationSpec.Op.parse(op);
        if (parsed != null && parsed.maySkipEmpty() && in.getCalcSkipEmpty() != null && in.getCalcSkipEmpty().contains(owner)) {
            out.put("skipEmpty", true);
            out.put("minAnswered", at(in.getCalcMinAnswered(), position));
        }
        return out;
    }

    private static List<Object> operands(List<String> names, List<String> constants, int from, int to,
                                         Function<String, Object> special) {
        List<Object> items = new ArrayList<>();
        for (int i = from; names != null && i < Math.min(to, names.size()); i++) {
            String name = at(names, i);
            if (name.isEmpty()) {
                continue;
            }
            Object group = special.apply(name);
            items.add(group != null ? group
                    : CONSTANT.equals(name) ? Map.of("const", at(constants, i)) : Map.of("field", name));
        }
        return items;
    }

    private static String at(List<String> values, int index) {
        return values == null || index >= values.size() || values.get(index) == null ? "" : values.get(index).trim();
    }

    private static CalculationSpec stored(Map<String, Object> validation) {
        if (validation == null) return null;
        try {
            return CalculationSpec.parse(validation.get(CalculationSpec.VALIDATION_KEY));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** A group as the edit form shows it: its number, operation, eight rows and tick. */
    public record GroupView(int number, String op, List<Map<String, String>> rows, Integer minAnswered) {
    }

    /** The three groups' blocks, the stored ones in the order the formula names them. */
    public static List<GroupView> groups(Map<String, Object> validation) {
        CalculationSpec spec = stored(validation);
        List<CalculationSpec.Expr> used = spec == null ? List.of()
                : spec.operands().stream().filter(CalculationSpec.Operand::isGroup).map(CalculationSpec.Operand::group).toList();
        List<GroupView> out = new ArrayList<>();
        for (int i = 0; i < CalculationSpec.MAX_GROUPS; i++) {
            CalculationSpec.Expr group = i < used.size() ? used.get(i) : null;
            out.add(new GroupView(i + 1, group == null ? CalculationSpec.Op.AVERAGE.code() : group.op().code(),
                    rows(group), group == null ? null : group.minAnswered()));
        }
        return out;
    }

    /** How many answers are enough when the formula itself leaves empty inputs out; null when it does not. */
    public static Integer minAnswered(Map<String, Object> validation) {
        CalculationSpec spec = stored(validation);
        return spec == null ? null : spec.expr().minAnswered();
    }

    /** The stored formula's operand rows for the edit form: eight rows, used ones first. */
    public static List<Map<String, String>> rows(Map<String, Object> validation) {
        CalculationSpec spec = stored(validation);
        return rows(spec == null ? null : spec.expr());
    }

    private static List<Map<String, String>> rows(CalculationSpec.Expr expr) {
        List<Map<String, String>> rows = new ArrayList<>();
        if (expr != null) {
            int group = 0;
            for (CalculationSpec.Operand o : expr.operands()) {
                rows.add(o.isGroup() ? Map.of("operand", GROUP + ++group, "constant", "") : o.isField()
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
        CalculationSpec spec = stored(validation);
        return (spec == null ? CalculationSpec.Op.SUBTRACT : spec.op()).code();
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
