package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.ActionReason;
import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.CorrectableFields;
import com.hnp.backendofflinefirst.domain.FormDataValidationSupport;
import com.hnp.backendofflinefirst.domain.LogSheetActionType;
import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.ReadingDecisionKind;
import com.hnp.backendofflinefirst.domain.SignatureValues;
import com.hnp.backendofflinefirst.domain.StorableAnswers;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetActionLog;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetEntryRevision;
import com.hnp.backendofflinefirst.entity.LogSheetReadingDecision;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRevisionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetVoidSubmissionRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.EntryReadingWriter.Reading;
import com.hnp.backendofflinefirst.service.alarm.AlarmQueue;
import com.hnp.backendofflinefirst.util.DateUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * «بررسی ثبت‌ها» (V87, roadmap §83): which reading of one asset stands in a finished round.
 *
 * <p>Nobody has to visit the assets: approving the round accepts every reading as it stands. A supervisor
 * comes here only for the asset whose reading is wrong, before approving. They may choose another recorded
 * reading, reject the one that stands, bring one back, or write a corrected value. The round is not
 * reopened, so it keeps its completer and its time.
 *
 * <p><b>No reading is lost and none is edited in place.</b> What stood goes to the revisions with its own
 * author and time. A rejected reading leaves the row, so every report reads the asset as not read.
 *
 * <p>Several decisions about one asset are allowed, any number of times: each starts from the reading that
 * stands then.
 */
@Service
@RequiredArgsConstructor
public class ReadingDecisionService {

    private final LogSheetRepository logSheetRepository;
    private final LogSheetEntryRepository entryRepository;
    private final LogSheetEntryRevisionRepository revisionRepository;
    private final LogSheetVoidSubmissionRepository submissionRepository;
    private final UserRepository userRepository;
    private final LogSheetSupervisorGuard supervisorGuard;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final KeptSubmissionPlanner planner;
    private final LookupAnswerService lookupAnswerService;
    private final EntryReadingWriter readingWriter;
    private final ReadingDecisionLog decisionLog;
    private final AttachmentService attachmentService;
    private final AssetStatusRequestService assetStatusRequestService;
    private final AlarmQueue alarmQueue;
    private final LogSheetActionLogger actionLogger;
    private final DateUtils dateUtils;

    /**
     * What the supervisor confirmed.
     *
     * @param sourceId      RESTORE: the earlier reading's id; TAKE: the kept submission's id
     * @param values        CORRECT: what the page posted, by field key
     * @param seenUpdatedAt the round's {@code updated_at} on the page they decided from
     */
    public record Choice(ReadingDecisionKind kind, Long sourceId, Map<String, Object> values, String reason,
                         Long seenUpdatedAt) {
    }

    /** Why no reading of this round can be decided now, or null when a supervisor of its unit may. */
    public String refusal(LogSheet sheet) {
        LogSheetStatus status = sheet.getStatus();
        if (status == LogSheetStatus.SUBMITTED) {
            return null;
        }
        if (status == LogSheetStatus.APPROVED) {
            return "Withdraw the approval of this log sheet before changing which reading stands.";
        }
        if (status == LogSheetStatus.VOIDED) {
            return "Restore this voided log sheet before changing which reading stands.";
        }
        return "Only a completed log sheet has readings to decide about.";
    }

