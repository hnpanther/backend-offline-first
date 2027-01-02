package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinitionUnit;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionUnitRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * ADMIN authorship of ad-hoc form definitions (carrier 3). Unit links decide which
 * filing units ({@code reporter_unit_id}, mirrored onto {@code subject_unit_id}) may
 * FILL the form — not who may author the schema.
 */
@Service
@RequiredArgsConstructor
public class FormDefinitionService {

    private final FormDefinitionRepository formRepository;
    private final ReferenceDocumentLinkCleaner referenceDocumentLinkCleaner;
    private final FormDefinitionUnitRepository unitLinkRepository;
    private final FormSubmissionRepository submissionRepository;
    private final OperationalUnitRepository unitRepository;
    private final com.hnp.backendofflinefirst.repository.LookupListRepository lookupListRepository;
    private final com.hnp.backendofflinefirst.repository.InstructionBlockRepository instructionBlocks;

    /**
     * The form, or {@link IllegalArgumentException} when the id is missing or names nothing.
     *
     * <p>{@code noRollbackFor}: the draft and submit paths call this inside their own transaction
     * and turn the refusal into a {@code VALIDATION_ERROR} result. Without it the refusal marked
     * that transaction rollback-only on its way out, the caller's commit then failed, and the
     * tablet got 500 «خطای نامشخص» for a form id that was simply wrong (penetration pass,
     * 2026-12-17). Nothing is written before this check, so there is nothing to roll back.
     */
    @Transactional(readOnly = true, noRollbackFor = IllegalArgumentException.class)
    public FormDefinition require(Long id) {
        if (id == null) {
            // findById(null) is refused by Spring Data with an exception the API maps to 500.
            throw new IllegalArgumentException("formDefinitionId is required.");
        }
        return formRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Form definition not found: " + id));
    }

