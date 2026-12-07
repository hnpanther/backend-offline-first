package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.MaintenanceNeedEventType;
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

/** Append-only timeline of a maintenance need (V58). {@code actorUserId} is null for the system. */
@Entity
@Table(name = "asset_maintenance_need_events")
@Data
public class AssetMaintenanceNeedEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "need_id", nullable = false)
    private Long needId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 20)
    private MaintenanceNeedEventType eventType;

    @Enumerated(EnumType.STRING)
    @Column(name = "state_before", length = 16)
    private MaintenanceNeedState stateBefore;

    @Enumerated(EnumType.STRING)
    @Column(name = "state_after", nullable = false, length = 16)
    private MaintenanceNeedState stateAfter;

    @Column(name = "note", length = 1000)
    private String note;

    @Column(name = "actor_user_id")
    private Long actorUserId;

    @Column(name = "occurred_at", nullable = false)
    private Long occurredAt;
}
