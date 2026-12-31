package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.FieldCaptureSupport;
import com.hnp.backendofflinefirst.domain.DateTimeValues;
import com.hnp.backendofflinefirst.domain.DecimalText;
import com.hnp.backendofflinefirst.domain.LookupValues;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FormApprovalPolicy;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.FormVerificationProfile;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedMapping;
import com.hnp.backendofflinefirst.domain.VerificationMethod;
import com.hnp.backendofflinefirst.domain.VerificationNumbers;
import com.hnp.backendofflinefirst.domain.VerificationStage;
import com.hnp.backendofflinefirst.domain.VerificationVerdict;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.LookupItem;
import com.hnp.backendofflinefirst.entity.LookupList;
import com.hnp.backendofflinefirst.dto.FormVerificationDtos;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.FormVerificationCheck;
import com.hnp.backendofflinefirst.entity.FormVerificationUse;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AttachmentRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.FormVerificationCheckRepository;
import com.hnp.backendofflinefirst.repository.FormVerificationUseRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Looking an approved filing up by its number (V74, roadmap §60): the number and window stamped at
 * final submit, the lookup a verifier makes on the tablet, and the uses recorded against it.
 *
 * <h2>Who may look a filing up</h2>
 * The caller needs {@code POST:/api/form-verifications}, and the filing must be in their scope: a
 * plant-wide user sees every one; a unit-scoped user one whose unit they can reach, one of a form
 * linked to a unit they can reach, or one of a form whose profile names a unit they can reach as a
 * verifier. Anything else answers exactly as an unknown number does — {@code NOT_FOUND} — and is
 * audited as {@code OUT_OF_SCOPE}.
 *
 * <h2>What «valid» means</h2>
 * Approved, not voided, not reopened, and inside its window on the server's clock at the moment of
 * the lookup — from inclusive, until exclusive. Nothing scheduled has to run for a permit to expire.
 * A use is re-judged under the filing's row lock, the lock a void and an unapproval take, so a
 * revoke and a use cannot both win.
 *
 * <h2>Stages (V75)</h2>
 * What a verifier records is one of the form's stages ({@link VerificationStage}), with the values
 * of that stage's fields. The rules — once, after an earlier stage, closing the filing — are judged
 * under the same row lock against the uses already recorded, so two verifiers pressing «شروع کار»
 * at once record it once. A stage's photograph is uploaded first, owned by the lookup, and claimed
 * by the use that names it; one never claimed is removed by the nightly attachment sweep.
 */
@Service
@RequiredArgsConstructor
public class FormVerificationService {

    /** Serialises two final submits typing the same number into one form. */
    private static final int NUMBER_LOCK = 0x46564e4f;
    private static final int MAX_NUMBER_INPUT = 200;
    private static final int MAX_NOTE = 1000;
    private static final int MAX_CLIENT_ACTION_ID = 100;
    private static final int USES_SHOWN = 20;
    /** How long after a lookup its stage photographs may still be uploaded (server clock). */
    public static final long STAGE_FILE_WINDOW_MS = 30 * 60_000L;
    /**
     * Unclaimed photographs one lookup may hold per stage field: the field's own ceiling three
     * times over, so a retaken photograph needs no delete; the rest go with the nightly sweep.
     */
    public static final int MAX_UNCLAIMED_PER_FIELD = VerificationStage.MAX_PHOTOS_PER_FIELD * 3;

    private final FormDefinitionRepository formRepository;
    private final FormDefinitionService formDefinitionService;
    private final FormSubmissionRepository submissionRepository;
    private final FormVerificationCheckRepository checkRepository;
    private final FormVerificationUseRepository useRepository;
    private final AttachmentRepository attachmentRepository;
    private final AttachmentService attachmentService;
    private final OperationalUnitScopeService unitScopeService;
    private final UserRepository userRepository;
    private final ReferenceLabelService labels;
    private final DateUtils dateUtils;
    private final EntityManager entityManager;
    private final LookupListService lookupListService;
    private final com.hnp.backendofflinefirst.repository.LookupListRepository lookupListRepository;
    private final com.hnp.backendofflinefirst.repository.LookupItemRepository lookupItemRepository;
    private final com.hnp.backendofflinefirst.repository.AssetEntryRepository assetEntryRepository;
    private final com.hnp.backendofflinefirst.repository.PlantWideAssetSearchQuery plantWideAssetSearch;
    private final AssetFieldQueryService assetFieldQueryService;

    @Value("${app.form-verification.max-lookups-per-minute:30}")
    private int maxLookupsPerMinute = 30;

    private final Map<Long, long[]> lookupWindows = new ConcurrentHashMap<>();

    // ------------------------------------------------------------------ final submit

    /**
     * What final submit stamps onto a filing: the frozen approval policy and, for a form that is
     * looked up, its number and window.
     *
     * @param numberFromId the number is the filing's id, which a new filing only has once inserted
     */
    public record SubmitStamp(FormApprovalPolicy policy, boolean verified, String number, String key,
                              Long validFrom, Long validUntil, boolean numberFromId) {
    }

    /**
     * Reads and checks the number and window from the answers about to be submitted, <em>before</em>
     * the filing is changed: a refusal here leaves the draft exactly as it was. It is an
     * {@link IllegalArgumentException}, which a final submit answers with {@code VALIDATION_ERROR}, so
     * the tablet treats it as answers to correct.
     */
    public SubmitStamp prepareSubmit(FormSubmission submission, FormDefinition form, Map<String, Object> answers) {
        FormApprovalPolicy policy = FormApprovalPolicy.of(form.getApprovalPolicy());
        FormVerificationProfile profile = FormVerificationProfile.parse(form.getVerificationProfile());
        if (profile == null) {
            return new SubmitStamp(policy, false, null, null, null, null, false);
        }
        List<FieldDefinition> defs = FieldDefinitionSnapshot.toFieldDefinitions(submission.getFieldDefinitionsSnapshot());
        String number = null;
        String key = null;
        boolean fromId = false;
        if (profile.numberMode() == FormVerificationProfile.NumberMode.FIELD) {
            FieldDefinition field = MaintenanceNeedMapping.find(defs, profile.numberField());
            if (field == null) {
                throw new IllegalArgumentException(
                        "Form submission validation: the form number field is not in this filing's form version.");
            }
            Object raw = answers == null ? null : answers.get(field.getKey());
            String text = raw == null ? null : raw.toString();
            number = VerificationNumbers.display(text);
            key = VerificationNumbers.key(text);
            if (number == null || key == null) {
                throw new IllegalArgumentException("Form submission validation: a form number is required"
                        + " (letters and digits, at most " + VerificationNumbers.MAX_LENGTH + "): " + field.getLabel());
            }
            submissionRepository.lockDeliveryKey(NUMBER_LOCK, form.getId() + "/" + key);
            boolean taken = submission.getId() == null
                    ? submissionRepository.existsByFormDefinitionIdAndVerificationKey(form.getId(), key)
                    : submissionRepository.existsByFormDefinitionIdAndVerificationKeyAndIdNot(form.getId(), key, submission.getId());
            if (taken) {
                throw new IllegalArgumentException(
                        "Form submission validation: this form number is already used by another filing of this form.");
            }
        } else if (submission.getId() != null) {
            number = String.valueOf(submission.getId());
            key = number;
        } else {
            fromId = true;
        }
        Long from = windowEnd(defs, answers, profile.validFromField(), "start");
        Long until = windowEnd(defs, answers, profile.validUntilField(), "end");
        if (from != null && until != null && from >= until) {
            throw new IllegalArgumentException(
                    "Form submission validation: the end of validity must be after its start.");
        }
        return new SubmitStamp(policy, true, number, key, from, until, fromId);
    }

