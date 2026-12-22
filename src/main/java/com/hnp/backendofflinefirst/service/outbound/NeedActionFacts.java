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
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.AssetHierarchyCodes;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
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
    private final FormSubmissionRepository submissionRepository;
    private final NamedParameterJdbcTemplate jdbc;

    /**
     * The facts of one press.
     *
     * @param values  catalogue key → value
     * @param answers question key → the validated answer: a {@code String}, a {@code Long} for a date,
     *                a {@code BigDecimal} for a number, a {@code ChoiceAnswer} for a choice
     */
    public record Facts(Map<String, Object> values, Map<String, Object> answers, Long unitId) {

        public Object get(String key) {
            if (key != null && key.startsWith("answers.")) {
                // answers.<key> is what is sent; answers.<key>.label the text a choice shows.
                boolean label = key.endsWith(OutboundCatalogue.ANSWER_LABEL);
                Object answer = answers.get(OutboundCatalogue.answerKey(key));
                if (answer instanceof OutboundActionDefinition.ChoiceAnswer choice) {
                    return label ? choice.label() : choice.value();
                }
                return label ? null : answer;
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
        v.put("need.state.label", need.getState() == null ? null : need.getState().labelFa());
        v.put("need.raisedAt", need.getRaisedAt());
        v.put("need.startedAt", need.getStartedAt());
        if (need.getRaisedByUserId() != null) {
            userRepository.findById(need.getRaisedByUserId()).ifPresent(u -> {
                v.put("need.raisedBy.personnelCode", u.getPersonnelCode());
                v.put("need.raisedBy.username", u.getUsername());
            });
        }

        OperationalUnit unit = need.getOperationalUnitId() == null ? null
                : unitRepository.findById(need.getOperationalUnitId()).orElse(null);
        if (unit != null) {
            v.put("unit.code", unit.getCode());
            v.put("unit.name", unit.getName());
            if (unit.getParentId() != null) {
                unitRepository.findById(unit.getParentId()).ifPresent(parent -> {
                    v.put("unit.parent.code", parent.getCode());
                    v.put("unit.parent.name", parent.getName());
                });
            }
        }

        AssetEntry asset = assetRepository.findById(need.getAssetId()).orElse(null);
        v.put("asset.id", need.getAssetId());
        v.put("asset.code", asset != null ? asset.getAssetCode() : need.getAssetCode());
        v.put("asset.name", asset != null ? asset.getAssetName() : need.getAssetName());
        if (asset != null) {
            v.put("asset.nameFa", asset.getAssetNameFa());
            v.put("asset.description", asset.getDescription());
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
        if (asset != null && asset.getSubFunctionId() != null) {
            placeNames(asset.getSubFunctionId(), v);
        }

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
                v.put("source.value.time", alarm.getLastReadingAt());
                v.put("source.alarm.raisedAt", alarm.getConditionMetAt());
                v.put("source.alarm.priority", alarm.getPriority() == null ? null : alarm.getPriority().name());
                v.put("source.alarm.occurrences", (long) alarm.getOccurrenceCount());
                v.put("source.logSheet.id", alarm.getLogSheetId());
            }
        } else if (need.getFormSubmissionId() != null) {
            v.put("source.kind", "FORM");
            v.put("source.filing.id", need.getFormSubmissionId());
            FormDefinition form = need.getFormDefinitionId() == null ? null
                    : formRepository.findById(need.getFormDefinitionId()).orElse(null);
            v.put("source.form.code", form == null ? null : form.getCode());
            v.put("source.form.title", form == null ? null : form.getTitle());
            submissionRepository.findById(need.getFormSubmissionId()).ifPresent(filing -> {
                v.put("source.filing.number", filing.getVerificationNumber());
                v.put("source.filing.submittedAt", filing.getSubmittedAt());
                if (filing.getReportedByUserId() != null) {
                    userRepository.findById(filing.getReportedByUserId())
                            .ifPresent(u -> v.put("source.filing.reportedBy.personnelCode", u.getPersonnelCode()));
                }
            });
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

    /** The names beside the codes of the asset's place — a mapped body only; the envelope sends codes. */
    private void placeNames(Long subFunctionId, Map<String, Object> v) {
        jdbc.query("""
                SELECT sf.name AS sf_name, sf.name_fa AS sf_name_fa, mf.name AS mf_name, mf.name_fa AS mf_name_fa,
                       ps.name AS system_name, ps.name_fa AS system_name_fa, l.name AS location_name, l.name_fa AS location_name_fa
                FROM sub_functions sf
                LEFT JOIN main_functions mf ON mf.id = sf.main_function_id
                LEFT JOIN plant_systems ps ON ps.id = sf.system_id
                LEFT JOIN locations l ON l.id = sf.location_id
                WHERE sf.id = :id
                """, new MapSqlParameterSource("id", subFunctionId), rs -> {
            v.put("asset.subFunction.name", rs.getString("sf_name"));
            v.put("asset.subFunction.nameFa", rs.getString("sf_name_fa"));
            v.put("asset.mainFunction.name", rs.getString("mf_name"));
            v.put("asset.mainFunction.nameFa", rs.getString("mf_name_fa"));
            v.put("asset.system.name", rs.getString("system_name"));
            v.put("asset.system.nameFa", rs.getString("system_name_fa"));
            v.put("asset.location.name", rs.getString("location_name"));
            v.put("asset.location.nameFa", rs.getString("location_name_fa"));
        });
    }
}
