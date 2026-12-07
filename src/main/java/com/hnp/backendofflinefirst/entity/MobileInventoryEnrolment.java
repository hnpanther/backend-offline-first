package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * The interval during which one physical tablet was bound to one enrolment credential.
 * Closing the interval does not revoke the credential and does not wipe the tablet.
 */
@Entity
@Table(name = "mobile_inventory_enrolments")
@Data
public class MobileInventoryEnrolment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "inventory_id", nullable = false)
    private long inventoryId;

    @Column(name = "device_id", nullable = false)
    private long deviceId;

    @Column(name = "linked_at", nullable = false)
    private long linkedAt;

    @Column(name = "unlinked_at")
    private Long unlinkedAt;

    @Column(name = "linked_by_user_id", nullable = false)
    private long linkedByUserId;

    @Column(name = "unlinked_by_user_id")
    private Long unlinkedByUserId;
}
