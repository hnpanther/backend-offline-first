package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.List;
import java.util.Set;

/**
 * One field as a condition may ask about it: by its options, as a number, by text, or only whether it
 * was answered. Shared by every editor of a condition on an answer — a button's («ارتباط با
 * سامانه‌های دیگر») and a dependent field's — so a field is never comparable in one and not the other.
 */
public record FieldChoice(String key, String label, String dataType, Compare compare, List<Option> options) {

    public enum Compare { OPTIONS, NUMBER, TEXT, ANSWERED }

    public record Option(String value, String label) {}

    private static final Set<String> NOT_COMPARED = Set.of("image", "audio", "video", "signature",
            LocationValues.TYPE_VALUE, LineGroups.TYPE, "asset", "datetime");

    public static FieldChoice of(FieldDefinition def) {
        String type = def.getDataType();
        List<Option> options = "checkbox".equals(type)
                ? List.of(new Option("true", "بله"), new Option("false", "خیر"))
                : FieldValidationSupport.optionList(def.getValidation(), FieldValidationSupport.KEY_OPTIONS).stream()
                        .map(o -> new Option(o, o)).toList();
        // The units themselves come from the database: UnitAnswerService.choice.
        Compare compare = !options.isEmpty() || UnitValues.isUnitField(type) ? Compare.OPTIONS
                : "number".equals(type) || CalculationSpec.DATA_TYPE.equals(type) ? Compare.NUMBER
                : NOT_COMPARED.contains(type) ? Compare.ANSWERED : Compare.TEXT;
        return new FieldChoice(def.getKey(), FieldDependency.nameOf(def), type, compare, options);
    }

    public FieldChoice withOptions(List<Option> offered) {
        return new FieldChoice(key, label, dataType, compare, offered);
    }

    /** Whether the operator means anything for this field; an operator this build does not know does not. */
    public boolean allows(String op) {
        if (FieldGateOperators.takesNoOperand(op)) {
            // A box is ticked or not; «answered» would mean something else on the panel and on a tablet.
            return !"checkbox".equals(dataType);
        }
        if (FieldGateOperators.SEVERITY.equals(op)) {
            return compare == Compare.NUMBER || "select".equals(dataType) || "multiselect".equals(dataType);
        }
        return FieldGateOperators.takesNumber(op) ? compare == Compare.NUMBER
                : FieldGateOperators.takesOptions(op) && (compare == Compare.OPTIONS || compare == Compare.TEXT);
    }
}
