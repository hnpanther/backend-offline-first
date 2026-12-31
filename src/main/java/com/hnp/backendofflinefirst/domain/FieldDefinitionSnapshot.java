package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;
import lombok.Data;

import java.math.BigDecimal;
import java.util.stream.IntStream;
import java.util.Objects;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Immutable copy of a {@link FieldDefinition} captured when a log sheet is generated.
 * Stored as JSON on {@link com.hnp.backendofflinefirst.entity.LogSheet}.
 */
@Data
public class FieldDefinitionSnapshot {

    private Long id;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private java.util.UUID bindingId;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private Long sourceClassId;
    private Long classId;
    private String key;
    private String label;
    private String dataType;
    private String unit;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String helpText;
    private boolean required;
    private Map<String, Object> validation;
    private Integer order;
    private Integer version;

    public static FieldDefinitionSnapshot from(FieldDefinition source) {
        FieldDefinitionSnapshot snapshot = new FieldDefinitionSnapshot();
        snapshot.setId(source.getId());
        snapshot.setBindingId(source.getBindingId());
        snapshot.setSourceClassId(source.getSourceClassId());
        snapshot.setClassId(source.getClassId());
        snapshot.setKey(source.getKey());
        snapshot.setLabel(source.getLabel());
        snapshot.setDataType(source.getDataType());
        snapshot.setUnit(source.getUnit());
        snapshot.setHelpText(source.getHelpText());
        snapshot.setRequired(source.isRequired());
        snapshot.setValidation(source.getValidation());
        snapshot.setOrder(source.getOrder());
        snapshot.setVersion(source.getVersion());
        return snapshot;
    }

    public FieldDefinition toFieldDefinition() {
        FieldDefinition fd = new FieldDefinition();
        fd.setId(id);
        fd.setBindingId(bindingId);
        fd.setSourceClassId(sourceClassId);
        fd.setClassId(classId);
        fd.setKey(key);
        fd.setLabel(label);
        fd.setDataType(dataType);
        fd.setUnit(unit);
        fd.setHelpText(helpText);
        fd.setRequired(required);
        fd.setValidation(validation);
        fd.setOrder(order);
        fd.setVersion(version);
        fd.setDeleted(false);
        return fd;
    }

    /**
     * Whether a client's copy is this definition. The copy went through JavaScript, where 10.0 is written
     * 10, and an app fills in an order and a version the server never had. {@code equals} called both
     * a different form and refused the draft (issue R-71).
     */
    public static boolean sameAsCopy(List<FieldDefinitionSnapshot> own, List<FieldDefinitionSnapshot> copy) {
        if (own == null || copy == null || own.size() != copy.size()) {
            return false;
        }
        for (int i = 0; i < own.size(); i++) {
            if (!own.get(i).sameAsCopy(copy.get(i))) {
                return false;
            }
        }
        return true;
    }

    private boolean sameAsCopy(FieldDefinitionSnapshot copy) {
        return copy != null && required == copy.required
                && Objects.equals(id, copy.id) && Objects.equals(key, copy.key)
                && Objects.equals(label, copy.label) && Objects.equals(dataType, copy.dataType)
                && Objects.equals(unit, copy.unit) && Objects.equals(helpText, copy.helpText)
                && (order == null || order.equals(copy.order)) && (version == null || version.equals(copy.version))
                && sameJson(validation, copy.validation);
    }

    private static boolean sameJson(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) {
            return new BigDecimal(x.toString()).compareTo(new BigDecimal(y.toString())) == 0;
        }
        if (a instanceof Map<?, ?> x && b instanceof Map<?, ?> y) {
            return x.keySet().equals(y.keySet()) && x.entrySet().stream().allMatch(e -> sameJson(e.getValue(), y.get(e.getKey())));
        }
        if (a instanceof List<?> x && b instanceof List<?> y) {
            return x.size() == y.size() && IntStream.range(0, x.size()).allMatch(i -> sameJson(x.get(i), y.get(i)));
        }
        return Objects.equals(a, b);
    }

    public static Comparator<FieldDefinitionSnapshot> displayOrder() {
        return Comparator
                .comparing((FieldDefinitionSnapshot s) -> s.getOrder() != null ? s.getOrder() : Integer.MAX_VALUE)
                .thenComparing(FieldDefinitionSnapshot::getKey, Comparator.nullsLast(String::compareTo));
    }

    public static List<FieldDefinition> toFieldDefinitions(List<FieldDefinitionSnapshot> snapshots) {
        if (snapshots == null || snapshots.isEmpty()) {
            return List.of();
        }
        return snapshots.stream()
                .sorted(displayOrder())
                .map(FieldDefinitionSnapshot::toFieldDefinition)
                .toList();
    }
}
