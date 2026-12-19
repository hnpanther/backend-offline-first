package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormParameterReading;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.repository.FormParameterReadingRepository;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService.ClassParameter;
import com.hnp.backendofflinefirst.service.alarm.AlarmQueue;
import com.hnp.backendofflinefirst.service.alarm.AlarmRuleService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns an accepted filing into the parameter samples the alarm queue and the rate limit read.
 *
 * <p>{@code SUBMITTED} and {@code APPROVED} count. A draft does not. Void and reopen mark the
 * samples inactive and ask the same alarm queue to re-judge those pairs. Approve and unapprove
 * leave the samples as they are, because the filing is still an accepted reading — except on a
 * form that requires approval (V74), where only {@code APPROVED} counts: approving writes the
 * samples and withdrawing the approval deactivates them ({@code FormApprovalPolicy.accepted}).
 */
@Service
@RequiredArgsConstructor
public class FormParameterReadingService {

    private static final int MAX_TEXT = 1000;

    private final FormParameterReadingRepository readings;
    private final FormFieldService formFieldService;
    private final AssetFieldQueryService assetFieldQueryService;
    private final AlarmQueue alarmQueue;

    @Transactional
    public void sync(FormSubmission submission) {
        if (submission == null || submission.getId() == null) {
            return;
        }
        // SUBMITTED or APPROVED — or APPROVED alone for a form that requires approval (V74).
        boolean counts = com.hnp.backendofflinefirst.domain.FormApprovalPolicy.accepted(submission);
        if (counts) {
            replace(submission);
        } else {
            readings.deactivateBySubmissionId(submission.getId());
        }
        alarmQueue.requestForm(submission.getId(), counts ? "COMPLETED" : "VOIDED");
    }

    @Transactional
    public void restore(Long submissionId) {
        readings.activateBySubmissionId(submissionId);
        alarmQueue.requestForm(submissionId, "COMPLETED");
    }

    private void replace(FormSubmission submission) {
        List<FormParameterReading> rows = collect(submission);
        record Pair(Long asset, Long field) {}
        var replaced = new java.util.HashSet<Pair>();
        for (var row : rows) replaced.add(new Pair(row.getAssetId(), row.getFieldDefinitionId()));
        for (var previous : readings.findByFormSubmissionId(submission.getId())) {
            if (replaced.contains(new Pair(previous.getAssetId(), previous.getFieldDefinitionId()))) {
                readings.delete(previous);
            } else {
                // Keep the retired pair addressable by the deferred alarm evaluation.
                previous.setActive(false);
                previous.setSuperseded(true);
            }
        }
        if (!rows.isEmpty()) {
            readings.saveAll(rows);
        }
    }

