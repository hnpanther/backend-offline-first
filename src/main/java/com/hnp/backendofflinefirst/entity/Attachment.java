package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.AttachmentKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * Metadata for one photo or voice note. The bytes live on disk at {@link #storageKey};
 * see the {@code attachments} table comment in V1 for why.
 */
@Data
@Entity
@Table(name = "attachments")
public class Attachment {

    /**
     * UUID minted by the client, which is what makes upload idempotent — a retry after a
     * dropped connection re-sends the same id and gets the existing row back rather than
     * creating a second copy of the same photo.
     */
    @Id
    @Column(name = "id", length = 36)
    private String id;

    /**
     * Owning log sheet, or null when this media belongs to an ad-hoc {@link #formSubmissionId}
     * (V29). Exactly one of {@code logSheetId} / {@code formSubmissionId} is set
     * ({@code ck_attachments_one_owner}).
     */
    @Column(name = "log_sheet_id")
    private Long logSheetId;

    /**
     * Owning ad-hoc form submission, or null when this media belongs to a log sheet (V29).
     * Mutually exclusive with {@link #logSheetId}.
     */
    @Column(name = "form_submission_id")
    private Long formSubmissionId;

    /**
     * The asset this media belongs to, or <b>null</b> when it answers the <b>round's own</b>
     * question — one asked once per sheet rather than once per asset (V10) — or when the owner
     * is a form submission (form answers have no asset).
     *
     * <p>Inside a log sheet those are the only two owners, and {@code log_sheet_id} is set
     * either way, so null carries that half of the discriminator. A separate {@code owner_type}
     * column would hold one bit this already holds and every existing query would have to learn
     * to read it. Form submissions use {@link #formSubmissionId} instead.
     */
    @Column(name = "asset_id")
    private Long assetId;

    @Column(name = "field_key", nullable = false)
    private String fieldKey;

    /**
     * The repeating row this file answers, or null when the file answers a header field
     * or a log-sheet question. Together with {@link #lineColumnKey} it keeps two rows of
     * the same group from sharing one photo slot (V39).
     */
    @Column(name = "line_row_id", length = 64)
    private String lineRowId;

    /** The image column inside {@link #lineRowId}. Null whenever {@link #lineRowId} is null. */
    @Column(name = "line_column_key", length = 100)
    private String lineColumnKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 10)
    private AttachmentKind kind;

    /** Verified against the file's magic bytes on upload — never the client's claim. */
    @Column(name = "mime_type", nullable = false, length = 100)
    private String mimeType;

    @Column(name = "size_bytes", nullable = false)
    private Long sizeBytes;

    @Column(name = "sha256", length = 64)
    private String sha256;

    @Column(name = "width")
    private Integer width;

    @Column(name = "height")
    private Integer height;

    @Column(name = "duration_ms")
    private Long durationMs;

    /**
     * Path relative to {@code app.attachments.storage-dir}, or the object name after
     * {@code <prefix>attachments/} when attachments are in an S3 bucket. Read it, never rebuild it.
     */
    @Column(name = "storage_key", nullable = false)
    private String storageKey;

    @Column(name = "uploaded_at", nullable = false)
    private Long uploadedAt;

    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "reclaimed_at")
    private Long reclaimedAt;

    @Column(name = "created_by_user_id")
    private Long createdByUserId;

    /**
     * Set when this file is <b>evidence for one voided submission</b> rather than part of the live
     * round (V15): a photograph the departed operator's void names, delivered after the sheet had
     * moved on. Everything that reads the live round leaves such a row out — the per-field
     * ceiling, the web fill page's reference adoption, the bundle, the integration API — and it
     * cannot be deleted. Null for every ordinary attachment.
     */
    @Column(name = "void_submission_id")
    private Long voidSubmissionId;

    /**
     * Set for a photograph taken at a stage recorded after a lookup (V75): the lookup that offered
     * the stage owns it, and {@link #verificationUseId} is set once a use names it. Such a row has
     * neither a log sheet nor a filing, so nothing that reads a round's or a filing's files sees it.
     */
    @Column(name = "verification_check_id")
    private Long verificationCheckId;

    @Column(name = "verification_use_id")
    private Long verificationUseId;

    /** The stage's label, as it was when the photograph was taken. */
    @Column(name = "verification_stage", length = 100)
    private String verificationStage;

    /** Whether this row belongs to the live round, as opposed to a void's evidence. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    @jakarta.persistence.Transient
    public boolean isLive() {
        return voidSubmissionId == null;
    }
}
