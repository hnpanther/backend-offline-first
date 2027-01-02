package com.hnp.backendofflinefirst.domain;

import java.util.Map;
import java.util.Set;

/**
 * Whether a form field may be answered without the site server, and — for an asset field —
 * which equipment is allowed to travel with that answer.
 *
 * <p>Stored inside the field's {@code validation} object, so a published form schema already
 * freezes it. Absence is deliberate and differs by type:
 *
 * <ul>
 *   <li>A lookup with no {@code capture} key keeps today's lease. Only an explicit
 *       {@code ONLINE} stops the offline download. Panel search still sees the list.</li>
 *   <li>An asset field with no key is online-only. A directory is downloaded only when the
 *       author chose {@code OFFLINE}.</li>
 * </ul>
 *
 * <p>{@code onlineAssetSearchScope = ALL_ACTIVE} (roadmap §58 A) widens only what an asset field
 * may name <em>while connected</em>: online search, a scan resolved by the server and the
 * server's stamp on every write cover every active asset in the plant. The offline directory
 * and an empty-term listing keep {@code assetCoverage}, so a tablet never downloads the plant.
 * Absence keeps today's coverage.
 *
 * <p>Scan sources stay in {@code validation.scan}. They are selectable for text, number,
 * lookup and asset. Choosing a reader does not check the chip serial; that setting belongs
 * to round fill.
 */
public final class FieldCaptureSupport {

    public static final String KEY_CAPTURE = "capture";
    public static final String KEY_COVERAGE = "assetCoverage";
    public static final String KEY_INCLUDE_DEFINITIONS = "assetIncludeDefinitions";
    public static final String KEY_ONLINE_SEARCH_SCOPE = "onlineAssetSearchScope";

    /** What is shown about the chosen equipment under a form's field while online (V92); never stored with the answer. */
    public static final String KEY_SHOW_ASSET_STATE = "showAssetState";
    public static final String KEY_SHOW_ASSET_HISTORY = "showAssetHistory";
    /** The one value of {@link #KEY_ONLINE_SEARCH_SCOPE}: every active asset in the plant. */
    public static final String ALL_ACTIVE = "ALL_ACTIVE";

    public static final String ONLINE = "ONLINE";
    public static final String OFFLINE = "OFFLINE";

    public static final String HIERARCHY = "HIERARCHY";
    public static final String TEMPLATES = "TEMPLATES";
    public static final String BOTH = "BOTH";

    private static final Set<String> COVERAGE = Set.of(HIERARCHY, TEMPLATES, BOTH);

    private FieldCaptureSupport() {
    }

    /**
     * A lookup list is left out of the device lease only when this field says so.
     * Anything else — a missing key, a round, an older snapshot — still downloads.
     */
    public static boolean excludeFromOfflineLease(String dataType, Map<String, Object> validation) {
        return LookupValues.isLookupField(dataType) && isOnlineOnly(dataType, validation);
    }

    public static boolean isOnlineOnly(String dataType, Map<String, Object> validation) {
        String capture = capture(validation);
        if (AssetValues.isAssetField(dataType)) {
            return !OFFLINE.equals(capture);
        }
        if (LookupValues.isLookupField(dataType)) {
            return ONLINE.equals(capture);
        }
        return false;
    }

    public static boolean offlineAsset(String dataType, Map<String, Object> validation) {
        return AssetValues.isAssetField(dataType) && OFFLINE.equals(capture(validation));
    }

    public static String coverage(Map<String, Object> validation) {
        if (validation == null) {
            return HIERARCHY;
        }
        Object raw = validation.get(KEY_COVERAGE);
        if (raw == null) {
            return HIERARCHY;
        }
        String value = String.valueOf(raw).trim().toUpperCase();
        return COVERAGE.contains(value) ? value : HIERARCHY;
    }

    public static boolean includesHierarchy(Map<String, Object> validation) {
        String coverage = coverage(validation);
        return HIERARCHY.equals(coverage) || BOTH.equals(coverage);
    }

    public static boolean includesTemplates(Map<String, Object> validation) {
        String coverage = coverage(validation);
        return TEMPLATES.equals(coverage) || BOTH.equals(coverage);
    }

    /**
     * Whether a connected filer may name any active asset in the plant through this field.
     * Never true for a field that is not an asset field, whatever its validation holds.
     */
    public static boolean searchesAllActiveOnline(String dataType, Map<String, Object> validation) {
        if (!AssetValues.isAssetField(dataType) || validation == null) {
            return false;
        }
        Object raw = validation.get(KEY_ONLINE_SEARCH_SCOPE);
        return raw != null && ALL_ACTIVE.equals(normalise(String.valueOf(raw)));
    }

    public static boolean includeDefinitions(Map<String, Object> validation) {
        return validation != null && Boolean.TRUE.equals(validation.get(KEY_INCLUDE_DEFINITIONS));
    }

