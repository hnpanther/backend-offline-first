package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * A piece of maintenance work on one asset, raised by an accepted field-form filing (V58). The
 * asset and type are snapshots so the need reads correctly after either is renamed.
 */
@Entity
@Table(name = "asset_maintenance_needs")
@Data
public class AssetMaintenanceNeed {

    /** The system's own close: the filing was withdrawn before the work started. */
    public static final String CLOSE_SOURCE_WITHDRAWN = "SOURCE_WITHDRAWN";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "asset_id", nullable = false)
    private Long assetId;

    @Column(name = "asset_code")
    private String assetCode;

    @Column(name = "asset_name")
    private String assetName;

    @Column(name = "need_type_code", nullable = false, length = 120)
    private String needTypeCode;

    @Column(name = "need_type_label", nullable = false)
    private String needTypeLabel;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false, length = 8)
    private MaintenanceNeedPriority priority;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private MaintenanceNeedState state;

    @Column(name = "description", length = 2000)
    private String description;

    @Column(name = "operational_unit_id")
    private Long operationalUnitId;

    /** The filing that raised it (V58), or null for a need raised from an alarm (V67). */
    @Column(name = "form_submission_id")
    private Long formSubmissionId;

    @Column(name = "form_definition_id")
    private Long formDefinitionId;

    /**
     * The alarm a person raised it from (V67), or null for a filing's need. Exactly one of this
     * and {@link #formSubmissionId} is set ({@code ck_maintenance_needs_one_source}). The system
     * never withdraws a need raised from an alarm.
     */
    @Column(name = "alarm_id", updatable = false)
    private Long alarmId;

    /** Whether a person raised it from an alarm rather than a filing raising it. */
    public boolean fromAlarm() {
        return alarmId != null;
    }

    @Column(name = "raised_by_user_id")
    private Long raisedByUserId;

    @Column(name = "raised_at", nullable = false)
    private Long raisedAt;

    @Column(name = "started_at")
    private Long startedAt;

    @Column(name = "started_by_user_id")
    private Long startedByUserId;

    @Column(name = "closed_at")
    private Long closedAt;

    @Column(name = "closed_by_user_id")
    private Long closedByUserId;

    @Column(name = "close_note", length = 1000)
    private String closeNote;

    @Column(name = "close_reason", length = 20)
    private String closeReason;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
