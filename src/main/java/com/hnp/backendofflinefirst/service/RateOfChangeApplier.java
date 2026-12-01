package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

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
        for (FieldDefinition def : defs) {
            if (def == null || def.getKey() == null || !"number".equals(def.getDataType())) {
                continue;
            }
            if (FieldValidationSupport.rateMaxDelta(def.getValidation()) == null) {
                continue;
            }
            Double previous = history.previousNumber(
                    entry.getAssetId(), def.getKey(), beforeExclusive, entry.getId(), null);
            if (FieldValidationSupport.exceedsRate(def.getValidation(), entry.getFormData().get(def.getKey()), previous)) {
                jumped.add(def.getKey());
            }
        }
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
}
