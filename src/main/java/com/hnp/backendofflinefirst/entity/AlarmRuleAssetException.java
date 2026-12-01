package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * A shorter or longer run for one asset of a parameter the rule already governs (V42).
 *
 * <p>The rule still says what the person should do. This row only replaces
 * {@code consecutive_readings}, and optionally {@code clear_after_readings}, for one
 * asset and one parameter. A null clear-after means the rule's own number.
 * A plain row, not an association on {@link AlarmRule}: no entity here declares a JPA
 * association.
 */
@Entity
@Table(name = "alarm_rule_asset_exceptions")
@Data
public class AlarmRuleAssetException {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "alarm_rule_id", nullable = false)
    private Long alarmRuleId;

    @Column(name = "asset_id", nullable = false)
    private Long assetId;

    @Column(name = "field_definition_id", nullable = false)
    private Long fieldDefinitionId;

    @Column(name = "consecutive_readings", nullable = false)
    private int consecutiveReadings;

    /** Null means the rule's own clear-after. */
    @Column(name = "clear_after_readings")
    private Integer clearAfterReadings;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