    private List<FormParameterReading> collect(FormSubmission submission) {
        List<FieldDefinition> defs = formFieldService.resolveForSubmission(submission);
        Map<String, Object> formData = submission.getFormData() == null ? Map.of() : submission.getFormData();
        long readAt = submission.getDeviceTimeAt() != null ? submission.getDeviceTimeAt()
                : submission.getSubmittedAt() != null ? submission.getSubmittedAt()
                : System.currentTimeMillis();
        Map<String, FormParameterReading> byPair = new LinkedHashMap<>();
        if (defs == null) {
            return List.of();
        }
        for (FieldDefinition group : defs) {
            if (group == null || !LineGroups.isLines(group.getDataType())
                    || !LineGroups.isAssetParameters(group.getValidation())) {
                continue;
            }
            Object rawRows = formData.get(group.getKey());
            if (!(rawRows instanceof List<?> rows)) {
                continue;
            }
            Long assetId = assetId(formData.get(LineGroups.assetFieldKey(group.getValidation())));
            if (assetId == null) {
                continue;
            }
            Map<String, ClassParameter> catalogue = new LinkedHashMap<>();
            for (ClassParameter parameter : assetFieldQueryService.parametersOfAsset(assetId)) {
                if (parameter.key() != null && parameter.definitionId() != null
                        && AlarmRuleService.ALARMABLE_TYPES.contains(parameter.dataType())) {
                    catalogue.put(parameter.key().toLowerCase(Locale.ROOT), parameter);
                }
            }
            String valueKey = LineGroups.valueKey(group.getValidation());
            String assetName = assetName(formData.get(LineGroups.assetFieldKey(group.getValidation())));
            for (Object raw : rows) {
                if (!(raw instanceof Map<?, ?> row) || valueKey == null) {
                    continue;
                }
                String key = text(row.get(LineGroups.PARAMETER_KEY));
                if (key == null) {
                    continue;
                }
                ClassParameter parameter = catalogue.get(key.toLowerCase(Locale.ROOT));
                if (parameter == null) {
                    continue;
                }
                Object value = row.get(valueKey);
                if (!com.hnp.backendofflinefirst.domain.FormDataValidationSupport.isAnswered(value)) {
                    continue;
                }
                FormParameterReading sample = new FormParameterReading();
                sample.setFormSubmissionId(submission.getId());
                sample.setAssetId(assetId);
                sample.setAssetName(assetName);
                sample.setFieldDefinitionId(parameter.definitionId());
                sample.setFieldKey(parameter.key());
                sample.setFieldLabel(parameter.label() == null ? parameter.key() : parameter.label());
                sample.setFieldUnit(parameter.unit());
                sample.setDataType(parameter.dataType());
                sample.setValueText(valueText(value));
                sample.setNumericValue("number".equals(parameter.dataType()) ? number(value) : null);
                sample.setSeverity(severity(row.get(LineGroups.PARAMETER_SEVERITY)));
                sample.setBreachCause(com.hnp.backendofflinefirst.domain.ReadingBreachCause.stored(
                        text(row.get(LineGroups.PARAMETER_BREACH_CAUSE))));
                sample.setReadAt(readAt);
                sample.setOperationalUnitId(submission.getReporterUnitId());
                sample.setActive(true);
                byPair.put(assetId + ":" + parameter.definitionId(), sample);
            }
        }
        return new ArrayList<>(byPair.values());
    }

    private static String severity(Object raw) {
        if (raw == null) {
            return FieldValidationSeverity.OK.name();
        }
        String name = raw.toString().trim();
        try {
            return FieldValidationSeverity.valueOf(name).name();
        } catch (IllegalArgumentException ex) {
            return FieldValidationSeverity.OK.name();
        }
    }

    private static Long assetId(Object value) {
        var parsed = AssetValues.parse(value);
        if (parsed != null && parsed.assetId() != null) {
            return parsed.assetId();
        }
        if (value instanceof Map<?, ?> map && map.get("assetId") instanceof Number number) {
            return number.longValue();
        }
        return null;
    }

    private static String assetName(Object value) {
        var parsed = AssetValues.parse(value);
        if (parsed != null && parsed.label() != null && !parsed.label().isBlank()) {
            return parsed.label();
        }
        if (value instanceof Map<?, ?> map && map.get("label") != null) {
            String label = map.get("label").toString().trim();
            return label.isEmpty() ? null : label;
        }
        return null;
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.toString().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Double number(Object value) {
        if (value instanceof Number number) {
            double parsed = number.doubleValue();
            return Double.isFinite(parsed) ? parsed : null;
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                double parsed = Double.parseDouble(text.trim());
                return Double.isFinite(parsed) ? parsed : null;
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return null;
    }

    private static String valueText(Object raw) {
        String text = raw instanceof Number number && number.doubleValue() == Math.rint(number.doubleValue())
                && Double.isFinite(number.doubleValue()) && Math.abs(number.doubleValue()) < 1e15
                ? String.valueOf(number.longValue())
                : String.valueOf(raw);
        return text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT);
    }
}
