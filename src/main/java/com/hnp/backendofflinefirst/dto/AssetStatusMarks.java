package com.hnp.backendofflinefirst.dto;

/**
 * What a row of assets says about each one at a glance (2026-12-13): its worst open alarm, how many
 * alarms and maintenance needs are live on it, and its condition when that is not NORMAL.
 *
 * <p>The panel's answer to the tablet's asset chips. It is counts and a level only — no alarm id,
 * value, unit or note — so it is the same for a viewer who may not open another unit's alarm or
 * need: the asset card already shows such a viewer that the asset carries one (security.md §7b).
 *
 * @param alarmLevel {@code NORMAL}, {@code WARNING} or {@code DANGER}
 * @param condition  the effective condition, or null when it is NORMAL or the asset has no row
 */
public record AssetStatusMarks(String alarmLevel, int alarmCount, int needCount,
                               String condition, boolean conditionReviewed) {

    public static final AssetStatusMarks QUIET = new AssetStatusMarks("NORMAL", 0, 0, null, false);

    /** Nothing to show: no live alarm, no live need, a NORMAL condition. */
    public boolean quiet() {
        return alarmCount == 0 && needCount == 0 && condition == null;
    }

    public boolean hasAlarm() {
        return alarmCount > 0;
    }

    public boolean hasNeed() {
        return needCount > 0;
    }
}
