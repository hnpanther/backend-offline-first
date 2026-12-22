package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.DeviceDataPurgeKind;
import jakarta.persistence.*;
import lombok.Data;

/**
 * One piece of undelivered work a tablet removed under the data-age ceiling (V77), in the tablet's
 * own words. Insert-only, and never a reading: what is gone is gone, and this says what it was.
 */
@Entity
@Table(name = "device_data_purges")
@Data
public class DeviceDataPurge {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    /** Minted on the tablet; makes a report sent twice one row. */
    @Column(name = "client_id", nullable = false, unique = true, length = 64)
    private String clientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 16)
    private DeviceDataPurgeKind kind;

    @Column(name = "log_sheet_id")
    private Long logSheetId;

    @Column(name = "form_submission_id")
    private Long formSubmissionId;

    @Column(name = "title")
    private String title;

    @Column(name = "file_count", nullable = false)
    private int fileCount;

    /** Whose work it was, by the tablet; the name is looked up when the report arrives. */
    @Column(name = "owner_user_id")
    private Long ownerUserId;

    @Column(name = "owner_username")
    private String ownerUsername;

    /** When the work was last touched, by the tablet's clock corrected to the server's. */
    @Column(name = "last_activity_at")
    private Long lastActivityAt;

    @Column(name = "purged_at", nullable = false)
    private long purgedAt;

    /** Server time. */
    @Column(name = "received_at", nullable = false)
    private long receivedAt;

    /** Who was signed in when the tablet reached the server — not necessarily the owner. */
    @Column(name = "reported_by_user_id", nullable = false)
    private Long reportedByUserId;

    @Column(name = "reported_by_username")
    private String reportedByUsername;

    @Column(name = "device_id")
    private Long deviceId;

    @Column(name = "device_label")
    private String deviceLabel;

    @Column(name = "app_version", length = 64)
    private String appVersion;
}
