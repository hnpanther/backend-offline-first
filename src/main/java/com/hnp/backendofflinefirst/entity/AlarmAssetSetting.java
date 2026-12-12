package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Whether one asset follows only its own alarm rules (V65, {@code alarm_asset_settings}).
 *
 * <p>No row is the default: the class and default rules govern every parameter the asset's own
 * rules do not list. {@code ownRulesOnly} means those other parameters raise nothing on this asset.
 * Audited like a rule: it decides what raises an alarm.
 */
@Entity
@Table(name = "alarm_asset_settings")
@Data
@NoArgsConstructor
public class AlarmAssetSetting {

    @Id
    @Column(name = "asset_id")
    private Long assetId;

    @Column(name = "own_rules_only", nullable = false)
    private boolean ownRulesOnly;

    @Column(name = "updated_by_user_id")
    private Long updatedByUserId;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