    @Transactional(readOnly = true)
    public List<FormDefinition> findByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return formRepository.findAllById(ids);
    }

    @Transactional(readOnly = true)
    public Page<FormDefinition> page(String q, Pageable pageable) {
        return formRepository.search(q == null ? "" : q.trim(), pageable);
    }

    /** Every form, by title — the integration key's form picker (V68), which lists inactive forms too. */
    @Transactional(readOnly = true)
    public List<FormDefinition> findAllForPicker() {
        return formRepository.findAll(org.springframework.data.domain.Sort.by("title", "id"));
    }

    @Transactional(readOnly = true)
    public Set<Long> unitIds(Long formId) {
        return unitLinkRepository.findUnitIdsByFormDefinitionId(formId);
    }

    /** The filing units of several forms, in one query; a form with none is not in the map. */
    @Transactional(readOnly = true)
    public Map<Long, Set<Long>> unitIdsByForm(Collection<Long> formIds) {
        return formIds.isEmpty() ? Map.of() : unitLinkRepository.findByFormDefinitionIdIn(formIds).stream()
                .collect(Collectors.groupingBy(FormDefinitionUnit::getFormDefinitionId,
                        Collectors.mapping(FormDefinitionUnit::getOperationalUnitId, Collectors.toSet())));
    }

    @Transactional
    public FormDefinition create(String code, String title, String description,
                                 Collection<Long> subjectUnitIds, boolean active) {
        String normalised = normaliseCode(code);
        if (formRepository.existsByCodeIgnoreCase(normalised)) {
            throw new IllegalArgumentException("Duplicate form code: " + normalised);
        }
        String cleanTitle = requireTitle(title);
        long now = System.currentTimeMillis();
        FormDefinition form = new FormDefinition();
        form.setCode(normalised);
        form.setTitle(cleanTitle);
        form.setDescription(blankToNull(description));
        form.setActive(active);
        form.setCreatedAt(now);
        form.setUpdatedAt(now);
        form.setCreatedByUserId(SecurityUtils.currentUserId());
        form = formRepository.save(form);
        replaceUnits(form.getId(), subjectUnitIds);
        return form;
    }

    @Transactional
    public FormDefinition update(Long id, String code, String title, String description,
                                 Collection<Long> subjectUnitIds, Boolean active) {
        FormDefinition form = require(id);
        if (code != null && !code.isBlank()) {
            String normalised = normaliseCode(code);
            if (formRepository.existsByCodeIgnoreCaseAndIdNot(normalised, id)) {
                throw new IllegalArgumentException("Duplicate form code: " + normalised);
            }
            // Code is fixed once any submission exists — same identity rule as field keys.
            if (!normalised.equalsIgnoreCase(form.getCode())
                    && submissionRepository.existsByFormDefinitionId(id)) {
                throw new IllegalStateException(
                        "Form code cannot change once a submission exists.");
            }
            form.setCode(normalised);
        }
        form.setTitle(requireTitle(title));
        form.setDescription(blankToNull(description));
        if (active != null) {
            form.setActive(active);
        }
        form.setUpdatedAt(System.currentTimeMillis());
        form = formRepository.save(form);
        // Always rewrite the allow-list: an empty/missing picker must refuse, not silently keep
        // the previous links (remote-multi-select posts nothing when cleared).
        replaceUnits(id, subjectUnitIds);
        return form;
    }

    /**
     * Sets which fields of this form raise a maintenance need (V58), checked against the form's
     * live fields; {@code mapping == null} switches it off. Filings already accepted keep the needs
     * they raised: the mapping is read when a filing is accepted, never replayed.
     */
    @Transactional
    public FormDefinition saveMaintenanceNeedMapping(Long id, String assetField, String typeField,
                                                     String priorityField, String descriptionField,
                                                     String destination, String unitField, String photoField,
                                                     List<com.hnp.backendofflinefirst.entity.FieldDefinition> liveFields) {
        FormDefinition form = require(id);
        com.hnp.backendofflinefirst.domain.MaintenanceNeedMapping mapping =
                com.hnp.backendofflinefirst.domain.MaintenanceNeedMapping.build(
                        assetField, typeField, priorityField, descriptionField, destination, unitField, photoField, liveFields);
        form.setMaintenanceNeedMapping(mapping == null ? null : mapping.toStored());
        form.setUpdatedAt(System.currentTimeMillis());
        return formRepository.save(form);
    }

    /**
     * The form's approval policy and, optionally, how its approved filings are looked up by number
     * (V74). Saving reuses {@code POST:/forms/{id}}, as the maintenance-need mapping does.
     *
     * <p>Three rules beyond the profile's own: a looked-up form must require approval; the
     * numbering cannot switch to id numbers once a filer typed one (a new id could equal it); and a
     * verifier unit must exist. Filings already submitted keep the policy, number and window they
     * were submitted with.
     */
    @Transactional
    public FormDefinition saveReviewSettings(Long id, String policyRaw, boolean verificationEnabled,
                                             String numberMode, String numberField, String validFromField,
                                             String validUntilField, List<String> methods, List<String> displayFields,
                                             List<com.hnp.backendofflinefirst.domain.VerificationStage> stages,
                                             String afterExpiry, List<Long> verifierUnitIds,
                                             List<com.hnp.backendofflinefirst.entity.FieldDefinition> liveFields) {
        return saveReviewSettings(id, policyRaw, verificationEnabled, numberMode, numberField, validFromField,
                validUntilField, methods, displayFields, stages, afterExpiry, verifierUnitIds, liveFields, null, null);
    }

    /**
     * V76 adds «محل ثبت» ({@code tabletFiling}) and «ثبت‌کننده هم می‌تواند تأیید کند»
     * ({@code filerMayApprove}); {@code null} keeps what is stored. Switching the lookup on for a
     * form that had none makes it panel-only unless the same save changed «محل ثبت» away from
     * what was stored: a permit is filed in the panel by default, and an administrator who wants
     * it on tablets says so.
     */
    @Transactional
    public FormDefinition saveReviewSettings(Long id, String policyRaw, boolean verificationEnabled,
                                             String numberMode, String numberField, String validFromField,
                                             String validUntilField, List<String> methods, List<String> displayFields,
                                             List<com.hnp.backendofflinefirst.domain.VerificationStage> stages,
                                             String afterExpiry, List<Long> verifierUnitIds,
                                             List<com.hnp.backendofflinefirst.entity.FieldDefinition> liveFields,
                                             Boolean tabletFiling, Boolean filerMayApprove) {
        FormDefinition form = require(id);
        boolean hadProfile = form.getVerificationProfile() != null;
        com.hnp.backendofflinefirst.domain.FormApprovalPolicy policy =
                com.hnp.backendofflinefirst.domain.FormApprovalPolicy.parseChoice(policyRaw);
        com.hnp.backendofflinefirst.domain.FormVerificationProfile profile = null;
        if (verificationEnabled) {
            if (policy != com.hnp.backendofflinefirst.domain.FormApprovalPolicy.REQUIRED) {
                throw new IllegalArgumentException("برای استعلام با شماره، سیاست تأیید فرم باید «نیازمند تأیید» باشد: "
                        + "شماره‌ای که پیش از تأیید معتبر باشد، مجوزی است که کسی صادر نکرده.");
            }
            profile = com.hnp.backendofflinefirst.domain.FormVerificationProfile.build(numberMode, numberField,
                    validFromField, validUntilField, methods, displayFields, stages, afterExpiry,
                    verifierUnitIds, liveFields);
            if (profile.numberMode() == com.hnp.backendofflinefirst.domain.FormVerificationProfile.NumberMode.FILING_ID
                    && submissionRepository.hasTypedVerificationNumbers(id)) {
                throw new IllegalArgumentException("ثبت‌هایی از این فرم شمارهٔ دستی دارند؛ شماره‌گذاری را نمی‌توان به "
                        + "«شناسهٔ ثبت» برگرداند، چون شناسهٔ یک ثبت تازه ممکن است با شماره‌ای که قبلاً وارد شده یکی شود.");
            }
            for (Long unitId : profile.verifierUnitIds()) {
                if (!unitRepository.existsById(unitId)) {
                    throw new IllegalArgumentException("واحد عملیاتی انتخاب‌شده وجود ندارد: " + unitId);
                }
            }
            for (com.hnp.backendofflinefirst.domain.VerificationStage stage : profile.stages()) {
                for (com.hnp.backendofflinefirst.domain.VerificationStage.StageField field : stage.fields()) {
                    if (field.list() != null && lookupListRepository.findByCodeIgnoreCase(field.list()).isEmpty()) {
                        throw new IllegalArgumentException("فهرست مرجع فیلد «" + field.label() + "» در مرحلهٔ «"
                                + stage.label() + "» وجود ندارد: " + field.list());
                    }
                }
            }
        }
        form.setApprovalPolicy(policy.name());
        form.setVerificationProfile(profile == null ? null : profile.toStored());
        boolean storedTablet = form.isTabletFilingAllowed();
        if (profile != null && !hadProfile && (tabletFiling == null || tabletFiling == storedTablet)) {
            form.setTabletFilingAllowed(false);
        } else if (tabletFiling != null) {
            form.setTabletFilingAllowed(tabletFiling);
        }
        if (filerMayApprove != null) {
            form.setApprovalByFilerAllowed(filerMayApprove);
        }
        form.setUpdatedAt(System.currentTimeMillis());
        return formRepository.save(form);
    }

    /** «واحد انتخاب‌شده در این فیلد هم فرم را ببیند» (V92); a blank key switches it off. Filings already submitted keep what they were given. */
    @Transactional
    public FormDefinition saveFollowUpUnitField(Long id, String key, List<com.hnp.backendofflinefirst.entity.FieldDefinition> liveFields) {
        FormDefinition form = require(id);
        String chosen = key == null || key.isBlank() ? null : key.trim();
        if (chosen != null) {
            chosen = liveFields.stream().filter(field -> field.getKey().equalsIgnoreCase(key.trim())
                            && com.hnp.backendofflinefirst.domain.UnitValues.isUnitField(field.getDataType()))
                    .map(com.hnp.backendofflinefirst.entity.FieldDefinition::getKey).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Choose a field of type operational unit."));
        }
        form.setFollowUpUnitField(chosen);
        form.setUpdatedAt(System.currentTimeMillis());
        return formRepository.save(form);
    }

    @Transactional
    public void delete(Long id) {
        FormDefinition form = require(id);
        if (submissionRepository.existsByFormDefinitionId(id)) {
            throw new IllegalStateException(
                    "Form definition cannot be deleted while submissions exist; deactivate it instead.");
        }
        unitLinkRepository.deleteByFormDefinitionId(id);
        instructionBlocks.deleteByOwnerTypeAndOwnerId(
                com.hnp.backendofflinefirst.entity.InstructionBlock.OWNER_FORM, id);
        formRepository.delete(form);
        referenceDocumentLinkCleaner.unlinkOwner(
                com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType.FORM, id);
    }

    @Transactional(readOnly = true)
    public List<FormDefinition> findActiveFillableForSubjectUnits(Collection<Long> subjectUnitCandidates) {
        if (subjectUnitCandidates == null || subjectUnitCandidates.isEmpty()) {
            return List.of();
        }
        return formRepository.findActiveLinkedToAnyUnit(subjectUnitCandidates);
    }

    @Transactional(readOnly = true)
    public boolean subjectUnitAllowed(Long formId, Long subjectUnitId) {
        return unitLinkRepository.existsByFormDefinitionIdAndOperationalUnitId(formId, subjectUnitId);
    }

    private void replaceUnits(Long formId, Collection<Long> subjectUnitIds) {
        Set<Long> distinct = new LinkedHashSet<>();
        if (subjectUnitIds != null) {
            for (Long unitId : subjectUnitIds) {
                if (unitId != null) {
                    distinct.add(unitId);
                }
            }
        }
        if (distinct.isEmpty()) {
            throw new IllegalArgumentException("At least one operational unit is required.");
        }
        unitLinkRepository.deleteByFormDefinitionId(formId);
        for (Long unitId : distinct) {
            if (!unitRepository.existsById(unitId)) {
                throw new IllegalArgumentException("Operational unit not found: " + unitId);
            }
            FormDefinitionUnit link = new FormDefinitionUnit();
            link.setFormDefinitionId(formId);
            link.setOperationalUnitId(unitId);
            unitLinkRepository.save(link);
        }
    }

    private static String normaliseCode(String code) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("Form code is required.");
        }
        String trimmed = code.trim();
        if (trimmed.length() > 100) {
            throw new IllegalArgumentException("Form code is too long.");
        }
        return trimmed.toUpperCase(Locale.ROOT);
    }

    private static String requireTitle(String title) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Form title is required.");
        }
        return title.trim();
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
