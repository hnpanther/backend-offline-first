package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.FormDataValidationSupport;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.service.LogSheetActionLogger;
import com.hnp.backendofflinefirst.service.LogSheetFieldDefinitionsService;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.hnp.backendofflinefirst.service.outbound.OutboundBodies.put;

/** A button on one asset of a round (V89); the record is the round's entry for that asset. */
@Component
@RequiredArgsConstructor
class LogSheetAssetSubject implements ActionSubject {

    private final RoundRecords rounds;
    private final LogSheetEntryRepository entryRepository;
    private final LogSheetFieldDefinitionsService fieldService;
    private final AssetClassFamilies classFamilies;
    private final LogSheetActionLogger actionLogger;

    private record Reading(LogSheet sheet, LogSheetEntry entry) {}

    @Override
    public OutboundSubjectType type() {
        return OutboundSubjectType.LOG_SHEET_ASSET;
    }

    @Override
    public String idFact() {
        return "reading.id";
    }

    @Override
    public ActionRecord view(Long entryId) {
        LogSheetEntry entry = entry(entryId);
        return record(rounds.visible(entry.getLogSheetId()), entry);
    }

    @Override
    public ActionRecord lock(Long entryId) {
        LogSheet sheet = rounds.lockVisible(entryRepository.findLogSheetIdOf(entryId)
                .orElseThrow(() -> new IllegalArgumentException("این تجهیز در لاگ شیت پیدا نشد.")));
        return record(sheet, entry(entryId));
    }

    private LogSheetEntry entry(Long entryId) {
        return entryRepository.findById(entryId)
                .orElseThrow(() -> new IllegalArgumentException("این تجهیز در لاگ شیت پیدا نشد."));
    }

    private ActionRecord record(LogSheet sheet, LogSheetEntry entry) {
        String closed = RoundRecords.closedReason(sheet);
        if (closed == null && !answered(entry)) {
            closed = "برای این تجهیز در این لاگ شیت چیزی ثبت نشده است.";
        }
        return new ActionRecord(type(), entry.getId(), null, sheet.getOperationalUnitId(), closed, entry.getUpdatedAt(),
                new RecordFields(fieldService.resolveForEntry(sheet, entry), entry.getFormData()), new Reading(sheet, entry));
    }

    private static boolean answered(LogSheetEntry entry) {
        return entry.getFormData() != null
                && entry.getFormData().values().stream().anyMatch(FormDataValidationSupport::isAnswered);
    }

    @Override
    public boolean matches(ActionRecord record, Filters filters) {
        Reading reading = (Reading) record.source();
        String severity = reading.entry().getMaxSeverity();
        boolean severe = filters.minSeverity() == null || "DANGER".equals(severity)
                || ("WARNING".equals(severity) && "WARNING".equals(filters.minSeverity()));
        return severe && RoundRecords.matches(reading.sheet(), filters)
                && classFamilies.allows(filters.classIds(), reading.entry().getClassId())
                && filters.allowsAnswers(record.fields().answers());
    }

    @Override
    public String contentDigest(ActionRecord record) {
        return entryRepository.contentDigest(record.id());
    }

    @Override
    public void facts(ActionRecord record, Map<String, Object> v, OutboundFacts shared) {
        Reading reading = (Reading) record.source();
        rounds.facts(reading.sheet(), v, shared);
        LogSheetEntry entry = reading.entry();
        v.put("reading.id", entry.getId());
        v.put("reading.severity", entry.getMaxSeverity());
        shared.personnelCode(entry.getFilledByUserId(), "reading.filledBy.personnelCode", v);
        shared.asset(entry.getAssetId(), null, entry.getAssetName(), v);
    }

    @Override
    public void envelope(ObjectNode data, OutboundFacts.Facts facts, OutboundBodies shared) {
        RoundRecords.envelope(data, facts, shared);
        shared.asset(data, facts);
        ObjectNode reading = data.putObject("reading");
        put(reading, "id", facts.get("reading.id"));
        put(reading, "severity", facts.get("reading.severity"));
        put(reading, "filledByPersonnelCode", facts.get("reading.filledBy.personnelCode"));
        shared.fields(data, facts);
    }

    @Override
    public void stamp(OutboundRequest row, ActionRecord record) {
        row.setLogSheetEntryId(record.id());
        row.setLogSheetId(((Reading) record.source()).sheet().getId());
    }

    /** Written on the round, naming the asset: an entry has no history of its own but its values'. */
    @Override
    public void history(OutboundRequest row, OutboundEvent event, String note, Long actorUserId) {
        String asset = entryRepository.findById(row.getLogSheetEntryId()).map(LogSheetEntry::getAssetName).orElse("");
        LogSheetSubject.record(actionLogger, row, event, "«" + asset + "» — " + note, actorUserId);
    }

    @Override
    public List<ActionRecord> recent(OutboundAction action) {
        List<ActionRecord> out = new ArrayList<>();
        for (LogSheet sheet : rounds.recent(LogSheetStatus::isCompleted)) {
            for (LogSheetEntry entry : entryRepository.findByLogSheetId(sheet.getId())) {
                if (answered(entry)) {
                    out.add(record(sheet, entry));
                }
                if (out.size() == 30) {
                    return out;
                }
            }
        }
        return out;
    }
}
