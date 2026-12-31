package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.ReadingDecisionKind;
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
 * A supervisor's decision about which reading of one asset stands (V87). Written once, never changed.
 * It holds no reading: only who decided, why, and which kept reading gave way to which.
 */
@Entity
@Table(name = "log_sheet_reading_decisions")
@Data
public class LogSheetReadingDecision {

    public static final int MAX_REASON_LENGTH = 1000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "log_sheet_id")
    private Long logSheetId;

    @Column(name = "log_sheet_entry_id")
    private Long logSheetEntryId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", length = 10)
    private ReadingDecisionKind kind;

    /** The reading that stood before it, or null when none did. */
    @Column(name = "removed_revision_id")
    private Long removedRevisionId;

    /** RESTORE: the reading that was put back. */
    @Column(name = "source_revision_id")
    private Long sourceRevisionId;

    /** TAKE: the kept submission the reading came from. */
    @Column(name = "source_submission_id")
    private Long sourceSubmissionId;

    @Column(name = "reason", length = MAX_REASON_LENGTH)
    private String reason;

    @Column(name = "decided_by_user_id")
    private Long decidedByUserId;

    @Column(name = "decided_at")
    private Long decidedAt;
}
