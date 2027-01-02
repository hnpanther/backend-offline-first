package com.hnp.backendofflinefirst.util;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.BandSummary;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.ReadingBreachCause;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.FormDataValidationSupport;
import com.hnp.backendofflinefirst.domain.DateTimeValues;
import com.hnp.backendofflinefirst.domain.LocationValues;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService;
import com.hnp.backendofflinefirst.service.AttachmentReferences;
import com.hnp.backendofflinefirst.domain.SignatureScope;
import com.hnp.backendofflinefirst.domain.SignatureValues;
import com.hnp.backendofflinefirst.service.SignatureVerificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import com.hnp.backendofflinefirst.domain.AttachmentKind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Renders formData JSON as labeled key/value rows for the UI. */
@Component("formDataView")
@RequiredArgsConstructor
public class FormDataViewHelper {

    private final ObjectMapper objectMapper;
    // Only for a signature's caption — who signed, and when (roadmap §32).
    private final ReferenceLabelService referenceLabelService;
    private final DateUtils dateUtils;
    // A signature's verdict, judged the one way the bundle and the integration feed judge it.
    private final SignatureVerificationService signatureVerificationService;
    /** Null in the unit tests that build this helper by hand. Display then uses only a stamped band. */
    private final AssetFieldQueryService assetFieldQueryService;

    /**
     * One saved line of a repeating group, already worded for the review table.
     * {@code tone} is {@code warning}, {@code danger}, {@code ok} or {@code none}.
     */
    public record LineReading(String parameter, String value, String unit, String band,
                              String note, String tone, List<AttachmentView> attachments) {
        public LineReading {
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
        }
    }

    public record FormFieldRow(String label, String value, String unit,
                               String validationAlertClass, String validationMessage,
                               List<AttachmentView> attachments,
                               String bandSummary,
                               List<LineReading> lines,
                               String helpText,
                               boolean notAsked) {

        public FormFieldRow {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }

        public FormFieldRow(String label, String value, String unit, String validationAlertClass, String validationMessage,
                            List<AttachmentView> attachments, String bandSummary, List<LineReading> lines, String helpText) {
            this(label, value, unit, validationAlertClass, validationMessage, attachments, bandSummary, lines, helpText, false);
        }

        /** The same empty row for a field whose condition did not hold: «پرسیده نشد», not «ثبت نشده» (roadmap §84). */
        FormFieldRow asNotAsked() {
            return new FormFieldRow(label, value, unit, validationAlertClass, validationMessage, attachments, bandSummary,
                    lines, helpText, true);
        }

        /** What an empty row says. */
        public String emptyText() {
            return notAsked ? "پرسیده نشد" : "ثبت نشده";
        }

        /**
         * True when the operator recorded nothing for this parameter.
         *
         * <p>Worth its own flag rather than comparing the rendered text: an unfilled row used to
         * show only its unit («°C» and nothing else), which reads exactly like a filled row whose
         * value happened to be invisible. On a 50-asset sheet that made "which readings are
         * actually missing" impossible to answer at a glance.
         */
        public boolean isEmpty() {
            return !hasAttachments() && !hasLines()
                    && (value == null || value.isBlank() || "—".equals(value));
        }

        public FormFieldRow(String label, String value, String unit) {
            this(label, value, unit, null, null, List.of(), null, List.of(), null);
        }

        public FormFieldRow(String label, String value, String unit,
                            String validationAlertClass, String validationMessage) {
            this(label, value, unit, validationAlertClass, validationMessage, List.of(), null, List.of(), null);
        }

        public FormFieldRow(String label, String value, String unit,
                            String validationAlertClass, String validationMessage,
                            List<AttachmentView> attachments) {
            this(label, value, unit, validationAlertClass, validationMessage, attachments, null, List.of(), null);
        }

        public boolean hasLines() {
            return lines != null && !lines.isEmpty();
        }

        public boolean hasLineNote() {
            return hasLines() && lines.stream().anyMatch(line -> line.note() != null && !line.note().isBlank());
        }

        /** True when this row should render media instead of a text value. */
        public boolean hasAttachments() {
            return attachments != null && !attachments.isEmpty();
        }

        /**
         * True when the parameter carries a frozen band (or gated thresholds) worth showing —
         * roadmap §50. Empty means the template must not render the info mark at all.
         */
        public boolean hasBandSummary() {
            return bandSummary != null && !bandSummary.isBlank();
        }

        /**
         * The {@code dir} to render {@link #value} with — {@code "rtl"} for anything containing
         * a Persian letter, {@code null} (leave it to the browser) otherwise.
         *
         * <p>Decided here rather than in the template because the template cannot inspect
         * characters, and because both pages that print a value — the sheet and the voided
         * submission — must agree. See {@link TextDirection} for why «first strong character»,
         * which is what {@code <bdi>} does on its own, gets a Persian note wrong when it opens
         * with an English word.
         */
        public String valueDir() {
            return TextDirection.forValue(value);
        }
    }

