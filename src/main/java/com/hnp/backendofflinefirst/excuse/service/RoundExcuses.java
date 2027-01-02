package com.hnp.backendofflinefirst.excuse.service;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.LogSheetActionType;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseKind;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseSource;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseState;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseText;
import com.hnp.backendofflinefirst.excuse.entity.LogSheetExcuse;
import com.hnp.backendofflinefirst.excuse.repository.ExcuseRounds;
import com.hnp.backendofflinefirst.excuse.repository.LogSheetExcuseRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.service.LogSheetActionLogger;
import com.hnp.backendofflinefirst.service.LogSheetSupervisorGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;

/**
 * The excuse of one round through its life (V79): asked for, decided, taken back, or overtaken by
 * what happened to the round. An excuse never changes the round's status or its readings.
 *
 * <p>Every write holds the round's row lock, so a decision and a completion cannot pass each other.
 */
@Service
@RequiredArgsConstructor
public class RoundExcuses {

    private final LogSheetExcuseRepository excuses;
    private final ExcuseRounds rounds;
    private final LogSheetRepository logSheets;
    private final LogSheetSupervisorGuard supervisorGuard;
    private final LogSheetActionLogger actionLogger;

    /** Who says it, from where, and when. */
    public record Speaker(Long userId, ExcuseSource source, Long deviceAt, String clientActionId) {

        public static Speaker web(Long userId) {
            return new Speaker(userId, ExcuseSource.WEB, null, null);
        }
    }

    public Optional<LogSheetExcuse> current(Long sheetId) {
        return excuses.findFirstByLogSheetIdAndStateNot(sheetId, ExcuseState.WITHDRAWN);
    }

    // ------------------------------------------------------------------ what happens to the round

    /**
     * The round was completed. Whatever was said about it not being done no longer holds; when the
     * operator finished it with work left, that is what waits for the supervisor now. Joins the
     * completion's transaction, so a round is never finished with its reason lost.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void completed(Long sheetId, ExcuseText unfinished, Speaker speaker) {
        overtaken(sheetId, speaker.userId(), "لاگ‌شیت تکمیل شد");
        if (unfinished != null) {
            ask(sheetId, ExcuseKind.UNFINISHED, unfinished, speaker);
        }
    }

    /** The round was opened again, extended or called off: an excuse for what it was before is over. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void overtaken(Long sheetId, Long actorUserId, String because) {
        current(sheetId).ifPresent(excuse -> takeBack(excuse, actorUserId, "عذر پس گرفته شد: " + because));
    }

    // ------------------------------------------------------------------ asking

    /**
     * «نتوانستم انجام دهم» by the person who holds the round.
     *
     * @return false when an approved excuse already covers the round or this very delivery was
     *         stored already, so there is nothing to ask
     */
    @Transactional
    public boolean notDone(Long sheetId, ExcuseText text, Speaker speaker) {
        LogSheet sheet = lock(sheetId);
        // Asked again under the lock: a tablet that stopped waiting for an answer sends the same
        // delivery while the first is still being stored.
        if (speaker.clientActionId() != null && current(sheetId)
                .filter(e -> speaker.clientActionId().equals(e.getClientActionId())).isPresent()) {
            return false;
        }
        requireUndone(sheet);
        if (speaker.userId() == null || !Objects.equals(speaker.userId(), sheet.getAssigneeUserId())) {
            throw new IllegalStateException("This log sheet is no longer assigned to you.");
        }
        return askNotDone(sheetId, text, speaker);
    }

    /** The same said with a submission that arrived too late and was only kept for review. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void notDoneWithKeptWork(Long sheetId, ExcuseText text, Speaker speaker) {
        LogSheet sheet = lock(sheetId);
        if (sheet.getStatus() == LogSheetStatus.EXPIRED && Objects.equals(speaker.userId(), sheet.getAssigneeUserId())
                && current(sheet.getId()).map(e -> e.getState() == ExcuseState.REQUESTED).orElse(true)) {
            askNotDone(sheet.getId(), text, speaker);
        }
    }

    private boolean askNotDone(Long sheetId, ExcuseText text, Speaker speaker) {
        LogSheetExcuse standing = current(sheetId).orElse(null);
        if (standing != null) {
            switch (standing.getState()) {
                case APPROVED -> {
                    return false;
                }
                case REJECTED -> throw new IllegalStateException("The supervisor has already rejected the excuse of this log sheet.");
                default -> withdraw(standing);
            }
        }
        ask(sheetId, ExcuseKind.NOT_DONE, text, speaker);
        return true;
    }

    /** A supervisor who knows why records it and decides it in one step. */
    @Transactional
    public void recordDecided(Long sheetId, ExcuseText text, Long actorUserId) {
        LogSheet sheet = lock(sheetId);
        supervisorGuard.require(actorUserId, sheet);
        boolean finished = sheet.getStatus() != null && sheet.getStatus().isCompleted();
        if (!finished) {
            requireUndone(sheet);
        }
        if (current(sheetId).isPresent()) {
            throw new IllegalStateException("This log sheet already has an excuse. Decide that one.");
        }
        LogSheetExcuse excuse = ask(sheetId, finished ? ExcuseKind.UNFINISHED : ExcuseKind.NOT_DONE, text, Speaker.web(actorUserId));
        settle(excuse, ExcuseState.APPROVED, null, actorUserId);
    }

    // ------------------------------------------------------------------ deciding

