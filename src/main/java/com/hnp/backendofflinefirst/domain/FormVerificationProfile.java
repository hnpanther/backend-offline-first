package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * How an approved filing of a form is looked up by number (V74), stored on
 * {@code form_definitions.verification_profile}. Null there means the form is not looked up.
 *
 * <p>What is stamped onto a filing at final submit — its number and its validity window — is read
 * from this profile <em>at that moment</em> and then belongs to the filing. What is decided at each
 * lookup — which readers are accepted, which answers a verifier sees, what a verifier may record
 * and which further units may look it up — is read from the profile as it is today, so an
 * administrator who turns NFC off or hides an answer changes every later lookup at once.
 *
 * @param numberMode      {@link NumberMode#FILING_ID} — the filing's id is its number — or
 *                        {@link NumberMode#FIELD} — the text the filer typed into {@code numberField}
 * @param numberField     key of a {@code text} field; null unless the mode is {@code FIELD}
 * @param validFromField  key of a {@code datetime} field that opens the window, or null (open start)
 * @param validUntilField key of a {@code datetime} field that closes it, or null (no end)
 * @param methods         the readers the tablet may use, in the editor's order; never empty
 * @param displayFields   keys of the answers a verifier is shown for a valid filing
 * @param stages          what a verifier may record against a valid filing («شروع کار», «پایان کار»…),
 *                        each with its own fields and rules ({@link VerificationStage}, V75); empty
 *                        means nothing can be recorded. A V74 profile stored a plain list of labels
 *                        under {@code useActions}; it reads as stages with no fields and no rules.
 * @param afterExpiry     what a lookup of an expired filing answers
 * @param verifierUnitIds units that may look a filing up beside the form's own filing units
 */
public record FormVerificationProfile(NumberMode numberMode, String numberField, String validFromField,
                                      String validUntilField, List<VerificationMethod> methods,
                                      List<String> displayFields, List<VerificationStage> stages,
                                      AfterExpiry afterExpiry, List<Long> verifierUnitIds) {

    public enum NumberMode { FILING_ID, FIELD }

    /** {@code SHOW}: «منقضی شده», with no answers. {@code HIDE}: the same answer as an unknown number. */
    public enum AfterExpiry { SHOW, HIDE }

    public static final int MAX_DISPLAY_FIELDS = 40;
    public static final int MAX_VERIFIER_UNITS = 200;

    /** The types a number may be typed into: text only — a number field would drop leading zeros. */
    public static final Set<String> NUMBER_FIELD_TYPES = Set.of("text");

    /** The types a verifier may be shown: answers that read as text, never media, a place or a signature. */
    public static final Set<String> DISPLAY_FIELD_TYPES = Set.of(
            "text", "textarea", "number", "select", "multiselect", "checkbox", DateTimeValues.TYPE_VALUE,
            LookupValues.TYPE_SINGLE, LookupValues.TYPE_MULTI, AssetValues.TYPE, UnitValues.TYPE,
            CalculationSpec.DATA_TYPE);

    private static final String K_NUMBER_MODE = "numberMode";
    private static final String K_NUMBER_FIELD = "numberField";
    private static final String K_VALID_FROM = "validFromField";
    private static final String K_VALID_UNTIL = "validUntilField";
    private static final String K_METHODS = "methods";
    private static final String K_DISPLAY = "displayFields";
    private static final String K_USE_ACTIONS = "useActions";
    private static final String K_STAGES = "stages";
    private static final String K_AFTER_EXPIRY = "afterExpiry";
    private static final String K_VERIFIER_UNITS = "verifierUnitIds";

    public FormVerificationProfile {
        methods = List.copyOf(methods);
        displayFields = List.copyOf(displayFields);
        stages = List.copyOf(stages);
        verifierUnitIds = List.copyOf(verifierUnitIds);
    }

    public boolean accepts(VerificationMethod method) {
        return method != null && methods.contains(method);
    }

    public boolean recordsUse() {
        return !stages.isEmpty();
    }

    /** The stages' labels, in order — what a V74 client knows as the actions it may record. */
    public List<String> useActions() {
        return stages.stream().map(VerificationStage::label).toList();
    }

    public VerificationStage stage(String label) {
        if (label == null) return null;
        for (VerificationStage stage : stages) {
            if (stage.label().equals(label)) return stage;
        }
        return null;
    }

    /**
     * Null for a form that is not looked up, or a stored value too broken to say how its number is
     * read — a lookup must not guess.
     */
    @SuppressWarnings("unchecked")
    public static FormVerificationProfile parse(Map<String, Object> stored) {
        if (stored == null) {
            return null;
        }
        NumberMode mode = enumOf(NumberMode.class, stored.get(K_NUMBER_MODE));
        if (mode == null) {
            return null;
        }
        String numberField = text(stored.get(K_NUMBER_FIELD));
        if (mode == NumberMode.FIELD && numberField == null) {
            return null;
        }
        List<VerificationMethod> methods = new ArrayList<>();
        for (Object raw : list(stored.get(K_METHODS))) {
            VerificationMethod method = VerificationMethod.parse(String.valueOf(raw));
            if (method != null && !methods.contains(method)) {
                methods.add(method);
            }
        }
        if (methods.isEmpty()) {
            return null;
        }
        List<String> display = new ArrayList<>();
        for (Object raw : list(stored.get(K_DISPLAY))) {
            String key = text(raw);
            if (key != null) display.add(key);
        }
        List<VerificationStage> stages = new ArrayList<>();
        if (stored.containsKey(K_STAGES)) {
            for (Object raw : list(stored.get(K_STAGES))) {
                VerificationStage stage = VerificationStage.parse(raw);
                if (stage != null) stages.add(stage);
            }
        } else {
            for (Object raw : list(stored.get(K_USE_ACTIONS))) {
                String label = text(raw);
                if (label != null) stages.add(VerificationStage.simple(label));
            }
        }
        List<Long> units = new ArrayList<>();
        for (Object raw : list(stored.get(K_VERIFIER_UNITS))) {
            Long id = raw instanceof Number n ? Long.valueOf(n.longValue()) : parseLong(text(raw));
            if (id != null) units.add(id);
        }
        AfterExpiry after = enumOf(AfterExpiry.class, stored.get(K_AFTER_EXPIRY));
        return new FormVerificationProfile(mode, mode == NumberMode.FIELD ? numberField : null,
                text(stored.get(K_VALID_FROM)), text(stored.get(K_VALID_UNTIL)), methods, display, stages,
                after == null ? AfterExpiry.SHOW : after, units);
    }

    public Map<String, Object> toStored() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(K_NUMBER_MODE, numberMode.name());
        if (numberField != null) out.put(K_NUMBER_FIELD, numberField);
        if (validFromField != null) out.put(K_VALID_FROM, validFromField);
        if (validUntilField != null) out.put(K_VALID_UNTIL, validUntilField);
        out.put(K_METHODS, methods.stream().map(Enum::name).toList());
        out.put(K_DISPLAY, displayFields);
        out.put(K_STAGES, stages.stream().map(VerificationStage::toStored).toList());
        out.put(K_AFTER_EXPIRY, afterExpiry.name());
        out.put(K_VERIFIER_UNITS, verifierUnitIds);
        return out;
    }

    /**
     * Builds a profile from the editor, checked against the form's current fields. Every refusal is
     * a Persian sentence the panel shows as is: a profile that cannot work must not be saved as if
     * it did — a number field that is not a text field would stamp nothing, and every permit of
     * the form would then answer «یافت نشد».
     */
    public static FormVerificationProfile build(String numberModeRaw, String numberFieldRaw,
                                                String validFromRaw, String validUntilRaw,
                                                Collection<String> methodsRaw, Collection<String> displayRaw,
                                                List<VerificationStage> stages, String afterExpiryRaw,
                                                Collection<Long> verifierUnitIds,
                                                Collection<FieldDefinition> fields) {
        NumberMode mode = enumOf(NumberMode.class, numberModeRaw);
        if (mode == null) {
            throw new IllegalArgumentException("شیوهٔ شماره‌گذاری را انتخاب کنید.");
        }
        String numberField = null;
        if (mode == NumberMode.FIELD) {
            numberField = canonicalKey(fields, text(numberFieldRaw), NUMBER_FIELD_TYPES, "شمارهٔ قابل استعلام",
                    "فیلد شماره باید از نوع «متنی» باشد.");
            if (numberField == null) {
                throw new IllegalArgumentException("برای شمارهٔ دستی، فیلد متنی‌ای را که ثبت‌کننده شماره را در آن می‌نویسد انتخاب کنید.");
            }
        }
        String from = canonicalKey(fields, text(validFromRaw), Set.of(DateTimeValues.TYPE_VALUE), "شروع اعتبار",
                "فیلد شروع اعتبار باید از نوع «تاریخ و ساعت» باشد.");
        String until = canonicalKey(fields, text(validUntilRaw), Set.of(DateTimeValues.TYPE_VALUE), "پایان اعتبار",
                "فیلد پایان اعتبار باید از نوع «تاریخ و ساعت» باشد.");
        if (from != null && from.equalsIgnoreCase(until)) {
            throw new IllegalArgumentException("شروع و پایان اعتبار باید دو فیلد جدا باشند.");
        }
        List<VerificationMethod> methods = new ArrayList<>();
        for (String raw : methodsRaw == null ? List.<String>of() : methodsRaw) {
            VerificationMethod method = VerificationMethod.parse(raw);
            if (method == null) {
                throw new IllegalArgumentException("روش استعلام نامعتبر است: " + raw);
            }
            if (!methods.contains(method)) methods.add(method);
        }
        if (methods.isEmpty()) {
            throw new IllegalArgumentException("دست‌کم یک روش استعلام (ورود شماره، QR، بارکد یا NFC) را انتخاب کنید.");
        }
        Set<String> seen = new LinkedHashSet<>();
        List<String> display = new ArrayList<>();
        for (String raw : displayRaw == null ? List.<String>of() : displayRaw) {
            String key = canonicalKey(fields, text(raw), DISPLAY_FIELD_TYPES, "نمایش به استعلام‌کننده",
                    "این فیلد به استعلام‌کننده نمایش داده نمی‌شود (پیوست، موقعیت، امضا و گروه ردیفی نمایش ندارند): " + raw);
            if (key != null && seen.add(key.toLowerCase(Locale.ROOT))) display.add(key);
        }
        if (display.size() > MAX_DISPLAY_FIELDS) {
            throw new IllegalArgumentException("حداکثر " + MAX_DISPLAY_FIELDS + " فیلد برای نمایش انتخاب می‌شود.");
        }
        List<VerificationStage> built = stages == null ? List.of() : stages;
        if (built.size() > VerificationStage.MAX_STAGES) {
            throw new IllegalArgumentException("حداکثر " + VerificationStage.MAX_STAGES + " مرحله تعریف می‌شود.");
        }
        AfterExpiry after = enumOf(AfterExpiry.class, afterExpiryRaw);
        List<Long> units = verifierUnitIds == null ? List.of()
                : verifierUnitIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (units.size() > MAX_VERIFIER_UNITS) {
            throw new IllegalArgumentException("تعداد واحدهای استعلام‌کننده بیش از حد مجاز است.");
        }
        return new FormVerificationProfile(mode, numberField, from, until, methods, display, built,
                after == null ? AfterExpiry.SHOW : after, units);
    }

    /** The field's own key (as defined) for a key matched case-insensitively; null for a blank key. */
    private static String canonicalKey(Collection<FieldDefinition> fields, String key, Set<String> types,
                                       String role, String wrongType) {
        if (key == null) {
            return null;
        }
        FieldDefinition field = MaintenanceNeedMapping.find(fields, key);
        if (field == null) {
            throw new IllegalArgumentException("فیلد «" + role + "» در این فرم وجود ندارد: " + key);
        }
        if (!types.contains(field.getDataType())) {
            throw new IllegalArgumentException(wrongType);
        }
        return field.getKey();
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, Object raw) {
        String text = text(raw);
        if (text == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, text.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static List<?> list(Object raw) {
        return raw instanceof List<?> list ? list : List.of();
    }

    private static Long parseLong(String raw) {
        if (raw == null) return null;
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String text(Object raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.toString().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
