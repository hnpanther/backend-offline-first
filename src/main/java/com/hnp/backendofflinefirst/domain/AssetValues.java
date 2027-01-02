package com.hnp.backendofflinefirst.domain;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The answer of an {@code asset} field on an ad-hoc form: one piece of equipment.
 *
 * <p>The shape is an object, the same reason a lookup is not a string. A reader has to know
 * whether it is holding an id, a label, or evidence that still needs identifying, and
 * {@code dataType} is the place that says so.
 *
 * <pre>{@code
 * {"assetId":12011,"code":"M-12","label":"الکتروموتور M-12",
 *  "captureMethod":"SEARCH","resolution":"RESOLVED"}
 * }</pre>
 *
 * <p>When the field may be filled offline and the equipment is not in the device's copy,
 * the same object carries {@code resolution: AWAITING_IDENTIFICATION} and the raw code or tag
 * the operator saw. The server resolves it on delivery. A client label is evidence, not a grant.
 */
public final class AssetValues {

    public static final String TYPE = "asset";

    public static final String RESOLVED = "RESOLVED";
    public static final String AWAITING = "AWAITING_IDENTIFICATION";

    public static final String KEY_ASSET_ID = "assetId";
    public static final String KEY_CODE = "code";
    public static final String KEY_LABEL = "label";
    public static final String KEY_TAG = "tag";
    public static final String KEY_CLASS_ID = "classId";
    public static final String KEY_POSITION_ID = "positionId";
    public static final String KEY_CAPTURE = "captureMethod";
    public static final String KEY_RESOLUTION = "resolution";
    public static final String KEY_RAW_CODE = "rawCode";
    public static final String KEY_RAW_TAG = "rawTag";
    public static final String KEY_IDENTIFIED_BY = "identifiedByUserId";
    public static final String KEY_IDENTIFIED_BY_NAME = "identifiedByName";
    public static final String KEY_IDENTIFIED_AT = "identifiedAt";

    private AssetValues() {
    }

    public static boolean isAssetField(String dataType) {
        return TYPE.equals(dataType);
    }

    /** What arrived, or {@code null} when the value is not a shape this type can hold. */
    public static Incoming parse(Object value) {
        if (value == null) {
            return Incoming.blank();
        }
        if (value instanceof Number number) {
            return new Incoming(number.longValue(), null, null, null, null, null, null);
        }
        if (value instanceof String text) {
            return parseText(text);
        }
        if (value instanceof Map<?, ?> map) {
            return fromMap(map);
        }
        return null;
    }

    public static boolean isBlank(Object value) {
        Incoming incoming = parse(value);
        return incoming != null && incoming.isBlank();
    }