    /**
     * One attachment, resolved for display.
     *
     * <p>{@code missing} covers a reference whose row is gone — a photo deleted after the sheet
     * was filled, or data restored without its files. Saying so is better than rendering a
     * broken image tag and leaving the supervisor to guess.
     */
    public record AttachmentView(String id, String kind, String mimeType,
                                 Long sizeBytes, Long durationMs, boolean missing,
                                 boolean removed) {

        /** Everything but the two flags, for a file that is present and streamable. */
        public AttachmentView(String id, String kind, String mimeType, Long sizeBytes, Long durationMs) {
            this(id, kind, mimeType, sizeBytes, durationMs, false, false);
        }

        /**
         * An id nothing can describe — no row, no snapshot. Could be storage loss, could be a
         * deletion from before revisions carried a snapshot; the page must not guess which.
         */
        public static AttachmentView unknown(String id) {
            return new AttachmentView(id, null, null, null, null, true, false);
        }

        public boolean isImage() {
            return "IMAGE".equals(kind);
        }

        public boolean isAudio() {
            return "AUDIO".equals(kind);
        }

        public boolean isVideo() {
            return "VIDEO".equals(kind);
        }

        /** Human-readable size for the caption under a thumbnail or player. */
        public String sizeLabel() {
            if (sizeBytes == null) return "";
            if (sizeBytes < 1024) return sizeBytes + " B";
            if (sizeBytes < 1024 * 1024) return Math.round(sizeBytes / 1024.0) + " KB";
            return String.format(Locale.ROOT, "%.1f MB", sizeBytes / (1024.0 * 1024.0));
        }

        /** Size, plus duration when there is one — the single line shown under a tile. */
        public String captionLabel() {
            String duration = durationLabel();
            return duration.isEmpty() ? sizeLabel() : sizeLabel() + " · " + duration;
        }

        /** m:ss for a voice note, empty for anything without a duration. */
        public String durationLabel() {
            if (durationMs == null || durationMs < 0) return "";
            long totalSeconds = Math.round(durationMs / 1000.0);
            return String.format(Locale.ROOT, "%d:%02d", totalSeconds / 60, totalSeconds % 60);
        }
    }

    public List<FormFieldRow> rows(Object formData, List<FieldDefinition> fieldDefs) {
        return rows(formData, fieldDefs, Map.of());
    }

    /**
     * @param attachmentsById metadata for the sheet's attachments, keyed by id. Pass an empty
     *        map to render media fields as a plain count instead of players — used where the
     *        surrounding page has no way to stream the bytes.
     */
    public List<FormFieldRow> rows(Object formData, List<FieldDefinition> fieldDefs,
                                   Map<String, Attachment> attachmentsById) {
        return rows(formData, fieldDefs, attachmentsById, null);
    }

    /**
     * @param logSheetId the round these answers belong to, so a signature that covers the whole
     *                   round can be judged against it; null where there is no live round (a voided
     *                   submission), which shows such a signature as unverified rather than guessed
     */
    public List<FormFieldRow> rows(Object formData, List<FieldDefinition> fieldDefs,
                                   Map<String, Attachment> attachmentsById, Long logSheetId) {
        return rows(formData, fieldDefs, attachmentsById, logSheetId, null);
    }

    public List<FormFieldRow> rows(Object formData, List<FieldDefinition> fieldDefs,
                                   Map<String, Attachment> attachmentsById, Long logSheetId,
                                   Map<String, String> previousByKey) {
        Map<String, Object> data = asMap(formData);
        if (data.isEmpty()) return List.of();

        List<FormFieldRow> rows = new ArrayList<>();
        Map<String, FieldDefinition> defByKey = defsByKey(fieldDefs);
        for (Map.Entry<String, Object> e : data.entrySet()) {
            rows.add(row(e.getKey(), e.getValue(), defByKey.get(e.getKey()), attachmentsById,
                    Set.of(), data, fieldDefs, logSheetId, previousByKey));
        }
        return rows;
    }

    /**
     * Every parameter the sheet's schema defines, answered or not.
     *
     * <h2>Why this is not what {@link #rows} does</h2>
     *
     * {@code rows} walks {@code form_data}, and since V3 that map holds <b>only fields that were
     * actually answered</b> — an unanswered key is absent, not blank. That is deliberate and must
     * stay: it is what stops one supervisor save writing {@code {"Bar": "", "Status": ""}} onto
     * all forty entries of a sheet, and what makes {@code max_severity IS NOT NULL} an exact test
     * for "this entry carries a reading".
     *
     * <p>But it means a display built on those keys can only ever show what was filled. An asset
     * with three of its seven parameters recorded rendered three rows, and the four the operator
     * skipped were <b>indistinguishable from parameters that do not exist</b> — the one question
     * a supervisor is reading the page to answer.
     *
     * <p>So the schema drives the list here, not the data. Every field appears, in the order the
     * class defines ({@code order}), and an unanswered one comes back with a null value —
     * {@link FormFieldRow#isEmpty()} is already true for that and the fragment already renders it
     * as «ثبت نشده».
     *
     * <h2>Keys the schema does not know</h2>
     *
     * Appended after the schema's own fields rather than dropped. A sheet generated before
     * {@code retainKnownKeys} existed, or one whose class lost a field afterwards, can hold a
     * reading whose definition is gone (see {@code roadmap.md} §5). Hiding it because the schema
     * moved on would quietly delete a measurement from the record — the opposite of what this
     * method is for.
     */
    public List<FormFieldRow> allRows(Object formData, List<FieldDefinition> fieldDefs,
                                      Map<String, Attachment> attachmentsById) {
        return allRows(formData, fieldDefs, attachmentsById, (Long) null);
    }

