package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.EntrySeverityEvaluator;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.ReadingBreachCause;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A second pass after {@code EntrySeverityEvaluator}: a number that jumped further than its
 * rate limit from the previous accepted sample is {@code DANGER}, so the alarm rule already
 * in force sees it. No previous sample means the limit stays silent and only the band applies.
 *
 * <p>Not used by the startup backfill. That pass would judge old rows against today's previous
 * sample, which is not the sample that existed when they were taken.
 */
@Component
@RequiredArgsConstructor
public class RateOfChangeApplier {

    private final ParameterSampleHistory history;

    public void apply(LogSheetEntry entry, List<FieldDefinition> defs, long beforeExclusive) {
        if (entry == null || entry.getFormData() == null || defs == null || defs.isEmpty()) {
            return;
        }
        List<String> jumped = new ArrayList<>();
        Map<String, FieldDefinition> configured = new LinkedHashMap<>();
        for (FieldDefinition def : defs) {
            if (def != null && def.getKey() != null && "number".equals(def.getDataType())
                    && entry.getFormData().get(def.getKey()) != null
                    && FieldValidationSupport.rateMaxDelta(def.getValidation()) != null) {
                configured.put(def.getKey(), def);
            }
        }
        Map<String, Double> previous = configured.isEmpty() ? Map.of() : history.previousNumbers(
                entry.getAssetId(), configured.keySet(), beforeExclusive, entry.getId(), null);
        for (FieldDefinition def : configured.values()) {
            if (FieldValidationSupport.exceedsRate(def.getValidation(), entry.getFormData().get(def.getKey()),
                    previous.get(def.getKey()))) {
                jumped.add(def.getKey());
            }
        }
        stampCauses(entry, defs, jumped);
        if (jumped.isEmpty()) {
            return;
        }
        List<String> rest = new ArrayList<>();
        if (entry.getBreachedFields() != null) {
            for (String key : entry.getBreachedFields()) {
                if (!jumped.contains(key)) {
                    rest.add(key);
                }
            }
        }
        List<String> breached = new ArrayList<>(jumped);
        breached.addAll(rest);
        entry.setBreachedFields(breached);
        entry.setMaxSeverity(FieldValidationSeverity.DANGER.name());
    }

    /**
     * One cause per breached key, from the band judgement and the jump list. A clean parameter
     * is left out. The band is read from the evaluator, not from {@code breached_fields}, because
     * this method is also what rewrites that list.
     */
    private static void stampCauses(LogSheetEntry entry, List<FieldDefinition> defs, List<String> jumped) {
        Map<String, FieldValidationSeverity> bands = EntrySeverityEvaluator.fieldSeverities(entry, defs, null);
        Set<String> keys = new LinkedHashSet<>(bands.keySet());
        keys.addAll(jumped);
        Map<String, String> causes = new LinkedHashMap<>();
        for (String key : keys) {
            ReadingBreachCause cause = ReadingBreachCause.of(bands.get(key), jumped.contains(key));
            if (cause != null) {
                causes.put(key, cause.name());
            }
        }
        entry.setBreachCauses(causes.isEmpty() ? null : causes);
    }
}