    @Transactional
    public void decide(Long sheetId, Long entryId, Choice choice, Long actorUserId) {
        String reason = ActionReason.required(choice.reason(), LogSheetReadingDecision.MAX_REASON_LENGTH,
                "A reason is required to change which reading stands.");
        LogSheet sheet = logSheetRepository.lockById(sheetId)
                .orElseThrow(() -> new IllegalArgumentException("Log sheet not found."));
        supervisorGuard.require(actorUserId, sheet);
        String refusal = refusal(sheet);
        if (refusal != null) {
            throw new IllegalStateException(refusal);
        }
        if (!Objects.equals(choice.seenUpdatedAt(), sheet.getUpdatedAt())) {
            throw new IllegalStateException("This log sheet changed after the page was opened. Compare again.");
        }
        List<LogSheetEntry> entries = entryRepository.findByLogSheetId(sheetId);
        LogSheetEntry entry = entries.stream().filter(e -> e.getId().equals(entryId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Log sheet entry not found."));
        List<FieldDefinition> fields = fieldDefinitionsService.resolveForEntry(sheet, entry);

        long now = System.currentTimeMillis();
        String before = described(entry.getFilledByUserId(), entry.getUpdatedAt(), hasReading(entry));
        String history = switch (choice.kind()) {
            case REJECT -> reject(sheet, entries, entry, fields, reason, actorUserId, now, before);
            case RESTORE -> restore(sheet, entry, fields, choice.sourceId(), reason, actorUserId, now, before);
            case TAKE -> take(sheet, entry, fields, choice.sourceId(), reason, actorUserId, now, before);
            case CORRECT -> correct(sheet, entry, fields, choice.values(), reason, actorUserId, now, before);
        };
        entryRepository.save(entry);
        sheet.setUpdatedAt(now);
        logSheetRepository.save(sheet);

        attachmentService.exchangeKeptFiles(sheet, entries, null);
        actionLogger.record(sheetId, LogSheetActionType.READING_DECISION, ActionSource.WEB, actorUserId,
                null, null, now, null, shortened("«" + entry.getAssetName() + "»: " + history + " — " + reason));
        assetStatusRequestService.raiseFromCompletedSheet(sheet,
                entry.getFilledByUserId() != null ? entry.getFilledByUserId() : actorUserId);
        alarmQueue.request(sheetId, "REPLACED");
    }

    private String reject(LogSheet sheet, List<LogSheetEntry> entries, LogSheetEntry entry, List<FieldDefinition> fields,
                          String reason, Long actorUserId, long now, String before) {
        if (!hasReading(entry)) {
            throw new IllegalStateException("This asset has no reading to reject.");
        }
        boolean otherReading = entries.stream().anyMatch(e -> e != entry && hasReading(e));
        if (!otherReading && !FormDataValidationSupport.hasMeaningfulFormData(sheet.getSheetFormData())) {
            throw new IllegalStateException("This is the only reading of the log sheet. Void the log sheet instead.");
        }
        LogSheetEntryRevision replaced = readingWriter.put(sheet, entry, fields, Reading.none(),
                comparedBefore(sheet, now), actorUserId, now);
        decisionLog.rejected(entry, replaced, reason, actorUserId, now);
        return "ثبت " + before + " رد شد";
    }

    private String restore(LogSheet sheet, LogSheetEntry entry, List<FieldDefinition> fields, Long revisionId,
                           String reason, Long actorUserId, long now, String before) {
        LogSheetEntryRevision source = (revisionId == null ? java.util.Optional.<LogSheetEntryRevision>empty()
                : revisionRepository.findById(revisionId))
                .filter(revision -> entry.getId().equals(revision.getLogSheetEntryId()))
                .orElseThrow(() -> new IllegalArgumentException("This earlier reading was not found on this asset."));
        if (Objects.equals(source.getFormData(), entry.getFormData())
                && Objects.equals(source.getRecordedByUserId(), entry.getFilledByUserId())) {
            throw new IllegalStateException("This reading already stands.");
        }
        Reading reading = new Reading(new LinkedHashMap<>(source.getFormData()), source.firstRecordedAt(),
                source.getRecordedAt(), source.getEntrySource(), source.getRecordedByUserId());
        LogSheetEntryRevision replaced = readingWriter.put(sheet, entry, fields, reading,
                comparedBefore(sheet, now), actorUserId, now);
        decisionLog.restored(entry, replaced, source, reason, actorUserId, now);
        String restored = "ثبت " + described(source.getRecordedByUserId(), source.getRecordedAt(), true) + " بازگردانده شد";
        return replaced == null ? restored : restored + " به‌جای ثبت " + before;
    }

    private String take(LogSheet sheet, LogSheetEntry entry, List<FieldDefinition> fields, Long submissionId,
                        String reason, Long actorUserId, long now, String before) {
        LogSheetVoidSubmission submission = (submissionId == null ? java.util.Optional.<LogSheetVoidSubmission>empty()
                : submissionRepository.findById(submissionId))
                .filter(s -> Objects.equals(s.getLogSheetId(), sheet.getId()))
                .orElseThrow(() -> new IllegalArgumentException("Void submission not found."));
        KeptSubmissionPlanner.AssetChange change = planner.changeOf(sheet, submission, entry, fields);
        if (change == null || !FormDataValidationSupport.hasMeaningfulFormData(change.next())) {
            throw new IllegalStateException("This submission holds no other reading of this asset.");
        }
        if (change.problem() != null) {
            throw new IllegalArgumentException(change.problem());
        }
        Reading reading = KeptPayload.reading(submission, change.element(), change.next());
        LogSheetEntryRevision replaced = readingWriter.put(sheet, entry, fields, reading,
                comparedBefore(sheet, now), actorUserId, now);
        decisionLog.taken(entry, replaced, submission, reason, actorUserId, now);
        String taken = "ثبت " + described(reading.filledByUserId(), reading.updatedAt(), true) + " از سینک‌های ابطال‌شده معتبر شد";
        return replaced == null ? taken : taken + " به‌جای ثبت " + before;
    }

    private String correct(LogSheet sheet, LogSheetEntry entry, List<FieldDefinition> fields, Map<String, Object> typed,
                           String reason, Long actorUserId, long now, String before) {
        Map<String, Object> standing = entry.getFormData();
        Map<String, Object> next = CorrectableFields.over(standing, typed, fields);
        next = SignatureValues.stamp(lookupAnswerService.stamp(StorableAnswers.of(next, fields), standing, fields),
                standing, fields, actorUserId, now);
        if (!FormDataValidationSupport.hasMeaningfulFormData(next)) {
            throw new IllegalArgumentException("A correction needs at least one value. Reject the reading instead.");
        }
        if (Objects.equals(standing, next)) {
            throw new IllegalArgumentException("No value was changed.");
        }
        refuseInvalid(entry, standing, next, fields);
        // The reading was first taken when it was; only its last change is now.
        Long createdAt = hasReading(entry) && entry.getCreatedAt() != null ? entry.getCreatedAt() : (Long) now;
        LogSheetEntryRevision replaced = readingWriter.put(sheet, entry, fields,
                new Reading(next, createdAt, now, LogSheetEntrySource.WEB, actorUserId),
                comparedBefore(sheet, now), actorUserId, now);
        decisionLog.corrected(entry, replaced, reason, actorUserId, now);
        return replaced == null ? "مقدار توسط سرپرست ثبت شد" : "مقدار توسط سرپرست اصلاح شد، به‌جای ثبت " + before;
    }

    /**
     * The shape of every value, and a required answer that the correction itself removed. One that was
     * already missing is not this person's doing and does not block them.
     */
    private static void refuseInvalid(LogSheetEntry entry, Map<String, Object> standing, Map<String, Object> next,
                                      List<FieldDefinition> fields) {
        var issues = FormDataValidationSupport.validatePartialEntry(next, fields);
        if (issues.isEmpty() && FormDataValidationSupport.validateFilledEntry(standing, fields).isEmpty()) {
            issues = FormDataValidationSupport.validateFilledEntry(next, fields);
        }
        String problem = FormDataValidationSupport.formatIssues(entry.getAssetId(), entry.getAssetName(), null, issues);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
    }

    /** An asset's readings are ordered by the time its round was finished, so a jump is measured from there. */
    private static long comparedBefore(LogSheet sheet, long now) {
        return sheet.getCompletedAt() != null ? sheet.getCompletedAt() : now;
    }

    private static boolean hasReading(LogSheetEntry entry) {
        return FormDataValidationSupport.hasMeaningfulFormData(entry.getFormData());
    }

    private String described(Long userId, Long at, boolean exists) {
        if (!exists) {
            return "قبلی";
        }
        String name = userId == null ? null : userRepository.findById(userId).map(User::getFullName).orElse(null);
        return (name == null ? "نامشخص" : name) + " (" + dateUtils.format(at) + ")";
    }

    private static String shortened(String text) {
        return text.length() <= LogSheetActionLog.MAX_COMMENT_LENGTH ? text
                : text.substring(0, LogSheetActionLog.MAX_COMMENT_LENGTH - 1) + "…";
    }
}