    public static String displayOf(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return null;
        }
        String label = text(map.get(KEY_LABEL));
        String code = text(map.get(KEY_CODE));
        if (code == null) {
            code = text(map.get(KEY_RAW_CODE));
        }
        String resolution = text(map.get(KEY_RESOLUTION));
        String shown = label != null ? label : code;
        if (shown == null) {
            shown = text(map.get(KEY_RAW_TAG));
        }
        if (shown == null) {
            return null;
        }
        if (AWAITING.equals(resolution)) {
            return shown + " · در انتظار شناسایی";
        }
        if (label != null && code != null && !label.equals(code)) {
            return label + " · " + code;
        }
        return shown;
    }

    public static Map<String, Object> resolved(long assetId, String code, String label, String tag,
                                                Long classId, Long positionId, String captureMethod) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(KEY_ASSET_ID, assetId);
        out.put(KEY_CODE, code);
        out.put(KEY_LABEL, label);
        if (tag != null) {
            out.put(KEY_TAG, tag);
        }
        if (classId != null) {
            out.put(KEY_CLASS_ID, classId);
        }
        if (positionId != null) {
            out.put(KEY_POSITION_ID, positionId);
        }
        out.put(KEY_CAPTURE, captureMethod == null ? "SEARCH" : captureMethod);
        out.put(KEY_RESOLUTION, RESOLVED);
        return out;
    }

    public static Map<String, Object> awaiting(String rawCode, String rawTag, String captureMethod) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (rawCode != null) {
            out.put(KEY_RAW_CODE, rawCode);
        }
        if (rawTag != null) {
            out.put(KEY_RAW_TAG, rawTag);
        }
        out.put(KEY_CAPTURE, captureMethod == null ? "MANUAL" : captureMethod);
        out.put(KEY_RESOLUTION, AWAITING);
        return out;
    }

    /**
     * Equipment a person recognised after the filing was accepted (V92): the equipment, what the operator had
     * written, and who decided.
     */
    public static Map<String, Object> identified(Map<String, Object> resolved, Object awaiting, Long userId, String userName, long at) {
        Map<?, ?> before = awaiting instanceof Map<?, ?> map ? map : Map.of();
        Map<String, Object> out = new LinkedHashMap<>(resolved);
        for (String key : new String[] {KEY_CAPTURE, KEY_RAW_CODE, KEY_RAW_TAG}) {
            if (before.get(key) != null) {
                out.put(key, before.get(key));
            }
        }
        out.put(KEY_IDENTIFIED_BY, userId);
        out.put(KEY_IDENTIFIED_BY_NAME, userName);
        out.put(KEY_IDENTIFIED_AT, at);
        return out;
    }

    /**
     * The answer as its filer gave it: what an identified one was before. A signature covers that, so
     * recognising the equipment does not make a signed filing read as changed.
     */
    static Map<?, ?> asFiled(Map<?, ?> value) {
        return value.get(KEY_IDENTIFIED_AT) == null ? value
                : awaiting(text(value.get(KEY_RAW_CODE)), text(value.get(KEY_RAW_TAG)), text(value.get(KEY_CAPTURE)));
    }

    /** «در فرم نوشته شده بود: P-20 — شناسایی: رضا» for an identified answer, otherwise null. */
    public static String identificationNote(Object value) {
        if (!(value instanceof Map<?, ?> map) || map.get(KEY_IDENTIFIED_AT) == null) {
            return null;
        }
        String raw = text(map.get(KEY_RAW_CODE)) != null ? text(map.get(KEY_RAW_CODE)) : text(map.get(KEY_RAW_TAG));
        String by = text(map.get(KEY_IDENTIFIED_BY_NAME));
        return "در فرم نوشته شده بود: " + (raw == null ? "—" : raw) + (by == null ? "" : " — شناسایی: " + by);
    }

    private static Incoming parseText(String text) {
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return Incoming.blank();
        }
        if (trimmed.startsWith("id:")) {
            Long id = longOrNull(trimmed.substring(3).trim());
            return id == null ? null : new Incoming(id, null, null, null, null, null, null);
        }
        if (trimmed.startsWith("code:")) {
            String code = blankToNull(trimmed.substring(5).trim());
            return code == null ? Incoming.blank() : new Incoming(null, code, null, null, null, code, null);
        }
        if (trimmed.startsWith("tag:")) {
            String tag = blankToNull(trimmed.substring(4).trim());
            return tag == null ? Incoming.blank() : new Incoming(null, null, null, null, null, null, tag);
        }
        if (trimmed.chars().allMatch(Character::isDigit)) {
            return new Incoming(Long.parseLong(trimmed), null, null, null, null, null, null);
        }
        return new Incoming(null, trimmed, null, null, null, trimmed, null);
    }

    private static Incoming fromMap(Map<?, ?> map) {
        Long id = longOrNull(map.get(KEY_ASSET_ID));
        String code = text(map.get(KEY_CODE));
        String label = text(map.get(KEY_LABEL));
        String capture = text(map.get(KEY_CAPTURE));
        String resolution = text(map.get(KEY_RESOLUTION));
        String rawCode = text(map.get(KEY_RAW_CODE));
        String rawTag = text(map.get(KEY_RAW_TAG));
        if (rawCode == null) {
            rawCode = code;
        }
        if (rawTag == null) {
            rawTag = text(map.get(KEY_TAG));
        }
        return new Incoming(id, code, label, capture, resolution, rawCode, rawTag);
    }

    private static Long longOrNull(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty() || !trimmed.chars().allMatch(Character::isDigit)) {
                return null;
            }
            return Long.parseLong(trimmed);
        }
        return null;
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = String.valueOf(value).trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /**
     * @param assetId   a claimed id, when the client picked a row
     * @param rawCode   a code to resolve when there is no id
     * @param rawTag    a logical NFC/QR tag to resolve when there is no id
     */
    public record Incoming(Long assetId, String code, String label, String captureMethod,
                           String resolution, String rawCode, String rawTag) {
        static Incoming blank() {
            return new Incoming(null, null, null, null, null, null, null);
        }

        public boolean isBlank() {
            return assetId == null && rawCode == null && rawTag == null;
        }
    }
}
