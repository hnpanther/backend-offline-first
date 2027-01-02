package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FormDataValidationSupport;
import com.hnp.backendofflinefirst.domain.FormDataValidationSupport.ValidationIssue;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormField;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.repository.FormFieldRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Field editor for ad-hoc forms. Reuses {@code FieldValidationSupport} /
 * {@link FormDataValidationSupport} — never a second DSL. The web controller builds
 * {@code validation} the same way asset-class and sheet-field editors do.
 */
@Service
@RequiredArgsConstructor
public class FormFieldService {

    private final FormFieldRepository fieldRepository;
    private final FormDefinitionService formDefinitionService;
    private final UnitAnswerService unitAnswerService;
    private final FormSubmissionRepository submissionRepository;
    private final MasterDataUniquenessValidator uniquenessValidator;

    @Transactional(readOnly = true)
    public FormField requireActiveField(Long formId, String key) {
        return fieldRepository.findByFormDefinitionIdAndKeyAndDeletedFalse(formId, key)
                .orElseThrow(() -> new org.springframework.security.access.AccessDeniedException("Form is not available for filling."));
    }

    @Transactional(readOnly = true)
    public List<FormField> listForForm(Long formId) {
        formDefinitionService.require(formId);
        return fieldRepository.findByFormDefinitionIdOrderByOrderAscIdAsc(formId);
    }

    @Transactional(readOnly = true)
    public List<FieldDefinition> activeDefinitions(Long formId) {
        return fieldRepository.findByFormDefinitionIdAndDeletedFalseOrderByOrderAscIdAsc(formId)
                .stream()
                .map(FormField::toFieldDefinition)
                .toList();
    }

    /** Snapshot used on first draft: live non-deleted fields, ordered for display. */
    @Transactional(readOnly = true)
    public List<FieldDefinitionSnapshot> captureSnapshot(Long formId) {
        List<FieldDefinitionSnapshot> out = new ArrayList<>();
        for (FormField field : fieldRepository.findByFormDefinitionIdAndDeletedFalseOrderByOrderAscIdAsc(formId)) {
            out.add(FieldDefinitionSnapshot.from(field.toFieldDefinition()));
        }
        out.sort(FieldDefinitionSnapshot.displayOrder());
        return List.copyOf(out);
    }

    @Transactional(readOnly = true)
    public List<FieldDefinition> resolveForSubmission(FormSubmission submission) {
        if (submission.getFieldDefinitionsSnapshot() != null) {
            return FieldDefinitionSnapshot.toFieldDefinitions(submission.getFieldDefinitionsSnapshot());
        }
        return activeDefinitions(submission.getFormDefinitionId());
    }

    @Transactional
    public FormField create(Long formId, String key, String label, String dataType, String unit,
                            boolean required, Map<String, Object> validation, Integer order) {
        return create(formId, key, label, dataType, unit, required, validation, order, null);
    }

    @Transactional
    public FormField create(Long formId, String key, String label, String dataType, String unit,
                            boolean required, Map<String, Object> validation, Integer order,
                            String helpText) {
        FormDefinition form = formDefinitionService.require(formId);
        uniquenessValidator.validateFormField(null, formId, key);
        long now = System.currentTimeMillis();
        FormField field = new FormField();
        field.setFormDefinitionId(form.getId());
        field.setKey(key.trim());
        field.setLabel(blankToNull(label));
        field.setDataType(dataType);
        field.setUnit(blankToNull(unit));
        field.setHelpText(com.hnp.backendofflinefirst.domain.FieldHelpTexts.normalise(helpText));
        field.setRequired(required);
        unitAnswerService.requireKnown(validation);
        field.setValidation(validation);
        field.setOrder(order != null ? order : nextOrder(formId));
        field.setVersion(1);
        field.setDeleted(false);
        field.setCreatedAt(now);
        field.setUpdatedAt(now);
        return fieldRepository.save(field);
    }

    @Transactional
    public FormField update(Long formId, Long fieldId, String key, String label, String dataType,
                            String unit, boolean required, Map<String, Object> validation, Integer order) {
        // Callers that predate the hint must not wipe one. The editor posts helpText itself.
        return update(formId, fieldId, key, label, dataType, unit, required, validation, order,
                require(formId, fieldId).getHelpText());
    }

