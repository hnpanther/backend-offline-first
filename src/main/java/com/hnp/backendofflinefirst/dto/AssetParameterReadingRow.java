package com.hnp.backendofflinefirst.dto;

import java.util.Map;

/**
 * One submitted log-sheet reading row for an asset (joined with sheet metadata).
 *
 * <p>{@code breachCauses} is the entry's stored key → cause map (V41), read in the same row so
 * the trend chart can mark a rate jump without a second query. Null when nothing breached or
 * when the caller did not select it.
 */
public record AssetParameterReadingRow(
        Long entryId,
        Long logSheetId,
        Long recordedAt,
        String templateName,
        String operatorName,
        Map<String, Object> formData,
        Long classId,
        Map<String, String> breachCauses
) {

    public AssetParameterReadingRow(Long entryId, Long logSheetId, Long recordedAt, String templateName,
                                    String operatorName, Map<String, Object> formData, Long classId) {
        this(entryId, logSheetId, recordedAt, templateName, operatorName, formData, classId, null);
    }
}