    private static Long windowEnd(List<FieldDefinition> defs, Map<String, Object> answers, String key, String which) {
        if (key == null) {
            return null;
        }
        FieldDefinition field = MaintenanceNeedMapping.find(defs, key);
        if (field == null) {
            throw new IllegalArgumentException("Form submission validation: the " + which
                    + " of validity is not in this filing's form version.");
        }
        Long epoch = DateTimeValues.parseEpoch(answers == null ? null : answers.get(field.getKey()));
        if (epoch == null) {
            throw new IllegalArgumentException("Form submission validation: the " + which
                    + " of validity is required: " + field.getLabel());
        }
        return epoch;
    }

    /**
     * Writes a prepared stamp. A form with no profile leaves an earlier number where it is, so a
     * number once given is never freed for another filing by switching the profile off and on.
     */
    public void applySubmit(FormSubmission submission, SubmitStamp stamp) {
        submission.setApprovalPolicy(stamp.policy().name());
        if (!stamp.verified()) {
            return;
        }
        submission.setVerificationNumber(stamp.number());
        submission.setVerificationKey(stamp.key());
        submission.setVerificationValidFrom(stamp.validFrom());
        submission.setVerificationValidUntil(stamp.validUntil());
    }

    /** The id-numbered filing's number, once its insert gave it an id. */
    public void applyIdNumber(FormSubmission saved, SubmitStamp stamp) {
        if (stamp.verified() && stamp.numberFromId() && saved.getId() != null) {
            saved.setVerificationNumber(String.valueOf(saved.getId()));
            saved.setVerificationKey(String.valueOf(saved.getId()));
        }
    }

    // ------------------------------------------------------------------ approval

    /**
     * The approval rules of {@link FormApprovalPolicy}: a form with no approval cannot be approved,
     * and a filing that requires one cannot be approved by whoever filed or last edited it — a
     * permit the issuer signs alone is not a second pair of eyes.
     */
    public void assertMayApprove(FormSubmission submission, Long actorUserId) {
        FormApprovalPolicy policy = FormApprovalPolicy.ofSubmission(submission);
        if (policy == FormApprovalPolicy.NONE) {
            throw new IllegalStateException("This form is not approved: its filings are final when submitted.");
        }
        if (selfApprovalBlocked(submission, actorUserId)) {
            throw new IllegalStateException("A filing that requires approval cannot be approved by the person who filed or last edited it.");
        }
    }

    /**
     * Whether the four-eyes rule stops this person approving this filing: a {@code REQUIRED} filing
     * they filed or last edited, on a form whose «ثبت‌کننده هم می‌تواند تأیید کند» is off (V76).
     * Read from the form now, not frozen on the filing: it answers who may approve today. The
     * panel's button and the service ask this one method, so they cannot disagree.
     */
    public boolean selfApprovalBlocked(FormSubmission submission, Long actorUserId) {
        if (FormApprovalPolicy.ofSubmission(submission) != FormApprovalPolicy.REQUIRED) {
            return false;
        }
        boolean own = Objects.equals(actorUserId, submission.getReportedByUserId())
                || Objects.equals(actorUserId, submission.getLastSavedByUserId());
        if (!own) {
            return false;
        }
        FormDefinition form = formRepository.findById(submission.getFormDefinitionId()).orElse(null);
        return form == null || !form.isApprovalByFilerAllowed();
    }

    // ------------------------------------------------------------------ lookup

    /** The forms this caller may look numbers up in, for the tablet's page. */
    @Transactional(readOnly = true)
    public List<FormVerificationDtos.Profile> profiles(Long userId) {
        Set<Long> accessible = scoped() ? unitScopeService.getAccessibleUnitIds(userId) : null;
        List<FormVerificationDtos.Profile> out = new ArrayList<>();
        List<FormDefinition> forms = formRepository.findWithVerificationProfile();
        Map<Long, Set<Long>> filingUnits = accessible == null ? Map.of()
                : formDefinitionService.unitIdsByForm(forms.stream().map(FormDefinition::getId).toList());
        for (FormDefinition form : forms) {
            FormVerificationProfile profile = FormVerificationProfile.parse(form.getVerificationProfile());
            if (profile == null) continue;
            if (accessible != null && Collections.disjoint(accessible, filingUnits.getOrDefault(form.getId(), Set.of()))
                    && Collections.disjoint(accessible, profile.verifierUnitIds())) {
                continue;
            }
            out.add(new FormVerificationDtos.Profile(form.getId(), form.getTitle(), profile.numberMode().name(),
                    profile.methods().stream().map(Enum::name).toList(), profile.recordsUse()));
        }
        return out;
    }

    /** Thrown past the per-person lookup rate; answered 429. */
    public static final class TooManyLookupsException extends RuntimeException {
        public static final String CODE = "VERIFICATION_RATE_LIMITED";

        TooManyLookupsException() {
            super("Too many lookups in the last minute. Wait a moment and try again.");
        }
    }

