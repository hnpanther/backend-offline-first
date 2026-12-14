package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.AssetHierarchyCodes;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Everything a request may say about one need, read once at the press (V71) and keyed by the
 * catalogue's names ({@link OutboundCatalogue}). Both bodies — the standard envelope and a mapped
 * one — are built from this and nothing else, so the two cannot disagree about a fact.
 *
 * <p>Values are {@code String}, {@code Long} (an id or a time in epoch milliseconds) or absent.
 */
@Component
@RequiredArgsConstructor
public class NeedActionFacts {

    private final AssetEntryRepository assetRepository;
    private final AssetClassRepository classRepository;
    private final OperationalUnitRepository unitRepository;
    private final UserRepository userRepository;
    private final AlarmRepository alarmRepository;
    private final FormDefinitionRepository formRepository;
    private final AssetHierarchyCodes hierarchyCodes;

    /**
     * The facts of one press.
     *
     * @param values  catalogue key → value
     * @param answers question key → the validated answer (a {@code String}, or a {@code Long} for a date)
     */
    public record Facts(Map<String, Object> values, Map<String, Object> answers, Long unitId) {

        public Object get(String key) {
            if (key != null && key.startsWith("answers.")) {
                return answers.get(key.substring("answers.".length()));
            }
            return values.get(key);
        }
    }

    @Transactional(readOnly = true)
    public Facts gather(AssetMaintenanceNeed need, OutboundAction action, UUID requestId, long requestedAt,
                        User requester, Map<String, Object> answers) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("need.id", need.getId());
        v.put("need.description", need.getDescription());
        v.put("need.type.code", need.getNeedTypeCode());
        v.put("need.type.label", need.getNeedTypeLabel());
        v.put("need.priority", need.getPriority() == null ? null : need.getPriority().name());
        v.put("need.priority.label", need.getPriority() == null ? null : need.getPriority().labelFa());
        v.put("need.state", need.getState() == null ? null : need.getState().name());
        v.put("need.raisedAt", need.getRaisedAt());
        if (need.getRaisedByUserId() != null) {
            userRepository.findById(need.getRaisedByUserId())
                    .ifPresent(u -> v.put("need.raisedBy.personnelCode", u.getPersonnelCode()));
        }

        OperationalUnit unit = need.getOperationalUnitId() == null ? null
                : unitRepository.findById(need.getOperationalUnitId()).orElse(null);
        if (unit != null) {
            v.put("unit.code", unit.getCode());
            v.put("unit.name", unit.getName());
        }

        AssetEntry asset = assetRepository.findById(need.getAssetId()).orElse(null);
        v.put("asset.id", need.getAssetId());
        v.put("asset.code", asset != null ? asset.getAssetCode() : need.getAssetCode());
        v.put("asset.name", asset != null ? asset.getAssetName() : need.getAssetName());
        if (asset != null) {
            v.put("asset.nameFa", asset.getAssetNameFa());
            v.put("asset.criticality", asset.getCriticality());
            AssetClass assetClass = asset.getClassId() == null ? null : classRepository.findById(asset.getClassId()).orElse(null);
            v.put("asset.class.name", assetClass == null ? null : assetClass.getName());
        }
        AssetHierarchyCodes.Codes codes = hierarchyCodes.forAsset(need.getAssetId());
        v.put("asset.subFunction.code", codes.subFunctionCode());
        v.put("asset.subFunction.tag", codes.subFunctionTag());
        v.put("asset.mainFunction.code", codes.mainFunctionCode());
        v.put("asset.system.code", codes.systemCode());
        v.put("asset.location.code", codes.locationCode());

        if (need.getAlarmId() != null) {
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
            }
        } else if (need.getFormSubmissionId() != null) {
            v.put("source.kind", "FORM");
            v.put("source.filing.id", need.getFormSubmissionId());
            FormDefinition form = need.getFormDefinitionId() == null ? null
                    : formRepository.findById(need.getFormDefinitionId()).orElse(null);
            v.put("source.form.code", form == null ? null : form.getCode());
        }

        v.put("request.id", requestId.toString());
        v.put("request.time", requestedAt);
        v.put("action.id", action.getId());
        v.put("action.label", action.getLabel());
        if (requester != null) {
            v.put("requestedBy.username", requester.getUsername());
            v.put("requestedBy.personnelCode", requester.getPersonnelCode());
            v.put("requestedBy.fullName", requester.getFullName());
        }
        v.replaceAll((key, value) -> value instanceof String s && s.isBlank() ? null : value);
        return new Facts(Collections.unmodifiableMap(v),
                answers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(answers)),
                need.getOperationalUnitId());
    }
}
