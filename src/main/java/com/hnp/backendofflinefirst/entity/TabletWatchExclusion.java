package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * «This tablet is not operational, do not warn about it» (V80). Open while {@link #endedAt} is null;
 * ended when the tablet is operational again, and never deleted.
 *
 * <p>Exactly one of {@link #deviceId} and {@link #sessionId} is set. A session is what names a tablet
 * without device enrolment, so the mark ends by itself when somebody signs in on that tablet again.
 */
@Entity
@Table(name = "tablet_watch_exclusions")
@Data
public class TabletWatchExclusion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "device_id")
    private Long deviceId;

    @Column(name = "session_id")
    private Long sessionId;

    @Column(name = "note")
    private String note;

    @Column(name = "excluded_at", nullable = false)
    private long excludedAt;

    @Column(name = "excluded_by_user_id", nullable = false)
    private Long excludedByUserId;

    @Column(name = "ended_at")
    private Long endedAt;

    @Column(name = "ended_by_user_id")
    private Long endedByUserId;
}