    @Transactional
    public FormVerificationDtos.LookupResult lookup(Long userId, String numberRaw, String methodRaw, Long formId) {
        VerificationMethod method = VerificationMethod.parse(methodRaw);
        if (method == null) {
            throw new IllegalArgumentException("Unknown verification method.");
        }
        if (numberRaw == null || numberRaw.length() > MAX_NUMBER_INPUT) {
            throw new IllegalArgumentException("The form number is not valid.");
        }
        String key = VerificationNumbers.key(numberRaw);
        if (key == null) {
            throw new IllegalArgumentException("The form number is not valid.");
        }
        acquireLookup(userId);
        long now = System.currentTimeMillis();

        Map<Long, FormDefinition> forms = new LinkedHashMap<>();
        Map<Long, FormVerificationProfile> profiles = new LinkedHashMap<>();
        for (FormDefinition form : formRepository.findWithVerificationProfile()) {
            if (formId != null && !formId.equals(form.getId())) continue;
            FormVerificationProfile profile = FormVerificationProfile.parse(form.getVerificationProfile());
            if (profile == null) continue;
            forms.put(form.getId(), form);
            profiles.put(form.getId(), profile);
        }
        List<FormSubmission> hits = forms.isEmpty() ? List.of()
                : submissionRepository.findByFormDefinitionIdInAndVerificationKey(forms.keySet(), key);
        Set<Long> accessible = scoped() ? unitScopeService.getAccessibleUnitIds(userId) : null;
        List<FormSubmission> visible = new ArrayList<>();
        for (FormSubmission hit : hits) {
            FormVerificationProfile profile = profiles.get(hit.getFormDefinitionId());
            if (profile.accepts(method) && inScope(accessible, hit, profile)) visible.add(hit);
        }

        if (visible.isEmpty()) {
            FormSubmission only = hits.size() == 1 ? hits.get(0) : null;
            VerificationVerdict recorded = hits.isEmpty() ? VerificationVerdict.NOT_FOUND : VerificationVerdict.OUT_OF_SCOPE;
            FormVerificationCheck check = record(userId, method, recorded, only, now);
            return bare(check, VerificationVerdict.NOT_FOUND, now, null, null);
        }
        if (visible.size() > 1) {
            FormVerificationCheck check = record(userId, method, VerificationVerdict.AMBIGUOUS, null, now);
            List<FormVerificationDtos.Candidate> candidates = visible.stream()
                    .map(s -> new FormVerificationDtos.Candidate(s.getFormDefinitionId(),
                            forms.get(s.getFormDefinitionId()).getTitle()))
                    .toList();
            return new FormVerificationDtos.LookupResult(check.getId(), VerificationVerdict.AMBIGUOUS.name(),
                    VerificationVerdict.AMBIGUOUS.labelFa(), now, null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, candidates, null, null);
        }

        FormSubmission filing = visible.get(0);
        FormDefinition form = forms.get(filing.getFormDefinitionId());
        FormVerificationProfile profile = profiles.get(filing.getFormDefinitionId());
        VerificationVerdict verdict = verdictOf(filing, now);
        FormVerificationCheck check = record(userId, method, verdict, filing, now);
        if (verdict == VerificationVerdict.EXPIRED && profile.afterExpiry() == FormVerificationProfile.AfterExpiry.HIDE) {
            return bare(check, VerificationVerdict.NOT_FOUND, now, null, null);
        }
        if (!verdict.showsContents()) {
            return new FormVerificationDtos.LookupResult(check.getId(), verdict.name(), verdict.labelFa(), now,
                    form.getId(), form.getTitle(), null, filing.getVerificationNumber(), null, null, null, null,
                    verdict == VerificationVerdict.EXPIRED ? filing.getVerificationValidFrom() : null,
                    verdict == VerificationVerdict.EXPIRED ? filing.getVerificationValidUntil() : null,
                    null, null, null, null, null, null, null);
        }
        return contents(check, verdict, now, form, profile, filing);
    }

    private FormVerificationDtos.LookupResult contents(FormVerificationCheck check, VerificationVerdict verdict,
                                                       long now, FormDefinition form, FormVerificationProfile profile,
                                                       FormSubmission filing) {
        List<FieldDefinition> defs = FieldDefinitionSnapshot.toFieldDefinitions(filing.getFieldDefinitionsSnapshot());
        Map<String, Object> data = filing.getFormData() == null ? Map.of() : filing.getFormData();
        List<FormVerificationDtos.Answer> answers = new ArrayList<>();
        for (String key : profile.displayFields()) {
            FieldDefinition field = MaintenanceNeedMapping.find(defs, key);
            if (field == null || !FormVerificationProfile.DISPLAY_FIELD_TYPES.contains(field.getDataType())) {
                continue;
            }
            answers.add(new FormVerificationDtos.Answer(field.getKey(), field.getLabel(),
                    answerText(field, data.get(field.getKey()))));
        }
        List<FormVerificationDtos.Use> uses = recentUses(filing.getId());
        long usesTotal = useRepository.countByFormSubmissionId(filing.getId());
        boolean mayRecord = verdict.authorises() && profile.recordsUse();
        List<FormVerificationDtos.StageView> stages = mayRecord
                ? stageViews(profile, progressOf(filing.getId(), profile)) : null;
        List<String> available = stages == null ? null
                : stages.stream().filter(FormVerificationDtos.StageView::available)
                        .map(FormVerificationDtos.StageView::label).toList();
        return new FormVerificationDtos.LookupResult(check.getId(), verdict.name(), verdict.labelFa(), now,
                form.getId(), form.getTitle(), mayRecord ? filing.getId() : null, filing.getVerificationNumber(),
                labels.operationalUnitCodeAndName(filing.getSubjectUnitId()), filing.getReportedByName(),
                filing.getApprovedByUserId() == null ? null : labels.userDisplayName(filing.getApprovedByUserId()),
                filing.getApprovedAt(), filing.getVerificationValidFrom(), filing.getVerificationValidUntil(),
                answers, uses, usesTotal, available, null, stages, filing.getVerificationClosedAt());
    }

    /** Every stage of the profile, each with whether it may be recorded on this filing now. */
    static List<FormVerificationDtos.StageView> stageViews(FormVerificationProfile profile, Progress progress) {
        List<FormVerificationDtos.StageView> out = new ArrayList<>();
        for (VerificationStage stage : profile.stages()) {
            String reason = unavailableReason(stage, progress);
            out.add(new FormVerificationDtos.StageView(stage.label(), reason == null, reason, stage.once(),
                    stage.requires(), stage.closes(), stage.fields().stream()
                            .map(f -> new FormVerificationDtos.StageFieldView(f.key(), f.label(), f.type(),
                                    f.required(), f.options(), f.list(), f.unitAssetsOnly() ? Boolean.TRUE : null, f.validation()))
                            .toList()));
        }
        return out;
    }