    /** As above, for a live round — see {@link #rows(Object, List, Map, Long)} for {@code logSheetId}. */
    public List<FormFieldRow> allRows(Object formData, List<FieldDefinition> fieldDefs,
                                      Map<String, Attachment> attachmentsById, Long logSheetId) {
        return allRows(formData, fieldDefs, attachmentsById, Set.of(), logSheetId, null);
    }

    /**
     * As {@link #allRows(Object, List, Map, Long)}, and each band popover also names the previous
     * accepted reading of that parameter when {@code previousByKey} has one. A field with no band
     * still has no mark.
     */
    public List<FormFieldRow> allRows(Object formData, List<FieldDefinition> fieldDefs,
                                      Map<String, Attachment> attachmentsById, Long logSheetId,
                                      Map<String, String> previousByKey) {
        return allRows(formData, fieldDefs, attachmentsById, Set.of(), logSheetId, previousByKey, null);
    }

    /**
     * As above, for one round entry, also marking a parameter whose <b>stored</b> cause includes a
     * rate-of-change jump (V41 {@code breach_causes}).
     *
     * <p>Found on sheet 406 (2026-12-13): the asset's row said خطر, and no parameter under it was
     * coloured, because a cell is judged from its band alone and a jump from the previous accepted
     * reading is not a band. {@code RateOfChangeApplier} stored the jump as {@code DANGER} with cause
     * {@code RATE}; this reads that verdict rather than re-judging it — the previous sample that
     * existed when the reading was accepted is not today's.
     */
    public List<FormFieldRow> allRows(Object formData, List<FieldDefinition> fieldDefs,
                                      Map<String, Attachment> attachmentsById, Long logSheetId,
                                      Map<String, String> previousByKey, Map<String, String> breachCauses) {
        return allRows(formData, fieldDefs, attachmentsById, Set.of(), logSheetId, previousByKey, breachCauses);
    }

    private List<FormFieldRow> allRows(Object formData, List<FieldDefinition> fieldDefs,
                                       Map<String, Attachment> attachmentsById,
                                       Set<String> removedIds, Long logSheetId,
                                       Map<String, String> previousByKey) {
        return allRows(formData, fieldDefs, attachmentsById, removedIds, logSheetId, previousByKey, null);
    }

    private List<FormFieldRow> allRows(Object formData, List<FieldDefinition> fieldDefs,
                                       Map<String, Attachment> attachmentsById,
                                       Set<String> removedIds, Long logSheetId,
                                       Map<String, String> previousByKey,
                                       Map<String, String> breachCauses) {
        if (fieldDefs == null || fieldDefs.isEmpty()) {
            return rows(formData, fieldDefs, attachmentsById, logSheetId, previousByKey);
        }
        Map<String, Object> data = asMap(formData);
        List<FormFieldRow> rows = new ArrayList<>();
        Set<String> rendered = new LinkedHashSet<>();
        var asked = com.hnp.backendofflinefirst.domain.FieldDependencies.evaluate(fieldDefs, data);

        for (FieldDefinition fd : fieldDefs) {
            String key = fd.getKey();
            if (key == null || !rendered.add(key)) continue;
            FormFieldRow row = withRateBreach(row(key, data.get(key), fd, attachmentsById, removedIds, data, fieldDefs,
                    logSheetId, previousByKey), previousFor(breachCauses, key));
            rows.add(!data.isEmpty() && row.isEmpty() && !asked.isAsked(fd) ? row.asNotAsked() : row);
        }
        for (Map.Entry<String, Object> e : data.entrySet()) {
            if (rendered.contains(e.getKey())) continue;
            rows.add(withRateBreach(row(e.getKey(), e.getValue(), null, attachmentsById, removedIds, data,
                    fieldDefs, logSheetId, previousByKey), previousFor(breachCauses, e.getKey())));
        }
        return rows;
    }

    /**
     * One field's row, worded exactly as {@link #allRows} words it — for the printed document, which
     * places fields one at a time and must never say anything the record's own page does not.
     *
     * @param formData the answers of the same entry or filing: a gated band is judged against them
     */
    public FormFieldRow fieldRow(FieldDefinition field, Object formData, List<FieldDefinition> fieldDefs,
                                 Map<String, Attachment> attachmentsById, Long logSheetId, String breachCause) {
        Map<String, Object> data = asMap(formData);
        return withRateBreach(row(field.getKey(), data.get(field.getKey()), field, attachmentsById, Set.of(), data,
                fieldDefs, logSheetId, null), breachCause);
    }

