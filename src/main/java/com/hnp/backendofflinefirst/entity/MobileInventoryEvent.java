package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.TabletInventoryEventType;
import com.hnp.backendofflinefirst.domain.TabletLifecycle;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/** Append-only. Unit names are copied at the time of the change so a later rename does not rewrite it. */
@Entity
@Table(name = "mobile_inventory_events")
@Data
public class MobileInventoryEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "inventory_id", nullable = false)
    private long inventoryId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 32)
    private TabletInventoryEventType eventType;

    @Column(name = "occurred_at", nullable = false)
    private long occurredAt;

    @Column(name = "actor_user_id", nullable = false)
    private long actorUserId;

    @Column(name = "enrolment_id")
    private Long enrolmentId;

    @Column(name = "unit_before_id")
    private Long unitBeforeId;

    @Column(name = "unit_before_name")
    private String unitBeforeName;

    @Column(name = "unit_after_id")
    private Long unitAfterId;

    @Column(name = "unit_after_name")
    private String unitAfterName;

    @Column(name = "custodian_before_id")
    private Long custodianBeforeId;

    @Column(name = "custodian_after_id")
    private Long custodianAfterId;

    @Column(name = "device_id")
    private Long deviceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "lifecycle_before", length = 16)
    private TabletLifecycle lifecycleBefore;

    @Enumerated(EnumType.STRING)
    @Column(name = "lifecycle_after", length = 16)
    private TabletLifecycle lifecycleAfter;
}
