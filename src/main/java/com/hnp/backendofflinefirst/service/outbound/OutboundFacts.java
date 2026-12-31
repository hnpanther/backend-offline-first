package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Everything a request may say about one record, read once at the press (V71) and keyed by the
 * catalogue's names ({@link OutboundCatalogue}). Both bodies — the standard envelope and a mapped
 * one — are built from this and nothing else, so the two cannot disagree about a fact.
 *
 * <p>What only one kind of record has is added by its {@link ActionSubject}; what several share — a
 * unit, an asset and its place, a person's code — is read here.
 *
 * <p>Values are {@code String}, {@code Long} (an id or a time in epoch milliseconds) or absent.
 */
@Component
@RequiredArgsConstructor
public class OutboundFacts {

    private final AssetEntryRepository assetRepository;
    private final AssetClassRepository classRepository;
    private final OperationalUnitRepository unitRepository;
    private final UserRepository userRepository;
    private final AssetHierarchyCodes hierarchyCodes;
    private final NamedParameterJdbcTemplate jdbc;

    /**
     * The facts of one press.
     *
     * @param values     catalogue key → value
     * @param answers    question key → the validated answer: a {@code String}, a {@code Long} for a date,
     *                   a {@code BigDecimal} for a number, a {@code ChoiceAnswer} for a choice
     * @param sentFields the ticked keys of the record's own answers, for the standard envelope
     */
    public record Facts(ActionSubject subject, Map<String, Object> values, Map<String, Object> answers, Long unitId,
                        RecordFields fields, List<String> sentFields) {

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
            if (OutboundCatalogue.isField(key)) {
                String field = OutboundCatalogue.fieldKey(key);
                return key.endsWith(OutboundCatalogue.FIELD_TEXT) ? fields.text(field) : fields.value(field);
            }
            return values.get(key);
        }
    }

    @Transactional(readOnly = true)
    public Facts gather(ActionSubject subject, ActionRecord record, OutboundAction action, UUID requestId,
                        UUID previousRequestId, long requestedAt, User requester, Map<String, Object> answers) {
        Map<String, Object> v = new LinkedHashMap<>();
        subject.facts(record, v, this);
        unit(record.unitId(), v);
        v.put("request.id", requestId.toString());
        v.put("request.previousId", previousRequestId == null ? null : previousRequestId.toString());
        v.put("request.time", requestedAt);
        v.put("action.id", action.getId());
        v.put("action.label", action.getLabel());
        if (requester != null) {
            v.put("requestedBy.username", requester.getUsername());
            v.put("requestedBy.personnelCode", requester.getPersonnelCode());
            v.put("requestedBy.fullName", requester.getFullName());
        }
        v.replaceAll((key, value) -> value instanceof String s && s.isBlank() ? null : value);
        return new Facts(subject, Collections.unmodifiableMap(v),
                answers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(answers)),
                record.unitId(), record.fields(), OutboundActionDefinition.parseSentFields(action.getSentFields()));
    }

    /** A person's personnel code under {@code key}; nothing for nobody. */
    void personnelCode(Long userId, String key, Map<String, Object> v) {
        if (userId != null) {
            userRepository.findById(userId).ifPresent(u -> v.put(key, u.getPersonnelCode()));
        }
    }

    private void unit(Long unitId, Map<String, Object> v) {
        OperationalUnit unit = unitId == null ? null : unitRepository.findById(unitId).orElse(null);
        if (unit == null) {
            return;
        }
        v.put("unit.code", unit.getCode());
        v.put("unit.name", unit.getName());
        if (unit.getParentId() != null) {
            unitRepository.findById(unit.getParentId()).ifPresent(parent -> {
                v.put("unit.parent.code", parent.getCode());
                v.put("unit.parent.name", parent.getName());
            });
        }
    }

    /** The asset and its place; the code and name the record kept stand in for an asset that is gone. */
    void asset(Long assetId, String keptCode, String keptName, Map<String, Object> v) {
        AssetEntry asset = assetId == null ? null : assetRepository.findById(assetId).orElse(null);
        v.put("asset.id", assetId);
        v.put("asset.code", asset != null ? asset.getAssetCode() : keptCode);
        v.put("asset.name", asset != null ? asset.getAssetName() : keptName);
        if (assetId == null) {
            return;
        }
        if (asset != null) {
            v.put("asset.nameFa", asset.getAssetNameFa());
            v.put("asset.description", asset.getDescription());
            v.put("asset.criticality", asset.getCriticality());
            AssetClass assetClass = asset.getClassId() == null ? null : classRepository.findById(asset.getClassId()).orElse(null);
            v.put("asset.class.name", assetClass == null ? null : assetClass.getName());
            // The condition a person or the plant's alarms gave it; no row is a healthy asset.
            List<String> condition = jdbc.queryForList("SELECT effective_state FROM asset_conditions WHERE asset_id = :id",
                    new MapSqlParameterSource("id", assetId), String.class);
            v.put("asset.condition", condition.isEmpty() ? "NORMAL" : condition.getFirst());
        }
        AssetHierarchyCodes.Codes codes = hierarchyCodes.forAsset(assetId);
        v.put("asset.subFunction.code", codes.subFunctionCode());
        v.put("asset.subFunction.tag", codes.subFunctionTag());
        v.put("asset.mainFunction.code", codes.mainFunctionCode());
        v.put("asset.system.code", codes.systemCode());
        v.put("asset.location.code", codes.locationCode());
        if (asset != null && asset.getSubFunctionId() != null) {
            placeNames(asset.getSubFunctionId(), v);
        }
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
