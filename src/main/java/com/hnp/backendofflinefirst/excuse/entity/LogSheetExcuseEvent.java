package com.hnp.backendofflinefirst.excuse.entity;

import com.hnp.backendofflinefirst.excuse.domain.ExcuseReason;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.HashSet;
import java.util.Set;

/**
 * Something that stopped the work of whole units — a storm, a shutdown (V79). It excuses the expired
 * rounds of those units whose deadline falls inside {@code [fromAt, toAt]}, and may also hold back
 * scheduled rounds while it lasts.
 */
@Entity
@Table(name = "log_sheet_excuse_events")
@Getter
@Setter
public class LogSheetExcuseEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 150)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", nullable = false, length = 20)
    private ExcuseReason reason;

    @Column(length = 1000)
    private String comment;

    @Column(name = "from_at", nullable = false, updatable = false)
    private Long fromAt;

    @Column(name = "to_at", nullable = false)
    private Long toAt;

    @Column(name = "suspend_generation", nullable = false, updatable = false)
    private boolean suspendGeneration;

    /** The chosen units and their sub-units, as they were when the event was recorded. */
    @ElementCollection
    @CollectionTable(name = "log_sheet_excuse_event_units", joinColumns = @JoinColumn(name = "event_id"))
    @Column(name = "unit_id", nullable = false)
    private Set<Long> unitIds = new HashSet<>();

    @Column(name = "created_by_user_id", nullable = false, updatable = false)
    private Long createdByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;

    @Column(name = "cancelled_at")
    private Long cancelledAt;

    @Column(name = "cancelled_by_user_id")
    private Long cancelledByUserId;

    @Column(name = "cancel_comment", length = 1000)
    private String cancelComment;

    public boolean isCancelled() {
        return cancelledAt != null;
    }

    public boolean covers(long at) {
        return at >= fromAt && at <= toAt;
    }
}
