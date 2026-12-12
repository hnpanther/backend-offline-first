package com.hnp.backendofflinefirst.service.alarm;

import com.hnp.backendofflinefirst.domain.AlarmRuleScope;
import com.hnp.backendofflinefirst.entity.AlarmRule;
import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which rule governs (asset, parameter) — the one place the precedence is written (V18, V65).
 * The evaluation asks {@link #ruleFor}; the panel's per-asset page asks {@link #decide} to say why.
 *
 * <ol>
 *   <li>The asset's own {@code ASSET_FIELDS} rule listing the parameter — active or not.</li>
 *   <li>Nothing, when the asset follows only its own rules.</li>
 *   <li>The {@code FIELDS} rule listing the parameter — active or not.</li>
 *   <li>The {@code ALL_FIELDS} default, when it is active and the parameter carries a severity.</li>
 * </ol>
 *
 * A listing rule that is switched off <b>silences</b> its parameters rather than handing them on:
 * that is how one noisy parameter is exempted, on one asset or on every asset of a class.
 *
 * @param assetRuleByPair {@code "asset:field"} → the asset rule listing that pair
 * @param ownRulesOnly    the assets, among those asked about, that follow only their own rules
 */
record AlarmGovernance(Map<Long, AlarmRule> specificByField, AlarmRule defaultRule,
                       Map<String, AlarmRule> assetRuleByPair, Set<Long> ownRulesOnly) {

    /** Where a parameter's answer came from — the page's «قاعده حاکم» column. */
    enum Source {
        /** The asset's own rule lists it. */
        ASSET,
        /** The asset follows only its own rules, and none lists it: nothing is raised. */
        OWN_ONLY_NONE,
        /** A class-wide specific rule lists it. */
        CLASS,
        /** The default rule covers it. */
        DEFAULT,
        /** No rule covers it (no active default, or a type that carries no severity). */
        NONE
    }

    /**
     * @param rule     the rule that decides, or null for {@code OWN_ONLY_NONE} / {@code NONE}
     * @param silenced the deciding rule lists the parameter but is switched off, so nothing is raised
     */
    record Decision(Source source, AlarmRule rule, boolean silenced) {

        /** The rule an evaluation raises under: the deciding rule when it is active, else none. */
        AlarmRule activeRule() {
            return rule != null && !silenced ? rule : null;
        }
    }

    static AlarmGovernance of(List<AlarmRule> rules) {
        return of(rules, Set.of());
    }

    static AlarmGovernance of(List<AlarmRule> rules, Set<Long> ownRulesOnly) {
        Map<Long, AlarmRule> specific = new HashMap<>();
        Map<String, AlarmRule> byPair = new HashMap<>();
        AlarmRule fallback = null;
        for (AlarmRule rule : rules) {
            if (rule.getScope() == AlarmRuleScope.ALL_FIELDS) {
                if (rule.isActive()) {
                    fallback = rule;
                }
            } else if (rule.getScope() == AlarmRuleScope.ASSET_FIELDS) {
                for (Long fieldId : rule.getFieldDefinitionIds()) {
                    byPair.put(pair(rule.getAssetId(), fieldId), rule);
                }
            } else {
                for (Long fieldId : rule.getFieldDefinitionIds()) {
                    specific.put(fieldId, rule);
                }
            }
        }
        return new AlarmGovernance(specific, fallback, byPair, ownRulesOnly == null ? Set.of() : ownRulesOnly);
    }

    static String pair(Long assetId, Long fieldDefinitionId) {
        return assetId + ":" + fieldDefinitionId;
    }

    /** The full answer for (asset, parameter), with where it came from. */
    Decision decide(Long assetId, Long definitionId, String dataType) {
        if (definitionId == null) {
            return new Decision(Source.NONE, null, false);
        }
        AlarmRule own = assetId == null ? null : assetRuleByPair.get(pair(assetId, definitionId));
        if (own != null) {
            return new Decision(Source.ASSET, own, !own.isActive());
        }
        if (assetId != null && ownRulesOnly.contains(assetId)) {
            return new Decision(Source.OWN_ONLY_NONE, null, false);
        }
        AlarmRule specific = specificByField.get(definitionId);
        if (specific != null) {
            return new Decision(Source.CLASS, specific, !specific.isActive());
        }
        if (defaultRule != null && dataType != null && AlarmRuleService.ALARMABLE_TYPES.contains(dataType)) {
            return new Decision(Source.DEFAULT, defaultRule, false);
        }
        return new Decision(Source.NONE, null, false);
    }

    /** The active rule governing this parameter on this asset, or null when none does. */
    AlarmRule ruleFor(Long assetId, FieldDefinition definition) {
        return definition == null ? null : ruleFor(assetId, definition.getId(), definition.getDataType());
    }

    /** As {@link #ruleFor(Long, FieldDefinition)} for a form sample, which is not a round definition. */
    AlarmRule ruleFor(Long assetId, Long definitionId, String dataType) {
        return decide(assetId, definitionId, dataType).activeRule();
    }

    boolean isEmpty() {
        return specificByField.isEmpty() && defaultRule == null && assetRuleByPair.isEmpty();
    }
}