    @Transactional
    public FormField update(Long formId, Long fieldId, String key, String label, String dataType,
                            String unit, boolean required, Map<String, Object> validation, Integer order,
                            String helpText) {
        FormField field = require(formId, fieldId);
        String trimmedKey = key == null ? field.getKey() : key.trim();
        uniquenessValidator.validateFormField(fieldId, formId, trimmedKey);
        if (!trimmedKey.equalsIgnoreCase(field.getKey())
                && submissionRepository.existsByFormDefinitionId(formId)) {
            throw new IllegalStateException(
                    "Form field key cannot change once a submission exists.");
        }
        if (!trimmedKey.equalsIgnoreCase(field.getKey()) || !com.hnp.backendofflinefirst.domain.UnitValues.isUnitField(dataType)) {
            requireNotFollowUpField(formId, field);
        }
        field.setKey(trimmedKey);
        field.setLabel(blankToNull(label));
        field.setDataType(dataType);
        field.setUnit(blankToNull(unit));
        field.setHelpText(com.hnp.backendofflinefirst.domain.FieldHelpTexts.normalise(helpText));
        field.setRequired(required);
        unitAnswerService.requireKnown(validation);
        field.setValidation(validation);
        if (order != null) {
            field.setOrder(order);
        }
        field.setVersion(field.getVersion() == null ? 1 : field.getVersion() + 1);
        field.setUpdatedAt(System.currentTimeMillis());
        return fieldRepository.save(field);
    }

    /** Soft-disable. Hard delete is refused once any submission exists (key stays an identity). */
    @Transactional
    public void setDeleted(Long formId, Long fieldId, boolean deleted) {
        FormField field = require(formId, fieldId);
        if (deleted) {
            requireNotFollowUpField(formId, field);
        }
        field.setDeleted(deleted);
        field.setUpdatedAt(System.currentTimeMillis());
        fieldRepository.save(field);
    }

    @Transactional
    public void hardDelete(Long formId, Long fieldId) {
        FormField field = require(formId, fieldId);
        if (submissionRepository.existsByFormDefinitionId(formId)) {
            throw new IllegalStateException(
                    "Form field cannot be deleted once a submission exists; disable it instead.");
        }
        requireNotFollowUpField(formId, field);
        fieldRepository.delete(field);
    }

    @Transactional(readOnly = true)
    public String partialValidationMessage(FormSubmission submission, Map<String, Object> formData) {
        return partialValidationMessage(submission, formData, System.currentTimeMillis());
    }

    @Transactional(readOnly = true)
    public String partialValidationMessage(FormSubmission submission, Map<String, Object> formData, long recordedAt) {
        String schemaError = unknownAnswerMessage(submission, formData);
        if (schemaError != null) return schemaError;
        return format(FormDataValidationSupport.validatePartialEntry(
                formData, resolveForSubmission(submission), recordedAt));
    }

    @Transactional(readOnly = true)
    public String fullValidationMessage(FormSubmission submission, Map<String, Object> formData) {
        return fullValidationMessage(submission, formData, System.currentTimeMillis());
    }

    @Transactional(readOnly = true)
    public String fullValidationMessage(FormSubmission submission, Map<String, Object> formData, long recordedAt) {
        String schemaError = unknownAnswerMessage(submission, formData);
        if (schemaError != null) return schemaError;
        return format(FormDataValidationSupport.validate(
                formData, resolveForSubmission(submission), recordedAt));
    }

    private String unknownAnswerMessage(FormSubmission submission, Map<String, Object> formData) {
        if (formData == null) return null;
        var keys = resolveForSubmission(submission).stream().map(FieldDefinition::getKey)
                .collect(java.util.stream.Collectors.toSet());
        return keys.containsAll(formData.keySet()) ? null
                : "Form schema contains unknown answer fields. Refresh the form definition.";
    }

    private static String format(List<ValidationIssue> issues) {
        if (issues == null || issues.isEmpty()) {
            return null;
        }
        StringBuilder message = new StringBuilder("Form submission validation failed: ");
        for (int i = 0; i < issues.size(); i++) {
            if (i > 0) {
                message.append("; ");
            }
            ValidationIssue issue = issues.get(i);
            message.append("field '").append(issue.fieldKey()).append("': ").append(issue.message());
        }
        return message.toString();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> storable(FormSubmission submission, Map<String, Object> submitted) {
        List<FieldDefinition> defs = resolveForSubmission(submission);
        return com.hnp.backendofflinefirst.domain.StorableAnswers.of(submitted, defs);
    }

    /** Without its field the setting would name nothing, and filings would stop reaching the unit without a word. */
    private void requireNotFollowUpField(Long formId, FormField field) {
        String followUp = formDefinitionService.require(formId).getFollowUpUnitField();
        if (followUp != null && followUp.equalsIgnoreCase(field.getKey())) {
            throw new IllegalStateException("This field decides which unit sees the filing. Switch that setting off first.");
        }
    }

    private FormField require(Long formId, Long fieldId) {
        formDefinitionService.require(formId);
        return fieldRepository.findByIdAndFormDefinitionId(fieldId, formId)
                .orElseThrow(() -> new IllegalArgumentException("Form field not found: " + fieldId));
    }

    private int nextOrder(Long formId) {
        return fieldRepository.findByFormDefinitionIdOrderByOrderAscIdAsc(formId).stream()
                .map(FormField::getOrder)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(0) + 10;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
