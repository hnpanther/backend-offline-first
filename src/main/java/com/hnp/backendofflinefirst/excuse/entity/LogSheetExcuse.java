package com.hnp.backendofflinefirst.excuse.entity;

import com.hnp.backendofflinefirst.excuse.domain.ExcuseKind;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseReason;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseSource;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * Why a round was not done, or was finished incomplete, and what the supervisor decided (V79). A
 * round has at most one that is not withdrawn; the withdrawn ones stay as its history.
 */
@Entity
@Table(name = "log_sheet_excuses")
@Getter
@Setter
public class LogSheetExcuse {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "log_sheet_id", nullable = false, updatable = false)
    private Long logSheetId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 12)
    private ExcuseKind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private ExcuseState state;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", nullable = false, length = 20)
    private ExcuseReason reason;

    @Column(length = 1000)
    private String comment;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 10)
    private ExcuseSource source;

    /** The event that covered this round; set exactly when the source is {@link ExcuseSource#EVENT}. */
    @Column(name = "event_id", updatable = false)
    private Long eventId;

    @Column(name = "requested_by_user_id", nullable = false, updatable = false)
    private Long requestedByUserId;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Long requestedAt;

    /** When the operator said it on the tablet; the server may hear it hours later. */
    @Column(name = "device_at", updatable = false)
    private Long deviceAt;

    @Column(name = "decided_by_user_id")
    private Long decidedByUserId;

    @Column(name = "decided_at")
    private Long decidedAt;

    @Column(name = "decision_comment", length = 1000)
    private String decisionComment;

    /** Set only when a supervisor took the excuse back, not when the round's own course did. */
    @Column(name = "withdrawn_by_user_id")
    private Long withdrawnByUserId;

    /** How much of the round was read when it was said; a later correction does not change it. */
    @Column(name = "assets_total", nullable = false, updatable = false)
    private int assetsTotal;

    @Column(name = "assets_read", nullable = false, updatable = false)
    private int assetsRead;

    @Column(name = "last_reading_at", updatable = false)
    private Long lastReadingAt;

    @Column(name = "client_action_id", updatable = false)
    private String clientActionId;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
