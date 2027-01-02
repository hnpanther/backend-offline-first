package com.hnp.backendofflinefirst.dto;

import com.hnp.backendofflinefirst.entity.LogSheet;
import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * Self-contained mobile payload for one log sheet: metadata, entries, and scoped
 * reference data. {@code context} is null for metadata-only responses.
 */
@Data
@Builder
public class LogSheetBundleDto {
    public boolean isEvidenceOnlySupported() { return true; }

    /** What the inbox sent, as a digest; absent from every other answer that carries a bundle. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String version;
    /**
     * Set instead of everything else when the tablet said it holds this round at this
     * {@link #version} ({@code X-Held-Bundles}). An app that never says so never receives it.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private Long unchangedId;
    /**
     * True when this app cannot show the round: {@link #sheet} then names it, and nothing of it is sent
     * (issue R-81). Absent otherwise.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private Boolean upgradeRequired;

    /** As on the inbox; set only on a round sent by itself, where no inbox says it. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String databaseLife;

    private LogSheet sheet;
    private List<LogSheetEntryDto> entries;
    private LogSheetContextDto context;
    /**
     * NFC fault reports filed for this sheet, from any source (web or mobile). Groundwork
     * only for now — the PWA stores/syncs these but does not yet act on ones it didn't file
     * itself (only same-device reports unlock the manual-entry fallback today).
     */
    private List<NfcFaultReportDto> nfcFaultReports;
    /**
     * Attachment <em>metadata</em> already stored for this sheet — never the bytes. Lets the
     * PWA show what exists (and what another operator added) without downloading anything;
     * a client fetches the file only when the operator actually opens it.
     */
    private List<AttachmentDto> attachments;
    /**
     * The server's verdict on every signature this round holds (roadmap §32), keyed
     * {@code "sheet:<fieldKey>"} for a round-level question and {@code "<assetId>:<fieldKey>"} for
     * an asset's, valued {@code VALID} / {@code STALE} / {@code NOT_BOUND} / {@code UNVERIFIED}.
     *
     * <p>Only the server can say whether a signature still covers its answers — it alone computes
     * the hash — so the tablet shows this verdict and lets the operator sign again when it says
     * {@code STALE}. Additive: an older build of the app ignores it. Empty for a round with no
     * signature.
     */
    private java.util.Map<String, String> signatureStates;

    /**
     * Reference documents (V60, roadmap §61 A): the round's template's, each asset's own and each
     * asset's class's — {@code ownerType} / {@code ownerId} say which. A list only, never the
     * bytes, so the tablet knows offline what exists; opening one is
     * {@code GET /api/log-sheets/{id}/documents/{documentId}}, online. Additive: an older build
     * ignores it, and a round with none carries an empty list.
     */
    private List<ReferenceDocumentDto> referenceDocuments;

    /**
     * Read-only texts for this round: among its questions, inside each class, and inside an asset
     * that has a text of its own. Null when the round has none. Absent from a server older than
     * V63. The effective copy, including a custom sheet's questions that are still being edited.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private com.hnp.backendofflinefirst.domain.RoundLayout layout;

    /** Why the round was not done or was finished incomplete, and the verdict (V79); null when nobody said anything. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private com.hnp.backendofflinefirst.excuse.dto.ExcuseDtos.Current excuse;
}