    /**
     * Writes the form editor's capture controls onto a validation map {@code build} already
     * produced. Ignored for every type that does not own the control, so a hidden input left
     * behind by a type change cannot change a text field.
     */
    public static Map<String, Object> apply(Map<String, Object> validation,
                                             String dataType,
                                             String lookupCapture,
                                             String assetCapture,
                                             String assetCoverage,
                                             String includeDefinitionsMarker,
                                             Boolean includeDefinitionsChecked) {
        if (validation == null) {
            return null;
        }
        if (LookupValues.isLookupField(dataType) && ONLINE.equals(normalise(lookupCapture))) {
            validation.put(KEY_CAPTURE, ONLINE);
        } else {
            validation.remove(KEY_CAPTURE);
        }
        if (!AssetValues.isAssetField(dataType)) {
            validation.remove(KEY_COVERAGE);
            validation.remove(KEY_INCLUDE_DEFINITIONS);
            return validation;
        }
        boolean offline = OFFLINE.equals(normalise(assetCapture));
        validation.put(KEY_CAPTURE, offline ? OFFLINE : ONLINE);
        // Coverage governs online search and the offline directory alike. Dropping it when
        // the field is online-only would make the two pickers name different equipment.
        String coverage = normalise(assetCoverage);
        validation.put(KEY_COVERAGE, COVERAGE.contains(coverage) ? coverage : HIERARCHY);
        if (offline && includeDefinitionsMarker != null && Boolean.TRUE.equals(includeDefinitionsChecked)) {
            validation.put(KEY_INCLUDE_DEFINITIONS, true);
        } else {
            validation.remove(KEY_INCLUDE_DEFINITIONS);
        }
        return validation;
    }

    /**
     * {@link #applyQuestionAsset} on the map {@code build} returned, including when that map is
     * null: an asset question with no numeric band still has to store how it is captured.
     */
    public static Map<String, Object> questionValidation(Map<String, Object> built,
                                                         String dataType,
                                                         String lookupCapture,
                                                         String assetCapture,
                                                         String assetCoverage,
                                                         String includeDefinitionsMarker,
                                                         Boolean includeDefinitionsChecked,
                                                         String onlineSearchMarker,
                                                         Boolean onlineSearchChecked) {
        Map<String, Object> validation = built == null ? new java.util.LinkedHashMap<>() : built;
        applyQuestionAsset(validation, dataType, lookupCapture, assetCapture, assetCoverage,
                includeDefinitionsMarker, includeDefinitionsChecked, onlineSearchMarker, onlineSearchChecked);
        return validation.isEmpty() ? null : validation;
    }

    /**
     * Capture controls of a log-sheet question. {@link #apply} writes a lookup or asset capture
     * and ignores the control that does not belong to the type, so a hidden input left by a
     * type change cannot mark a text question as an asset search.
     */
    public static Map<String, Object> applyQuestionAsset(Map<String, Object> validation,
                                                         String dataType,
                                                         String lookupCapture,
                                                         String assetCapture,
                                                         String assetCoverage,
                                                         String includeDefinitionsMarker,
                                                         Boolean includeDefinitionsChecked,
                                                         String onlineSearchMarker,
                                                         Boolean onlineSearchChecked) {
        if (validation == null) {
            return null;
        }
        apply(validation, dataType, lookupCapture, assetCapture, assetCoverage,
                includeDefinitionsMarker, includeDefinitionsChecked);
        if (!AssetValues.isAssetField(dataType)) {
            validation.remove(KEY_ONLINE_SEARCH_SCOPE);
            return validation;
        }
        return applyOnlineSearchScope(validation, dataType, onlineSearchMarker, onlineSearchChecked);
    }

    /**
     * Writes the «search every asset while online» checkbox. The hidden marker says the
     * control was on the page: without it a request that never showed the checkbox (an older
     * editor, a line column posted by script) keeps nothing. Any other type drops the key.
     */
    public static Map<String, Object> applyOnlineSearchScope(Map<String, Object> validation,
                                                             String dataType,
                                                             String marker,
                                                             Boolean checked) {
        if (validation == null) {
            return null;
        }
        if (AssetValues.isAssetField(dataType) && marker != null && Boolean.TRUE.equals(checked)) {
            validation.put(KEY_ONLINE_SEARCH_SCOPE, ALL_ACTIVE);
        } else {
            validation.remove(KEY_ONLINE_SEARCH_SCOPE);
        }
        return validation;
    }

    /** The two «show the equipment's …» boxes of a form's equipment field. Any other type drops both. */
    public static Map<String, Object> applyAssetCard(Map<String, Object> validation, String dataType, Boolean state, Boolean history) {
        boolean asset = AssetValues.isAssetField(dataType);
        keepFlag(validation, KEY_SHOW_ASSET_STATE, asset && Boolean.TRUE.equals(state));
        keepFlag(validation, KEY_SHOW_ASSET_HISTORY, asset && Boolean.TRUE.equals(history));
        return validation;
    }

    private static void keepFlag(Map<String, Object> validation, String key, boolean on) {
        if (on) {
            validation.put(key, true);
        } else {
            validation.remove(key);
        }
    }

    public static boolean showsAssetState(String dataType, Map<String, Object> validation) {
        return AssetValues.isAssetField(dataType) && validation != null && Boolean.TRUE.equals(validation.get(KEY_SHOW_ASSET_STATE));
    }

    public static boolean showsAssetHistory(String dataType, Map<String, Object> validation) {
        return AssetValues.isAssetField(dataType) && validation != null && Boolean.TRUE.equals(validation.get(KEY_SHOW_ASSET_HISTORY));
    }

    private static String capture(Map<String, Object> validation) {
        if (validation == null || validation.get(KEY_CAPTURE) == null) {
            return null;
        }
        return normalise(String.valueOf(validation.get(KEY_CAPTURE)));
    }

    private static String normalise(String value) {
        return value == null ? "" : value.trim().toUpperCase();
    }
}
