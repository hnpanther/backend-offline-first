package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.TabletChannel;
import com.hnp.backendofflinefirst.domain.TabletClass;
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

/**
 * One physical tablet or phone. It is not an enrolment: {@code devices} is the key a handheld
 * proved it holds, and this row is the item an administrator handed to a unit.
 */
@Entity
@Table(name = "mobile_inventory_items")
@Data
public class MobileInventoryItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tag", nullable = false, length = 64)
    private String tag;

    @Column(name = "display_name", length = 120)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(name = "device_class", nullable = false, length = 16)
    private TabletClass deviceClass;

    @Column(name = "manufacturer", length = 80)
    private String manufacturer;

    @Column(name = "model", length = 80)
    private String model;

    @Column(name = "serial_number", length = 80)
    private String serialNumber;

    @Column(name = "has_sim", nullable = false)
    private boolean hasSim;

    @Column(name = "sim_serial", length = 22)
    private String simSerial;

    @Column(name = "imei_1", length = 15)
    private String imei1;

    @Column(name = "imei_2", length = 15)
    private String imei2;

    @Enumerated(EnumType.STRING)
    @Column(name = "installation_channel", length = 8)
    private TabletChannel installationChannel;

    @Column(name = "installed_version", length = 64)
    private String installedVersion;

    @Column(name = "operational_unit_id")
    private Long operationalUnitId;

    @Column(name = "custodian_user_id")
    private Long custodianUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "lifecycle", nullable = false, length = 16)
    private TabletLifecycle lifecycle;

    @Column(name = "notes", length = 500)
    private String notes;

    @Column(name = "row_version", nullable = false)
    private int rowVersion;

    @Column(name = "created_at", nullable = false)
    private long createdAt;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;

    @Column(name = "created_by_user_id", nullable = false)
    private long createdByUserId;
}
