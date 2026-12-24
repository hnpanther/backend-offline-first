package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.EntrySeverityEvaluator;
import com.hnp.backendofflinefirst.domain.LogSheetActionType;
import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetActionLog;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetVoidSubmissionRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.KeptSubmissionPlanner.AssetChange;
import com.hnp.backendofflinefirst.service.KeptSubmissionPlanner.Plan;
import com.hnp.backendofflinefirst.service.alarm.AlarmQueue;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.excuse.service.RoundExcuses;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * «پذیرش به‌عنوان ثبت اصلی» (V79): a supervisor makes a submission the server had refused the main
 * one of its round, and says why.
 *
 * <p><b>Nothing is deleted.</b> Every reading it replaces becomes a previous value of its asset, and
 * the submission that stood is kept whole beside the refused ones ({@code DISPLACED}), so accepting
 * that copy puts the round back. What cannot be taken back is what already left: a webhook sent, a
 * decision another person took on the old reading.
 *
 * <p><b>The time of the submission does not matter</b>, only that the supervisor decided: one
 * finished before the standing submission may replace it. The readings keep their own operator and
 * their own time.
 *
 * <p>A round somebody holds is refused, because their tablet would go on filling a round that is
 * finished; the supervisor releases it first. An approved round is refused until the approval is
 * withdrawn: a signature stands over the readings it was given for.
 */
@Service
@RequiredArgsConstructor
public class LogSheetVoidAcceptanceService {

    private final LogSheetRepository logSheetRepository;
    private final LogSheetEntryRepository entryRepository;
    private final LogSheetVoidSubmissionRepository submissionRepository;
    private final UserRepository userRepository;
    private final LogSheetSupervisorGuard supervisorGuard;
    private final KeptSubmissionPlanner planner;
    private final RoundAnswerWriter roundAnswerWriter;
    private final LogSheetEntryRevisionService revisionService;
    private final RateOfChangeApplier rateOfChangeApplier;
    private final AttachmentService attachmentService;
    private final AssetStatusRequestService assetStatusRequestService;
    private final AlarmQueue alarmQueue;
    private final LogSheetActionLogger actionLogger;
    private final DateUtils dateUtils;
    private final RoundExcuses roundExcuses;

    /**
     * What the supervisor confirmed.
     *
     * @param assetIds      the assets whose readings are taken from the submission
     * @param roundAnswers  whether the round's own answers are taken from it
     * @param seenUpdatedAt the round's {@code updated_at} on the page they decided from
     */
    public record Decision(Set<Long> assetIds, boolean roundAnswers, String reason, Long seenUpdatedAt) {
    }

    /** Why this submission cannot be accepted now, or null when a supervisor of the unit may. */
    public String refusal(LogSheet sheet, LogSheetVoidSubmission submission) {
        if (submission.getAcceptedAt() != null) {
            return "This submission was already accepted.";
        }
        LogSheetStatus status = sheet.getStatus();
        if (status == LogSheetStatus.APPROVED) {
            return "Withdraw the approval of this log sheet before accepting another submission.";
        }
        if (status == LogSheetStatus.ASSIGNED || status == LogSheetStatus.IN_PROGRESS) {
            return "This log sheet is being filled. Release it before accepting another submission.";
        }
        return null;
    }