    /** What the cell says when the reading jumped further than its rate limit allows. */
    static final String RATE_BREACH_MESSAGE = "تغییر نسبت به قرائت قبلی بیش از حد مجاز است.";

    /**
     * The row, coloured as the stored verdict judged it when its cause includes a rate jump: a jump
     * is {@code DANGER} ({@code RateOfChangeApplier}), alone or on top of a band, and the message
     * says which rule fired. An empty row, or a cause without a jump, is returned as it is.
     */
    static FormFieldRow withRateBreach(FormFieldRow row, String cause) {
        if (row == null || row.isEmpty() || !ReadingBreachCause.includesRate(cause)) {
            return row;
        }
        String band = row.validationMessage();
        String message = band == null || band.isBlank()
                ? RATE_BREACH_MESSAGE
                : band.replaceAll("[.\\s]+$", "") + " و " + RATE_BREACH_MESSAGE;
        return new FormFieldRow(row.label(), row.value(), row.unit(), "text-danger", message,
                row.attachments(), row.bandSummary(), row.lines(), row.helpText());
    }

    private Map<String, FieldDefinition> defsByKey(List<FieldDefinition> fieldDefs) {
        Map<String, FieldDefinition> defByKey = new LinkedHashMap<>();
        if (fieldDefs != null) {
            for (FieldDefinition fd : fieldDefs) {
                if (fd.getKey() != null) {
                    defByKey.put(fd.getKey(), fd);
                }
            }
        }
        return defByKey;
    }

    /**
     * One parameter, rendered.
     *
     * <p>{@code value} is null for a parameter nobody answered, which every branch below has to
     * survive: {@code formatValue(null)} gives the em dash {@code isEmpty()} recognises,
     * {@code resolveAttachments} gives an empty list, and the numeric evaluator is skipped
     * outright — a band cannot be breached by an absent reading, and asking would have coloured
     * every unfilled row as though it had.
     */
    private FormFieldRow row(String key, Object value, FieldDefinition fd,
                             Map<String, Attachment> attachmentsById, Set<String> removedIds,
                             Map<String, Object> siblings, List<FieldDefinition> fieldDefs,
                             Long logSheetId, Map<String, String> previousByKey) {
        String label = fd != null && fd.getLabel() != null ? fd.getLabel() : key;
        String unit = fd != null ? fd.getUnit() : null;

        // Frozen band for the info mark (roadmap §50). Built from this definition — already the
        // class schema with the asset's frozen delta applied by groupByAsset — and from the same
        // entry's answers so a gate can say which state applied. Nothing here for media / location /
        // lookup / signature: those types have no thresholds.
        String band = bandSummaryText(fd, siblings, fieldDefs, previousFor(previousByKey, key));

        String help = fd == null ? null : fd.getHelpText();
        if (fd != null && SignatureValues.isSignatureField(fd.getDataType())) {
            return signatureRow(label, value, attachmentsById, removedIds, siblings, fieldDefs, logSheetId, help);
        }

        if (fd != null && LocationValues.isLocationField(fd.getDataType())) {
            return new FormFieldRow(label, value == null ? null : formatLocation(value), unit,
                    null, null, List.of(), band, List.of(), help);
        }
        if (fd != null && DateTimeValues.isDateTimeField(fd.getDataType())) {
            Long epoch = value == null ? null : DateTimeValues.parseEpoch(value);
            return new FormFieldRow(label, epoch == null ? null : dateUtils.format(epoch), unit,
                    null, null, List.of(), band, List.of(), help);
        }
        // A reference-list answer reads as the label it was recorded with and its code, never by
        // looking the code up again: the item may since have been renamed, retired, anonymised or
        // removed from every device, and the record must still say what was chosen (roadmap §31).
        // An answer stamped INACTIVE or UNKNOWN says so beside it — accepted, but worth a look.
        if (fd != null && com.hnp.backendofflinefirst.domain.LookupValues.isLookupField(fd.getDataType())) {
            String text = value == null ? null : com.hnp.backendofflinefirst.domain.LookupValues.displayOfValue(value);
            if (text == null && value != null) {
                text = formatValue(value);
            }
            return new FormFieldRow(label, text, unit, null, null, List.of(), band, List.of(), help);
        }
        // Roadmap §64: the number the server computed, or «— (reason)» when it could not.
        if (fd != null && com.hnp.backendofflinefirst.domain.CalculationSpec.isCalculated(fd.getDataType())) {
            String text = value == null ? null : com.hnp.backendofflinefirst.domain.CalculatedValues.display(value);
            return new FormFieldRow(label, text, unit, null, null, List.of(), band, List.of(), help);
        }
        if (fd != null && com.hnp.backendofflinefirst.domain.LineGroups.isLines(fd.getDataType())) {
            List<LineReading> readings = lineReadings(value, fd, siblings, attachmentsById, removedIds);
            String summary = readings.isEmpty() ? "—" : readings.size() + " ردیف";
            return new FormFieldRow(label, summary, unit, null, null, List.of(), band, readings, help);
        }
        if (fd != null && com.hnp.backendofflinefirst.domain.UnitValues.isUnitField(fd.getDataType())) {
            String shown = com.hnp.backendofflinefirst.domain.UnitValues.displayOf(value);
            return new FormFieldRow(label, shown == null && value != null ? formatValue(value) : shown, unit, null, null,
                    List.of(), band, List.of(), help);
        }
        if (fd != null && com.hnp.backendofflinefirst.domain.AssetValues.isAssetField(fd.getDataType())) {
            String text = value == null ? null : com.hnp.backendofflinefirst.domain.AssetValues.displayOf(value);
            if (text == null && value != null) {
                text = formatValue(value);
            }
            String note = com.hnp.backendofflinefirst.domain.AssetValues.identificationNote(value);
            return new FormFieldRow(label, note == null ? text : text + " (" + note + ")", unit, null, null, List.of(), band, List.of(), help);
        }
        if (fd != null && AttachmentKind.forFieldDataType(fd.getDataType()) != null) {
            List<AttachmentView> media = value == null
                    ? List.of() : resolveAttachments(value, attachmentsById, removedIds);
            return new FormFieldRow(label, mediaSummary(media), unit, null, null, media, band, List.of(), help);
        }

        String alertClass = null;
        String validationMessage = null;
        if (value != null && fd != null) {
            // Every type, not only numbers: a chosen option may be the alert. Types that have
            // no notion of severity answer OK, so nothing is coloured that should not be.
            // With the row's siblings, so a state-conditioned band colours this cell exactly as
            // the stored verdict judged it. A read-only review that reddened a reading the
            // exception report calls clean would be read as a bug in the report.
            FieldValidationSeverity severity = FieldValidationSupport.evaluateValue(
                    fd.getDataType(), value, fd.getValidation(), siblings);
            if (severity != FieldValidationSeverity.OK) {
                alertClass = FieldValidationSupport.alertClass(severity);
                validationMessage = FieldValidationSupport.messageFa(fd.getDataType(), severity);
            }
        }
        String text = value == null ? null
                : fd != null && FieldValidationSupport.isSelectType(fd.getDataType())
                        ? formatChoice(value, fd.getValidation())
                        : formatValue(value);
        return new FormFieldRow(label, text, unit, alertClass, validationMessage, List.of(), band, List.of(), help);
    }

