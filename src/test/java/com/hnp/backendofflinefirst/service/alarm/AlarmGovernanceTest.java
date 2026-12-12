package com.hnp.backendofflinefirst.service.alarm;

import com.hnp.backendofflinefirst.domain.AlarmRuleScope;
import com.hnp.backendofflinefirst.entity.AlarmRule;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The precedence for (asset, parameter), V18 + V65: the asset's own rule, then «own rules only»,
 * then the class-wide specific rule, then the default. Pure: no database, so every branch is
 * pinned, including the ones an integration test would need many rounds to reach.
 */
class AlarmGovernanceTest {

    private static final long PUMP_A = 1L;
    private static final long PUMP_B = 2L;
    private static final long TEMP = 10L;
    private static final long STATE = 11L;
    private static final long NOTE = 12L;

    private final AlarmRule fallback = rule(100L, AlarmRuleScope.ALL_FIELDS, null, true);
    private final AlarmRule classTemp = rule(200L, AlarmRuleScope.FIELDS, null, true, TEMP);
    private final AlarmRule ownTempOnA = rule(300L, AlarmRuleScope.ASSET_FIELDS, PUMP_A, true, TEMP);

    @Test
    void anAssetRuleBeatsTheClassRuleOnThatAssetOnly() {
        AlarmGovernance g = AlarmGovernance.of(List.of(fallback, classTemp, ownTempOnA));

        assertThat(g.ruleFor(PUMP_A, TEMP, "number")).isSameAs(ownTempOnA);
        assertThat(g.decide(PUMP_A, TEMP, "number").source()).isEqualTo(AlarmGovernance.Source.ASSET);
        assertThat(g.ruleFor(PUMP_B, TEMP, "number")).isSameAs(classTemp);
        assertThat(g.ruleFor(PUMP_A, STATE, "select")).as("a parameter the asset rule does not list")
                .isSameAs(fallback);
    }

    @Test
    void aSwitchedOffAssetRuleSilencesRatherThanHandingOn() {
        AlarmRule off = rule(301L, AlarmRuleScope.ASSET_FIELDS, PUMP_A, false, TEMP);
        AlarmGovernance g = AlarmGovernance.of(List.of(fallback, classTemp, off));

        AlarmGovernance.Decision decision = g.decide(PUMP_A, TEMP, "number");
        assertThat(decision.source()).isEqualTo(AlarmGovernance.Source.ASSET);
        assertThat(decision.silenced()).isTrue();
        assertThat(decision.rule()).isSameAs(off);
        assertThat(g.ruleFor(PUMP_A, TEMP, "number")).isNull();
        assertThat(g.ruleFor(PUMP_B, TEMP, "number")).isSameAs(classTemp);
    }

    @Test
    void ownRulesOnlySilencesTheClassAndTheDefaultButNotTheAssetsOwnRules() {
        AlarmGovernance g = AlarmGovernance.of(List.of(fallback, classTemp,
                rule(302L, AlarmRuleScope.ASSET_FIELDS, PUMP_A, true, STATE)), Set.of(PUMP_A));

        assertThat(g.ruleFor(PUMP_A, STATE, "select")).as("its own rule still applies").isNotNull();
        assertThat(g.decide(PUMP_A, TEMP, "number").source()).isEqualTo(AlarmGovernance.Source.OWN_ONLY_NONE);
        assertThat(g.ruleFor(PUMP_A, TEMP, "number")).as("the class rule does not reach it").isNull();
        assertThat(g.ruleFor(PUMP_B, TEMP, "number")).as("another asset is unaffected").isSameAs(classTemp);
        assertThat(g.ruleFor(PUMP_B, STATE, "select")).isSameAs(fallback);
    }

    @Test
    void aSwitchedOffClassRuleStillSilencesAndTheDefaultCoversOnlyAlarmableTypes() {
        AlarmRule classOff = rule(201L, AlarmRuleScope.FIELDS, null, false, TEMP);
        AlarmGovernance g = AlarmGovernance.of(List.of(fallback, classOff));

        assertThat(g.decide(PUMP_A, TEMP, "number").silenced()).isTrue();
        assertThat(g.ruleFor(PUMP_A, TEMP, "number")).isNull();
        assertThat(g.decide(PUMP_A, NOTE, "text").source()).isEqualTo(AlarmGovernance.Source.NONE);
        assertThat(g.ruleFor(PUMP_A, STATE, "multiselect")).isSameAs(fallback);
    }

    @Test
    void anInactiveDefaultCoversNothingAndAnUnknownParameterIsNeverGoverned() {
        AlarmGovernance g = AlarmGovernance.of(List.of(rule(101L, AlarmRuleScope.ALL_FIELDS, null, false)));

        assertThat(g.ruleFor(PUMP_A, TEMP, "number")).isNull();
        assertThat(g.isEmpty()).isTrue();
        assertThat(AlarmGovernance.of(List.of(fallback)).decide(PUMP_A, null, "number").source())
                .as("a parameter without a definition has no alarm identity")
                .isEqualTo(AlarmGovernance.Source.NONE);
    }

    @Test
    void onlyAnAssetRuleIsEnoughToMakeTheGovernanceNonEmpty() {
        assertThat(AlarmGovernance.of(List.of(ownTempOnA)).isEmpty()).isFalse();
        assertThat(AlarmGovernance.of(List.of()).isEmpty()).isTrue();
    }

    private static AlarmRule rule(long id, AlarmRuleScope scope, Long assetId, boolean active, Long... fields) {
        AlarmRule rule = new AlarmRule();
        rule.setId(id);
        rule.setScope(scope);
        rule.setAssetId(assetId);
        rule.setActive(active);
        rule.setName("rule " + id);
        rule.setFieldDefinitionIds(new LinkedHashSet<>(List.of(fields)));
        return rule;
    }
}
