package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.AssetScanMode;
import com.hnp.backendofflinefirst.domain.AssignmentType;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.RoundLayout;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;
import java.util.Map;

/**
 * A unit of inspection work generated (manually or on schedule) from a template.
 * Progresses through a server-authoritative lifecycle ({@link LogSheetStatus}).
 * Milestone timestamps are stored per action; {@code completedAt} is device-
 * authoritative (recorded offline on mobile, synced later), while {@code syncedAt}
 * is the server receive time.
 *
 * <p>Only changed columns are written. Actions that decide from the row lock it first
 * ({@code LogSheetRepository.lockById}); this keeps one that forgets from putting back the answers
 * and timestamps of a round as they were before somebody else's change.
 */
@Entity
@org.hibernate.annotations.DynamicUpdate
@Table(name = "log_sheets")
@Data
public class LogSheet {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id; // server-generated incremental id, returned to client as serverId

    /**
     * This round and no other (V92). A server put back from a backup can give an id it has given
     * before to a different round; a tablet sends this back with its work, so the readings of one
     * round can never be stored on another.
     */
    @Column(name = "round_key", nullable = false, updatable = false)
    private java.util.UUID roundKey = java.util.UUID.randomUUID();

    /** Whether work sent for {@code key} is this round's. A tablet older than V92 sends no key. */
    public boolean isRound(String key) {
        return key == null || key.isBlank() || roundKey.toString().equalsIgnoreCase(key.trim());
    }

    @Column(name = "template_id")
    private Long templateId;
    @Column(name = "template_name")
    private String templateName;
    @Column(name = "scope_summary")
    private String scopeSummary;

    /**
     * How THIS round identifies its assets — frozen when it was raised.
     *
     * <p>Not read through the template, and that is the whole point: a supervisor switching the
     * template to QR on Tuesday is describing Wednesday's rounds, not the one an operator is
     * walking right now on a tablet that downloaded its bundle on Monday. Same rule, same
     * reason, as {@code fieldDefinitionsSnapshot} two fields down.
     *
     * <p>It is also what makes a custom sheet work with no extra machinery: it has no template
     * to read from, so the sheet's own column is its only home either way.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "scan_mode", nullable = false)
    private AssetScanMode scanMode = AssetScanMode.NFC;

    /**
     * V79: whether this round is completed only when its required round-level questions are
     * answered. Frozen from the template when the round was raised, like {@link #scanMode}. On a
     * custom round it is set beside its questions, and like them only until the first answer.
     *
     * <p>Not updatable through the entity: rounds are saved whole from several paths, and a stale
     * instance must not undo it. {@code LogSheetRepository.setRequireRoundAnswers} writes it.
     */
    @Column(name = "require_round_answers", nullable = false, updatable = false)
    private boolean requireRoundAnswers;

    /**
     * The round's current excuse and its verdict (V79), for the lists and the reports. Read-only
     * here for the same reason: only {@code ExcuseRounds} writes them. A tablet reads
     * {@code LogSheetBundleDto.excuse} instead, which carries the reason too.
     */
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Enumerated(EnumType.STRING)
    @Column(name = "excuse_kind", length = 12, insertable = false, updatable = false)
    private com.hnp.backendofflinefirst.excuse.domain.ExcuseKind excuseKind;

    @com.fasterxml.jackson.annotation.JsonIgnore
    @Enumerated(EnumType.STRING)
    @Column(name = "excuse_state", length = 12, insertable = false, updatable = false)
    private com.hnp.backendofflinefirst.excuse.domain.ExcuseState excuseState;

    @Column(name = "operational_unit_id")
    private Long operationalUnitId;

