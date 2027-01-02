package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.NeedUnitRole;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.BatchSize;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /** The first owner in {@link #units}, for what names one unit: a request's envelope, its supervisors. */
    @Setter(AccessLevel.NONE)
    @Column(name = "operational_unit_id")
    private Long operationalUnitId;

    /** Every unit that reaches this need, and as what (V92). Access is judged by this, never by the column above. */
    @Setter(AccessLevel.NONE)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    @ElementCollection(fetch = jakarta.persistence.FetchType.EAGER)
    @CollectionTable(name = "maintenance_need_units", joinColumns = @JoinColumn(name = "need_id"))
    @MapKeyColumn(name = "unit_id")
    @Column(name = "role", nullable = false, length = 8)
    @Enumerated(EnumType.STRING)
    @BatchSize(size = 200)
    private Map<Long, NeedUnitRole> units = new LinkedHashMap<>();

    /** @param reporter the unit that reported it, or null; an owner is not listed twice */
    public void assignUnits(Collection<Long> owners, Long reporter) {
        Map<Long, NeedUnitRole> wanted = new LinkedHashMap<>();
        owners.forEach(unit -> wanted.put(unit, NeedUnitRole.OWNER));
        if (reporter != null) {
            wanted.putIfAbsent(reporter, NeedUnitRole.REPORTER);
        }
        units.keySet().retainAll(wanted.keySet());
        units.putAll(wanted);
        operationalUnitId = owners.stream().findFirst().orElse(null);
    }

    /** @param unitIds the reader's units; null for a plant-wide reader */
    public boolean isSeenBy(Collection<Long> unitIds) {
        return unitIds == null || units.keySet().stream().anyMatch(unitIds::contains);
    }

    public boolean isOwnedBy(Collection<Long> unitIds) {
        return unitIds == null || owners().stream().anyMatch(unitIds::contains);
    }

    public List<Long> owners() {
        return unitsAs(NeedUnitRole.OWNER);
    }

    /** The unit that reported it to another one; null when its own unit does the work. */
    public Long reporterUnitId() {
        return unitsAs(NeedUnitRole.REPORTER).stream().findFirst().orElse(null);
    }

    private List<Long> unitsAs(NeedUnitRole role) {
        return units.entrySet().stream().filter(unit -> unit.getValue() == role).map(Map.Entry::getKey).sorted().toList();
    }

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

    /** Whether whoever closed it was told that the reporter reads the note (V92); false for a note from before. */
    @Column(name = "close_note_shared", nullable = false)
    private boolean closeNoteShared;

    @Column(name = "close_reason", length = 20)
    private String closeReason;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
