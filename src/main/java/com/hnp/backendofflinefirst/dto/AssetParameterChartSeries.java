package com.hnp.backendofflinefirst.dto;

import java.util.List;

/**
 * Chart payload for one numeric parameter. Thresholds are not series-wide: each point carries
 * the band frozen on its own sheet, so a later edit does not redraw history.
 */
public record AssetParameterChartSeries(
        String fieldKey,
        String fieldLabel,
        String unit,
        List<AssetParameterChartPoint> points
) {}