    /** Popover text for the band info mark, or null when the field has no thresholds to show. */
    private static String bandSummaryText(FieldDefinition fd, Map<String, Object> siblings,
                                          List<FieldDefinition> fieldDefs, String previous) {
        if (fd == null) {
            return null;
        }
        BandSummary summary = BandSummary.of(fd, siblings, fieldDefs).withPrevious(previous);
        return summary.isEmpty() ? null : summary.popoverText();
    }

    /** Case-insensitive: a stored key and a class key can differ only by case. */
    private static String previousFor(Map<String, String> previousByKey, String key) {
        if (previousByKey == null || previousByKey.isEmpty() || key == null) {
            return null;
        }
        String direct = previousByKey.get(key);
        if (direct != null) {
            return direct;
        }
        for (var entry : previousByKey.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(key)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /**
     * A signature (roadmap §32): its drawing, and a caption saying who signed, when, and whether
     * it still vouches for the answers beside it.
     *
     * <p>The verdict is recomputed here from the answers <b>as they are now</b>, against the hash
     * the server stamped when the signature was taken — so a reading corrected after signing shows
     * «امضا پیش از تغییر پاسخ‌ها گرفته شده» instead of the signature quietly vouching for a value
     * the signer never saw. The caption travels in the row's validation slot, which every surface
     * that renders a row (the sheet, the fill page's summary, a revision, a voided submission)
     * already prints under the value — no template had to learn a new kind of row.
     */
    private FormFieldRow signatureRow(String label, Object value, Map<String, Attachment> attachmentsById,
                                      Set<String> removedIds, Map<String, Object> siblings,
                                      List<FieldDefinition> fieldDefs, Long logSheetId, String help) {
        if (value == null || AttachmentReferences.idsOf(value).isEmpty()) {
            return new FormFieldRow(label, null, null, null, null, List.of(), null, List.of(), help);
        }
        List<AttachmentView> media = resolveAttachments(value, attachmentsById, removedIds);
        SignatureValues.State state = signatureVerificationService.verify(logSheetId, value, siblings, fieldDefs);
        boolean coversRound = SignatureValues.scopeOf(value) == SignatureScope.ROUND;
        Long signer = SignatureValues.signedByUserId(value);
        Long at = SignatureValues.signedAt(value);
        StringBuilder caption = new StringBuilder("امضا");
        if (signer != null) {
            caption.append(": ").append(referenceLabelService.userDisplayName(signer));
        }
        if (at != null) {
            caption.append(" · ").append(dateUtils.format(at));
        }
        String alertClass;
        switch (state) {
            case VALID -> alertClass = "text-success";
            case STALE -> {
                alertClass = "text-warning";
                caption.append(coversRound
                        ? " — امضا پیش از تغییر پاسخ‌ها یا مقادیر دارایی‌ها گرفته شده"
                        : " — امضا پیش از تغییر پاسخ‌ها گرفته شده");
            }
            // Signed under NONE: who and when, by design bound to no answer — nothing to warn about.
            case NOT_BOUND -> alertClass = "text-muted";
            default -> {
                alertClass = "text-secondary";
                caption.append(" — امضای تأییدنشده");
            }
        }
        String text = caption.toString();
        return new FormFieldRow(label, text, null, alertClass, text, media, null, List.of(), help);
    }

    /**
     * A choice answer, with every item that is <b>not one of the options</b> marked «دستی»
     * (roadmap §31). «Was it typed?» is answered here, at read time, by asking the vocabulary —
     * nothing about it is stored — so the page tells a reader which answers were chosen from
     * the list and which an operator wrote in, instead of presenting both as if equally vetted.
     *
     * <p>Only when the field <em>has</em> options: a choice field with none accepts anything, and
     * calling all of it «دستی» would say nothing. The separator is «·», never parentheses — an RTL
     * paragraph mirrors those around a Latin answer (AGENTS.md §9c-4).
     */
    private static String formatChoice(Object value, Map<String, Object> validation) {
        List<String> options = FieldValidationSupport.optionList(validation, FieldValidationSupport.KEY_OPTIONS);
        if (options.isEmpty()) {
            return formatValue(value);
        }
        Set<String> known = new java.util.HashSet<>(options);
        java.util.Collection<?> items = value instanceof java.util.Collection<?> c ? c : List.of(value);
        return items.stream()
                .filter(java.util.Objects::nonNull)
                .map(o -> String.valueOf(o).trim())
                .filter(o -> !o.isEmpty())
                .map(o -> known.contains(o) ? o : o + " · دستی")
                .collect(java.util.stream.Collectors.joining("، "));
    }

    /**
     * A superseded value's rows, with what its attachments <em>were</em> filled in from the
     * revision's own snapshot.
     *
     * <p>{@code allRows} resolves attachment ids against the sheet's live rows, and a correction
     * that removed a photo removed those rows too — so the history could only ever say «فایل
     * پیوست در دسترس نیست», which reads exactly like storage having lost the file. The snapshot
     * taken when the revision was written is the only surviving description of what was deleted.
     *
     * <p>The live map still wins where it has the id: an attachment that was merely detached from
     * the field, not deleted, can still be opened, and showing a thumbnail beats showing its size.
     *
     * @param attachmentSnapshot {@code {attachmentId: {kind, mimeType, sizeBytes, durationMs, …}}},
     *        or null for a revision whose value referenced no attachments
     */
    public List<FormFieldRow> revisionRows(Object formData, List<FieldDefinition> fieldDefs,
                                           Map<String, Attachment> attachmentsById,
                                           Map<String, Map<String, Object>> attachmentSnapshot) {
        Map<String, Attachment> resolved = attachmentsById == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(attachmentsById);
        Set<String> removed = new LinkedHashSet<>();
        if (attachmentSnapshot != null) {
            attachmentSnapshot.forEach((id, meta) -> {
                // The live row wins where it still exists: an attachment merely detached from the
                // field can still be opened, and a thumbnail beats a description of one.
                if (resolved.containsKey(id)) return;
                resolved.put(id, fromSnapshot(id, meta));
                removed.add(id);
            });
        }
        // A superseded value has no round of its own to be judged against: a ROUND signature in
        // the history shows as unverified rather than against today's readings.
        return allRows(formData, fieldDefs, resolved, removed, null, null);
    }

    /**
     * Rebuilds just enough of an {@link Attachment} to describe one that no longer exists.
     *
     * <p>Deliberately keeps the real id, so the caption is honest, and carries no storage key —
     * nothing can be streamed from it. What stops the template offering a link is the
     * {@code removed} flag its id carries, not anything on this object: an {@link Attachment}
     * that looks complete would otherwise render as a thumbnail pointing at a 404. What this adds
     * over «در دسترس نیست» is the kind, the size and the duration — enough for a reviewer to know
     * a two-minute voice note was removed rather than a photo.
     *
     * <p>A null or empty {@code meta} still yields a usable row: the id and the removed flag are
     * the part that matters, and a snapshot written by an older build may carry less than this
     * one reads.
     */
    private Attachment fromSnapshot(String id, Map<String, Object> meta) {
        Attachment a = new Attachment();
        a.setId(id);
        if (meta == null) {
            return a;
        }
        Object kind = meta.get("kind");
        if (kind != null) {
            try {
                a.setKind(AttachmentKind.valueOf(String.valueOf(kind)));
            } catch (IllegalArgumentException ignored) {
                // A kind this build does not know. The row still renders as a removed attachment.
            }
        }
        a.setMimeType(asString(meta.get("mimeType")));
        a.setSizeBytes(asLong(meta.get("sizeBytes")));
        a.setDurationMs(asLong(meta.get("durationMs")));
        a.setWidth(asInt(meta.get("width")));
        a.setHeight(asInt(meta.get("height")));
        a.setUploadedAt(asLong(meta.get("uploadedAt")));
        a.setCreatedByUserId(asLong(meta.get("createdByUserId")));
        return a;
    }

    private static String asString(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Long asLong(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    private static Integer asInt(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }

    public List<FormFieldRow> rowsFromJson(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            Map<String, Object> data = objectMapper.readValue(json, new TypeReference<>() {});
            List<FormFieldRow> rows = new ArrayList<>();
            for (Map.Entry<String, Object> e : data.entrySet()) {
                rows.add(new FormFieldRow(e.getKey(), formatValue(e.getValue()), null));
            }
            return rows;
        } catch (Exception ex) {
            return List.of(new FormFieldRow("داده", json, null));
        }
    }

    /** True when the entry has at least one non-blank form value (for UI highlighting). */
    public boolean hasMeaningfulData(Object formData) {
        return FormDataValidationSupport.hasMeaningfulFormData(asMap(formData));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object formData) {
        if (formData == null) return Collections.emptyMap();
        if (formData instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            m.forEach((k, v) -> out.put(String.valueOf(k), v));
            return out;
        }
        if (formData instanceof String s) {
            try {
                return objectMapper.readValue(s, new TypeReference<>() {});
            } catch (Exception ex) {
                return Map.of("raw", s);
            }
        }
        return Map.of("value", String.valueOf(formData));
    }

    /**
     * Turns a field's attachment ids into displayable metadata.
     *
     * <p>Ids that no longer resolve are kept rather than dropped: a reference with no row is a
     * fact worth showing, and silently omitting it would make a partially-restored sheet look
     * complete.
     */
    /**
     * @param removedIds ids described only by a revision's snapshot — the attachment itself is
     *        gone. They render with their kind, size and duration but must never be offered as a
     *        link: the bytes do not exist, and a thumbnail pointing at a 404 is worse than saying
     *        so.
     */
    private static List<AttachmentView> resolveAttachments(
            Object value, Map<String, Attachment> attachmentsById, Set<String> removedIds) {
        List<String> ids = AttachmentReferences.idsOf(value);
        List<AttachmentView> out = new ArrayList<>(ids.size());
        for (String id : ids) {
            Attachment a = attachmentsById.get(id);
            if (a == null) {
                out.add(AttachmentView.unknown(id));
                continue;
            }
            out.add(new AttachmentView(
                    a.getId(),
                    a.getKind() != null ? a.getKind().name() : null,
                    a.getMimeType(),
                    a.getSizeBytes(),
                    a.getDurationMs(),
                    false,
                    removedIds.contains(id)));
        }
        return out;
    }

    /** Fallback text for a media field, used when the page cannot render players. */
    private static String mediaSummary(List<AttachmentView> media) {
        if (media.isEmpty()) return "—";
        return media.size() + " پیوست";
    }

    private List<LineReading> lineReadings(Object value, FieldDefinition group, Map<String, Object> formData,
                                           Map<String, Attachment> attachmentsById, Set<String> removedIds) {
        List<Map<String, Object>> rows = LineGroups.parseRows(value);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Map<String, AssetFieldQueryService.ClassParameter> catalogue = parameterCatalogue(group, formData);
        String valueKey = group == null ? null : LineGroups.valueKey(group.getValidation());
        Map<String, Attachment> files = attachmentsById == null ? Map.of() : attachmentsById;
        Set<String> gone = removedIds == null ? Set.of() : removedIds;
        List<LineReading> readings = new ArrayList<>();
        int index = 0;
        for (Map<String, Object> row : rows) {
            index++;
            if (LineGroups.isBlank(List.of(row))) {
                continue;
            }
            Object label = row.get(LineGroups.PARAMETER_LABEL);
            String parameter = label == null || String.valueOf(label).isBlank()
                    ? "ردیف " + index : String.valueOf(label);
            Object reading = valueKey == null ? null : row.get(valueKey);
            if (reading == null) {
                reading = row.get(LineGroups.VALUE);
            }
            List<String> notes = new ArrayList<>();
            List<AttachmentView> media = new ArrayList<>();
            if (reading == null) {
                for (Map.Entry<String, Object> cell : row.entrySet()) {
                    if (LineGroups.isReservedKey(cell.getKey()) || !answeredCell(cell.getValue())) {
                        continue;
                    }
                    if (reading == null && !AttachmentReferences.looksLikeAttachmentValue(cell.getValue())) {
                        reading = cell.getValue();
                    } else {
                        keepCell(cell.getValue(), notes, media, files, gone);
                    }
                }
            } else {
                for (Map.Entry<String, Object> cell : row.entrySet()) {
                    if (LineGroups.isReservedKey(cell.getKey()) || cell.getKey().equals(valueKey)
                            || !answeredCell(cell.getValue())) {
                        continue;
                    }
                    keepCell(cell.getValue(), notes, media, files, gone);
                }
            }
            if (AttachmentReferences.looksLikeAttachmentValue(reading)) {
                keepCell(reading, notes, media, files, gone);
                reading = null;
            }
            String unit = textOrNull(row.get(LineGroups.PARAMETER_UNIT));
            AssetFieldQueryService.ClassParameter known = catalogue.get(
                    String.valueOf(row.get(LineGroups.PARAMETER_KEY)).toLowerCase(Locale.ROOT));
            String band = textOrNull(row.get(LineGroups.PARAMETER_BAND));
            if (band == null && known != null) {
                String live = FieldValidationSupport.thresholdSummaryFa(known.validation());
                band = live == null || "—".equals(live) ? null : live;
            }
            String tone = "none";
            Object severity = row.get(LineGroups.PARAMETER_SEVERITY);
            if (severity == null && known != null && reading != null) {
                FieldValidationSeverity judged = FieldValidationSupport.evaluateValue(
                        known.dataType(), reading, known.validation(), Map.of());
                severity = judged.name();
            }
            if ("DANGER".equals(severity)) {
                tone = "danger";
            } else if ("WARNING".equals(severity)) {
                tone = "warning";
            } else if ("OK".equals(severity) && band != null) {
                tone = "ok";
            }
            readings.add(new LineReading(
                    parameter,
                    reading == null ? "—" : cellText(reading),
                    unit == null ? "" : unit,
                    band == null ? "" : band,
                    String.join(" · ", notes),
                    tone,
                    media));
        }
        return List.copyOf(readings);
    }

    /**
     * A line cell that holds a file is a thumbnail, not a sentence. {@code String.valueOf} on the
     * stored object prints {@code {ids=[…], type=attachment}}, which is what a reviewer was seeing
     * in place of the photograph.
     */
    private void keepCell(Object value, List<String> notes, List<AttachmentView> media,
                          Map<String, Attachment> attachmentsById, Set<String> removedIds) {
        if (AttachmentReferences.looksLikeAttachmentValue(value)) {
            media.addAll(resolveAttachments(value, attachmentsById, removedIds));
            return;
        }
        notes.add(cellText(value));
    }

    /**
     * The asset's current parameters, so a row saved before the band was stamped — or one whose
     * stamp is missing — still shows the range the machine actually has. A stamped
     * {@code parameterBand} wins over this and is not rewritten here.
     */
    private Map<String, AssetFieldQueryService.ClassParameter> parameterCatalogue(
            FieldDefinition group, Map<String, Object> formData) {
        if (assetFieldQueryService == null || group == null
                || !LineGroups.isAssetParameters(group.getValidation())) {
            return Map.of();
        }
        Object header = formData == null ? null : formData.get(LineGroups.assetFieldKey(group.getValidation()));
        AssetValues.Incoming asset = AssetValues.parse(header);
        if (asset == null || asset.assetId() == null) {
            return Map.of();
        }
        Map<String, AssetFieldQueryService.ClassParameter> byKey = new LinkedHashMap<>();
        for (AssetFieldQueryService.ClassParameter parameter : assetFieldQueryService.parametersOfAsset(asset.assetId())) {
            if (parameter.key() != null) {
                byKey.put(parameter.key().toLowerCase(Locale.ROOT), parameter);
            }
        }
        return byKey;
    }

    private static boolean answeredCell(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof String text) {
            return !text.isBlank();
        }
        if (value instanceof Map<?, ?> map) {
            return !map.isEmpty();
        }
        if (value instanceof List<?> list) {
            return !list.isEmpty();
        }
        return true;
    }

    private static String textOrNull(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static String cellText(Object value) {
        if (value instanceof Map<?, ?> map) {
            Object label = map.get("label");
            if (label != null && !String.valueOf(label).isBlank()) {
                return String.valueOf(label);
            }
        }
        return formatValue(value);
    }

    private static String formatValue(Object v) {
        if (v == null) return "—";
        if (v instanceof Boolean b) return b ? "بله" : "خیر";
        if (com.hnp.backendofflinefirst.domain.CalculatedValues.isStamp(v)) {
            return com.hnp.backendofflinefirst.domain.CalculatedValues.display(v);
        }
        if (v instanceof java.util.Collection<?> c) {
            // A multiselect reading is a list. String.valueOf would print Java's own rendering,
            // brackets and all — "[on, IDLE]" is not something to show an operator.
            return c.stream()
                    .filter(java.util.Objects::nonNull)
                    .map(o -> String.valueOf(o).trim())
                    .filter(o -> !o.isEmpty())
                    .collect(java.util.stream.Collectors.joining("، "));
        }
        return String.valueOf(v);
    }

    /**
     * A coordinate as text.
     *
     * <p>Deliberately not a map link. The panel runs on plant networks with no route to the
     * internet, so a tile server or a maps.google.com link would fail precisely where it is
     * used — and a dead link is worse than plain numbers an operator can read out on the radio.
     */
    private static String formatLocation(Object v) {
        LocationValues.Coordinate coordinate = LocationValues.parse(v);
        if (coordinate == null) return "—";
        StringBuilder sb = new StringBuilder(coordinate.display());
        if (coordinate.accuracyMeters() != null) {
            sb.append(" (±").append(Math.round(coordinate.accuracyMeters())).append(" m)");
        }
        return sb.toString();
    }
}
