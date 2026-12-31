package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.FieldDependencies;
import com.hnp.backendofflinefirst.domain.FieldDependency;
import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What a field may say about the other fields of its page, for every field editor of the panel — a
 * class, a form, a template and a custom round: its formula (roadmap §64) and what it waits for
 * (roadmap §84). An editor calls {@link #apply} when it saves a field, {@link #requireStillServes}
 * before it changes one and {@link #requireUnused} before it disables or deletes one.
 */
public final class FieldRules {

    private FieldRules() {
    }

    /**
     * Adds the posted formula and dependency to what {@code FieldValidationSupport.build} returned, which
     * is a rebuild and would otherwise drop them.
     *
     * @param own      the field as posted; its {@code id} is null for a new one
     * @param siblings the fields of the same page, the edited one among them or not
     * @throws IllegalArgumentException when the rule could not be judged on the page
     */
    public static Map<String, Object> apply(CalculatedFieldGuard.Field own, boolean required, Map<String, Object> validation,
                                            CalculationInput calculation, DependencyInput dependency,
                                            Collection<CalculatedFieldGuard.Field> siblings) {
        Map<String, Object> out = CalculatedFieldForm.apply(validation, own.dataType(), required, calculation, own.key(), siblings);
        FieldDependency waitsFor = dependency == null ? null : dependency.read();
        if (waitsFor != null) {
            out = out == null ? new LinkedHashMap<>() : new LinkedHashMap<>(out);
            out.put(FieldDependency.KEY, waitsFor.toMap());
        }
        FieldDefinition saved = own.with(out).toDefinition();
        saved.setRequired(required);
        List<FieldDefinition> others = others(own, siblings);
        FieldDependencies.requireUsable(saved, others);
        FieldDependencies.requireStillServes(saved, saved, others);
        return out;
    }

    /** For an edit of {@code before} into {@code after}. */
    public static void requireStillServes(CalculatedFieldGuard.Field before, CalculatedFieldGuard.Field after,
                                          Collection<CalculatedFieldGuard.Field> owners) {
        CalculatedFieldGuard.assertNotAnOperand(before, after.key(), after.dataType(), owners);
        if (before != null) {
            FieldDependencies.requireStillServes(before.toDefinition(), after.toDefinition(), others(before, owners));
        }
    }

    /** For disabling or deleting {@code existing}. */
    public static void requireUnused(CalculatedFieldGuard.Field existing, Collection<CalculatedFieldGuard.Field> owners) {
        CalculatedFieldGuard.assertUnused(existing, owners);
        if (existing != null) {
            FieldDependencies.requireStillServes(existing.toDefinition(), null, others(existing, owners));
        }
    }

    private static List<FieldDefinition> others(CalculatedFieldGuard.Field own, Collection<CalculatedFieldGuard.Field> fields) {
        return fields.stream()
                .filter(f -> f.key() != null && !f.disabled() && !f.key().equalsIgnoreCase(own.key())
                        && (own.id() == null || !Objects.equals(f.id(), own.id())))
                .map(CalculatedFieldGuard.Field::toDefinition).toList();
    }
}
