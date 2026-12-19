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
 * </ul>
 * A stage is identified by its label: renaming one starts it afresh for {@code once} and
 * {@code requires}, which the editor says.
 */
public record VerificationStage(String label, boolean once, String requires, boolean closes,
                                List<StageField> fields) {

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
    public static final String IMAGE = "image";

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
        types.put(IMAGE, "عکس");
        FIELD_TYPES = java.util.Collections.unmodifiableMap(types);
    }

    /** One field filled at a stage. {@code key} is stable across edits of the same row. */
    public record StageField(String key, String label, String type, boolean required, List<String> options) {
        public StageField {
            options = options == null ? List.of() : List.copyOf(options);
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
            return new StageField(key, label, type, Boolean.TRUE.equals(map.get("required")), options);
        }
    }

    public VerificationStage {
        fields = fields == null ? List.of() : List.copyOf(fields);
    }

    public boolean hasPhotos() {
        return fields.stream().anyMatch(f -> IMAGE.equals(f.type()));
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
                text(map.get("requires")), closes, fields);
    }

    /** A stage with no fields and no rules — what V74's plain list of actions meant. */
    public static VerificationStage simple(String label) {
        return new VerificationStage(label, false, null, false, List.of());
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
            out.add(new VerificationStage(label, closes || on(input.getOnce()), requires, closes, buildFields(label, rows)));
        }
        if (out.size() > MAX_STAGES) {
            throw new IllegalArgumentException("حداکثر " + MAX_STAGES + " مرحله تعریف می‌شود.");
        }
        return out;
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
            String key = text(row.getKey());
            if (key == null || !key.matches("f\\d{1,3}") || !keys.add(key)) {
                key = "f" + next++;
                keys.add(key);
            }
            fields.add(new StageField(key, label, type, on(row.getRequired()), options));
        }
        if (fields.size() > MAX_FIELDS) {
            throw new IllegalArgumentException("هر مرحله حداکثر " + MAX_FIELDS + " فیلد دارد: " + stage);
        }
        return fields;
    }

    // ------------------------------------------------------------------ the values of one use

    /**
     * The values a verifier sent for this stage, checked and normalised: a date and time as epoch
     * milliseconds, a number as a decimal, a photo field as the list of uploaded file ids (which
     * the caller then checks belong to this lookup). Unknown keys are refused, so a tablet that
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
                String text = raw.toString().trim();
                if (text.length() > 30) throw new IllegalArgumentException("عدد «" + label + "» معتبر نیست.");
                try {
                    return new BigDecimal(text);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("عدد «" + label + "» معتبر نیست.");
                }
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
            case IMAGE -> {
                if (!(raw instanceof List<?> list)) {
                    throw new IllegalArgumentException("عکس‌های «" + label + "» معتبر نیست.");
                }
                Set<String> ids = new LinkedHashSet<>();
                for (Object o : list) {
                    String id = text(o);
                    if (id == null || id.length() > 64) {
                        throw new IllegalArgumentException("عکس‌های «" + label + "» معتبر نیست.");
                    }
                    ids.add(AttachmentIds.canonicalise(id));
                }
                if (ids.size() > MAX_PHOTOS_PER_FIELD) {
                    throw new IllegalArgumentException("حداکثر " + MAX_PHOTOS_PER_FIELD + " عکس برای «" + label + "».");
                }
                return ids.isEmpty() ? null : List.copyOf(ids);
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

    /** The photo ids a normalised value map names, field by field. */
    public Map<String, List<String>> photoIds(Map<String, Object> normalised) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (StageField field : fields) {
            if (IMAGE.equals(field.type()) && normalised.get(field.key()) instanceof List<?> list) {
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