    /**
     * «Which kind of work is this round» (V19, roadmap §28) — frozen when the round is raised,
     * from its template or from the custom-sheet form, and never re-read from either.
     *
     * <p>The id groups and filters; {@link #categoryName} is what the round says it was. Both or
     * neither ({@code ck_log_sheets_category_frozen}): a category renamed later leaves this
     * round's name as it was, which is the point of freezing it.
     */
    @Column(name = "category_id")
    private Long categoryId;
    /**
     * V70: the alarm this custom round was raised from («صدور لاگ‌شیت برای این تجهیز»), or null.
     * Set once at creation by {@code CustomLogSheetService}; null for every other round.
     */
    @Column(name = "source_alarm_id", updatable = false)
    private Long sourceAlarmId;
    @Column(name = "category_name")
    private String categoryName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status")
    private LogSheetStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "origin")
    private GenerationMode origin;

    @Column(name = "assignee_user_id")
    private Long assigneeUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "assignment_type")
    private AssignmentType assignmentType;

    @Column(name = "assigned_by_user_id")
    private Long assignedByUserId;
    @Column(name = "completed_by_user_id")
    private Long completedByUserId;
    @Column(name = "operator_name")
    private String operatorName;

    /**
     * Optional free-text notes for the whole sheet (web fill/complete only; not used by mobile PWA).
     */
    @Column(name = "notes", length = 4000)
    private String notes;

    // lifecycle timestamps (epoch millis)
    @Column(name = "due_at")
    private Long dueAt;
    @Column(name = "assigned_at")
    private Long assignedAt;
    @Column(name = "claimed_at")
    private Long claimedAt;
    @Column(name = "started_at")
    private Long startedAt;
    @Column(name = "completed_at")
    private Long completedAt; // device-authoritative, never later than the server's receipt (V28)

    /**
     * What the tablet claimed as the completion time when the server refused it for lying in the
     * server's own future (issue B-17, V28). {@code completed_at} then holds the receipt time;
     * this keeps the claim as evidence that the tablet's clock was wrong. NULL otherwise.
     */
    @Column(name = "completed_at_reported")
    private Long completedAtReported;

    /**
     * The clock correction the app applied when it completed the round — server minus device, as
     * it last measured (the PWA's server clock, V28). NULL from an app too old to send it.
     */
    @Column(name = "client_clock_offset_ms")
    private Long clientClockOffsetMs;
    @Column(name = "expired_at")
    private Long expiredAt;
    @Column(name = "cancelled_at")
    private Long cancelledAt;
    @Column(name = "submitted_at")
    private Long submittedAt;
    @Column(name = "synced_at")
    private Long syncedAt;    // server receive time

    /**
     * When a supervisor accepted this completed round.
     *
     * <p>Set together with {@code status = APPROVED} and cleared when the approval is withdrawn,
     * so the column and the status can never disagree. Approval is a review laid on top of
     * completion — the readings do not change and the round stays as complete as it was — which
     * is why every condition about completed work asks
     * {@link com.hnp.backendofflinefirst.domain.LogSheetStatus#COMPLETED_STATUSES} rather than
     * naming a single status.
     *
     * <p>The approver may be the same person who completed the round; that is a deliberate
     * decision by the plant, not an oversight.
     */
    @Column(name = "approved_at")
    private Long approvedAt;

    @Column(name = "approved_by_user_id")
    private Long approvedByUserId;

    /**
     * Last time partial values were stored on this sheet without a submission.
     *
     * <p>Two writers, and {@link #draftSource} says which: the panel's «ذخیره پیش‌نویس»
     * ({@code WEB}) and a tablet's progress push ({@code MOBILE}). It used to have one, which is
     * why a round being walked in the field was invisible to the server until the operator hit
     * final submit.
     */
    @Column(name = "draft_saved_at")
    private Long draftSavedAt;

    /** Who saved those partial values. Null on rows written before the column existed. */
    @Column(name = "draft_saved_by_user_id")
    private Long draftSavedByUserId;

    /**
     * Which surface produced the current {@link #draftSavedAt} — {@code WEB} or {@code MOBILE}.
     *
     * <p>A plain String rather than an enum of its own: it names a surface, and {@code WEB} /
     * {@code MOBILE} are already {@link com.hnp.backendofflinefirst.domain.ActionSource} values,
     * so a third spelling of the same idea would be one more thing to keep in step.
     */
    @Column(name = "draft_source")
    private String draftSource;

    @Column(name = "sync_status")
    private String syncStatus;
    @Column(name = "created_at")
    private Long createdAt;
    @Column(name = "updated_at")
    private Long updatedAt;

    /** When this finished round was last opened again, and the finished status it had then (V91). */
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "reopened_at")
    private Long reopenedAt;
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Enumerated(EnumType.STRING)
    @Column(name = "reopened_from")
    private LogSheetStatus reopenedFrom;

    /** What {@code window=UPDATED} of the integration API reads; the database computes it (V91). */
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "changed_at", insertable = false, updatable = false)
    private Long changedAt;

    /** A finished round is opened again. Called before its status changes. */
    public void markReopened(long now) {
        reopenedFrom = status;
        reopenedAt = now;
    }

    /** Field-definition schema frozen at sheet generation time. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "field_definitions_snapshot", columnDefinition = "jsonb")
    private List<FieldDefinitionSnapshot> fieldDefinitionsSnapshot;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "entry_schema", columnDefinition = "jsonb")
    private com.hnp.backendofflinefirst.domain.IssuedEntrySchema entrySchema;

    /**
     * Per-asset band overrides frozen at generation, beside the definitions above and for the
     * same reason: re-tuning a band next month must not silently re-judge a reading taken today.
     *
     * <p>Keyed by asset id as a string (JSON object keys are strings), then by field key:
     * <pre>{"4711": {"Ampere": {"warning": {"min": 18, "max": 42}}}}</pre>
     *
     * <p><strong>A delta, not a copy.</strong> It holds only what differs from the definition
     * {@code fieldDefinitionsSnapshot} already carries once. Inlining whole definitions per
     * asset would put 135 KB on a 47-entry sheet instead of ~11 KB — on every bundle fetch,
     * uncompressed. The measurements are in {@code docs/roadmap.md} §20.
     *
     * <p>Null means the sheet was generated before V5 and resolves exactly as it did then.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "field_overrides_snapshot", columnDefinition = "jsonb")
    private Map<String, Map<String, Object>> fieldOverridesSnapshot;

    /**
     * The round's <strong>own</strong> questions, frozen when it was raised (V9).
     *
     * <p>«آیا همه لوله‌ها بازدید شد؟» is asked once per sheet, not once per pump. Beside
     * {@link #fieldDefinitionsSnapshot} and frozen for exactly the same reason: editing the
     * template's questions next month must not re-describe a round already walked.
     *
     * <p>Null on every sheet raised before V9, and on any sheet whose owner defines no
     * questions — which is the overwhelming majority.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "sheet_field_definitions_snapshot", columnDefinition = "jsonb")
    private List<FieldDefinitionSnapshot> sheetFieldDefinitionsSnapshot;

    /**
     * Read-only texts frozen with this round (V63). Questions, each class, and an asset that has
     * a text of its own. Null when the round has none. A later edit of the class, the asset or
     * the template does not rewrite it. A custom sheet's questions stay live until the first
     * answer; the bundle fills that part in rather than storing it early.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "layout_snapshot", columnDefinition = "jsonb")
    private RoundLayout layoutSnapshot;

    /**
     * The answers to those questions, keyed by field key.
     *
     * <p>Stored through the same funnel as an entry's {@code form_data}: unknown keys dropped
     * against the frozen snapshot, then unanswered keys removed, so a round nobody answered
     * holds {@code null} rather than a map of blanks.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "sheet_form_data", columnDefinition = "jsonb")
    private Map<String, Object> sheetFormData;

    /**
     * Who answered the round-level questions, and when, and from where.
     *
     * <p><strong>Not {@link #draftSavedByUserId}.</strong> That one moves on every per-asset
     * dialog save and on every tablet progress push, so reusing it would credit a round-level
     * answer to whoever last touched any asset on the round — the attribution error V4's
     * revision table exists to repair, in a new place.
     *
     * <p>Re-stamped only when the answers actually change, the same rule as
     * {@code LogSheetEntry.filledByUserId} (AGENTS.md #20): a save that changes nothing must not
     * move authorship, and a value whose authorship moves must leave a history row.
     */
    @Column(name = "sheet_form_filled_by_user_id")
    private Long sheetFormFilledByUserId;

    @Column(name = "sheet_form_updated_at")
    private Long sheetFormUpdatedAt;

    /** {@code WEB} or {@code MOBILE} — which surface gave the current answers. */
    @Column(name = "sheet_form_source")
    private String sheetFormSource;
}
