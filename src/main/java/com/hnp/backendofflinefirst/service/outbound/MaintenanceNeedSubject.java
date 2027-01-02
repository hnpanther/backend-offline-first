package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedEventType;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.MaintenanceNeedService;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.hnp.backendofflinefirst.service.outbound.OutboundBodies.iso;
import static com.hnp.backendofflinefirst.service.outbound.OutboundBodies.put;

/** A button on a maintenance need (V71). Its envelope is {@code need.action.requested.v1}, unchanged since. */
@Component
@RequiredArgsConstructor
class MaintenanceNeedSubject implements ActionSubject {

    private final MaintenanceNeedService needService;
    private final AssetMaintenanceNeedRepository needRepository;
    private final UserRepository userRepository;
    private final AlarmRepository alarmRepository;
    private final FormDefinitionRepository formRepository;
    private final FormSubmissionRepository submissionRepository;

    @Override
    public OutboundSubjectType type() {
        return OutboundSubjectType.MAINTENANCE_NEED;
    }

    @Override
    public String idFact() {
        return "need.id";
    }

    @Override
    public ActionRecord view(Long needId) {
        AssetMaintenanceNeed need = needService.requireVisible(needId);
        return record(need, needService.isOwned(need));
    }

    @Override
    public ActionRecord lock(Long needId) {
        return record(needService.requireVisibleForUpdate(needId), true);
    }

    /** @param owned whether the reader's unit does the work; the unit that only reported it sends nothing out */
    private static ActionRecord record(AssetMaintenanceNeed need, boolean owned) {
        boolean live = need.getState() != null && need.getState().isLive();
        // A need has no content of its own that changes after a request: nothing to warn about.
        return new ActionRecord(OutboundSubjectType.MAINTENANCE_NEED, need.getId(), null, need.getOperationalUnitId(),
                !owned ? MaintenanceNeedService.NOT_OWNER
                        : live ? null : "این نیاز نگهداری بسته شده است؛ درخواستی برای آن فرستاده نمی‌شود.",
                null, RecordFields.NONE, need);
    }

    @Override
    public boolean matches(ActionRecord record, Filters filters) {
        AssetMaintenanceNeed need = (AssetMaintenanceNeed) record.source();
        return (filters.needTypes().isEmpty() || filters.needTypes().contains(need.getNeedTypeCode()))
                && (filters.allowsUnit(need.getOperationalUnitId()) || need.owners().stream().anyMatch(filters::allowsUnit))
                && (filters.priorities().isEmpty()
                        || (need.getPriority() != null && filters.priorities().contains(need.getPriority().name())))
                && (filters.states().isEmpty() || filters.states().contains(need.getState().name()));
    }

    @Override
    public void facts(ActionRecord record, Map<String, Object> v, OutboundFacts shared) {
        AssetMaintenanceNeed need = (AssetMaintenanceNeed) record.source();
        v.put("need.id", need.getId());
        v.put("need.description", need.getDescription());
        v.put("need.type.code", need.getNeedTypeCode());
        v.put("need.type.label", need.getNeedTypeLabel());
        v.put("need.priority", need.getPriority() == null ? null : need.getPriority().name());
        v.put("need.priority.label", need.getPriority() == null ? null : need.getPriority().labelFa());
        v.put("need.state", need.getState() == null ? null : need.getState().name());
        v.put("need.state.label", need.getState() == null ? null : need.getState().labelFa());
        v.put("need.raisedAt", need.getRaisedAt());
        v.put("need.startedAt", need.getStartedAt());
        if (need.getRaisedByUserId() != null) {
            userRepository.findById(need.getRaisedByUserId()).ifPresent(u -> {
                v.put("need.raisedBy.personnelCode", u.getPersonnelCode());
                v.put("need.raisedBy.username", u.getUsername());
            });
        }
        shared.asset(need.getAssetId(), need.getAssetCode(), need.getAssetName(), v);
        if (need.getAlarmId() != null) {
            alarm(need, v);
        } else if (need.getFormSubmissionId() != null) {
            form(need, v, shared);
        }
    }