    /**
     * What was recorded on one filing so far, as far as the stages' rules ask.
     *
     * @param recorded the stages recorded at least once
     * @param inDanger the stages with a number whose last recorded value was in its danger band
     */
    record Progress(Set<String> recorded, Set<String> inDanger) {
    }

    private Progress progressOf(Long filingId, FormVerificationProfile profile) {
        Set<String> measuring = new HashSet<>();
        profile.stages().forEach(s -> {
            if (s.blockedAfterDanger() != null) measuring.add(s.blockedAfterDanger());
        });
        Set<String> inDanger = new HashSet<>();
        if (!measuring.isEmpty()) {
            for (FormVerificationUseRepository.LastSeverity last : useRepository.lastSeverities(filingId, measuring)) {
                VerificationStage stage = profile.stage(last.getStage());
                VerificationStage.StageField field = stage == null ? null : stage.field(last.getFieldKey());
                // A field the stage no longer asks for could never be recorded clean again.
                if (field != null && field.hasDangerBand()
                        && FieldValidationSeverity.DANGER.name().equals(last.getSeverity())) {
                    inDanger.add(last.getStage());
                }
            }
        }
        return new Progress(new HashSet<>(useRepository.recordedStages(filingId)), inDanger);
    }

    /** Why a stage cannot be recorded now, as the tablet says it; null when it can. */
    static String unavailableReason(VerificationStage stage, Progress progress) {
        Set<String> recorded = progress.recorded();
        if (stage.once() && recorded.contains(stage.label())) {
            return "«" + stage.label() + "» قبلاً ثبت شده است.";
        }
        if (stage.requires() != null && !recorded.contains(stage.requires())) {
            return "پیش از «" + stage.label() + "» باید «" + stage.requires() + "» ثبت شود.";
        }
        if (stage.blockedAfterDanger() != null && progress.inDanger().contains(stage.blockedAfterDanger())) {
            return "آخرین مقدار «" + stage.blockedAfterDanger() + "» در محدودهٔ خطر است؛ تا یک مقدار سالم ثبت نشود، «"
                    + stage.label() + "» ثبت نمی‌شود.";
        }
        return null;
    }

    private static FormVerificationDtos.LookupResult bare(FormVerificationCheck check, VerificationVerdict verdict,
                                                          long now, Long formId, String formTitle) {
        return new FormVerificationDtos.LookupResult(check.getId(), verdict.name(), verdict.labelFa(), now,
                formId, formTitle, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null);
    }

    /** The verdict of one filing at one instant; see the class comment for what «valid» means. */
    public static VerificationVerdict verdictOf(FormSubmission filing, long now) {
        if (filing.getStatus() == FormSubmissionStatus.DRAFT) return VerificationVerdict.UNDER_REVISION;
        if (filing.getStatus() == FormSubmissionStatus.VOIDED) return VerificationVerdict.REVOKED;
        if (filing.getStatus() != FormSubmissionStatus.APPROVED) return VerificationVerdict.PENDING_APPROVAL;
        if (filing.getVerificationClosedAt() != null) return VerificationVerdict.CLOSED;
        Long from = filing.getVerificationValidFrom();
        Long until = filing.getVerificationValidUntil();
        if (from != null && now < from) return VerificationVerdict.NOT_YET_VALID;
        if (until != null && now >= until) return VerificationVerdict.EXPIRED;
        return VerificationVerdict.VALID;
    }

    private boolean inScope(Set<Long> accessible, FormSubmission filing, FormVerificationProfile profile) {
        if (accessible == null) {
            return true;
        }
        if (accessible.contains(filing.getSubjectUnitId())) {
            return true;
        }
        if (!Collections.disjoint(accessible, formDefinitionService.unitIds(filing.getFormDefinitionId()))) {
            return true;
        }
        return !Collections.disjoint(accessible, profile.verifierUnitIds());
    }

    private static boolean scoped() {
        return SecurityUtils.isUnitScopedOnly();
    }

    private FormVerificationCheck record(Long userId, VerificationMethod method, VerificationVerdict verdict,
                                         FormSubmission filing, long now) {
        FormVerificationCheck check = new FormVerificationCheck();
        check.setCheckedAt(now);
        check.setUserId(userId);
        check.setMethod(method.name());
        check.setVerdict(verdict.name());
        if (filing != null) {
            check.setFormDefinitionId(filing.getFormDefinitionId());
            check.setFormSubmissionId(filing.getId());
        }
        return checkRepository.save(check);
    }

    /**
     * A fixed one-minute window per person, kept in this JVM (roadmap §19: one counter per
     * instance). Bounded: windows that ended are dropped once the map holds many people.
     */
    void acquireLookup(Long userId) {
        long minute = System.currentTimeMillis() / 60_000L;
        if (lookupWindows.size() > 10_000) {
            lookupWindows.entrySet().removeIf(e -> e.getValue()[0] != minute);
        }
        long[] window = lookupWindows.compute(userId, (id, current) ->
                current == null || current[0] != minute ? new long[] {minute, 1} : new long[] {minute, current[1] + 1});
        if (window[1] > Math.max(1, maxLookupsPerMinute)) {
            throw new TooManyLookupsException();
        }
    }

    // ------------------------------------------------------------------ uses

