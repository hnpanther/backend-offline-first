package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.LogSheetActionType;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.service.LogSheetActionLogger;
import com.hnp.backendofflinefirst.service.LogSheetFieldService;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/** A button on a whole round (V89). The answers it can ask about and send are the round's own questions. */
@Component
@RequiredArgsConstructor
class LogSheetSubject implements ActionSubject {

    private final RoundRecords rounds;
    private final LogSheetFieldService fieldService;
    private final LogSheetEntryRepository entryRepository;
    private final LogSheetActionLogger actionLogger;

    @Override
    public OutboundSubjectType type() {
        return OutboundSubjectType.LOG_SHEET;
    }

    @Override
    public String idFact() {
        return "round.id";
    }

    @Override
    public ActionRecord view(Long id) {
        return record(rounds.visible(id));
    }

    @Override
    public ActionRecord lock(Long id) {
        return record(rounds.lockVisible(id));
    }

    private ActionRecord record(LogSheet sheet) {
        Long lastReading = entryRepository.findLastChange(sheet.getId());
        Long answers = sheet.getSheetFormUpdatedAt();
        Long changedAt = Stream.of(lastReading, answers).filter(Objects::nonNull).max(Long::compare).orElse(null);
        return new ActionRecord(type(), sheet.getId(), null, sheet.getOperationalUnitId(), RoundRecords.closedReason(sheet),
                changedAt, new RecordFields(fieldService.resolveForSheet(sheet), sheet.getSheetFormData()), sheet);
    }

    @Override
    public boolean matches(ActionRecord record, Filters filters) {
        return RoundRecords.matches((LogSheet) record.source(), filters) && filters.allowsAnswers(record.fields().answers());
    }

    @Override
    public String contentDigest(ActionRecord record) {
        return entryRepository.contentDigestOfRound(record.id());
    }

    @Override
    public void facts(ActionRecord record, Map<String, Object> v, OutboundFacts shared) {
        rounds.facts((LogSheet) record.source(), v, shared);
    }

    @Override
    public void envelope(ObjectNode data, OutboundFacts.Facts facts, OutboundBodies shared) {
        RoundRecords.envelope(data, facts, shared);
        shared.fields(data, facts);
    }

    @Override
    public void stamp(OutboundRequest row, ActionRecord record) {
        row.setLogSheetId(record.id());
    }

    @Override
    public void history(OutboundRequest row, OutboundEvent event, String note, Long actorUserId) {
        record(actionLogger, row, event, note, actorUserId);
    }

    /** One line on the round's history; an asset's request is written there too. */
    static void record(LogSheetActionLogger logger, OutboundRequest row, OutboundEvent event, String note, Long actorUserId) {
        String comment = event.labelFa() + ": " + note;
        logger.record(row.getLogSheetId(), LogSheetActionType.EXTERNAL_REQUEST, FormSubmissionSubject.historySource(row, event),
                actorUserId, null, null, null, null, comment.length() > 1000 ? comment.substring(0, 1000) : comment);
    }

    @Override
    public List<ActionRecord> recent(OutboundAction action) {
        return rounds.recent(LogSheetStatus::isCompleted).stream().map(this::record).toList();
    }
}
