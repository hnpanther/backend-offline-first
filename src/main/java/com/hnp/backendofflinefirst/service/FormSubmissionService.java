package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.deviceclock.domain.ClockEvidence;
import com.hnp.backendofflinefirst.deviceclock.service.DeviceClockReports;
import com.hnp.backendofflinefirst.domain.ActionReason;
import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.ClientFeatures;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FormApprovalPolicy;
import com.hnp.backendofflinefirst.domain.FormLayout;
import com.hnp.backendofflinefirst.domain.FormDataValidationSupport;
import com.hnp.backendofflinefirst.domain.FormMediaReferences;
import com.hnp.backendofflinefirst.domain.FormSubmissionActionType;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.domain.SignatureValues;
import com.hnp.backendofflinefirst.domain.UnitValues;
import com.hnp.backendofflinefirst.dto.FormDraftRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitResult;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AttachmentRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionListQuery;
import com.hnp.backendofflinefirst.repository.FormSubmissionListRow;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Draft upsert, final submit, and review transitions for ad-hoc form submissions.
 *
 * <p>Freeze-on-first-draft. After {@code SUBMITTED}, answers are immutable until a subject-unit
 * supervisor <em>reopens</em> to {@code DRAFT} (V31); the prior map is kept in
 * {@code form_submission_revisions}. Approve / void are status transitions only. List visibility
 * is subject-unit scoped via {@link OperationalUnitScopeService#getAccessibleUnitIds}.
 */
@Service
@RequiredArgsConstructor
public class FormSubmissionService {

    public static final String OUTCOME_OK = "OK";
    public static final String OUTCOME_DUPLICATE = "DUPLICATE";
    public static final String OUTCOME_VALIDATION_ERROR = "VALIDATION_ERROR";
    public static final String OUTCOME_DENIED = "DENIED";
    public static final String OUTCOME_NOT_FOUND = "NOT_FOUND";
    public static final String OUTCOME_IMMUTABLE = "IMMUTABLE";

    public static final String OUTCOME_CONFLICT = "CONFLICT";
    private static final int FINAL_ACTION_LOCK = 0x4143544e;
    private static final int LOCAL_DELIVERY_LOCK = 0x464f524d;
    private static final int MAX_COMMENT_LENGTH = 2000;

    private final FormSubmissionRepository submissionRepository;
    private final FormSubmissionListQuery formSubmissionListQuery;
    private final FormDefinitionService formDefinitionService;
    private final FormFieldService formFieldService;
    private final AttachmentRepository attachmentRepository;
    private final FormSchemaService formSchemaService;
    private final FormAccessService formAccessService;
    private final FormSubmissionActionLogger actionLogger;
    private final FormSubmissionRevisionService revisionService;
    private final LookupAnswerService lookupAnswerService;
    private final AssetAnswerService assetAnswerService;
    private final UnitAnswerService unitAnswerService;
    private final LineAnswerService lineAnswerService;
    private final FormParameterReadingService formParameterReadings;
    private final MaintenanceNeedService maintenanceNeeds;
    private final UserRepository userRepository;
    private final InstructionBlockService instructionBlocks;
    private final FormVerificationService verification;
    private final DeviceClockReports clockReports;

    @Value("${app.sync.batch-max-items:500}")
    private int batchMaxItems;

    @Value("${app.sync.device-clock-future-tolerance-ms:300000}")
    private long futureToleranceMs = 300000;

    private long observationTime(Long deviceTime, long now) {
        return deviceTime == null || deviceTime <= 0 || deviceTime > now + futureToleranceMs ? now : deviceTime;
    }

    @Transactional(readOnly = true)
    public FormSubmission require(Long id) {
        return submissionRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Form submission not found: " + id));
    }

    /** The panel list: light rows, newest change first, scoped to the viewer's units (issue R-20). */
    @Transactional(readOnly = true)
    public Page<FormSubmissionListRow> pageVisible(Long userId, Long formId, FormSubmissionStatus status,
                                                   Pageable pageable) {
        return pageVisibleFiltered(userId, formId, com.hnp.backendofflinefirst.domain.FormSubmissionListFilter.of(status), pageable);
    }

    /** With «در انتظار تأیید» (V74) as a filter of its own. */
    @Transactional(readOnly = true)
    public Page<FormSubmissionListRow> pageVisibleFiltered(Long userId, Long formId,
                                                   com.hnp.backendofflinefirst.domain.FormSubmissionListFilter filter,
                                                   Pageable pageable) {
        boolean unrestricted = !SecurityUtils.isUnitScopedOnly();
        return formSubmissionListQuery.pageFiltered(
                unrestricted ? null : formAccessService.visibleUnitFilter(userId),
                formId,
                filter,
                pageable);
    }

    /**
     * The author drops their own draft. The row, its files and its review history go with it.
     * {@code submissionId} is the id the tablet already
     * has. {@code localId} is the fallback when that save's answer was lost: the server may
     * still hold the draft under the same author and key. A submitted filing is left alone.
     */
    @Transactional
    public FormSubmitResult discardDraft(Long userId, Long submissionId, String localId, Long expectedUpdatedAt,
                                         String draftClientActionId, List<String> unansweredActionIds) {
        String key = blankToNull(localId);
        if (submissionId == null && key == null) {
            return FormSubmitResult.fail(null, null, OUTCOME_VALIDATION_ERROR, "submissionId is required.");
        }
        if (key != null) submissionRepository.lockDeliveryKey(LOCAL_DELIVERY_LOCK, userId + "/" + key);
        FormSubmission submission = submissionId != null
                ? submissionRepository.findById(submissionId).orElse(null)
                : submissionRepository.findByReportedByUserIdAndLocalId(userId, key).orElse(null);
        if (submission == null) {
            return FormSubmitResult.fail(submissionId, key, OUTCOME_NOT_FOUND,
                    "Form submission not found: " + (submissionId != null ? submissionId : key));
        }
        try {
            formAccessService.requireVisibleForUpdate(userId, submission.getId());
            if (submission.getStatus() != FormSubmissionStatus.DRAFT) {
                throw new IllegalStateException("Only a draft can be discarded.");
            }
            if (!Objects.equals(submission.getReportedByUserId(), userId)) {
                throw new AccessDeniedException("Only the author may discard a draft form submission.");
            }
            boolean matchesVersion = expectedUpdatedAt != null && Objects.equals(expectedUpdatedAt, submission.getUpdatedAt())
                    || expectedUpdatedAt == null && isLastSave(submission, draftClientActionId)
                    || holdsUnansweredSave(submission, unansweredActionIds);
            if (!matchesVersion || actionLogger.wasReopened(submission.getId())) {
                return FormSubmitResult.fail(submission.getId(), submission.getLocalId(), OUTCOME_CONFLICT,
                        "The draft has changed or has review history.");
            }
            String storedKey = submission.getLocalId();
            Long id = submission.getId();
            submissionRepository.delete(submission);
            return FormSubmitResult.ok(id, storedKey, OUTCOME_OK, "DISCARDED");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return FormSubmitResult.fail(submission.getId(), submission.getLocalId(), OUTCOME_VALIDATION_ERROR, ex.getMessage());
        } catch (AccessDeniedException ex) {
            return FormSubmitResult.fail(submission.getId(), submission.getLocalId(), OUTCOME_DENIED, ex.getMessage());
        }
    }

    @Transactional
    public FormSubmitResult upsertDraft(Long userId, FormDraftRequest request, ActionSource source) {
        return upsertDraft(userId, request, source, ClientFeatures.EVERY_FORM);
    }

    @Transactional
    public FormSubmitResult upsertDraft(Long userId, FormDraftRequest request, ActionSource source,
                                        String clientFeatures) {
        if (request == null) {
            return FormSubmitResult.fail(null, null, OUTCOME_VALIDATION_ERROR, "Draft request is required.");
        }
        try {
            FormSubmission saved = upsertDraftInternal(userId, request, source, clientFeatures);
            return accepted(saved, OUTCOME_OK);
        } catch (StaleSubmission ex) {
            return FormSubmitResult.fail(ex.submissionId, request.getLocalId(), OUTCOME_CONFLICT, ex.getMessage());
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return FormSubmitResult.fail(null, request.getLocalId(), OUTCOME_VALIDATION_ERROR, ex.getMessage());
        } catch (AccessDeniedException ex) {
            return FormSubmitResult.fail(null, request.getLocalId(), OUTCOME_DENIED, ex.getMessage());
        }
    }

    @Transactional
    public FormSubmitResult submitFinal(Long userId, FormSubmitRequest request, ActionSource source) {
        return submitFinal(userId, request, source, ClientFeatures.EVERY_FORM);
    }

    @Transactional
    public FormSubmitResult submitFinal(Long userId, FormSubmitRequest request, ActionSource source,
                                        String clientFeatures) {
        if (request == null) {
            return FormSubmitResult.fail(null, null, OUTCOME_VALIDATION_ERROR, "Submit request is required.");
        }
        String clientActionId = blankToNull(request.getClientActionId());
        if (clientActionId == null) {
            return FormSubmitResult.fail(null, request.getLocalId(), OUTCOME_VALIDATION_ERROR,
                    "clientActionId is required for final submit.");
        }
        try {
            submissionRepository.lockDeliveryKey(FINAL_ACTION_LOCK, clientActionId);
            var receipt = actionLogger.receipt(clientActionId);
            if (receipt.isPresent()) {
                var prior = receipt.get();
                if (userId == null || !userId.equals(prior.getActorUserId()) ||
                        (request.getSubmissionId() != null && !request.getSubmissionId().equals(prior.getFormSubmissionId()))) {
                    return refusedReceipt(request);
                }
                var target = formAccessService.requireVisibleForUpdate(userId, prior.getFormSubmissionId());
                if (!matchesReceiptTarget(request, target) ||
                        (request.getFormDefinitionId() != null && !request.getFormDefinitionId().equals(target.getFormDefinitionId()))) {
                    return refusedReceipt(request);
                }
                if (!clientActionId.equals(target.getClientActionId())) throw new StaleSubmission(target.getId());
                return accepted(target, OUTCOME_DUPLICATE);
            }
            FormSubmission saved = submitFinalInternal(userId, request, source, clientActionId, clientFeatures);
            return accepted(saved, OUTCOME_OK);
        } catch (StaleSubmission ex) {
            return FormSubmitResult.fail(ex.submissionId, request.getLocalId(), OUTCOME_CONFLICT, ex.getMessage());
        } catch (AlreadySubmitted ex) {
            return FormSubmitResult.fail(request.getSubmissionId(), request.getLocalId(), OUTCOME_IMMUTABLE, ex.getMessage());
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return FormSubmitResult.fail(request.getSubmissionId(), request.getLocalId(), OUTCOME_VALIDATION_ERROR,
                    ex.getMessage());
        } catch (AccessDeniedException ex) {
            return FormSubmitResult.fail(request.getSubmissionId(), request.getLocalId(), OUTCOME_DENIED,
                    ex.getMessage());
        }
    }

    @Transactional
    public FormSubmission approve(Long id, Long actor, ActionSource source, String comment) {
        return review(id, actor, source, FormSubmissionActionType.APPROVE, comment, null);
    }

    @Transactional
    public FormSubmission unapprove(Long id, Long actor, ActionSource source, String comment) {
        return review(id, actor, source, FormSubmissionActionType.UNAPPROVE, comment, null);
    }

    @Transactional
    public FormSubmission voidSubmitted(Long id, Long actor, ActionSource source, String comment) {
        return review(id, actor, source, FormSubmissionActionType.VOID, comment, null);
    }

    @Transactional
    public FormSubmission restoreVoided(Long id, Long actor, ActionSource source, String comment) {
        return review(id, actor, source, FormSubmissionActionType.UNVOID, comment, null);
    }

    @Transactional
    public FormSubmission reopen(Long id, Long actor, ActionSource source, String comment) {
        return review(id, actor, source, FormSubmissionActionType.REOPEN, comment, null);
    }

    @Transactional
    public FormSubmission review(Long id, Long actor, ActionSource source, FormSubmissionActionType action,
                                 String comment, Long expectedUpdatedAt) {
        String reason = action == FormSubmissionActionType.VOID
                ? ActionReason.required(comment, MAX_COMMENT_LENGTH, "A reason is required to void a form filing.")
                : ActionReason.optional(comment, MAX_COMMENT_LENGTH);
        FormSubmission submission = formAccessService.requireVisibleForUpdate(actor, id);
        formAccessService.assertCanReview(actor, submission);
        checkBase(submission, expectedUpdatedAt);
        boolean required = FormApprovalPolicy.ofSubmission(submission) == FormApprovalPolicy.REQUIRED;
        if (required && reason == null && action == FormSubmissionActionType.REOPEN) {
            // Returning a filing that waits for approval says why: its filer has to act on it.
            throw new IllegalArgumentException("A reason is required to return a filing that requires approval.");
        }
        long now = nextUpdate(submission);
        switch (action) {
            case APPROVE -> {
                requireStatus(submission, FormSubmissionStatus.SUBMITTED, "Only submitted form submissions can be approved.");
                verification.assertMayApprove(submission, actor);
                submission.setApprovedAt(now);
                submission.setApprovedByUserId(actor);
                submission.setStatus(FormSubmissionStatus.APPROVED);
            }
            case UNAPPROVE -> {
                requireStatus(submission, FormSubmissionStatus.APPROVED, "Only approved form submissions can have their approval withdrawn.");
                submission.setApprovedAt(null);
                submission.setApprovedByUserId(null);
                submission.setStatus(FormSubmissionStatus.SUBMITTED);
            }
            case VOID -> {
                // An approved filing that required approval is a permit in force: its unit's
                // supervisor revokes it here, without first asking an administrator to withdraw
                // the approval. Restoring it later returns it to «awaiting approval», never to approved.
                boolean revokingApproved = required && submission.getStatus() == FormSubmissionStatus.APPROVED;
                if (!revokingApproved) {
                    requireStatus(submission, FormSubmissionStatus.SUBMITTED, "Only submitted form submissions can be voided.");
                }
                submission.setApprovedAt(null);
                submission.setApprovedByUserId(null);
                submission.setStatus(FormSubmissionStatus.VOIDED);
            }
            case UNVOID -> {
                requireStatus(submission, FormSubmissionStatus.VOIDED, "Only voided form submissions can be restored.");
                submission.setStatus(FormSubmissionStatus.SUBMITTED);
            }
            case REOPEN -> {
                requireStatus(submission, FormSubmissionStatus.SUBMITTED, "Only submitted form submissions can be reopened.");
                revisionService.recordSupersededAnswers(submission, actor, source, now);
                submission.setSubmittedAt(null);
                // The next submit gives it to the unit chosen then.
                submission.setFollowUpUnitId(null);
                submission.setAwaitingAsset(false);
                submission.setClientActionId(null);
                submission.setDraftClientActionId(null);
                submission.setApprovedAt(null);
                submission.setApprovedByUserId(null);
                submission.setStatus(FormSubmissionStatus.DRAFT);
            }
            default -> throw new IllegalArgumentException("Unsupported review action.");
        }
        submission.setUpdatedAt(now);
        FormSubmission saved = submissionRepository.save(submission);
        actionLogger.record(id, action, source, actor, reason);
        if (action == FormSubmissionActionType.UNVOID && !required) {
            formParameterReadings.restore(saved.getId());
            syncMaintenanceNeeds(saved);
        } else if (action == FormSubmissionActionType.VOID || action == FormSubmissionActionType.REOPEN
                || (required && action != FormSubmissionActionType.REOPEN)) {
            // Under REQUIRED, approval is what makes a filing accepted (FormApprovalPolicy.accepted),
            // so approving raises its needs and samples and every other move re-judges them.
            syncFormSamples(saved);
        }
        return saved;
    }

    private void syncFormSamples(FormSubmission saved) {
        if (formParameterReadings != null && saved != null && saved.getId() != null) {
            formParameterReadings.sync(saved);
        }
        syncMaintenanceNeeds(saved);
    }

    /** Raise, follow or withdraw the maintenance needs this filing asks for (V58), in this transaction. */
    private void syncMaintenanceNeeds(FormSubmission saved) {
        if (maintenanceNeeds != null && saved != null && saved.getId() != null) {
            maintenanceNeeds.syncFromFiling(saved);
        }
    }

    private static void requireStatus(FormSubmission submission, FormSubmissionStatus required, String message) {
        if (submission.getStatus() != required) throw new IllegalStateException(message);
    }

    private void requireCapableTablet(ActionSource source, String clientFeatures, FormDefinition form) {
        if (source == ActionSource.MOBILE) {
            List<FieldDefinition> fields = formFieldService.activeDefinitions(form.getId());
            ClientFeatures.requireForNewFiling(source, clientFeatures, instructionBlocks.formHasInstruction(form.getId()),
                    com.hnp.backendofflinefirst.domain.FieldDependencies.any(fields), UnitValues.any(fields));
        }
    }

    private FormSubmission upsertDraftInternal(Long userId, FormDraftRequest request, ActionSource source,
                                               String clientFeatures) {
        FormDefinition form = formDefinitionService.require(request.getFormDefinitionId());
        Long reporterUnitId = request.getReporterUnitId();
        // subject_unit_id mirrors reporter for V30 VIEW / review (no separate subject picker).
        Long subjectUnitId = reporterUnitId;
        formAccessService.assertCanFill(userId, form, reporterUnitId);

        FormSubmission submission = resolveTarget(userId, request.getSubmissionId(), request.getLocalId(), request.getExpectedUpdatedAt());
        if (submission != null) {
            if (submission.getStatus() != FormSubmissionStatus.DRAFT) checkBase(submission, request.getExpectedUpdatedAt());
            formAccessService.assertCanEditDraft(userId, submission);
            if (!Objects.equals(submission.getFormDefinitionId(), form.getId())) {
                throw new IllegalArgumentException("Draft belongs to a different form definition.");
            }
            if (request.getExpectedUpdatedAt() != null && request.getClientActionId() != null
                    && request.getClientActionId().equals(submission.getDraftClientActionId())
                    && Objects.equals(userId, submission.getLastSavedByUserId())
                    && Objects.equals(request.getDeviceTimeAt(), submission.getDeviceTimeAt())) {
                return submission;
            }
            if (!isLastSave(submission, request.getClientActionId())
                    && !holdsUnansweredSave(submission, request.getUnansweredActionIds())) {
                checkBase(submission, request.getExpectedUpdatedAt());
            }
        } else {
            requireCapableTablet(source, clientFeatures, form);
            requireFilingPlace(source, form);
            submission = newDraft(userId, form, reporterUnitId, subjectUnitId, request.getLocalId(), source);
        }

        resolveSchema(submission, request.getSchemaVersionId(), request.getLegacyFields(), source);

        Map<String, Object> incoming = request.getFormData() == null ? Map.of() : request.getFormData();
        String partial = formFieldService.partialValidationMessage(submission, incoming,
                source == ActionSource.MOBILE && request.getDeviceTimeAt() != null
                        ? request.getDeviceTimeAt() : System.currentTimeMillis());
        if (partial != null) {
            throw new IllegalArgumentException(partial);
        }
        long now = nextUpdate(submission);
        applyAnswers(submission, incoming, userId, source, now, observationTime(request.getDeviceTimeAt(), now));
        submission.setReporterUnitId(reporterUnitId);
        submission.setSubjectUnitId(subjectUnitId);
        submission.setDraftClientActionId(blankToNull(request.getClientActionId()));
        submission.setDeviceTimeAt(request.getDeviceTimeAt());
        submission.setUpdatedAt(now);
        submission.setSyncedAt(now);
        return submissionRepository.save(submission);
    }

    private static boolean matchesReceiptTarget(FormSubmitRequest request, FormSubmission target) {
        String localId = blankToNull(request.getLocalId());
        if (request.getSubmissionId() == null) return Objects.equals(localId, target.getLocalId());
        return localId == null || localId.equals(target.getLocalId()) ||
                (target.getLocalId() == null && localId.equals("server-form:" + target.getId()));
    }

    private static FormSubmitResult refusedReceipt(FormSubmitRequest request) {
        return FormSubmitResult.fail(null, request.getLocalId(), OUTCOME_DENIED, "Form is not available for filling.");
    }

    private FormSubmission submitFinalInternal(Long userId, FormSubmitRequest request, ActionSource source,
                                               String clientActionId, String clientFeatures) {
        FormSubmission submission = resolveTarget(userId, request.getSubmissionId(), request.getLocalId(), request.getExpectedUpdatedAt());
        if (submission != null) {
            if (source == ActionSource.MOBILE && request.getExpectedUpdatedAt() == null && actionLogger.wasReopened(submission.getId())) {
                throw new StaleSubmission(submission.getId());
            }
            checkBase(submission, request.getExpectedUpdatedAt());
            formAccessService.assertCanEditDraft(userId, submission);
        }

        FormDefinition form;
        if (submission == null) {
            if (request.getFormDefinitionId() == null) {
                throw new IllegalArgumentException("formDefinitionId is required to create on submit.");
            }
            form = formDefinitionService.require(request.getFormDefinitionId());
            Long reporterUnitId = request.getReporterUnitId();
            formAccessService.assertCanFill(userId, form, reporterUnitId);
            requireCapableTablet(source, clientFeatures, form);
            requireFilingPlace(source, form);
            submission = newDraft(userId, form, reporterUnitId, reporterUnitId,
                    request.getLocalId(), source);
        } else {
            form = formDefinitionService.require(submission.getFormDefinitionId());
        }

        Long filingUnitId = request.getReporterUnitId() != null
                ? request.getReporterUnitId() : submission.getReporterUnitId();
        // Existing drafts must pass the same availability/scope gate as new filings.
        formAccessService.assertCanFill(userId, form, filingUnitId);

        if (submission.getStatus() != null && submission.getStatus().isFinal()) {
            throw new AlreadySubmitted();
        }

        resolveSchema(submission, request.getSchemaVersionId(), request.getLegacyFields(), source);

        Map<String, Object> incoming = request.getFormData() == null
                ? (submission.getFormData() == null ? Map.of() : submission.getFormData())
                : request.getFormData();
        String full = formFieldService.fullValidationMessage(submission, incoming,
                source == ActionSource.MOBILE && request.getDeviceTimeAt() != null
                        ? request.getDeviceTimeAt() : System.currentTimeMillis());
        if (full != null) {
            throw new IllegalArgumentException(full);
        }
        if (request.isRequireUploadedMedia()) assertMediaDelivered(submission, incoming);
        // The policy, the number and the validity window (V74), read and checked before anything
        // is written: a taken number refuses the submit and leaves the draft as it was.
        FormVerificationService.SubmitStamp stamp = verification.prepareSubmit(submission, form, incoming);

        long now = nextUpdate(submission);
        Long deviceTime = request.getDeviceTimeAt() != null ? request.getDeviceTimeAt() : submission.getDeviceTimeAt();
        long observedAt = observationTime(deviceTime, now);
        applyAnswers(submission, incoming, userId, source, now, observedAt);
        // Do not dirty a managed entity until validation and answer stamping have succeeded.
        submission.setReporterUnitId(filingUnitId);
        submission.setSubjectUnitId(filingUnitId);
        submission.setFollowUpUnitId(followUpUnit(form, submission));
        submission.setAwaitingAsset(!com.hnp.backendofflinefirst.domain.AwaitingAssets.of(
                formFieldService.resolveForSubmission(submission), submission.getFormData()).isEmpty());
        submission.setClientActionId(clientActionId);
        submission.setStatus(FormSubmissionStatus.SUBMITTED);
        submission.setSubmittedAt(now);
        submission.setUpdatedAt(now);
        submission.setSyncedAt(now);
        submission.setDeviceTimeAt(observedAt);
        verification.applySubmit(submission, stamp);
        FormSubmission saved = submissionRepository.save(submission);
        verification.applyIdNumber(saved, stamp);
        actionLogger.record(saved.getId(), FormSubmissionActionType.SUBMIT, source, userId, null, clientActionId);
        if (source == ActionSource.MOBILE) {
            clockReports.ofForm(saved.getId(), new ClockEvidence(observedAt,
                    deviceTime != null && deviceTime > observedAt ? deviceTime : null,
                    request.getClientClockBehindMs(), request.getClientClockOffsetMs()), userId, now);
        }
        syncFormSamples(saved);
        return saved;
    }

    /** The unit its filer chose, when the form lets that unit see the filing (V92). */
    private Long followUpUnit(FormDefinition form, FormSubmission submission) {
        String key = form.getFollowUpUnitField();
        return key == null ? null : formFieldService.resolveForSubmission(submission).stream()
                .filter(field -> key.equalsIgnoreCase(field.getKey()) && UnitValues.isUnitField(field.getDataType()))
                .map(field -> submission.getFormData().get(field.getKey())).filter(UnitValues::isStamp)
                .map(UnitValues::idOf).findFirst().orElse(null);
    }

    /**
     * Stamps lookup + signature like log-sheet write paths, and records a revision when the map
     * actually changes (a first fill writes none).
     */
    private void applyAnswers(FormSubmission submission, Map<String, Object> incoming,
                              Long actorUserId, ActionSource source, long now, long observedAt) {
        List<FieldDefinition> defs = formFieldService.resolveForSubmission(submission);
        Map<String, Object> previous = submission.getFormData();
        // Calculated fields are in it already, so the signature below hashes the server's values (roadmap §64).
        Map<String, Object> storable = formFieldService.storable(submission, new HashMap<>(incoming));
        Map<String, Object> stamped = SignatureValues.stamp(
                assetAnswerService.stamp(
                        lookupAnswerService.stamp(unitAnswerService.stamp(storable, previous, defs), previous, defs),
                        previous, defs),
                previous, defs, actorUserId, now);
        stamped = FormDataValidationSupport.answeredOnly(
                lineAnswerService.stamp(stamped, previous, defs, observedAt, submission.getId()));
        assertNamedMediaBelongs(submission, stamped);
        if (!Objects.equals(previous, stamped)
                && FormDataValidationSupport.hasMeaningfulFormData(previous)) {
            revisionService.recordSupersededAnswers(submission, actorUserId, source, now);
        }
        if (!Objects.equals(actorUserId, submission.getLastSavedByUserId())) {
            String name = userRepository.findById(actorUserId).map(FormSubmissionService::displayName)
                    .orElseThrow(() -> new IllegalArgumentException("User not found: " + actorUserId));
            submission.setLastSavedByUserId(actorUserId);
            submission.setLastSavedByName(name);
        }
        submission.setFormData(stamped);
    }

    private FormSubmission resolveTarget(Long userId, Long submissionId, String localId, Long expected) {
        if (submissionId == null && blankToNull(localId) != null) {
            submissionRepository.lockDeliveryKey(LOCAL_DELIVERY_LOCK, userId + "/" + localId.trim());
            submissionId = submissionRepository.findByReportedByUserIdAndLocalId(userId, localId.trim())
                    .map(FormSubmission::getId).orElse(null);
        }
        if (submissionId == null && expected != null && expected != 0) throw new StaleSubmission(null);
        return submissionId == null ? null : formAccessService.requireVisibleForUpdate(userId, submissionId);
    }

    private static FormSubmitResult accepted(FormSubmission submission, String outcome) {
        var result = FormSubmitResult.ok(submission.getId(), submission.getLocalId(), outcome, submission.getStatus().name());
        result.setUpdatedAt(submission.getUpdatedAt());
        return result;
    }

    private static long nextUpdate(FormSubmission submission) {
        long previous = submission.getUpdatedAt() == null ? 0L : submission.getUpdatedAt();
        return Math.max(System.currentTimeMillis(), previous + 1);
    }

    private static void checkBase(FormSubmission submission, Long expected) {
        if (expected != null && !Objects.equals(expected, submission.getUpdatedAt())) {
            throw new StaleSubmission(submission.getId());
        }
    }

    /**
     * The draft is exactly what the device holding this action id sent, so saving over it buries
     * nobody's work. Every other writer (the panel, a colleague, a reopen) replaces or clears the id.
     */
    private static boolean isLastSave(FormSubmission submission, String actionId) {
        return submission.getStatus() == FormSubmissionStatus.DRAFT && blankToNull(actionId) != null
                && actionId.equals(submission.getDraftClientActionId());
    }

    private static boolean holdsUnansweredSave(FormSubmission submission, List<String> actionIds) {
        return actionIds != null && actionIds.stream().anyMatch(id -> isLastSave(submission, id));
    }

    private static final class StaleSubmission extends IllegalStateException {
        private final Long submissionId;

        StaleSubmission(Long submissionId) {
            super("The form has changed since it was opened. Review the latest server answers.");
            this.submissionId = submissionId;
        }
    }

    /** The last check before a final filing would be overwritten; {@code assertCanEditDraft} normally refuses it first. */
    private static final class AlreadySubmitted extends IllegalStateException {
        AlreadySubmitted() {
            super("Submitted form is immutable.");
        }
    }

    private void resolveSchema(FormSubmission submission, Long versionId,
                               List<FieldDefinitionSnapshot> evidence, ActionSource source) {
        var frozen = submission.getFieldDefinitionsSnapshot();
        var formId = submission.getFormDefinitionId();
        if (versionId != null) {
            var published = formSchemaService.publishedVersion(formId, versionId)
                    .orElseThrow(() -> new IllegalArgumentException("Form schema version is not available."));
            if (frozen != null && !frozen.equals(published.getFields())) {
                throw new IllegalArgumentException("Form schema version does not match the saved draft.");
            }
            if (frozen == null) {
                submission.setFieldDefinitionsSnapshot(published.getFields());
                submission.setLayoutSnapshot(FormLayout.stored(published.getLayout()));
            }
            return;
        }
        if (frozen != null) {
            if (evidence != null && !FieldDefinitionSnapshot.sameAsCopy(frozen, evidence)) throw legacySchemaMismatch();
            return;
        }
        if (source == ActionSource.MOBILE && evidence == null) throw legacySchemaMismatch();
        var current = formFieldService.captureSnapshot(formId);
        if (evidence == null || FieldDefinitionSnapshot.sameAsCopy(current, evidence)) {
            submission.setFieldDefinitionsSnapshot(current);
            submission.setLayoutSnapshot(instructionBlocks.layoutFor(formId, current));
        } else {
            var matched = formSchemaService.matchingVersion(formId, evidence)
                    .orElseThrow(FormSubmissionService::legacySchemaMismatch);
            submission.setFieldDefinitionsSnapshot(matched.getFields());
            submission.setLayoutSnapshot(FormLayout.stored(matched.getLayout()));
        }
    }

    private static IllegalArgumentException legacySchemaMismatch() {
        return new IllegalArgumentException("Original offline form schema could not be verified.");
    }

    private void assertMediaDelivered(FormSubmission submission, Map<String, Object> answers) {
        var required = mediaRefs(submission, answers);
        if (required.isEmpty()) {
            return;
        }
        var files = submission.getId() == null
                ? List.<Attachment>of()
                : attachmentRepository.findByFormSubmissionIdOrderByUploadedAtAsc(submission.getId());
        if (!FormMediaDelivery.allDelivered(submission.getId(), required, files)) {
            throw new IllegalArgumentException("Referenced form attachments have not been delivered.");
        }
    }

    /**
     * A draft may name a file that is still uploading. A file that already exists must be
     * this filing's own cell, so another form's id cannot be stored here.
     */
    private void assertNamedMediaBelongs(FormSubmission submission, Map<String, Object> answers) {
        if (submission.getId() == null) {
            return;
        }
        var required = mediaRefs(submission, answers);
        if (required.isEmpty()) {
            return;
        }
        var ids = required.stream().map(FormMediaReferences.Ref::id).distinct().toList();
        if (!FormMediaDelivery.belongsWhenPresent(submission.getId(), required, attachmentRepository.findAllById(ids))) {
            throw new IllegalArgumentException("Referenced form attachments have not been delivered.");
        }
    }

    private static List<FormMediaReferences.Ref> mediaRefs(FormSubmission submission, Map<String, Object> answers) {
        return FormMediaReferences.named(
                FieldDefinitionSnapshot.toFieldDefinitions(submission.getFieldDefinitionsSnapshot()), answers);
    }

    /** The message a refused tablet filing carries; {@code ErrorTranslator} words it in Persian. */
    public static final String PANEL_ONLY_MESSAGE = "This form is filed from the panel only.";

    /**
     * «فقط از پنل» (V76): a <b>new</b> filing of such a form is refused from the mobile API. Only a
     * new one — a draft the server already holds was started while the tablet was allowed, and may
     * still be saved and submitted. The refusal is a validation result, which the tablet keeps on
     * the device as failed with this message; it never deletes what the operator entered.
     */
    private static void requireFilingPlace(ActionSource source, FormDefinition form) {
        if (source == ActionSource.MOBILE && !form.isTabletFilingAllowed()) {
            throw new IllegalStateException(PANEL_ONLY_MESSAGE);
        }
    }

    private FormSubmission newDraft(Long userId, FormDefinition form, Long reporterUnitId,
                                    Long subjectUnitId, String localId, ActionSource source) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
        long now = System.currentTimeMillis();
        FormSubmission submission = new FormSubmission();
        submission.setFormDefinitionId(form.getId());
        submission.setStatus(FormSubmissionStatus.DRAFT);
        submission.setReporterUnitId(reporterUnitId);
        submission.setSubjectUnitId(subjectUnitId);
        submission.setReportedByUserId(userId);
        submission.setReportedByName(displayName(user));
        submission.setSource(source);
        submission.setLocalId(blankToNull(localId));
        submission.setFormData(Map.of());
        submission.setCreatedAt(now);
        submission.setUpdatedAt(now);
        submission.setSyncedAt(now);
        return submission;
    }

    private static String displayName(User user) {
        if (user.getFullName() != null && !user.getFullName().isBlank()) {
            return user.getFullName().trim();
        }
        return user.getUsername();
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
