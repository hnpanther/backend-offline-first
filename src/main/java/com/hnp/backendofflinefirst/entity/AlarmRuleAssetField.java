package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One parameter of one asset listed by an {@code ASSET_FIELDS} {@link AlarmRule} (V65,
 * {@code alarm_rule_asset_fields}). A plain row like {@link AlarmRuleField}, for the same reason:
 * no entity here declares a JPA association.
 *
 * <p>{@code assetId} repeats the rule's asset so the database can hold a pair to one asset rule
 * ({@code uq_alarm_rule_asset_fields_asset_field}); the composite foreign key to
 * {@code alarm_rules (id, asset_id)} refuses a row whose asset is not its rule's.
 */
@Entity
@Table(name = "alarm_rule_asset_fields")
@IdClass(AlarmRuleFieldId.class)
@Data
@NoArgsConstructor
public class AlarmRuleAssetField {

    @Id
    @Column(name = "alarm_rule_id")
    private Long alarmRuleId;

    @Id
    @Column(name = "field_definition_id")
    private Long fieldDefinitionId;

    @Column(name = "asset_id", nullable = false)
    private Long assetId;

    public AlarmRuleAssetField(Long alarmRuleId, Long assetId, Long fieldDefinitionId) {
        this.alarmRuleId = alarmRuleId;
        this.assetId = assetId;
        this.fieldDefinitionId = fieldDefinitionId;
    }
}
