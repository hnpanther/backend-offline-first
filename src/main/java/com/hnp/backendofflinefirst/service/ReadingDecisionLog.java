package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.ReadingDecisionKind;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetEntryRevision;
import com.hnp.backendofflinefirst.entity.LogSheetReadingDecision;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import com.hnp.backendofflinefirst.repository.LogSheetReadingDecisionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Writes down which reading of an asset gave way to which, by whose decision and why (V87). */
@Component
@RequiredArgsConstructor
class ReadingDecisionLog {

    private final LogSheetReadingDecisionRepository repository;

    void rejected(LogSheetEntry entry, LogSheetEntryRevision replaced, String reason, Long actorUserId, long now) {
        write(ReadingDecisionKind.REJECT, entry, replaced, null, null, reason, actorUserId, now);
    }

    void corrected(LogSheetEntry entry, LogSheetEntryRevision replaced, String reason, Long actorUserId, long now) {
        write(ReadingDecisionKind.CORRECT, entry, replaced, null, null, reason, actorUserId, now);
    }

    void restored(LogSheetEntry entry, LogSheetEntryRevision replaced, LogSheetEntryRevision source,
                  String reason, Long actorUserId, long now) {
        write(ReadingDecisionKind.RESTORE, entry, replaced, source.getId(), null, reason, actorUserId, now);
    }

    void taken(LogSheetEntry entry, LogSheetEntryRevision replaced, LogSheetVoidSubmission source,
               String reason, Long actorUserId, long now) {
        write(ReadingDecisionKind.TAKE, entry, replaced, null, source.getId(), reason, actorUserId, now);
    }

    private void write(ReadingDecisionKind kind, LogSheetEntry entry, LogSheetEntryRevision replaced, Long revisionId,
                       Long submissionId, String reason, Long actorUserId, long now) {
        LogSheetReadingDecision decision = new LogSheetReadingDecision();
        decision.setLogSheetId(entry.getLogSheetId());
        decision.setLogSheetEntryId(entry.getId());
        decision.setKind(kind);
        decision.setRemovedRevisionId(replaced == null ? null : replaced.getId());
        decision.setSourceRevisionId(revisionId);
        decision.setSourceSubmissionId(submissionId);
        decision.setReason(reason);
        decision.setDecidedByUserId(actorUserId);
        decision.setDecidedAt(now);
        repository.save(decision);
    }
}