    /** Approves or rejects; a decision may be changed later, and each one stays in the round's history. */
    @Transactional
    public void decide(Long excuseId, boolean approve, String comment, Long actorUserId) {
        LogSheetExcuse excuse = lockExcuse(excuseId, actorUserId);
        String reason = ExcuseText.clean(comment);
        if (!approve && reason == null) {
            throw new IllegalArgumentException("Write why the excuse is rejected.");
        }
        ExcuseState target = approve ? ExcuseState.APPROVED : ExcuseState.REJECTED;
        if (excuse.getState() == target) {
            throw new IllegalStateException("This excuse was already decided this way.");
        }
        settle(excuse, target, reason, actorUserId);
    }

    /** Takes an excuse back as if it had never been given; the round counts as it did before. */
    @Transactional
    public void withdraw(Long excuseId, String comment, Long actorUserId) {
        LogSheetExcuse excuse = lockExcuse(excuseId, actorUserId);
        String reason = ExcuseText.clean(comment);
        excuse.setWithdrawnByUserId(actorUserId);
        takeBack(excuse, actorUserId, reason == null ? "عذر پس گرفته شد" : "عذر پس گرفته شد: " + reason);
    }

    // ------------------------------------------------------------------ steps

    private LogSheetExcuse ask(Long sheetId, ExcuseKind kind, ExcuseText text, Speaker speaker) {
        ExcuseRounds.Progress progress = rounds.progress(sheetId);
        long now = System.currentTimeMillis();
        LogSheetExcuse excuse = new LogSheetExcuse();
        excuse.setLogSheetId(sheetId);
        excuse.setKind(kind);
        excuse.setState(ExcuseState.REQUESTED);
        excuse.setReason(text.reason());
        excuse.setComment(text.comment());
        excuse.setSource(speaker.source());
        excuse.setRequestedByUserId(speaker.userId());
        excuse.setRequestedAt(now);
        excuse.setDeviceAt(speaker.deviceAt());
        excuse.setAssetsTotal(progress.total());
        excuse.setAssetsRead(progress.read());
        excuse.setLastReadingAt(progress.lastReadingAt());
        excuse.setClientActionId(speaker.clientActionId());
        excuse.setUpdatedAt(now);
        excuses.saveAndFlush(excuse);
        rounds.mark(sheetId, kind, ExcuseState.REQUESTED);
        actionLogger.record(sheetId, LogSheetActionType.EXCUSE_REQUEST,
                speaker.source() == ExcuseSource.MOBILE ? ActionSource.MOBILE : ActionSource.WEB,
                speaker.userId(), null, null, speaker.deviceAt() == null ? now : Math.min(speaker.deviceAt(), now), null,
                line(kind.label() + ": " + text.line()));
        return excuse;
    }

    private void settle(LogSheetExcuse excuse, ExcuseState state, String comment, Long actorUserId) {
        long now = System.currentTimeMillis();
        excuse.setState(state);
        excuse.setDecidedByUserId(actorUserId);
        excuse.setDecidedAt(now);
        excuse.setDecisionComment(comment);
        excuse.setUpdatedAt(now);
        excuses.saveAndFlush(excuse);
        rounds.mark(excuse.getLogSheetId(), excuse.getKind(), state);
        actionLogger.record(excuse.getLogSheetId(),
                state == ExcuseState.APPROVED ? LogSheetActionType.EXCUSE_APPROVE : LogSheetActionType.EXCUSE_REJECT,
                ActionSource.WEB, actorUserId, null, excuse.getRequestedByUserId(), now, null, comment);
    }

    private void takeBack(LogSheetExcuse excuse, Long actorUserId, String because) {
        withdraw(excuse);
        actionLogger.record(excuse.getLogSheetId(), LogSheetActionType.EXCUSE_WITHDRAW, ActionSource.SERVER, actorUserId,
                null, excuse.getRequestedByUserId(), System.currentTimeMillis(), null, line(because));
    }

    private void withdraw(LogSheetExcuse excuse) {
        excuse.setState(ExcuseState.WITHDRAWN);
        excuse.setUpdatedAt(System.currentTimeMillis());
        // Flushed: the next one of the same round is refused by ux_excuses_current until this is stored.
        excuses.saveAndFlush(excuse);
        rounds.mark(excuse.getLogSheetId(), excuse.getKind(), ExcuseState.WITHDRAWN);
    }

    private LogSheetExcuse lockExcuse(Long excuseId, Long actorUserId) {
        // Only the round's id first: the excuse itself is read under the round's lock.
        LogSheet sheet = lock(excuses.findLogSheetId(excuseId)
                .orElseThrow(() -> new IllegalArgumentException("Excuse not found.")));
        supervisorGuard.require(actorUserId, sheet);
        return current(sheet.getId()).filter(e -> e.getId().equals(excuseId))
                .orElseThrow(() -> new IllegalStateException("This excuse was taken back. Open the log sheet again."));
    }

    /** Whether {@code sheetId} still names the round the tablet spoke of ({@link LogSheet#isRound}). */
    public boolean isRound(Long sheetId, String roundKey) {
        return roundKey == null || logSheets.findById(sheetId).map(sheet -> sheet.isRound(roundKey)).orElse(true);
    }

    private LogSheet lock(Long sheetId) {
        return logSheets.lockById(sheetId).orElseThrow(() -> new IllegalArgumentException("Log sheet not found."));
    }

    private static void requireUndone(LogSheet sheet) {
        LogSheetStatus status = sheet.getStatus();
        if (status != null && status.isCompleted()) {
            throw new IllegalStateException("This log sheet is already completed.");
        }
        if (status == LogSheetStatus.CANCELLED || status == LogSheetStatus.VOIDED) {
            throw new IllegalStateException("A cancelled or voided log sheet needs no excuse.");
        }
    }

    private static String line(String text) {
        return ExcuseText.clean(text);
    }
}
