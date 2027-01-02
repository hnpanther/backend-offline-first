package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.service.AttachmentReferences;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Server-side validation of submitted {@code formData} against frozen field definitions.
 * <p>
 * Warning and danger ranges are display-only (never block submit). Required fields,
 * type checks, select-option membership and a number field's entry limit
 * ({@code entryRange} / {@code integerOnly}) block submission.
 */
public final class FormDataValidationSupport {

    private static final String MISSING = "required field is missing";

    public record ValidationIssue(String fieldKey, String message) {
        /** Whether this issue is about an answer that is not there, rather than one that is wrong. */
        public boolean isMissing() {
            return MISSING.equals(message);
        }
    }

    private FormDataValidationSupport() {}

    public static List<ValidationIssue> validate(Map<String, Object> formData, List<FieldDefinition> fieldDefs) {
        return validate(formData, fieldDefs, System.currentTimeMillis());
    }

    /**
     * @param now the clock a datetime field's relative window is judged against: recording time
     *            for offline mobile forms, server time for panel writes, or a fixed test instant
     */
    public static List<ValidationIssue> validate(Map<String, Object> formData, List<FieldDefinition> fieldDefs,
                                                long now) {
        if (fieldDefs == null || fieldDefs.isEmpty()) {
            return List.of();
        }
        List<ValidationIssue> issues = new ArrayList<>();
        FieldDependencies.State state = FieldDependencies.evaluate(fieldDefs, formData);
        for (FieldDefinition field : fieldDefs) {
            // A field nobody was asked is neither missing nor wrong; what came for it is not stored.
            if (field == null || field.getKey() == null || field.getKey().isBlank() || !state.isAsked(field)) {
                continue;
            }
            Object value = formData != null ? formData.get(field.getKey()) : null;
            validateField(field, state.isRequired(field), value, issues, now);
        }
        return issues;
    }

    /**
     * The fields that must be answered and are not, with the same idea of «required» and of «answered» as
     * {@link #validate}. A line group is judged by its rows there, never here.
     */
    public static List<FieldDefinition> missingRequired(Map<String, Object> formData, List<FieldDefinition> fieldDefs) {
        if (fieldDefs == null) {
            return List.of();
        }
        FieldDependencies.State state = FieldDependencies.evaluate(fieldDefs, formData);
        return fieldDefs.stream().filter(field -> {
            if (field == null || field.getKey() == null || !state.isRequired(field)
                    || CalculationSpec.isCalculated(field.getDataType()) || LineGroups.isLines(field.getDataType())) {
                return false;
            }
            return isBlank(formData == null ? null : formData.get(field.getKey()),
                    field.getDataType() == null ? "text" : field.getDataType());
        }).toList();
    }

    /**
     * Validates an entry only when the operator actually entered data for it.
     * Completely blank assets on a multi-asset log sheet are allowed.
     */
    public static List<ValidationIssue> validateFilledEntry(Map<String, Object> formData,
                                                            List<FieldDefinition> fieldDefs) {
        return validateFilledEntry(formData, fieldDefs, System.currentTimeMillis());
    }

    public static List<ValidationIssue> validateFilledEntry(Map<String, Object> formData,
                                                            List<FieldDefinition> fieldDefs, long now) {
        if (!hasMeaningfulFormData(formData)) {
            return List.of();
        }
        return validate(formData, fieldDefs, now);
    }

    /**
     * Validates a round that is still being walked: everything answered so far, and nothing
     * about what is still missing.
     *
     * <p><b>Required fields are not checked, and that is the entire difference from
     * {@link #validateFilledEntry}.</b> A progress push reports a partial round by definition —
     * the operator is standing at asset seven of forty — so judging it against "every required
     * field is present" would refuse every push until the last one. What it does still check is
     * the shape of the answers that <em>are</em> there: a number that is not a number, a select
     * value outside its options, media inlined as bytes instead of ids. Those are client bugs,
     * they would be refused at submit anyway, and letting them into {@code form_data} early
     * would mean the supervisor's live view showed values the final submission then rejects.
     *
     * <p>Blank fields are skipped rather than reported, which also makes this safe for an
     * operator who clears an answer: a clear is a real edit and has to keep working, and the
     * blank it produces is not an error until submit time.
     */
    public static List<ValidationIssue> validatePartialEntry(Map<String, Object> formData,
                                                             List<FieldDefinition> fieldDefs) {
        return validatePartialEntry(formData, fieldDefs, System.currentTimeMillis());
    }