    private void alarm(AssetMaintenanceNeed need, Map<String, Object> v) {
        v.put("source.kind", "ALARM");
        v.put("source.alarm.id", need.getAlarmId());
        Alarm alarm = alarmRepository.findById(need.getAlarmId()).orElse(null);
        if (alarm != null) {
            v.put("source.parameter.key", alarm.getFieldKey());
            v.put("source.parameter.label", alarm.getFieldLabel());
            v.put("source.value", alarm.getLastValue());
            v.put("source.unit", alarm.getFieldUnit());
            v.put("source.severity", alarm.getSeverity() == null ? null : alarm.getSeverity().name());
            v.put("source.expectedAction", alarm.getExpectedAction());
            v.put("source.value.time", alarm.getLastReadingAt());
            v.put("source.alarm.raisedAt", alarm.getConditionMetAt());
            v.put("source.alarm.priority", alarm.getPriority() == null ? null : alarm.getPriority().name());
            v.put("source.alarm.occurrences", (long) alarm.getOccurrenceCount());
            v.put("source.logSheet.id", alarm.getLogSheetId());
        }
    }

    private void form(AssetMaintenanceNeed need, Map<String, Object> v, OutboundFacts shared) {
        v.put("source.kind", "FORM");
        v.put("source.filing.id", need.getFormSubmissionId());
        FormDefinition form = need.getFormDefinitionId() == null ? null
                : formRepository.findById(need.getFormDefinitionId()).orElse(null);
        v.put("source.form.code", form == null ? null : form.getCode());
        v.put("source.form.title", form == null ? null : form.getTitle());
        submissionRepository.findById(need.getFormSubmissionId()).ifPresent(filing -> {
            v.put("source.filing.number", filing.getVerificationNumber());
            v.put("source.filing.submittedAt", filing.getSubmittedAt());
            shared.personnelCode(filing.getReportedByUserId(), "source.filing.reportedBy.personnelCode", v);
        });
    }

    @Override
    public void envelope(ObjectNode data, OutboundFacts.Facts facts, OutboundBodies shared) {
        ObjectNode need = data.putObject("need");
        put(need, "id", facts.get("need.id"));
        ObjectNode type = need.putObject("type");
        put(type, "code", facts.get("need.type.code"));
        put(type, "label", facts.get("need.type.label"));
        put(need, "priority", facts.get("need.priority"));
        put(need, "state", facts.get("need.state"));
        put(need, "description", facts.get("need.description"));
        put(need, "raisedAt", iso((Long) facts.get("need.raisedAt")));
        put(need, "raisedByPersonnelCode", facts.get("need.raisedBy.personnelCode"));
        shared.unit(need, facts);

        shared.asset(data, facts);

        ObjectNode source = data.putObject("source");
        put(source, "kind", facts.get("source.kind"));
        if ("ALARM".equals(facts.get("source.kind"))) {
            put(source, "alarmId", facts.get("source.alarm.id"));
            ObjectNode parameter = source.putObject("parameter");
            put(parameter, "key", facts.get("source.parameter.key"));
            put(parameter, "label", facts.get("source.parameter.label"));
            put(source, "value", facts.get("source.value"));
            put(source, "unit", facts.get("source.unit"));
            put(source, "severity", facts.get("source.severity"));
            put(source, "expectedAction", facts.get("source.expectedAction"));
        } else {
            put(source, "formCode", facts.get("source.form.code"));
            put(source, "filingId", facts.get("source.filing.id"));
        }
    }

    @Override
    public void stamp(OutboundRequest row, ActionRecord record) {
        row.setNeedId(record.id());
    }

    @Override
    public void history(OutboundRequest row, OutboundEvent event, String note, Long actorUserId) {
        needRepository.findById(row.getNeedId()).ifPresent(need -> needService.recordEvent(need,
                MaintenanceNeedEventType.valueOf("ACTION_" + event.name()), note, actorUserId));
    }

    @Override
    public List<ActionRecord> recent(OutboundAction action) {
        return needRepository.findTop50ByOrderByIdDesc().stream().filter(needService::isOwned)
                .map(need -> record(need, true)).toList();
    }
}
