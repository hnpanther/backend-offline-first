package com.hnp.backendofflinefirst.dto.integration;

import java.util.List;

/**
 * One complete log sheet: the round, the assets on it, and what was recorded against each.
 *
 * <p>Same rule as {@link IntegrationLogSheetSummary} — everything here was chosen, and nothing
 * arrives by inheriting from an entity.
 *
 * @param summary     the identifying header, byte-for-byte the same shape the list returns, so
 *                    a caller can hold one type for both endpoints
 * @param fields      the parameter schema frozen when the sheet was generated. Published so a
 *                    consumer can label and unit-annotate the values without holding a copy of
 *                    the plant's field catalogue — and so that a definition edited afterwards
 *                    cannot retroactively change what a historic reading appears to mean
 * @param assets      one entry per asset the round covered, in the order the sheet carries them
 * @param sheetForm   the round's <b>own</b> questions and answers — asked once for the whole
 *                    sheet rather than per asset. Null when the round had none, which keeps a
 *                    consumer written before this existed reading exactly what it read before
 * @param cancelledAt when the sheet was cancelled, if it was
 * @param expiredAt   when the sheet expired, if it did
 */
public record IntegrationLogSheetDetail(
        IntegrationLogSheetSummary summary,
        List<Field> fields,
        List<AssetRecord> assets,
        SheetForm sheetForm,
        String expiredAt,
        String cancelledAt) {

    /**
     * One parameter definition as it stood when the sheet was raised.
     *
     * @param key       the identifier the values are keyed by
     * @param label     Persian display label
     * @param dataType  number, text, boolean, image, audio, video, …
     * @param unit      unit of measure, when the parameter has one
     * @param required  whether the operator had to answer it
     * @param classId   the asset class this parameter belongs to — a sheet may span several
     * @param order     display order within its class
     */
    public record Field(String key, String label, String dataType, String unit,
                        boolean required, Long classId, Integer order) {}

    /**
     * The round's own form: questions belonging to the sheet, not to any asset on it.
     *
     * <p>Its own component rather than extra keys spliced into {@link #fields} and every
     * {@link AssetRecord}. Two reasons, and both are about the consumer: a round-level answer
     * repeated against forty assets is forty copies of one fact — a maintenance system
     * de-duplicating that would have to know which keys are round-level, which is exactly the
     * knowledge this shape hands it; and the attribution differs, because the person who
     * answered the round's questions is not necessarily the one who read any given gauge.
     *
     * <p>{@code fields} and {@code values} are the same records the per-asset side uses: one
     * question is one question, whatever owns it. {@code classId} is always null here, because a
     * round-level question belongs to no asset class.
     *
     * @param fields   the questions as they stood when the round froze them
     * @param values   the answers, in schema order, with attachment metadata resolved
     * @param filledAt when the answers were last changed
     * @param filledBy who last changed them
     * @param source   {@code WEB} or {@code MOBILE} — which surface the answers came from
     */
    public record SheetForm(List<Field> fields, List<Value> values,
                            String filledAt, IntegrationReferences.Person filledBy,
                            String source) {}

    /**
     * What was recorded against one asset.
     *
     * @param asset        which asset, identified by plant codes rather than only by row id
     * @param values       one row per parameter, in schema order
     * @param maxSeverity  worst validation severity across this asset's values — OK, WARNING or
     *                     DANGER; null when nothing was evaluated. This is the field an external
     *                     maintenance system will actually act on
     * @param breachedFields keys that breached, most severe first
     * @param filledAt     device time of the latest edit to this asset's values
     * @param filledBy     who last recorded them
     * @param entrySource  how the asset was reached — an NFC scan, or a manual fallback. Worth
     *                     publishing because it is the difference between a reading taken at
     *                     the equipment and one typed from somewhere else
     * @param readingRejectedAt when a supervisor rejected this asset's reading (V87); null unless the
     *                     asset is empty for that reason. The reason itself is not published
     */
    public record AssetRecord(
            IntegrationReferences.Asset asset,
            List<Value> values,
            String maxSeverity,
            List<String> breachedFields,
            String filledAt,
            IntegrationReferences.Person filledBy,
            String entrySource,
            String readingRejectedAt) {}

    /**
     * One recorded parameter value.
     *
     * <p>{@code value} is the reading as it was stored — a number stays a number, a boolean
     * stays a boolean. It is null for a parameter the operator did not answer and for an
     * attachment-typed parameter, whose content is described by {@link #attachments} instead.
     *
     * @param attachments the photos/voice notes recorded for this parameter. <b>Metadata only —
     *                    never bytes.</b> A round with fifty photos would otherwise turn a
     *                    JSON response into a hundred-megabyte base64 document, and the caller
     *                    asked to know that a photo exists, not to receive it
     */
    public record Value(String key, String label, String unit, String dataType,
                        Object value, List<Attachment> attachments) {}

    /**
     * That an attachment exists, what it is, and where its bytes are (V69).
     *
     * <p>The metadata is published to every key that reads the owner. The bytes are served at
     * {@code contentPath} only to a key an administrator allowed to download attachments; any
     * other key gets {@code 403} there. The shape does not depend on the key, so a consumer's
     * parser does not change when the grant does.
     *
     * @param id          the attachment's identifier
     * @param kind        IMAGE, AUDIO or VIDEO
     * @param mimeType    verified server-side from the file's magic bytes, never the uploader's claim
     * @param sizeBytes   size in the store
     * @param durationMs  length of an audio or video note
     * @param capturedAt  when it was uploaded
     * @param sha256      the hex SHA-256 of the bytes, computed at upload — the consumer's dedupe
     *                    key and integrity check, and the download's {@code ETag}. Null for a file
     *                    stored before the digest was recorded.
     * @param contentPath where to GET the bytes, relative to the server root; null when the
     *                    answer names an attachment whose row is gone
     */
    public record Attachment(String id, String kind, String mimeType, Long sizeBytes,
                             Integer width, Integer height, Long durationMs, String capturedAt,
                             String sha256, String contentPath) {

        /** A reference whose row is gone: reported, never dropped — see the callers. */
        public static Attachment unresolved(String id) {
            return new Attachment(id, null, null, null, null, null, null, null, null, null);
        }

        /**
         * A live attachment of the owner at {@code ownerPath} — {@code /integration/v1/log-sheets/12}
         * or {@code /integration/v1/form-submissions/7}.
         */
        public static Attachment of(com.hnp.backendofflinefirst.entity.Attachment row, String capturedAt,
                                    String ownerPath) {
            return new Attachment(
                    row.getId(),
                    row.getKind() == null ? null : row.getKind().name(),
                    row.getMimeType(),
                    row.getSizeBytes(),
                    row.getWidth(),
                    row.getHeight(),
                    row.getDurationMs(),
                    capturedAt,
                    row.getSha256(),
                    contentPath(ownerPath, row.getId()));
        }

        public static String contentPath(String ownerPath, String attachmentId) {
            return ownerPath + "/attachments/"
                    + java.net.URLEncoder.encode(attachmentId, java.nio.charset.StandardCharsets.UTF_8)
                    + "/content";
        }
    }
}
