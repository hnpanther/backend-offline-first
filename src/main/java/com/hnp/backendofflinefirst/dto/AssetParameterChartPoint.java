package com.hnp.backendofflinefirst.dto;

/**
 * One reading on the trend chart, with the warning and danger bounds that applied to it.
 *
 * <p>The four bounds are null when the sheet froze no schema, or when a state gate suppressed
 * the parameter. The chart then draws the value and no threshold line through that point.
 *
 * <p>A point from a form filing (2026-12-13) has {@code formSubmissionId} set and
 * {@code logSheetId} null. A filing freezes no band of its own, so it carries the bounds of the
 * round plotted before it: the threshold line continues through it instead of breaking, and is
 * absent before the first round, or when only form readings are shown.
 *
 * <p>{@code rateBreach} (2026-12-13) is true when the reading's stored breach cause includes a
 * rate jump ({@code RATE}, {@code BAND_WARNING_AND_RATE}, {@code BAND_DANGER_AND_RATE}). It is
 * the judgement made when the reading was accepted, against the previous accepted sample from
 * either source — never recomputed from the points the chart happens to show.
 */
public record AssetParameterChartPoint(
        long timestamp,
        Double value,
        Long logSheetId,
        Double warningMin,
        Double warningMax,
        Double dangerMin,
        Double dangerMax,
        Long formSubmissionId,
        boolean rateBreach
) {

    /** A round's point, with the bounds its own sheet froze. */
    public AssetParameterChartPoint(long timestamp, Double value, Long logSheetId,
                                    Double warningMin, Double warningMax, Double dangerMin, Double dangerMax) {
        this(timestamp, value, logSheetId, warningMin, warningMax, dangerMin, dangerMax, null, false);
    }
}
