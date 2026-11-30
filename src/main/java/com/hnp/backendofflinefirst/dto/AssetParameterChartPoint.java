package com.hnp.backendofflinefirst.dto;

/**
 * One reading on the trend chart, with the warning and danger bounds that applied to it.
 *
 * <p>The four bounds are null when the sheet froze no schema, or when a state gate suppressed
 * the parameter. The chart then draws the value and no threshold line through that point.
 */
public record AssetParameterChartPoint(
        long timestamp,
        Double value,
        Long logSheetId,
        Double warningMin,
        Double warningMax,
        Double dangerMin,
        Double dangerMax
) {}