    @Transactional
    public FormVerificationDtos.UseResult recordUse(Long userId, FormVerificationDtos.UseRequest request) {
        if (request == null || request.submissionId() == null) {
            throw new IllegalArgumentException("submissionId is required.");
        }
        String clientActionId = request.clientActionId() == null ? null : request.clientActionId().trim();
        if (clientActionId == null || clientActionId.isEmpty() || clientActionId.length() > MAX_CLIENT_ACTION_ID) {
            throw new IllegalArgumentException("clientActionId is required.");
        }
        String note = request.note() == null || request.note().isBlank() ? null : request.note().strip();
        if (note != null && note.length() > MAX_NOTE) {
            throw new IllegalArgumentException("The note is too long.");
        }
        // The lock a void, an unapproval and a reopen take (FormAccessService.requireVisibleForUpdate):
        // whichever comes second sees what the first did.
        FormSubmission filing = entityManager.find(FormSubmission.class, request.submissionId(),
                LockModeType.PESSIMISTIC_WRITE);
        var prior = useRepository.findByUsedByUserIdAndClientActionId(userId, clientActionId);
        if (prior.isPresent()) {
            if (!prior.get().getFormSubmissionId().equals(request.submissionId())) {
                throw new IllegalArgumentException("clientActionId was already used for another filing.");
            }
            VerificationVerdict now = filing == null ? VerificationVerdict.VALID
                    : verdictOf(filing, System.currentTimeMillis());
            return new FormVerificationDtos.UseResult(true, true, now.name(), now.labelFa(),
                    toDtos(List.of(prior.get())).get(0), recentUses(request.submissionId()),
                    useRepository.countByFormSubmissionId(request.submissionId()), null);
        }
        long now = System.currentTimeMillis();
        FormDefinition form = filing == null ? null : formRepository.findById(filing.getFormDefinitionId()).orElse(null);
        FormVerificationProfile profile = form == null ? null : FormVerificationProfile.parse(form.getVerificationProfile());
        Set<Long> accessible = scoped() ? unitScopeService.getAccessibleUnitIds(userId) : null;
        if (profile == null || filing.getVerificationKey() == null || !inScope(accessible, filing, profile)) {
            return refused(VerificationVerdict.NOT_FOUND);
        }
        VerificationVerdict verdict = verdictOf(filing, now);
        if (!verdict.authorises()) {
            boolean hidden = verdict == VerificationVerdict.EXPIRED
                    && profile.afterExpiry() == FormVerificationProfile.AfterExpiry.HIDE;
            return refused(hidden ? VerificationVerdict.NOT_FOUND : verdict);
        }
        if (!profile.recordsUse()) {
            throw new IllegalStateException("Recording a use is not enabled for this form.");
        }
        String action = request.action() == null ? null : request.action().strip();
        VerificationStage stage = profile.stage(action);
        if (stage == null) {
            throw new IllegalArgumentException("Choose one of the actions this form records.");
        }
        // Under the filing's lock: a second «شروع کار» pressed at the same moment waits here and
        // then sees the first one.
        String unavailable = unavailableReason(stage, progressOf(filing.getId(), profile));
        if (unavailable != null) {
            throw new IllegalStateException(unavailable);
        }
        Map<String, Object> values = resolveChoices(filing, stage, stage.normalise(request.values()));
        Map<String, List<String>> photos = stage.fileIds(values);
        Long checkId = request.checkId();
        if (checkId != null) {
            FormVerificationCheck check = checkRepository.findById(checkId).orElse(null);
            if (check == null || !Objects.equals(check.getUserId(), userId)
                    || !Objects.equals(check.getFormSubmissionId(), filing.getId())) {
                throw new IllegalArgumentException("The lookup does not belong to this filing.");
            }
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
        FormVerificationUse use = new FormVerificationUse();
        use.setFormSubmissionId(filing.getId());
        use.setCheckId(checkId);
        use.setUsedByUserId(userId);
        use.setUsedByName(user.getFullName() != null && !user.getFullName().isBlank()
                ? user.getFullName().trim() : user.getUsername());
        use.setUsedAt(now);
        use.setActionLabel(action);
        use.setNote(note);
        use.setClientActionId(clientActionId);
        if (!values.isEmpty()) use.setStageValues(values);
        if (!stage.fields().isEmpty()) {
            use.setStageFields(stage.fields().stream().map(f -> {
                Map<String, Object> copy = new LinkedHashMap<>();
                copy.put("key", f.key());
                copy.put("label", f.label());
                copy.put("type", f.type());
                if (f.list() != null) copy.put("list", f.list());
                if (!f.validation().isEmpty()) copy.put("validation", f.validation());
                Object value = values.get(f.key());
                if (value != null && f.isJudged()) copy.put("severity", f.severityOf(value).name());
                return copy;
            }).toList());
        }
        List<Attachment> claimed = claimablePhotos(userId, filing.getId(), stage, photos, now);
        FormVerificationUse saved = useRepository.save(use);
        for (Attachment photo : claimed) {
            photo.setVerificationUseId(saved.getId());
        }
        attachmentRepository.saveAll(claimed);
        if (stage.closes()) {
            filing.setVerificationClosedAt(now);
            filing.setVerificationClosedByUseId(saved.getId());
            submissionRepository.save(filing);
        }
        VerificationVerdict after = verdictOf(filing, now);
        List<FormVerificationDtos.StageView> next = after.authorises()
                ? stageViews(profile, progressOf(filing.getId(), profile)) : null;
        return new FormVerificationDtos.UseResult(true, false, after.name(), after.labelFa(),
                toDtos(List.of(saved)).get(0), recentUses(filing.getId()),
                useRepository.countByFormSubmissionId(filing.getId()), next);
    }

    /**
     * The photographs a use names, each checked to be one this person uploaded on one of their own
     * lookups of this filing, within {@link #STAGE_FILE_WINDOW_MS} of that lookup, for this stage and
     * field, and not claimed by another use. Anything else is refused: a photograph of another
     * permit, someone else's, or one from yesterday must not become this use's evidence. Any of the
     * person's lookups, not only the one the use names: filling a stage with photographs can outlast
     * the tablet's five-minute freshness, and the fresh lookup it then asks for must not lose them.
     */
    private List<Attachment> claimablePhotos(Long userId, Long filingId, VerificationStage stage,
                                             Map<String, List<String>> photos, long now) {
        List<Attachment> out = new ArrayList<>();
        Map<Long, FormVerificationCheck> checks = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : photos.entrySet()) {
            VerificationStage.StageField field = stage.field(entry.getKey());
            Map<String, Attachment> found = new LinkedHashMap<>();
            attachmentRepository.findAllById(entry.getValue()).forEach(a -> found.put(a.getId(), a));
            for (String id : entry.getValue()) {
                Attachment photo = found.get(id);
                FormVerificationCheck owner = photo == null || photo.getVerificationCheckId() == null ? null
                        : checks.computeIfAbsent(photo.getVerificationCheckId(),
                                k -> checkRepository.findById(k).orElse(null));
                if (photo == null || owner == null
                        || !Objects.equals(owner.getUserId(), userId)
                        || !Objects.equals(owner.getFormSubmissionId(), filingId)
                        || now - owner.getCheckedAt() > STAGE_FILE_WINDOW_MS
                        || !Objects.equals(photo.getCreatedByUserId(), userId)
                        || !stage.label().equals(photo.getVerificationStage())
                        || !field.key().equals(photo.getFieldKey())
                        || photo.getVerificationUseId() != null
                        || photo.getKind() != VerificationStage.fileKind(field.type())) {
                    throw new IllegalArgumentException("فایل «" + field.label()
                            + "» برای این استعلام بارگذاری نشده است؛ دوباره بگیرید.");
                }
                out.add(photo);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ stage photographs

    /**
     * Stores a photograph for one stage field of one lookup (V75), before the use is recorded. The
     * lookup must be the caller's own, recent, and its filing still valid now; the field must be a
     * photo field of a stage the form has. Re-sending the same id returns the stored row. No
     * transaction of its own: {@code AttachmentService} opens the short ones around the store.
     */
    public FormVerificationDtos.StageFile uploadStageFile(Long userId, String fileId, Long checkId, String stageLabel,
                                                          String fieldKey, InputStream content, Integer width,
                                                          Integer height) throws IOException {
        Attachment stored = attachmentService.storeVerificationFile(fileId, checkId, content, width, height, userId,
                () -> stageFileSlot(userId, checkId, stageLabel, fieldKey));
        return new FormVerificationDtos.StageFile(stored.getId(), stored.getVerificationStage(), stored.getFieldKey(),
                stored.getSizeBytes(), stored.getWidth(), stored.getHeight(),
                stored.getKind() == null ? null : stored.getKind().name());
    }

    private AttachmentService.VerificationSlot stageFileSlot(Long userId, Long checkId, String stageLabel, String fieldKey) {
        if (checkId != null) {
            // Held to the end of the transaction that counts and writes: the ceiling is per lookup.
            checkRepository.lockById(checkId);
        }
        StageTarget target = stageTarget(userId, checkId, stageLabel, fieldKey);
        VerificationStage.StageField field = target.field();
        if (!VerificationStage.isFileType(field.type())) {
            throw new IllegalArgumentException("فیلدهای این مرحله تغییر کرده است؛ دوباره استعلام کنید.");
        }
        String stage = target.stage().label();
        return new AttachmentService.VerificationSlot(stage, field.key(), VerificationStage.fileKind(field.type()),
                attachmentRepository.countByVerificationCheckIdAndVerificationStageAndFieldKeyAndVerificationUseIdIsNull(
                        checkId, stage, field.key()) >= MAX_UNCLAIMED_PER_FIELD);
    }

    /** An asset is a unit's by its place or by one of the unit's templates, the wider of a form field's choices. */
    private static final Map<String, Object> UNIT_COVERAGE =
            Map.of(FieldCaptureSupport.KEY_COVERAGE, FieldCaptureSupport.BOTH);

    /** At most this many items or assets a stage search answers with. */
    public static final int STAGE_SEARCH_LIMIT = 20;

    /**
     * The active items of a stage field's reference list matching {@code q} (2026-12-20). Through
     * the caller's own recent lookup of a valid filing, exactly as a stage file is uploaded: the
     * verifier is often not someone who may fill the form, and the list is reached only because
     * this lookup's stage names it — never another list, and never once the filing stopped being
     * valid. Online by design; nothing reaches the tablet's storage.
     */
    @Transactional(readOnly = true)
    public List<FormVerificationDtos.StageListItem> searchStageList(Long userId, Long checkId, String stageLabel,
                                                                    String fieldKey, String q) {
        StageTarget target = stageTarget(userId, checkId, stageLabel, fieldKey);
        if (!VerificationStage.isLookupType(target.field().type())) {
            throw new IllegalArgumentException("فیلدهای این مرحله تغییر کرده است؛ دوباره استعلام کنید.");
        }
        return lookupListService.searchForPicker(target.field().list(), q == null ? "" : q, null).stream()
                .limit(STAGE_SEARCH_LIMIT)
                .map(i -> new FormVerificationDtos.StageListItem(i.code(), i.label(), i.detail()))
                .toList();
    }

    /**
     * Active assets matching {@code q} for a stage's asset field: across the plant (2026-12-20), the
     * search a form's asset field uses online (V56), or only those of the unit that issued the filing
     * when the field says so. An asset is only named: its code, name and tag, never its readings.
     * Guarded by the lookup as above.
     */
    @Transactional(readOnly = true)
    public List<FormVerificationDtos.StageAsset> searchStageAssets(Long userId, Long checkId, String stageLabel,
                                                                   String fieldKey, String q) {
        StageTarget target = stageTarget(userId, checkId, stageLabel, fieldKey);
        if (!VerificationStage.ASSET.equals(target.field().type())) {
            throw new IllegalArgumentException("فیلدهای این مرحله تغییر کرده است؛ دوباره استعلام کنید.");
        }
        String term = q == null ? "" : q;
        if (target.field().unitAssetsOnly()) {
            if (!com.hnp.backendofflinefirst.repository.PlantWideAssetSearchQuery.isPlantWideTerm(term)) {
                return List.of();
            }
            return assetFieldQueryService.search(AssetValues.TYPE, UNIT_COVERAGE, issuingUnits(target.filing()), term, STAGE_SEARCH_LIMIT)
                    .stream().map(hit -> new FormVerificationDtos.StageAsset(hit.assetId(), hit.code(), hit.label(), hit.tag()))
                    .toList();
        }
        return plantWideAssetSearch.search(term, STAGE_SEARCH_LIMIT).stream()
                .map(r -> new FormVerificationDtos.StageAsset(r.assetId(), r.code(), r.name(), r.tag()))
                .toList();
    }

    /**
     * The unit that filed the form and every unit below it. Not the verifier's units: a safety officer
     * or a guard has no equipment of their own, and the permit is about the issuing unit's.
     */
    private Set<Long> issuingUnits(FormSubmission filing) {
        return filing.getReporterUnitId() == null ? Set.of()
                : unitScopeService.withSubUnits(Set.of(filing.getReporterUnitId()));
    }

    private record StageTarget(FormSubmission filing, VerificationStage stage, VerificationStage.StageField field) {
    }

    /**
     * The stage field a file or a search is for, through the caller's own lookup: the lookup must
     * be theirs, at most {@link #STAGE_FILE_WINDOW_MS} old, and its filing valid now.
     */
    private StageTarget stageTarget(Long userId, Long checkId, String stageLabel, String fieldKey) {
        if (checkId == null) {
            throw new IllegalArgumentException("checkId is required.");
        }
        FormVerificationCheck check = checkRepository.findById(checkId).orElse(null);
        if (check == null || !Objects.equals(check.getUserId(), userId) || check.getFormSubmissionId() == null) {
            throw new IllegalArgumentException("The lookup does not belong to this filing.");
        }
        long now = System.currentTimeMillis();
        if (now - check.getCheckedAt() > STAGE_FILE_WINDOW_MS) {
            throw new IllegalStateException("این استعلام قدیمی است؛ دوباره استعلام کنید.");
        }
        FormSubmission filing = submissionRepository.findById(check.getFormSubmissionId()).orElse(null);
        FormDefinition form = filing == null ? null : formRepository.findById(filing.getFormDefinitionId()).orElse(null);
        FormVerificationProfile profile = form == null ? null : FormVerificationProfile.parse(form.getVerificationProfile());
        if (profile == null) {
            throw new IllegalStateException("استعلام این فرم خاموش شده است.");
        }
        // The caller was told «یافت نشد» for a permit outside their units (or read in a way the form
        // does not accept), yet the audit row names it. That lookup must open nothing, and answer
        // exactly as one that found nothing does; and access lost since the lookup counts now.
        if (VerificationVerdict.OUT_OF_SCOPE.name().equals(check.getVerdict())
                || !inScope(scoped() ? unitScopeService.getAccessibleUnitIds(userId) : null, filing, profile)) {
            throw new IllegalArgumentException("The lookup does not belong to this filing.");
        }
        VerificationVerdict verdict = verdictOf(filing, now);
        if (!verdict.authorises()) {
            throw new IllegalStateException("این فرم اکنون معتبر نیست (" + verdict.labelFa() + ")؛ چیزی ثبت نمی‌شود.");
        }
        VerificationStage stage = profile.stage(stageLabel == null ? null : stageLabel.strip());
        VerificationStage.StageField field = stage == null || fieldKey == null ? null : stage.field(fieldKey.strip());
        if (field == null) {
            throw new IllegalArgumentException("فیلدهای این مرحله تغییر کرده است؛ دوباره استعلام کنید.");
        }
        return new StageTarget(filing, stage, field);
    }

    /**
     * A stage's reference-list and asset choices, resolved on the server: a code takes the list's
     * label now, an asset id the register's code and name. A choice that is not active now — a
     * retired person, a removed asset, a code nobody listed — is refused with the field's name:
     * the person is on the screen, online, and can choose again, which a stored flag would only
     * postpone. An asset field limited to the issuing unit is limited here too: the search is what the
     * tablet shows, this is the rule. Everything else passes through as normalised.
     */
    Map<String, Object> resolveChoices(FormSubmission filing, VerificationStage stage, Map<String, Object> values) {
        Map<String, Object> out = new LinkedHashMap<>(values);
        for (VerificationStage.StageField field : stage.fields()) {
            Object value = values.get(field.key());
            if (value == null) continue;
            if (VerificationStage.isLookupType(field.type())) {
                LookupList list = field.list() == null ? null
                        : lookupListRepository.findByCodeIgnoreCase(field.list()).orElse(null);
                if (list == null) {
                    throw new IllegalStateException("فهرست مرجع «" + field.label() + "» دیگر وجود ندارد؛ به مدیر سامانه بگویید.");
                }
                List<String> codes = ((List<?>) value).stream().map(String::valueOf).toList();
                Map<String, LookupItem> found = new HashMap<>();
                lookupItemRepository.findByListIdAndLowerCodeIn(list.getId(),
                                codes.stream().map(c -> c.toLowerCase(Locale.ROOT)).toList())
                        .forEach(i -> found.put(i.getCode().toLowerCase(Locale.ROOT), i));
                List<Map<String, Object>> elements = new ArrayList<>();
                for (String code : codes) {
                    LookupItem item = found.get(code.toLowerCase(Locale.ROOT));
                    if (item == null || !item.isActive()) {
                        throw new IllegalArgumentException("«" + code + "» در فهرست «" + field.label()
                                + "» فعال نیست؛ دوباره جستجو و انتخاب کنید.");
                    }
                    elements.add(LookupValues.element(item.getCode(), item.getLabel(), LookupValues.State.ACTIVE));
                }
                out.put(field.key(), LookupValues.toValue(elements, VerificationStage.LOOKUP_MULTI.equals(field.type())));
            } else if (VerificationStage.ASSET.equals(field.type())) {
                Object id = ((Map<?, ?>) value).get(AssetValues.KEY_ASSET_ID);
                AssetEntry asset = assetEntryRepository.findById(((Number) id).longValue()).orElse(null);
                if (asset == null || !asset.isActive()) {
                    throw new IllegalArgumentException("تجهیز «" + field.label() + "» یافت نشد یا غیرفعال است؛ دوباره جستجو کنید.");
                }
                if (field.unitAssetsOnly()
                        && !assetFieldQueryService.covers(AssetValues.TYPE, UNIT_COVERAGE, issuingUnits(filing), asset)) {
                    throw new IllegalArgumentException("تجهیز «" + field.label()
                            + "» از تجهیزات واحد صادرکنندهٔ این فرم نیست؛ تجهیز دیگری انتخاب کنید.");
                }
                out.put(field.key(), AssetValues.resolved(asset.getId(), asset.getAssetCode(), asset.getAssetName(),
                        asset.getNfcTagId(), asset.getClassId(), asset.getSubFunctionId(), "SEARCH"));
            }
        }
        return out;
    }

    /** A claimed stage photograph of this filing, for the panel's page; refused otherwise. */
    public AttachmentService.DownloadedAttachment openStageFile(Long submissionId, String fileId) throws IOException {
        Attachment row = attachmentRepository.findById(fileId).orElse(null);
        if (row == null || row.getVerificationUseId() == null) {
            throw new IllegalArgumentException("Attachment not found.");
        }
        FormVerificationUse use = useRepository.findById(row.getVerificationUseId()).orElse(null);
        if (use == null || !Objects.equals(use.getFormSubmissionId(), submissionId)) {
            throw new IllegalArgumentException("Attachment not found.");
        }
        return attachmentService.openStored(row);
    }

    private static FormVerificationDtos.UseResult refused(VerificationVerdict verdict) {
        return new FormVerificationDtos.UseResult(false, false, verdict.name(), verdict.labelFa(), null, null, null, null);
    }

    private List<FormVerificationDtos.Use> recentUses(Long submissionId) {
        return toDtos(useRepository.findByFormSubmissionIdOrderByUsedAtDescIdDesc(submissionId,
                PageRequest.of(0, USES_SHOWN)));
    }

    /** Uses as the tablet and the panel read them; their photographs in one query. */
    List<FormVerificationDtos.Use> toDtos(List<FormVerificationUse> uses) {
        if (uses.isEmpty()) {
            return List.of();
        }
        Map<Long, Map<String, List<String>>> photos = new LinkedHashMap<>();
        Map<Long, List<FormVerificationDtos.UseFile>> files = new LinkedHashMap<>();
        Set<String> pictures = new HashSet<>();
        List<Long> withPhotos = uses.stream().filter(u -> u.getStageValues() != null).map(FormVerificationUse::getId).toList();
        if (!withPhotos.isEmpty()) {
            for (Attachment a : attachmentRepository.findByVerificationUseIdInOrderByUploadedAtAsc(withPhotos)) {
                photos.computeIfAbsent(a.getVerificationUseId(), k -> new LinkedHashMap<>())
                        .computeIfAbsent(a.getFieldKey(), k -> new ArrayList<>()).add(a.getId());
                String kind = a.getKind() == null ? "IMAGE" : a.getKind().name();
                files.computeIfAbsent(a.getVerificationUseId(), k -> new ArrayList<>())
                        .add(new FormVerificationDtos.UseFile(a.getId(), a.getFieldKey(), kind));
                if ("IMAGE".equals(kind)) pictures.add(a.getId());
            }
        }
        List<FormVerificationDtos.Use> out = new ArrayList<>();
        for (FormVerificationUse use : uses) {
            Map<String, List<String>> own = photos.getOrDefault(use.getId(), Map.of());
            List<FormVerificationDtos.Answer> values = new ArrayList<>();
            Map<String, Object> stored = use.getStageValues() == null ? Map.of() : use.getStageValues();
            for (Map<String, Object> field : use.getStageFields() == null ? List.<Map<String, Object>>of() : use.getStageFields()) {
                String key = String.valueOf(field.get("key"));
                String type = String.valueOf(field.get("type"));
                Object value = VerificationStage.isFileType(type) ? own.get(key) : stored.get(key);
                if (value == null) continue;
                Object severity = field.get("severity");
                values.add(new FormVerificationDtos.Answer(key, String.valueOf(field.get("label")), stageValueText(type, value),
                        severity == null || FieldValidationSeverity.OK.name().equals(severity) ? null : severity.toString()));
            }
            List<String> photoIds = own.values().stream().flatMap(Collection::stream).filter(pictures::contains).toList();
            out.add(new FormVerificationDtos.Use(use.getId(), use.getActionLabel(), use.getUsedAt(), use.getUsedByName(),
                    use.getNote(), values, photoIds, files.getOrDefault(use.getId(), List.of())));
        }
        return out;
    }

    /** One stage value as text: a time in the plant's calendar, yes/no, a count of photographs. */
    String stageValueText(String type, Object value) {
        return switch (type) {
            case VerificationStage.DATETIME -> {
                Long epoch = value instanceof Number n ? Long.valueOf(n.longValue()) : DateTimeValues.parseEpoch(value);
                yield epoch == null ? "—" : dateUtils.format(epoch);
            }
            case VerificationStage.CHECKBOX -> Boolean.TRUE.equals(value) || "true".equals(String.valueOf(value)) ? "بله" : "خیر";
            case VerificationStage.IMAGE -> (value instanceof Collection<?> c ? c.size() : 1) + " عکس";
            case VerificationStage.VIDEO -> "ویدئو ثبت شد";
            case VerificationStage.AUDIO -> "صدا ثبت شد";
            case VerificationStage.SIGNATURE -> "امضا شد";
            case VerificationStage.LOOKUP, VerificationStage.LOOKUP_MULTI -> {
                String text = LookupValues.displayOfValue(value);
                yield text == null || text.isBlank() ? "—" : text;
            }
            case VerificationStage.ASSET -> {
                String text = AssetValues.displayOf(value);
                yield text == null || text.isBlank() ? "—" : text;
            }
            case VerificationStage.NUMBER -> {
                BigDecimal number = DecimalText.parse(value);
                yield number == null ? String.valueOf(value) : number.stripTrailingZeros().toPlainString();
            }
            default -> String.valueOf(value);
        };
    }

    // ------------------------------------------------------------------ the panel's filing page

    /** What a filing's page shows about its number; null for a filing that has none. */
    public record PanelView(String number, VerificationVerdict verdict, Long validFrom, Long validUntil,
                            List<FormVerificationDtos.Use> uses, long usesTotal, long checksTotal,
                            boolean profileActive, Long closedAt, String closedByStage) {
    }

    @Transactional(readOnly = true)
    public PanelView panelView(FormSubmission filing) {
        if (filing == null || filing.getVerificationKey() == null) {
            return null;
        }
        FormDefinition form = formRepository.findById(filing.getFormDefinitionId()).orElse(null);
        boolean active = form != null && FormVerificationProfile.parse(form.getVerificationProfile()) != null;
        String closedBy = filing.getVerificationClosedByUseId() == null ? null
                : useRepository.findById(filing.getVerificationClosedByUseId())
                        .map(FormVerificationUse::getActionLabel).orElse(null);
        return new PanelView(filing.getVerificationNumber(), verdictOf(filing, System.currentTimeMillis()),
                filing.getVerificationValidFrom(), filing.getVerificationValidUntil(),
                toDtos(useRepository.findByFormSubmissionIdOrderByUsedAtDescIdDesc(filing.getId(), PageRequest.of(0, 50))),
                useRepository.countByFormSubmissionId(filing.getId()),
                checkRepository.countByFormSubmissionId(filing.getId()), active,
                filing.getVerificationClosedAt(), closedBy);
    }

    /**
     * Whether any filing of this form already carries a number. The numbering mode cannot change
     * then: an id-numbered filing could otherwise take a number someone typed earlier.
     */
    @Transactional(readOnly = true)
    public boolean formHasNumbers(Long formId) {
        return submissionRepository.existsByFormDefinitionIdAndVerificationKeyIsNotNull(formId);
    }

    // ------------------------------------------------------------------ answer text

    /** One answer as a verifier reads it. */
    String answerText(FieldDefinition field, Object value) {
        if (value == null || (value instanceof String s && s.isBlank())) {
            return "—";
        }
        if (DateTimeValues.isDateTimeField(field.getDataType())) {
            Long epoch = DateTimeValues.parseEpoch(value);
            return epoch == null ? "—" : dateUtils.format(epoch);
        }
        if ("checkbox".equals(field.getDataType())) {
            if (value instanceof Boolean b) return b ? "بله" : "خیر";
            String text = value.toString().trim();
            if ("true".equalsIgnoreCase(text)) return "بله";
            if ("false".equalsIgnoreCase(text)) return "خیر";
        }
        String text = AnswerText.of(value);
        return text == null || text.isBlank() ? "—" : text;
    }
}