    @Transactional
    public void accept(Long sheetId, Long submissionId, Decision decision, Long actorUserId) {
        String reason = requireReason(decision.reason());
        LogSheet sheet = logSheetRepository.lockById(sheetId)
                .orElseThrow(() -> new IllegalArgumentException("Log sheet not found."));
        supervisorGuard.require(actorUserId, sheet);
        LogSheetVoidSubmission submission = submissionRepository.findById(submissionId)
                .filter(s -> Objects.equals(s.getLogSheetId(), sheetId))
                .orElseThrow(() -> new IllegalArgumentException("Void submission not found."));
        String refusal = refusal(sheet, submission);
        if (refusal != null) {
            throw new IllegalStateException(refusal);
        }
        if (!Objects.equals(decision.seenUpdatedAt(), sheet.getUpdatedAt())) {
            throw new IllegalStateException("This log sheet changed after the page was opened. Compare again.");
        }

        List<LogSheetEntry> entries = entryRepository.findByLogSheetId(sheetId);
        Plan plan = planner.plan(sheet, entries, submission);
        List<AssetChange> chosen = plan.assets().stream()
                .filter(change -> decision.assetIds().contains(change.entry().getAssetId())).toList();
        boolean roundAnswers = decision.roundAnswers() && plan.round() != null;
        if (chosen.isEmpty() && !roundAnswers && (!plan.isEmpty() || sheet.getStatus() == LogSheetStatus.SUBMITTED)) {
            throw new IllegalArgumentException("Choose at least one asset or the round's answers to accept.");
        }
        refuseInvalid(chosen, roundAnswers ? plan.round().problem() : null);

        long now = System.currentTimeMillis();
        boolean hadSubmission = sheet.getStatus() == LogSheetStatus.SUBMITTED || sheet.getStatus() == LogSheetStatus.VOIDED;
        boolean whole = chosen.size() == plan.assets().size() && roundAnswers == (plan.round() != null);
        LogSheetVoidSubmission displaced = hadSubmission ? keepStanding(sheet, entries, now) : null;
        Long previousCompleter = sheet.getCompletedByUserId();
        String history = describe(submission, displaced, chosen.size(), plan.assets().size(), whole, reason);

        chosen.forEach(change -> applyReading(sheet, submission, change, actorUserId, now));
        entryRepository.saveAll(chosen.stream().map(AssetChange::entry).toList());
        if (roundAnswers) {
            applyRoundAnswers(sheet, submission, actorUserId, now);
        }
        // Part of a submission does not make its author the round's completer: the round stays the
        // work of whoever finished it, with some readings of somebody else, each under their name.
        if (whole || !hadSubmission) {
            takeCompletion(sheet, submission);
            roundExcuses.overtaken(sheetId, actorUserId, "ثبت دیگری ثبت اصلی شد");
        }
        sheet.setStatus(LogSheetStatus.SUBMITTED);
        sheet.setExpiredAt(null);
        sheet.setCancelledAt(null);
        sheet.setDraftSavedAt(null);
        sheet.setDraftSavedByUserId(null);
        sheet.setDraftSource(null);
        sheet.setUpdatedAt(now);
        logSheetRepository.save(sheet);

        submission.setAcceptedAt(now);
        submission.setAcceptedByUserId(actorUserId);
        submission.setAcceptReason(reason);
        submissionRepository.save(submission);

        attachmentService.exchangeKeptFiles(sheet, entries, displaced);
        actionLogger.record(sheetId, LogSheetActionType.ACCEPT_SUBMISSION, ActionSource.WEB, actorUserId,
                previousCompleter, submission.getSubmittedByUserId(), now, null, history);
        assetStatusRequestService.raiseFromCompletedSheet(sheet, submission.getSubmittedByUserId());
        alarmQueue.request(sheetId, "REPLACED");
    }

    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("A reason is required to accept a submission.");
        }
        if (trimmed.length() > LogSheetActionLog.MAX_COMMENT_LENGTH) {
            throw new IllegalArgumentException("Action comment is too long.");
        }
        return trimmed;
    }

    /** A value the round's own schema refuses cannot be stored; the supervisor may leave that asset out. */
    private static void refuseInvalid(List<AssetChange> chosen, String roundProblem) {
        List<String> problems = new ArrayList<>(chosen.stream().map(AssetChange::problem).filter(Objects::nonNull).toList());
        if (roundProblem != null) {
            problems.add(roundProblem);
        }
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join(" | ", problems));
        }
    }

    /** The submission that stands now, kept whole before anything of it changes. */
    private LogSheetVoidSubmission keepStanding(LogSheet sheet, List<LogSheetEntry> entries, long now) {
        LogSheetVoidSubmission copy = new LogSheetVoidSubmission();
        copy.setOrigin(LogSheetVoidSubmission.Origin.DISPLACED);
        copy.setReason(LogSheetVoidSubmission.DISPLACED_REASON);
        copy.setLogSheetId(sheet.getId());
        copy.setSubmittedByUserId(sheet.getCompletedByUserId());
        copy.setCompletedAt(sheet.getCompletedAt());
        copy.setCompletedAtReported(sheet.getCompletedAtReported());
        copy.setClientClockOffsetMs(sheet.getClientClockOffsetMs());
        copy.setSyncedAt(sheet.getSyncedAt() != null ? sheet.getSyncedAt() : now);
        copy.setPayload(KeptPayload.ofRound(entries));
        copy.setSheetFormData(sheet.getSheetFormData() == null ? null : new java.util.LinkedHashMap<>(sheet.getSheetFormData()));
        copy.setDisplacedRound(new LogSheetVoidSubmission.DisplacedRound(sheet.getOperatorName(), sheet.getSubmittedAt(),
                sheet.getSheetFormFilledByUserId(), sheet.getSheetFormUpdatedAt(), sheet.getSheetFormSource()));
        return submissionRepository.saveAndFlush(copy);
    }

    private void applyReading(LogSheet sheet, LogSheetVoidSubmission submission, AssetChange change,
                              Long actorUserId, long now) {
        LogSheetEntry entry = change.entry();
        Map<String, Object> element = change.element();
        revisionService.recordSupersededValue(entry, sheet, actorUserId, ActionSource.WEB, now);
        entry.setFormData(change.next());
        EntrySeverityEvaluator.apply(entry, change.fields());

        Long createdAt = KeptPayload.longOf(element.get(KeptPayload.CREATED_AT));
        Long updatedAt = KeptPayload.longOf(element.get(KeptPayload.UPDATED_AT));
        if (submission.isDisplaced()) {
            entry.setFilledByUserId(KeptPayload.longOf(element.get(KeptPayload.FILLED_BY)));
            Object source = element.get(KeptPayload.ENTRY_SOURCE);
            entry.setEntrySource(source == null ? null : LogSheetEntrySource.valueOf(String.valueOf(source)));
        } else {
            Long finished = submission.getCompletedAt() != null ? submission.getCompletedAt() : submission.getSyncedAt();
            updatedAt = updatedAt != null ? updatedAt : finished;
            createdAt = createdAt != null ? createdAt : updatedAt;
            entry.setFilledByUserId(submission.getSubmittedByUserId());
            entry.setEntrySource(LogSheetEntrySource.reported((String) element.get(KeptPayload.ENTRY_SOURCE),
                    (Boolean) element.get(KeptPayload.MANUAL_ENTRY)));
        }
        entry.setCreatedAt(createdAt);
        entry.setUpdatedAt(updatedAt);
        rateOfChangeApplier.apply(entry, change.fields(), updatedAt != null ? updatedAt : now);
    }

    private void applyRoundAnswers(LogSheet sheet, LogSheetVoidSubmission submission, Long actorUserId, long now) {
        RoundAnswerWriter.Author author = KeptPayload.roundAuthor(submission);
        if (submission.isDisplaced()) {
            roundAnswerWriter.restore(sheet, submission.getSheetFormData(), author, actorUserId, ActionSource.WEB, now);
        } else {
            roundAnswerWriter.apply(sheet, submission.getSheetFormData(), author, actorUserId, ActionSource.WEB, now);
        }
    }

    /** The round becomes the work of the person who sent the accepted submission, at their time. */
    private void takeCompletion(LogSheet sheet, LogSheetVoidSubmission submission) {
        LogSheetVoidSubmission.DisplacedRound round = submission.getDisplacedRound();
        Long completedAt = submission.getCompletedAt() != null ? submission.getCompletedAt() : submission.getSyncedAt();
        sheet.setCompletedByUserId(submission.getSubmittedByUserId());
        sheet.setCompletedAt(completedAt);
        sheet.setCompletedAtReported(submission.getCompletedAtReported());
        sheet.setClientClockOffsetMs(submission.getClientClockOffsetMs());
        sheet.setSubmittedAt(round != null && round.submittedAt() != null ? round.submittedAt() : completedAt);
        sheet.setSyncedAt(submission.getSyncedAt());
        sheet.setOperatorName(round != null ? round.operatorName() : nameOf(submission.getSubmittedByUserId()));
    }

    /** The line of the round's history: whose submission replaced whose, how much of it, and why. */
    private String describe(LogSheetVoidSubmission accepted, LogSheetVoidSubmission displaced,
                            int chosen, int differing, boolean whole, String reason) {
        StringBuilder text = new StringBuilder("ثبت ").append(who(accepted)).append(" پذیرفته شد");
        if (!whole) {
            text.append(" (بخشی: ").append(chosen).append(" از ").append(differing).append(" دارایی متفاوت)");
        }
        if (displaced != null) {
            text.append("؛ ثبت ").append(who(displaced)).append(" در سینک‌های ابطال‌شده ماند");
        }
        text.append(" — ").append(reason);
        return text.length() <= LogSheetActionLog.MAX_COMMENT_LENGTH ? text.toString()
                : text.substring(0, LogSheetActionLog.MAX_COMMENT_LENGTH - 1) + "…";
    }

    private String who(LogSheetVoidSubmission submission) {
        String name = nameOf(submission.getSubmittedByUserId());
        return (name == null ? "نامشخص" : name) + " (" + dateUtils.format(submission.getCompletedAt()) + ")";
    }

    private String nameOf(Long userId) {
        return userId == null ? null : userRepository.findById(userId).map(User::getFullName).orElse(null);
    }
}