    public static List<ValidationIssue> validatePartialEntry(Map<String, Object> formData,
                                                             List<FieldDefinition> fieldDefs, long now) {
        if (fieldDefs == null || fieldDefs.isEmpty() || formData == null || formData.isEmpty()) {
            return List.of();
        }
        List<ValidationIssue> issues = new ArrayList<>();
        FieldDependencies.State state = FieldDependencies.evaluate(fieldDefs, formData);
        for (FieldDefinition field : fieldDefs) {
            if (field == null || field.getKey() == null || field.getKey().isBlank() || !state.isAsked(field)) {
                continue;
            }
            Object value = formData.get(field.getKey());
            String dataType = field.getDataType() != null ? field.getDataType() : "text";
            if (isBlank(value, dataType)) {
                continue;
            }
            validateAnsweredValue(field, value, dataType, issues, now, false);
        }
        return issues;
    }

    /**
     * Keeps only keys that exist in {@code fieldDefs}. Unknown client keys are dropped so
     * persisted formData stays aligned with the frozen snapshot.
     * <p>
     * When {@code fieldDefs} is {@code null}, empty, or has no usable keys, the result is an
     * empty map — an empty schema means no fields are allowed (not “accept anything”).
     *
     * <p>Attachment fields are additionally <b>normalised to the canonical reference object</b>
     * on the way through. Both parsers accept the looser shapes a client may send (a bare array
     * of ids, a single id as text), but what gets persisted should not depend on which client
     * wrote it — the web fill form posts repeated inputs while the app posts an object, and a
     * report reading the column later should not have to care. Idempotent: canonical in,
     * canonical out.
     */
    public static Map<String, Object> retainKnownKeys(Map<String, Object> formData,
                                                      List<FieldDefinition> fieldDefs) {
        if (formData == null) {
            return null;
        }
        if (fieldDefs == null || fieldDefs.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Set<String> allowed = new LinkedHashSet<>();
        for (FieldDefinition field : fieldDefs) {
            if (field != null && field.getKey() != null && !field.getKey().isBlank()) {
                allowed.add(field.getKey());
            }
        }
        if (allowed.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Map<String, FieldDefinition> defByKey = new LinkedHashMap<>();
        for (FieldDefinition field : fieldDefs) {
            if (field != null && field.getKey() != null && !field.getKey().isBlank()) {
                defByKey.put(field.getKey(), field);
            }
        }

        Map<String, Object> retained = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : formData.entrySet()) {
            if (entry.getKey() == null || !allowed.contains(entry.getKey())) {
                continue;
            }
            FieldDefinition def = defByKey.get(entry.getKey());
            // Before the attachment branch: a signature IS an attachment for storage, but its
            // value carries more than ids, and that branch would flatten it to a photo reference.
            // Only the ids and the device time survive from a client — SignatureValues.stamp
            // adds the signer and the hash on the write path.
            if (def != null && SignatureValues.isSignatureField(def.getDataType())) {
                Map<String, Object> signature = SignatureValues.canonicalIncoming(entry.getValue());
                if (signature != null) {
                    retained.put(entry.getKey(), signature);
                }
                continue;
            }
            if (def != null && AttachmentKind.forFieldDataType(def.getDataType()) != null) {
                retained.put(entry.getKey(),
                        AttachmentReferences.toValue(AttachmentReferences.idsOf(entry.getValue())));
                continue;
            }
            if (def != null && LocationValues.isLocationField(def.getDataType())) {
                LocationValues.Coordinate coordinate = LocationValues.parse(entry.getValue());
                // An unparseable value is dropped rather than normalised into a fake coordinate;
                // the validator above is what reports it, and this keeps junk out of the column.
                if (coordinate != null) {
                    retained.put(entry.getKey(), LocationValues.toValue(coordinate));
                }
                continue;
            }
            if (def != null && DateTimeValues.isDateTimeField(def.getDataType())) {
                Map<String, Object> instant = DateTimeValues.canonical(entry.getValue());
                if (instant != null) {
                    retained.put(entry.getKey(), instant);
                }
                continue;
            }
            retained.put(entry.getKey(), entry.getValue());
        }
        return retained;
    }

    /**
     * Whether one stored value counts as an <b>answer</b>.
     *
     * <p><b>This is the single definition of "the operator answered this field", and everything
     * that needs the question must call it.</b> The rule used to exist in several places with
     * slightly different meanings, and one of them — the PWA merge asking
     * {@code Object.keys(formData).length > 0}, i.e. key presence rather than value presence —
     * cost real readings: once an entry held {@code {"Bar": "", "Status": ""}} that test was
     * permanently true, so the device's blank copy won every merge and then overwrote the
     * server's values. See V4's header for the full chain.
     *
     * <p>Not an answer: {@code null}, a blank or whitespace-only string, an empty collection,
     * and an attachment reference carrying no ids — the last one because
     * {@link AttachmentReferences#toValue} always produces the wrapper object, so an emptied
     * photo field is a non-empty {@code Map} that means "nothing attached".
     *
     * <p>An answer: everything else, explicitly including {@code 0} and {@code false}. A reading
     * of zero is a reading.
     */
    public static boolean isAnswered(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof String s) {
            return !s.isBlank();
        }
        if (value instanceof Collection<?> c) {
            return !c.isEmpty();
        }
        if (value instanceof Map<?, ?> m) {
            // Only the attachment wrapper is judged by its contents; any other object (a
            // location coordinate, say) is an answer by virtue of existing.
            Object ids = m.get(AttachmentReferences.IDS_KEY);
            if (ids instanceof Collection<?> c) {
                return !c.isEmpty();
            }
            return !m.isEmpty();
        }
        return true;
    }

