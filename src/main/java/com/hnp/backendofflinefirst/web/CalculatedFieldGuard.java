package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.CalculationSpec;
import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Refuses an edit that would leave a calculated field reading a field that is gone (roadmap §64).
 *
 * <p>A formula names its operands by key. Renaming an operand, changing its type, disabling it or
 * deleting it would leave every later value {@code UNAVAILABLE} — never a wrong number, but a
 * field that silently stops working. The administrator removes the operand from the formula first.
 */
public final class CalculatedFieldGuard {

    /** One field of an owner, whatever entity it is stored in. */
    public record Field(Long id, String key, String label, String dataType, boolean disabled,
                        Map<String, Object> validation) {
        public static Field of(FieldDefinition f) {
            return new Field(f.getId(), f.getKey(), f.getLabel(), f.getDataType(), f.isDeleted(), f.getValidation());
        }

        public static Field of(com.hnp.backendofflinefirst.entity.FormField f) {
            return new Field(f.getId(), f.getKey(), f.getLabel(), f.getDataType(), f.isDeleted(), f.getValidation());
        }

        public static Field of(com.hnp.backendofflinefirst.entity.LogSheetField f) {
            return new Field(f.getId(), f.getKey(), f.getLabel(), f.getDataType(), f.isDeleted(), f.getValidation());
        }

        /** A field as an editor posted it, before it is stored. */
        public static Field posted(Long id, String key, String label, String dataType, Map<String, Object> validation) {
            return new Field(id, key, label, dataType, false, validation);
        }

        public Field with(Map<String, Object> newValidation) {
            return new Field(id, key, label, dataType, disabled, newValidation);
        }

        public FieldDefinition toDefinition() {
            FieldDefinition out = new FieldDefinition();
            out.setId(id);
            out.setKey(key);
            out.setLabel(label);
            out.setDataType(dataType);
            out.setValidation(validation);
            return out;
        }
    }

    private CalculatedFieldGuard() {
    }

    public static List<Field> ofDefinitions(Collection<FieldDefinition> fields) {
        return fields == null ? List.of() : fields.stream().filter(Objects::nonNull).map(Field::of).toList();
    }

    public static List<Field> ofFormFields(Collection<com.hnp.backendofflinefirst.entity.FormField> fields) {
        return fields == null ? List.of() : fields.stream().filter(Objects::nonNull).map(Field::of).toList();
    }

    /** The fields of a page, whichever of the three entities it is made of. */
    public static List<Field> ofAny(Collection<?> fields) {
        return fields == null ? List.of() : fields.stream().map(f -> switch (f) {
            case FieldDefinition d -> Field.of(d);
            case com.hnp.backendofflinefirst.entity.FormField d -> Field.of(d);
            case com.hnp.backendofflinefirst.entity.LogSheetField d -> Field.of(d);
            case null, default -> null;
        }).filter(Objects::nonNull).toList();
    }

    /** The field with this id among {@code fields}, or null. */
    public static Field byId(Collection<Field> fields, Long id) {
        return fields == null ? null : fields.stream().filter(f -> Objects.equals(f.id(), id)).findFirst().orElse(null);
    }

    public static List<Field> ofQuestions(Collection<com.hnp.backendofflinefirst.entity.LogSheetField> fields) {
        return fields == null ? List.of() : fields.stream().filter(Objects::nonNull).map(Field::of).toList();
    }

    /**
     * For an edit of {@code existing} to {@code newKey} / {@code newType}.
     *
     * @param formulaOwners the fields whose formulas may name it — its own owner's, and for a class
     *                      field its sub-classes' too; disabled ones are ignored
     */
    public static void assertNotAnOperand(Field existing, String newKey, String newType,
                                          Collection<Field> formulaOwners) {
        if (existing == null || existing.key() == null) return;
        boolean keepsOperandShape = Objects.equals(existing.key(), newKey)
                && "number".equalsIgnoreCase(String.valueOf(newType));
        if (keepsOperandShape) return;
        assertUnused(existing, formulaOwners);
    }

    /** For disabling or deleting {@code existing}. */
    public static void assertUnused(Field existing, Collection<Field> formulaOwners) {
        if (existing == null || existing.key() == null || formulaOwners == null) return;
        for (Field owner : formulaOwners) {
            if (owner == null || owner.disabled() || Objects.equals(owner.id(), existing.id())
                    || !CalculationSpec.isCalculated(owner.dataType()) || owner.validation() == null) continue;
            CalculationSpec spec;
            try {
                spec = CalculationSpec.parse(owner.validation().get(CalculationSpec.VALIDATION_KEY));
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (spec.fieldKeys().contains(existing.key())) {
                throw new IllegalArgumentException("A formula field is used by a calculated field: "
                        + (owner.label() == null ? owner.key() : owner.label()));
            }
        }
    }
}
