package com.hnp.backendofflinefirst.domain;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One stage a verifier records against a valid filing after looking it up (V75) — «شروع کار»,
 * «پایان کار», «تست گاز مجدد» — with the fields filled at that stage. Stored inside
 * {@code form_definitions.verification_profile} as {@code stages}, and read as it is today at each
 * lookup and each use: a stage added this afternoon is offered at the next scan.
 *
 * <h2>Why a stage owns its own fields instead of naming the form's fields</h2>
 * A filing is approved as it stands, and an approved filing's answers are not edited afterwards:
 * the supervisor signed what the issuer wrote. What happens to the permit later — when the work
 * started, who saw the gas test, a photograph of the closed site — is recorded beside it, by the
 * people at the site, each time under its own name and server time. So a stage's values belong to
 * the use, and each use keeps a copy of the field labels it was given ({@code stage_fields}), so it
 * reads the same after the administrator renames or removes a field.
 *
 * <h2>The rules a stage carries</h2>
 * <ul>
 *   <li>{@code once} — recorded at most once per filing («شروع کار» twice is a mistake).</li>
 *   <li>{@code requires} — the label of an earlier stage that must already be recorded
 *       («پایان کار» after «شروع کار»). Only an earlier one, so the rules cannot form a loop.</li>
 *   <li>{@code closes} — recording it closes the filing: every later lookup answers «بسته شده»,
 *       shows what was recorded and authorises nothing more. A closing stage is always once.</li>
 *   <li>{@code blockedAfterDanger} — the label of an earlier stage that measures something: while a
 *       number it recorded last is in its danger band, this stage waits («ادامهٔ کار» after a bad
 *       «تست گاز مجدد»). The filing stays valid; a reading revokes nothing.</li>
 * </ul>
 * A stage is identified by its label: renaming one starts it afresh for {@code once} and
 * {@code requires}, which the editor says.
 *
 * <h2>Limits of a number field</h2>
 * A number field may carry the entry range and the warning and danger bands of a form's number field,
 * in the same shape and built by the same code ({@link FieldValidationSupport}). A value outside the
 * entry range is refused, being impossible; one outside a band is recorded and marked, being the
 * measurement that must not be lost. The severity is judged once, by the server, and kept beside the
 * bands in the use's {@code stage_fields}: a band edited later never re-judges an old use.
 *
 * <h2>The field types (V75, widened 2026-12-20)</h2>
 * A stage field takes the form's own value shapes, so whatever reads a form's answers reads a
 * stage's: a reference-list choice is {@code {code,label,state}} ({@link LookupValues}), an asset is
 * {@link AssetValues#resolved}, a time is epoch milliseconds. Files — photographs, a video, a sound
 * recording, a drawn signature — are uploaded first, owned by the lookup, and claimed by the use
 * that names them ({@link #isFileType}). A stage is recorded online only, so a reference list and
 * the asset register are searched on the server through the lookup ({@code
 * FormVerificationService.searchStageList} / {@code searchStageAssets}) rather than carried to the
 * tablet, and a choice the server does not hold as active now is refused rather than flagged: the
 * person is still on the screen and can choose again. A signature carries no hash of what it
 * covers: a use is written once and never edited, so the drawing is bound to the use's own person
 * and server time by being in the same row.
 */
public record VerificationStage(String label, boolean once, String requires, boolean closes,
                                String blockedAfterDanger, List<StageField> fields) {

    public static final int MAX_STAGES = 8;
    public static final int MAX_FIELDS = 8;
    public static final int MAX_LABEL = 100;
    public static final int MAX_OPTIONS = 30;
    public static final int MAX_PHOTOS_PER_FIELD = 3;
    public static final int MAX_TEXT = 500;
    public static final int MAX_TEXTAREA = 2000;

    public static final String DATETIME = "datetime";
    public static final String TEXT = "text";
    public static final String TEXTAREA = "textarea";
    public static final String NUMBER = "number";
    public static final String CHECKBOX = "checkbox";
    public static final String SELECT = "select";
    public static final String LOOKUP = "lookup";
    public static final String LOOKUP_MULTI = "lookupmulti";
    public static final String ASSET = "asset";
    /** The editor's value for an asset field that finds only the issuing unit's assets. */
    public static final String UNIT_ASSETS = "UNIT";
    public static final String IMAGE = "image";
    public static final String VIDEO = "video";
    public static final String AUDIO = "audio";
    public static final String SIGNATURE = "signature";

    /** Choices a «چند انتخاب از فهرست مرجع» field may hold — «پرسنل انجام‌دهنده» of one job. */
    public static final int MAX_LOOKUP_CHOICES = 20;

    /** The closed set of field types a stage may have, in the editor's order, with their names. */
    public static final Map<String, String> FIELD_TYPES;

    static {
        Map<String, String> types = new LinkedHashMap<>();
        types.put(DATETIME, "تاریخ و ساعت");
        types.put(TEXT, "متن کوتاه");
        types.put(TEXTAREA, "متن بلند");
        types.put(NUMBER, "عدد");
        types.put(CHECKBOX, "بله / خیر");
        types.put(SELECT, "انتخاب از فهرست");
        types.put(LOOKUP, "انتخاب از فهرست مرجع");
        types.put(LOOKUP_MULTI, "چند انتخاب از فهرست مرجع");
        types.put(ASSET, "تجهیز");
        types.put(IMAGE, "عکس");
        types.put(VIDEO, "ویدئو");
        types.put(AUDIO, "صدا");
        types.put(SIGNATURE, "امضا");
        FIELD_TYPES = java.util.Collections.unmodifiableMap(types);
    }

    /** Whether a field of this type holds files uploaded before the use (and claimed by it). */
    public static boolean isFileType(String type) {
        return IMAGE.equals(type) || VIDEO.equals(type) || AUDIO.equals(type) || SIGNATURE.equals(type);
    }

    /** Whether a field of this type names an item of a reference list. */
    public static boolean isLookupType(String type) {
        return LOOKUP.equals(type) || LOOKUP_MULTI.equals(type);
    }

    /** The attachment kind a file field stores; a signature is a drawn PNG. Null for any other type. */
    public static AttachmentKind fileKind(String type) {
        if (IMAGE.equals(type) || SIGNATURE.equals(type)) return AttachmentKind.IMAGE;
        if (VIDEO.equals(type)) return AttachmentKind.VIDEO;
        if (AUDIO.equals(type)) return AttachmentKind.AUDIO;
        return null;
    }

    /** How many files one use may name for a field: three photographs, one of anything else. */
    public static int maxFiles(String type) {
        return IMAGE.equals(type) ? MAX_PHOTOS_PER_FIELD : 1;
    }

    /**
     * One field filled at a stage. {@code key} is stable across edits of the same row; {@code list}
     * is the reference list's code for a lookup field and null otherwise. {@code unitAssetsOnly}
     * narrows an asset field to the unit that issued the filing, with the units below it; without it
     * the field finds every active asset of the plant. {@code validation} holds a number field's
     * entry range and bands, and is empty for every other field and for a number without limits.
     */
    public record StageField(String key, String label, String type, boolean required, List<String> options,
                             String list, boolean unitAssetsOnly, Map<String, Object> validation) {
        public StageField {
            options = options == null ? List.of() : List.copyOf(options);
            validation = validation == null ? Map.of() : Map.copyOf(validation);
        }

        /** Whether a value of this field can be a warning or a danger at all. */
        public boolean isJudged() {
            return hasDangerBand() || !FieldValidationSupport.warningRange(validation).isEmpty();
        }

        public boolean hasDangerBand() {
            return !FieldValidationSupport.dangerRange(validation).isEmpty();
        }

        public FieldValidationSeverity severityOf(Object value) {
            return FieldValidationSupport.evaluateNumericValue(value, validation);
        }

        public String typeLabel() {
            return FIELD_TYPES.getOrDefault(type, type);
        }

        public Map<String, Object> toStored() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("key", key);
            out.put("label", label);
            out.put("type", type);
            out.put("required", required);
            if (!options.isEmpty()) out.put("options", options);
            if (list != null) out.put("list", list);
            if (unitAssetsOnly) out.put("unitAssetsOnly", true);
            if (!validation.isEmpty()) out.put("validation", validation);
            return out;
        }

        static StageField parse(Object raw) {
            if (!(raw instanceof Map<?, ?> map)) return null;
            String key = text(map.get("key"));
            String label = text(map.get("label"));
            String type = text(map.get("type"));
            if (key == null || label == null || type == null || !FIELD_TYPES.containsKey(type)) return null;
            List<String> options = new ArrayList<>();
            if (map.get("options") instanceof List<?> list) {
                for (Object o : list) {
                    String option = text(o);
                    if (option != null) options.add(option);
                }
            }
            return new StageField(key, label, type, Boolean.TRUE.equals(map.get("required")), options,
                isLookupType(type) ? text(map.get("list")) : null,
                ASSET.equals(type) && Boolean.TRUE.equals(map.get("unitAssetsOnly")),
                NUMBER.equals(type) ? limits(map.get("validation")) : null);
        }

        /** The stored limits, without anything a hand edit left null. */
        private static Map<String, Object> limits(Object raw) {
            if (!(raw instanceof Map<?, ?> map)) return null;
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> {
                if (k != null && v != null) out.put(k.toString(), v);
            });
            return out;
        }
    }

    public VerificationStage {
        fields = fields == null ? List.of() : List.copyOf(fields);
    }

    public boolean hasFiles() {
        return fields.stream().anyMatch(f -> isFileType(f.type()));
    }

    public StageField field(String key) {
        for (StageField field : fields) {
            if (field.key().equals(key)) return field;
        }
        return null;
    }

    public Map<String, Object> toStored() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("label", label);
        out.put("once", once);
        if (requires != null) out.put("requires", requires);
        out.put("closes", closes);
        if (blockedAfterDanger != null) out.put("blockedAfterDanger", blockedAfterDanger);
        out.put("fields", fields.stream().map(StageField::toStored).toList());
        return out;
    }

    /** A stage as stored; null for one too broken to offer. */
    static VerificationStage parse(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) return null;
        String label = text(map.get("label"));
        if (label == null) return null;
        List<StageField> fields = new ArrayList<>();
        if (map.get("fields") instanceof List<?> list) {
            for (Object f : list) {
                StageField field = StageField.parse(f);
                if (field != null) fields.add(field);
            }
        }
        boolean closes = Boolean.TRUE.equals(map.get("closes"));
        return new VerificationStage(label, closes || Boolean.TRUE.equals(map.get("once")),
                text(map.get("requires")), closes, text(map.get("blockedAfterDanger")), fields);
    }

    /** A stage with no fields and no rules — what V74's plain list of actions meant. */
    public static VerificationStage simple(String label) {
        return new VerificationStage(label, false, null, false, null, List.of());
    }

    /** Stages from lines of labels, one per line — V74's editor and a convenience for tests. */
    public static List<VerificationStage> fromLines(String text) {
        List<VerificationStage> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (text == null) return out;
        for (String line : text.split("\\R")) {
            String label = line.strip();
            if (!label.isEmpty() && seen.add(label)) out.add(simple(label));
        }
        return out;
    }

    // ------------------------------------------------------------------ the editor

    /** The editor's stage slots, bound by Spring from {@code stages[i].…} and {@code stages[i].fields[j].…}. */
    @Data
    public static class Editor {
        private List<StageInput> stages = new ArrayList<>();
    }

    /** One stage slot of the editor. */
    @Data
    public static class StageInput {
        private String label;
        private String once;
        private String requires;
        private String closes;
        private String blockedAfterDanger;
        private List<FieldInput> fields = new ArrayList<>();
    }

    /** One field row of a stage slot. {@code key} is a hidden input: blank for a new row. */
    @Data
    public static class FieldInput {
        private String key;
        private String label;
        private String type;
        private String required;
        private String options;
        /** The reference list's code, for a lookup field. */
        private String list;
        /** {@link #UNIT_ASSETS} for an asset field of the issuing unit only; anything else is the whole plant. */
        private String assetScope;
        /** A number field's limits, as typed; blank is no limit. */
        private String entryMin;
        private String entryMax;
        private String warningMin;
        private String warningMax;
        private String dangerMin;
        private String dangerMax;
    }

    /**
     * Builds the stages from the editor's slots. Empty slots and empty rows are skipped; every
     * refusal is a sentence the panel shows as is.
     */
    public static List<VerificationStage> build(Collection<StageInput> inputs) {
        List<VerificationStage> out = new ArrayList<>();
        Set<String> labels = new HashSet<>();
        for (StageInput input : inputs == null ? List.<StageInput>of() : inputs) {
            if (input == null) continue;
            String label = text(input.getLabel());
            List<FieldInput> rows = input.getFields() == null ? List.of() : input.getFields();
            boolean anyRow = rows.stream().anyMatch(r -> r != null && text(r.getLabel()) != null);
            if (label == null) {
                if (anyRow) throw new IllegalArgumentException("مرحله‌ای فیلد دارد اما عنوان ندارد؛ عنوان مرحله را بنویسید.");
                continue;
            }
            if (label.length() > MAX_LABEL) {
                throw new IllegalArgumentException("عنوان مرحله حداکثر " + MAX_LABEL + " نویسه است: " + label);
            }
            if (!labels.add(label)) {
                throw new IllegalArgumentException("دو مرحله با یک عنوان تعریف شده است: " + label);
            }
            String requires = text(input.getRequires());
            if (requires != null && (requires.equals(label) || out.stream().noneMatch(s -> s.label().equals(requires)))) {
                throw new IllegalArgumentException("پیش‌نیاز مرحلهٔ «" + label + "» باید یکی از مرحله‌های پیش از آن باشد.");
            }
            boolean closes = on(input.getCloses());
            String measuredBy = text(input.getBlockedAfterDanger());
            if (measuredBy != null) requireMeasuringStage(label, measuredBy, out);
            out.add(new VerificationStage(label, closes || on(input.getOnce()), requires, closes, measuredBy,
                    buildFields(label, rows)));
        }
        if (out.size() > MAX_STAGES) {
            throw new IllegalArgumentException("حداکثر " + MAX_STAGES + " مرحله تعریف می‌شود.");
        }
        return out;
    }

    /** Only an earlier stage, so no two can wait for each other, and one that can be recorded again. */
    private static void requireMeasuringStage(String label, String measuredBy, List<VerificationStage> earlier) {
        VerificationStage measuring = earlier.stream().filter(s -> s.label().equals(measuredBy)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("مرحله‌ای که مقدار خطرناک آن «" + label
                        + "» را متوقف می‌کند باید یکی از مرحله‌های پیش از آن باشد."));
        if (measuring.fields().stream().noneMatch(StageField::hasDangerBand)) {
            throw new IllegalArgumentException("مرحلهٔ «" + measuredBy + "» فیلد عددی با محدودهٔ خطر ندارد، پس نمی‌تواند «"
                    + label + "» را متوقف کند.");
        }
        if (measuring.once()) {
            throw new IllegalArgumentException("مرحلهٔ «" + measuredBy + "» فقط یک بار ثبت می‌شود و پس از یک مقدار خطرناک، «"
                    + label + "» دیگر هرگز آزاد نمی‌شود. «فقط یک بار» را از آن بردارید.");
        }
    }

    private static Map<String, Object> buildLimits(String field, FieldInput row) {
        return FieldValidationSupport.build(NUMBER, null,
                bound(field, row.getWarningMin()), bound(field, row.getWarningMax()),
                bound(field, row.getDangerMin()), bound(field, row.getDangerMax()), null, null, null, false, null,
                FieldValidationSupport.FieldBehaviour.fromForm(null, null, null,
                        new FieldValidationSupport.EntryLimit(bound(field, row.getEntryMin()), bound(field, row.getEntryMax()), false),
                        null, null, null));
    }

    /** A number as a person types it, Persian digits and «٫» included; null when it is not one. */
    private static BigDecimal decimal(Object raw) {
        String typed = raw instanceof String s ? CalculationArithmetic.normaliseDigits(s) : raw.toString();
        return typed.trim().length() > 30 ? null : DecimalText.parse(typed);
    }

    private static Double bound(String field, String raw) {
        if (text(raw) == null) return null;
        BigDecimal number = decimal(raw);
        if (number == null) throw new IllegalArgumentException("حدود فیلد «" + field + "» باید عدد باشد.");
        return number.doubleValue();
    }

    private static List<StageField> buildFields(String stage, List<FieldInput> rows) {
        List<StageField> fields = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        int next = 1;
        for (FieldInput row : rows) {
            if (row == null) continue;
            String key = text(row.getKey());
            if (key != null && key.matches("f\\d{1,3}")) {
                next = Math.max(next, Integer.parseInt(key.substring(1)) + 1);
            }
        }
        for (FieldInput row : rows) {
            if (row == null) continue;
            String label = text(row.getLabel());
            if (label == null) continue;
            if (label.length() > MAX_LABEL) {
                throw new IllegalArgumentException("عنوان فیلد حداکثر " + MAX_LABEL + " نویسه است: " + label);
            }
            String type = text(row.getType());
            if (type == null || !FIELD_TYPES.containsKey(type)) {
                throw new IllegalArgumentException("نوع فیلد «" + label + "» در مرحلهٔ «" + stage + "» را انتخاب کنید.");
            }
            List<String> options = new ArrayList<>();
            if (SELECT.equals(type)) {
                Set<String> seen = new LinkedHashSet<>();
                for (String line : (row.getOptions() == null ? "" : row.getOptions()).split("\\R")) {
                    String option = line.strip();
                    if (option.isEmpty() || !seen.add(option)) continue;
                    if (option.length() > MAX_LABEL) {
                        throw new IllegalArgumentException("هر گزینه حداکثر " + MAX_LABEL + " نویسه است: " + option);
                    }
                    options.add(option);
                }
                if (options.isEmpty()) {
                    throw new IllegalArgumentException("فیلد «" + label + "» از نوع «انتخاب از فهرست» گزینه ندارد؛ هر گزینه را در یک سطر بنویسید.");
                }
                if (options.size() > MAX_OPTIONS) {
                    throw new IllegalArgumentException("حداکثر " + MAX_OPTIONS + " گزینه برای هر فیلد.");
                }
            }
            String list = null;
            if (isLookupType(type)) {
                list = text(row.getList());
                if (list == null) {
                    throw new IllegalArgumentException("برای فیلد «" + label + "» فهرست مرجع را انتخاب کنید.");
                }
            }
            String key = text(row.getKey());
            if (key == null || !key.matches("f\\d{1,3}") || !keys.add(key)) {
                key = "f" + next++;
                keys.add(key);
            }
            fields.add(new StageField(key, label, type, on(row.getRequired()), options, list,
                    ASSET.equals(type) && UNIT_ASSETS.equals(text(row.getAssetScope())),
                    NUMBER.equals(type) ? buildLimits(label, row) : null));
        }
        if (fields.size() > MAX_FIELDS) {
            throw new IllegalArgumentException("هر مرحله حداکثر " + MAX_FIELDS + " فیلد دارد: " + stage);
        }
        return fields;
    }

    // ------------------------------------------------------------------ the values of one use

    /**
     * The values a verifier sent for this stage, checked and normalised: a date and time as epoch
     * milliseconds, a number as a decimal, a file field as the list of uploaded file ids (which
     * the caller then checks belong to this lookup), a reference-list field as the chosen codes and
     * an asset field as {@code {assetId}} — both of which the caller resolves on the server, so a
     * label or a code sent by the tablet is never what is stored. Unknown keys are refused, so a tablet that
     * holds an older version of the stage is told to look up again rather than storing values
     * under a label nobody defined.
     */
    public Map<String, Object> normalise(Map<String, Object> raw) {
        Map<String, Object> values = raw == null ? Map.of() : raw;
        for (String key : values.keySet()) {
            if (field(key) == null) {
                throw new IllegalArgumentException("فیلدهای این مرحله تغییر کرده است؛ دوباره استعلام کنید.");
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (StageField field : fields) {
            Object value = normaliseOne(field, values.get(field.key()));
            if (value == null) {
                if (field.required()) {
                    throw new IllegalArgumentException("«" + field.label() + "» را پر کنید.");
                }
                continue;
            }
            out.put(field.key(), value);
        }
        return out;
    }

    private static Object normaliseOne(StageField field, Object raw) {
        if (raw == null || (raw instanceof String s && s.isBlank())) return null;
        String label = field.label();
        switch (field.type()) {
            case DATETIME -> {
                Long epoch = DateTimeValues.parseEpoch(raw);
                if (epoch == null && raw instanceof Number n) epoch = n.longValue();
                if (epoch == null || epoch < DateTimeValues.MIN_EPOCH_MS || epoch > DateTimeValues.MAX_EPOCH_MS) {
                    throw new IllegalArgumentException("تاریخ و ساعت «" + label + "» معتبر نیست.");
                }
                return epoch;
            }
            case NUMBER -> {
                BigDecimal number = decimal(raw);
                if (number == null) throw new IllegalArgumentException("عدد «" + label + "» معتبر نیست.");
                if (FieldValidationSupport.entryLimitViolation(number.doubleValue(), field.validation()) != null) {
                    throw new IllegalArgumentException("مقدار «" + label + "» بیرون از محدودهٔ ممکن است ("
                            + FieldValidationSupport.entryLimitSummaryFa(field.validation()) + "). عدد را دوباره بررسی کنید.");
                }
                return number;
            }
            case CHECKBOX -> {
                if (raw instanceof Boolean b) return b;
                String text = raw.toString().trim().toLowerCase(Locale.ROOT);
                if ("true".equals(text)) return Boolean.TRUE;
                if ("false".equals(text)) return Boolean.FALSE;
                throw new IllegalArgumentException("«" + label + "» باید بله یا خیر باشد.");
            }
            case SELECT -> {
                String text = raw.toString().strip();
                if (!field.options().contains(text)) {
                    throw new IllegalArgumentException("گزینهٔ «" + label + "» در فهرست نیست.");
                }
                return text;
            }
            case IMAGE, VIDEO, AUDIO, SIGNATURE -> {
                if (!(raw instanceof List<?> list)) {
                    throw new IllegalArgumentException("فایل‌های «" + label + "» معتبر نیست.");
                }
                Set<String> ids = new LinkedHashSet<>();
                for (Object o : list) {
                    String id = text(o);
                    if (id == null || id.length() > 64) {
                        throw new IllegalArgumentException("فایل‌های «" + label + "» معتبر نیست.");
                    }
                    ids.add(AttachmentIds.canonicalise(id));
                }
                int max = maxFiles(field.type());
                if (ids.size() > max) {
                    throw new IllegalArgumentException(max == 1
                            ? "«" + label + "» فقط یک فایل می‌پذیرد."
                            : "حداکثر " + max + " عکس برای «" + label + "».");
                }
                return ids.isEmpty() ? null : List.copyOf(ids);
            }
            case LOOKUP, LOOKUP_MULTI -> {
                List<String> codes = new ArrayList<>();
                for (Object o : raw instanceof List<?> list ? list : List.of(raw)) {
                    Object code = o instanceof Map<?, ?> m ? m.get(LookupValues.KEY_CODE) : o;
                    String normalised = code == null ? null : LookupValues.normaliseCode(code.toString());
                    if (normalised == null) {
                        throw new IllegalArgumentException("انتخاب «" + label + "» معتبر نیست.");
                    }
                    if (codes.stream().noneMatch(c -> c.equalsIgnoreCase(normalised))) codes.add(normalised);
                }
                int max = LOOKUP.equals(field.type()) ? 1 : MAX_LOOKUP_CHOICES;
                if (codes.size() > max) {
                    throw new IllegalArgumentException(max == 1
                            ? "«" + label + "» فقط یک انتخاب می‌پذیرد."
                            : "حداکثر " + max + " انتخاب برای «" + label + "».");
                }
                return codes.isEmpty() ? null : List.copyOf(codes);
            }
            case ASSET -> {
                Object id = raw instanceof Map<?, ?> m ? m.get(AssetValues.KEY_ASSET_ID) : raw;
                try {
                    long assetId = id instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(id).trim());
                    if (assetId <= 0) throw new NumberFormatException();
                    return Map.of(AssetValues.KEY_ASSET_ID, assetId);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("تجهیز «" + label + "» را از جستجو انتخاب کنید.");
                }
            }
            default -> {
                String text = raw.toString().strip();
                int max = TEXTAREA.equals(field.type()) ? MAX_TEXTAREA : MAX_TEXT;
                if (text.length() > max) {
                    throw new IllegalArgumentException("«" + label + "» حداکثر " + max + " نویسه است.");
                }
                return text.isEmpty() ? null : text;
            }
        }
    }

    /** The file ids a normalised value map names, field by field. */
    public Map<String, List<String>> fileIds(Map<String, Object> normalised) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (StageField field : fields) {
            if (isFileType(field.type()) && normalised.get(field.key()) instanceof List<?> list) {
                out.put(field.key(), list.stream().map(String::valueOf).toList());
            }
        }
        return out;
    }

    private static boolean on(String raw) {
        return raw != null && ("on".equalsIgnoreCase(raw.trim()) || "true".equalsIgnoreCase(raw.trim()));
    }

    private static String text(Object raw) {
        if (raw == null) return null;
        String trimmed = raw.toString().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
