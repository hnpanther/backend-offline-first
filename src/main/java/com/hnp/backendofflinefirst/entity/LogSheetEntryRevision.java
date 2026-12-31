package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;
import java.util.Map;

/**
 * A reading that a later change replaced.
 *
 * <p><b>Append-only, and it holds the OLD value.</b> The current value always lives in
 * {@link LogSheetEntry#getFormData()}, so an entry's full history is this table's rows in id
 * order followed by the entry itself. Storing the new value here as well would duplicate the
 * live row on every correction and leave two places that could disagree about what is current.
 *
 * <p><b>Filling an empty entry writes nothing.</b> A row exists only where something was
 * genuinely overwritten, which is what keeps this table proportional to corrections rather than
 * to readings — a normal round produces none at all.
 *
 * <p>Excluded from the repository audit aspect ({@code AuditEntitySupport.EXCLUDED_TYPES}) for
 * the same reason {@code LogSheetActionLog} is: this <em>is</em> a history trail, and auditing
 * it would write a second row for every first one, in the one table whose readability depends
 * on holding only deliberate changes.
 */
@Entity
@Table(name = "log_sheet_entry_revisions")
@Data
public class LogSheetEntryRevision {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "log_sheet_entry_id")
    private Long logSheetEntryId;

    @Column(name = "log_sheet_id")
    private Long logSheetId;

    @Column(name = "asset_id")
    private Long assetId;

    /** The replaced answers, in the same shape {@code log_sheet_entries.form_data} had. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "form_data", columnDefinition = "jsonb")
    private Map<String, Object> formData;

    /**
     * Severity of the replaced value, carried rather than recomputed.
     *
     * <p>It was evaluated against the bands frozen on the sheet at the time. Re-deriving it
     * later would judge a historical reading by today's limits, which is exactly what
     * {@code field_definitions_snapshot} exists to prevent.
     */
    @Column(name = "max_severity", length = 10)
    private String maxSeverity;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "breached_fields", columnDefinition = "jsonb")
    private List<String> breachedFields;

    /** The replaced reading's causes, copied so a correction does not forget why it breached. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "breach_causes", columnDefinition = "jsonb")
    private Map<String, String> breachCauses;

    /** How the replaced value was captured. */
    @Enumerated(EnumType.STRING)
    @Column(name = "entry_source")
    private LogSheetEntrySource entrySource;

    /** Who had recorded the replaced value. */
    @Column(name = "recorded_by_user_id")
    private Long recordedByUserId;

    /** Device time of the replaced value — the entry's own {@code updated_at}. */
    @Column(name = "recorded_at")
    private Long recordedAt;

    /** V87: when the replaced reading was first recorded. Null on older rows; read {@link #firstRecordedAt()}. */
    @Column(name = "reading_created_at")
    private Long readingCreatedAt;

    @Column(name = "superseded_by_user_id")
    private Long supersededByUserId;

    /** Server time the overwrite was accepted. Never a device clock — this is not a measurement. */
    @Column(name = "superseded_at")
    private Long supersededAt;

    /** Which surface performed the overwrite: {@code WEB}, {@code MOBILE} or {@code SERVER}. */
    @Enumerated(EnumType.STRING)
    @Column(name = "superseded_source")
    private ActionSource supersededSource;

    /** The sheet's status at the moment of the overwrite. */
    @Enumerated(EnumType.STRING)
    @Column(name = "sheet_status")
    private LogSheetStatus sheetStatus;

    /**
     * What each attachment the replaced value referenced actually was, keyed by attachment id.
     *
     * <p><b>Why the metadata and not the file.</b> The superseded {@code form_data} holds
     * attachment <em>ids</em>, and deleting an attachment removes its row and its bytes outright
     * — so a history panel rendering those ids could only say «فایل پیوست در دسترس نیست», which
     * cannot distinguish "a photo was deleted here" from "the file is missing from storage" and
     * says nothing about what the evidence was.
     *
     * <p>Captured at revision time, because by the time anybody reads the history the rows it
     * describes may be gone. The bytes are still lost: keeping those means soft-deleting
     * attachments and owning a disk-retention story, which is a larger change deliberately not
     * taken on here. What this buys is a record that can say "a 20-second voice note recorded by
     * X at 08:15 was removed", which is what a reviewer needs to decide anything.
     *
     * <p>Null when the replaced value referenced no attachments — the overwhelming majority.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "attachment_snapshot", columnDefinition = "jsonb")
    private Map<String, Map<String, Object>> attachmentSnapshot;

    /** When the reading was first recorded, as well as this row knows it. */
    public Long firstRecordedAt() {
        return readingCreatedAt != null ? readingCreatedAt : recordedAt;
    }
}
