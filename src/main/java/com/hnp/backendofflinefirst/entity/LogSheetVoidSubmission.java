package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;
import java.util.Map;

/**
 * A late/offline operator submission that arrived after the sheet's state had already
 * moved on without it — completed by someone else (e.g. a supervisor takeover), no
 * longer assigned to this operator, or cancelled by a supervisor while offline. Kept
 * for the audit record but flagged void — it never overwrites the sheet's authoritative
 * state.
 */
@Entity
@Table(name = "log_sheet_void_submissions")
@Data
public class LogSheetVoidSubmission {

    /** The stored reason of a {@link Origin#DISPLACED} copy; {@code LogSheetViewHelper} words it. */
    public static final String DISPLACED_REASON = "Replaced by another submission a supervisor accepted.";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "log_sheet_id")
    private Long logSheetId;
    @Column(name = "submitted_by_user_id")
    private Long submittedByUserId;
    @Column(name = "completed_at")
    private Long completedAt;
    /** As {@code LogSheet.completedAtReported} (V28): the tablet's claim, when it lay in the future. */
    @Column(name = "completed_at_reported")
    private Long completedAtReported;
    /** As {@code LogSheet.clientClockOffsetMs} (V28). */
    @Column(name = "client_clock_offset_ms")
    private Long clientClockOffsetMs;
    @Column(name = "synced_at")
    private Long syncedAt;
    @Column(name = "reason")
    private String reason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", columnDefinition = "jsonb")
    private List<Map<String, Object>> payload;

    /**
     * The round's <b>own</b> answers, exactly as the refused submission carried them — null when
     * it carried none (a round that asks nothing sends nothing).
     *
     * <p>Not part of {@link #payload} on purpose: that column is one element per asset, and every
     * reader iterates it as assets. Before V14 these answers arrived in the same request and were
     * discarded on the void path, so a takeover of a round with questions lost them without trace
     * (roadmap §34).
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "sheet_form_data", columnDefinition = "jsonb")
    private Map<String, Object> sheetFormData;

    /**
     * True for readings of an <b>unfinished</b> round that arrived after its deadline (V25,
     * issue B-02) — a progress push the server refused to apply and keeps instead. At most one
     * such row per (sheet, operator), updated in place on every re-send
     * ({@code ux_lsvs_late_progress_per_user}). False for every refused <i>submission</i>.
     */
    @Column(name = "late_progress", nullable = false)
    private boolean lateProgress;

    /**
     * SHA-256 of the canonical payload and round answers (V26, issue B-04 §2), so the same
     * refused submission arriving again is kept once. Null on rows written before V26 and on
     * late-progress rows, which are deduplicated by their own (sheet, operator) index instead.
     */
    @Column(name = "payload_hash", length = 64)
    private String payloadHash;

    /**
     * Where this copy came from (V79). {@link Origin#REFUSED}: a tablet sent it and the round did
     * not take it. {@link Origin#DISPLACED}: it <b>was</b> the round's submission until a supervisor
     * accepted another one over it. A displaced copy is written by the server alone, so its
     * attribution, signatures and list verdicts are put back as they are when it is accepted again.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "origin", nullable = false, length = 10)
    private Origin origin = Origin.REFUSED;

    public enum Origin { REFUSED, DISPLACED }

    /** When a supervisor made this the round's submission (V79). Once only. */
    @Column(name = "accepted_at")
    private Long acceptedAt;
    @Column(name = "accepted_by_user_id")
    private Long acceptedByUserId;
    @Column(name = "accept_reason", length = 1000)
    private String acceptReason;

    /** What only a displaced copy knows about the round it was taken from; null otherwise. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "displaced_round", columnDefinition = "jsonb")
    private DisplacedRound displacedRound;

    /** The round's own columns that describe the submission a displaced copy holds. */
    public record DisplacedRound(String operatorName, Long submittedAt,
                                 Long sheetFormFilledByUserId, Long sheetFormUpdatedAt, String sheetFormSource) {
    }

    public boolean isDisplaced() {
        return origin == Origin.DISPLACED;
    }
}