    /**
     * The same map with every unanswered key removed, so an untouched asset stores {@code {}}.
     *
     * <p>Applied by <b>both</b> write paths before persisting. The web fill form posts every
     * entry of the sheet on every save and the mobile submit resends every entry on the device,
     * so without this a single save writes blank keys onto assets nobody has opened — which is
     * exactly how the damage V4 repairs was created.
     *
     * <p>Clearing a field still works and still means what it says: the key disappears, and
     * {@link #isAnswered} treats an absent key and a blank one identically anyway.
     *
     * @return a new map; {@code null} in, {@code null} out
     */
    public static Map<String, Object> answeredOnly(Map<String, Object> formData) {
        if (formData == null) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : formData.entrySet()) {
            if (entry.getKey() != null && isAnswered(entry.getValue())) {
                out.put(entry.getKey(), entry.getValue());
            }
        }
        return out;
    }

    /** Whether an entry holds any answer at all. Delegates to {@link #isAnswered}. */
    public static boolean hasMeaningfulFormData(Map<String, Object> formData) {
        if (formData == null || formData.isEmpty()) {
            return false;
        }
        for (Object value : formData.values()) {
            if (isAnswered(value)) {
                return true;
            }
        }
        return false;
    }

    public static String formatIssues(Long assetId, List<ValidationIssue> issues) {
        return formatIssues(assetId, null, null, issues);
    }

    /**
     * Builds a server-side validation message. Prefer human-readable asset name/code so web
     * operators can match the alert to the fill-page cards (not just opaque asset ids).
     */
    public static String formatIssues(Long assetId,
                                      String assetName,
                                      String assetCode,
                                      List<ValidationIssue> issues) {
        if (issues == null || issues.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder("Form data validation failed (");
        sb.append(describeAsset(assetId, assetName, assetCode)).append("): ");
        for (int i = 0; i < issues.size(); i++) {
            if (i > 0) {
                sb.append("; ");
            }
            ValidationIssue issue = issues.get(i);
            sb.append("field '").append(issue.fieldKey()).append("': ").append(issue.message());
        }
        return sb.toString();
    }

    static String describeAsset(Long assetId, String assetName, String assetCode) {
        boolean hasName = assetName != null && !assetName.isBlank();
        boolean hasCode = assetCode != null && !assetCode.isBlank();
        if (hasName && hasCode) {
            return "asset '" + assetName.trim() + "' / " + assetCode.trim();
        }
        if (hasName) {
            return "asset '" + assetName.trim() + "'";
        }
        if (hasCode) {
            return "asset '" + assetCode.trim() + "'";
        }
        return "assetId=" + assetId;
    }

    private static void validateField(FieldDefinition field, boolean required, Object value,
                                      List<ValidationIssue> issues, long now) {
        String key = field.getKey();
        String display = fieldDisplayName(field);
        String dataType = field.getDataType() != null ? field.getDataType() : "text";
        if (CalculationSpec.isCalculated(dataType)) {
            // Whatever a client sent here is discarded and the server's value stamped in its place
            // (CalculatedValues) — never refused, so an older app's round is still delivered.
            return;
        }

        boolean lines = LineGroups.isLines(dataType);
        if (!lines && required && isBlank(value, dataType)) {
            issues.add(new ValidationIssue(display, MISSING));
            return;
        }
        if (!lines && isBlank(value, dataType)) {
            return;
        }
        if (lines && isBlank(value, dataType)
                && !required && LineGroups.minRows(field.getValidation()) == 0) {
            return;
        }
        validateAnsweredValue(field, value, dataType, issues, now, true);
    }

    /**
     * The half of {@link #validateField} that judges an answer rather than its absence.
     *
     * <p>Split out so {@link #validatePartialEntry} can reuse it verbatim instead of restating
     * the type switch. A second copy of this switch would eventually accept, on one path only, a
     * value the other refuses — and the two paths write to the same column.
     */
    private static void validateAnsweredValue(FieldDefinition field, Object value, String dataType,
                                              List<ValidationIssue> issues, long now, boolean complete) {
        String display = fieldDisplayName(field);
        switch (dataType) {
            case "image", "audio", "video" -> validateAttachment(display, value, issues);
            case "signature" -> validateSignature(display, value, issues);
            case "location" -> validateLocation(display, value, issues);
            case DateTimeValues.TYPE_VALUE -> validateDateTime(display, value, field.getValidation(), issues, now);
            case "number" -> validateNumber(display, value, field.getValidation(), issues);
            case "select" -> validateSelect(display, value, field.getValidation(), false, issues);
            case "multiselect" -> validateSelect(display, value, field.getValidation(), true, issues);
            case "checkbox" -> validateCheckbox(display, value, issues);
            case LookupValues.TYPE_SINGLE -> validateLookup(display, value, false, issues);
            case LookupValues.TYPE_MULTI -> validateLookup(display, value, true, issues);
            case AssetValues.TYPE -> validateAsset(display, value, issues);
            case UnitValues.TYPE -> {
                if (UnitValues.idOf(value) == null) {
                    issues.add(new ValidationIssue(display, "unit is not readable"));
                }
            }
            case CalculationSpec.DATA_TYPE -> {
                // Discarded and recomputed by the server (CalculatedValues), never judged.
            }
            case LineGroups.TYPE -> {
                boolean enforceMinimum = complete
                        && (field.isRequired() || LineGroups.minRows(field.getValidation()) > 0);
                for (String problem : LineGroups.shapeProblems(field.getValidation(), value, enforceMinimum)) {
                    issues.add(new ValidationIssue(display, problem));
                }
            }
            case "text", "textarea" -> validateFreeText(display, value, issues);
            default -> {
                // date and older types: the required check above, plus the same ceiling on a
                // string, so no type in this branch can carry an unbounded value.
                if (value instanceof String s && codePoints(s) > MAX_FREE_TEXT_LENGTH) {
                    issues.add(new ValidationIssue(display, "must be at most " + MAX_FREE_TEXT_LENGTH + " characters"));
                }
            }
        }
    }

    /**
     * The longest free-text answer the server keeps, in characters (roadmap §62, 2026-12-12).
     *
     * <p>Until then a {@code text} or {@code textarea} answer was checked for presence only, so a
     * client holding the sync permission could store tens of megabytes, or a nested object, in one
     * answer of {@code form_data} — and every bundle, report page, export and integration-API page
     * would then read it. The longest real answers measured were 151 characters in a round and 347
     * in a filing, so 8,000 refuses nothing an operator types; the panel and the tablet stop typing
     * at the same number, so the refusal is reached only by a client that ignores them.
     */
    public static final int MAX_FREE_TEXT_LENGTH = 8_000;

    /**
     * A free-text answer is one scalar — a string, or a number or boolean an older client sent
     * as one — never an object or a list, and at most {@link #MAX_FREE_TEXT_LENGTH} characters.
     */
    private static void validateFreeText(String display, Object value, List<ValidationIssue> issues) {
        if (value instanceof Map<?, ?> || value instanceof Collection<?> || value instanceof Object[]) {
            issues.add(new ValidationIssue(display, "must be plain text"));
            return;
        }
        if (value instanceof String s && codePoints(s) > MAX_FREE_TEXT_LENGTH) {
            issues.add(new ValidationIssue(display, "must be at most " + MAX_FREE_TEXT_LENGTH + " characters"));
        }
    }

    private static int codePoints(String s) {
        return s.codePointCount(0, s.length());
    }

    /**
     * An attachment field's value must be a reference, never the media itself.
     *
     * <p>The only failure worth rejecting here is a client that tried to inline the bytes —
     * a base64 blob in {@code form_data} would bloat every subsequent read of this sheet. A
     * well-formed reference holding no ids is not an error at this point: emptiness is what
     * the required check above already covers.
     */
    private static void validateAttachment(String display, Object value, List<ValidationIssue> issues) {
        if (value instanceof String s && s.length() > 512) {
            issues.add(new ValidationIssue(display, "attachment must be sent as ids, not inline data"));
            return;
        }
        if (AttachmentReferences.looksLikeAttachmentValue(value)
                || value instanceof Map<?, ?> || value instanceof Collection<?> || value instanceof String) {
            // The canonical object, plus the shapes an older client may have stored: a bare
            // array of ids, or a single id as text.
            return;
        }
        // Anything else — a number, a boolean — is not a reference. It would stringify into a
        // plausible-looking id ("42") that can never resolve, and would satisfy the required
        // check above while leaving the field genuinely unanswered.
        issues.add(new ValidationIssue(display, "attachment value is not a valid reference"));
    }

    /**
     * A signature names <b>exactly one</b> drawing (roadmap §32) — the ceiling the roadmap gives
     * it, enforced on the value rather than on the upload rows, which are allowed a little room
     * so a re-signed field is not refused (see {@code SignatureValues.MAX_UPLOADS_PER_FIELD}).
     * Same refusal of inline bytes as any attachment.
     */
    private static void validateSignature(String display, Object value, List<ValidationIssue> issues) {
        int before = issues.size();
        validateAttachment(display, value, issues);
        if (issues.size() > before) {
            return;
        }
        if (AttachmentReferences.idsOf(value).size() != 1) {
            issues.add(new ValidationIssue(display, "a signature holds exactly one drawing"));
        }
    }

    /**
     * A location field must hold a usable WGS-84 coordinate.
     *
     * <p>Rejected rather than stored-as-is, because a coordinate outside the world's bounds is
     * not a degraded reading, it is corruption — and once written it would be indistinguishable
     * from a real place on every screen and report that shows it afterwards.
     */
    private static void validateLocation(String display, Object value, List<ValidationIssue> issues) {
        if (LocationValues.parse(value) == null) {
            issues.add(new ValidationIssue(display, "location must hold a valid lat/lng coordinate"));
        }
    }

    /**
     * A datetime field must hold a usable calendar instant (epoch millis in range, or the
     * panel picker's {@code yyyy-MM-dd'T'HH:mm} in Asia/Tehran).
     *
     * <p>Rejected rather than stored-as-is: a corrupted payload that later formats as a
     * plausible Jalali date is worse than a refusal the operator can correct.
     */
    private static void validateDateTime(String display, Object value, Map<String, Object> validation,
                                        List<ValidationIssue> issues, long now) {
        Long epoch = DateTimeValues.parseEpoch(value);
        if (epoch == null) {
            issues.add(new ValidationIssue(display, "datetime must hold a valid date and time"));
            return;
        }
        String violation = FieldValidationSupport.dateTimeBoundsViolation(epoch, validation, now);
        if (violation != null) {
            issues.add(new ValidationIssue(display, violation));
        }
    }

    private static String fieldDisplayName(FieldDefinition field) {
        if (field.getLabel() != null && !field.getLabel().isBlank()) {
            return field.getLabel().trim();
        }
        return field.getKey();
    }

    /**
     * A number must be a number — and, when the field declares an entry limit (roadmap §40),
     * inside it and whole if it must be whole.
     *
     * <p>The limit is checked here, in the one place every write path already passes through:
     * the panel's per-asset and whole-sheet saves, the round-level questions, a tablet's progress
     * push and its final submission. A tablet refused here gets {@code VALIDATION_ERROR}, which
     * is the one outcome the app answers with «correct and resubmit», so the operator fixes the
     * value instead of losing the round. A current tablet refuses it at entry and never sends it.
     *
     * <p>Warning and danger bands are <b>not</b> checked here and never refuse: they are judged
     * by {@code EntrySeverityEvaluator} on the stored value. A limit and a band are different
     * questions — what is possible, and what is normal.
     */
    private static void validateNumber(String key, Object value, Map<String, Object> validation,
                                       List<ValidationIssue> issues) {
        Double number = DecimalText.toDouble(value);
        if (number == null) {
            issues.add(new ValidationIssue(key, "must be a number"));
            return;
        }
        String violation = FieldValidationSupport.entryLimitViolation(number, validation);
        if (violation != null) {
            issues.add(new ValidationIssue(key, violation));
        }
    }

    private static void validateSelect(String key, Object value, Map<String, Object> validation,
                                       boolean multi, List<ValidationIssue> issues) {
        List<String> options = selectOptions(validation);
        if (options.isEmpty()) {
            return;
        }
        Set<String> allowed = new LinkedHashSet<>(options);
        // Roadmap §31: a field the administrator opened to free entry accepts a typed answer —
        // but only a short, single-line phrase. The server is the boundary whatever a client
        // offered, and without the flag nothing about this check changes.
        boolean allowCustom = FieldValidationSupport.allowsCustom(validation);
        if (multi) {
            Collection<?> values = asCollection(value);
            if (values.isEmpty()) {
                return;
            }
            for (Object item : values) {
                if (item == null || !acceptable(String.valueOf(item).trim(), allowed, allowCustom)) {
                    issues.add(new ValidationIssue(key, "has an invalid option"));
                    return;
                }
            }
            return;
        }
        if (!(value instanceof String) && !(value instanceof Number) && !(value instanceof Boolean)) {
            // An object or an array where one choice belongs would otherwise be judged by its
            // toString(); with free entry on, that string could even pass.
            issues.add(new ValidationIssue(key, "has an invalid option"));
            return;
        }
        if (!acceptable(String.valueOf(value).trim(), allowed, allowCustom)) {
            issues.add(new ValidationIssue(key, "has an invalid option"));
        }
    }

    /**
     * A listed option always; a typed one only when the field allows it and it is a plausible
     * answer — non-empty, at most {@link FieldValidationSupport#MAX_CUSTOM_OPTION_LENGTH}
     * characters, and free of control characters (a newline or a NUL in a «choice» is a payload,
     * not an answer, and every export and report renders this text verbatim).
     */
    private static boolean acceptable(String text, Set<String> allowed, boolean allowCustom) {
        if (allowed.contains(text)) {
            return true;
        }
        if (!allowCustom || text.isEmpty()
                || text.codePointCount(0, text.length()) > FieldValidationSupport.MAX_CUSTOM_OPTION_LENGTH) {
            return false;
        }
        return text.codePoints().noneMatch(Character::isISOControl);
    }

    /**
     * A lookup answer must be readable as codes — and only its <b>shape</b> is judged here.
     *
     * <p>Whether a code is in its list is deliberately <em>not</em> a refusal (roadmap §31,
     * decided 2026-11-14): an item deactivated this morning was active when a tablet filled the
     * round offline last night, and a code typed in code-only mode is resolved at sync. Those are
     * stamped {@code INACTIVE} / {@code UNKNOWN} by {@code LookupAnswerService} and flagged, never
     * refused — an operator cannot repair a refused offline submission. What is refused is what no
     * client following the contract can send: a value that is not codes, a code that could never be
     * an item's, a free-text answer with no code, or more than one choice on a single lookup.
     */
    private static void validateAsset(String key, Object value, List<ValidationIssue> issues) {
        if (AssetValues.parse(value) == null) {
            issues.add(new ValidationIssue(key, "asset value must identify one piece of equipment"));
        }
    }

    private static void validateLookup(String key, Object value, boolean multi, List<ValidationIssue> issues) {
        List<LookupValues.Choice> choices = LookupValues.parseIncoming(value);
        if (choices == null) {
            issues.add(new ValidationIssue(key, "is not a valid choice from its list"));
            return;
        }
        if (!multi && choices.size() > 1) {
            issues.add(new ValidationIssue(key, "takes one choice only"));
            return;
        }
        if (choices.size() > LookupValues.MAX_CHOICES) {
            issues.add(new ValidationIssue(key, "has too many choices"));
        }
    }

    private static void validateCheckbox(String key, Object value, List<ValidationIssue> issues) {
        if (value instanceof Boolean) {
            return;
        }
        String text = String.valueOf(value).trim().toLowerCase();
        if ("true".equals(text) || "false".equals(text) || "1".equals(text) || "0".equals(text)) {
            return;
        }
        issues.add(new ValidationIssue(key, "must be a boolean value"));
    }

    @SuppressWarnings("unchecked")
    private static List<String> selectOptions(Map<String, Object> validation) {
        if (validation == null || !validation.containsKey(FieldValidationSupport.KEY_OPTIONS)) {
            return List.of();
        }
        Object raw = validation.get(FieldValidationSupport.KEY_OPTIONS);
        if (!(raw instanceof Collection<?> collection)) {
            return List.of();
        }
        List<String> options = new ArrayList<>();
        for (Object item : collection) {
            if (item != null) {
                String option = String.valueOf(item).trim();
                if (!option.isEmpty()) {
                    options.add(option);
                }
            }
        }
        return options;
    }

    private static Collection<?> asCollection(Object value) {
        if (value instanceof Collection<?> collection) {
            return collection;
        }
        if (value instanceof Object[] array) {
            return List.of(array);
        }
        if (value == null) {
            return List.of();
        }
        return List.of(value);
    }

    private static boolean isBlank(Object value, String dataType) {
        if (value == null) {
            return true;
        }
        if (LineGroups.isLines(dataType)) {
            return LineGroups.isBlank(value);
        }
        if (value instanceof String s) {
            return s.isBlank();
        }
        if (value instanceof Collection<?> c) {
            return c.isEmpty();
        }
        if (LookupValues.isLookupField(dataType)) {
            // Unreadable is NOT blank: it must reach validateLookup and be refused, rather than
            // pass a required check as «nothing was sent».
            List<LookupValues.Choice> choices = LookupValues.parseIncoming(value);
            return choices != null && choices.isEmpty();
        }
        if (AssetValues.isAssetField(dataType)) {
            AssetValues.Incoming incoming = AssetValues.parse(value);
            return incoming != null && incoming.isBlank();
        }
        if ("location".equals(dataType)) {
            // A well-formed but empty {"type":"location"} is exactly as unanswered as a null —
            // which is what the control produces before the operator presses "capture".
            return LocationValues.parse(value) == null;
        }
        if (DateTimeValues.TYPE_VALUE.equals(dataType)) {
            return DateTimeValues.parseEpoch(value) == null;
        }
        if ("image".equals(dataType) || "audio".equals(dataType) || "video".equals(dataType)
                || "signature".equals(dataType)) {
            // "Answered" means at least one attachment id — a reference object with an empty
            // list is exactly as unanswered as a null.
            return AttachmentReferences.idsOf(value).isEmpty();
        }
        if ("checkbox".equals(dataType)) {
            if (value instanceof Boolean b) {
                return !b;
            }
            String text = String.valueOf(value).trim().toLowerCase();
            return text.isEmpty() || "false".equals(text) || "0".equals(text);
        }
        return false;
    }
}
