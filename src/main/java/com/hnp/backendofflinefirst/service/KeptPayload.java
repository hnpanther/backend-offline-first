package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The shape of one element of {@code log_sheet_void_submissions.payload}: one asset, as a tablet
 * sent it or as the round held it. In one place because it is written by two services and read by
 * three.
 */
final class KeptPayload {

    static final String ASSET_ID = "assetId";
    static final String ASSET_NAME = "assetName";
    static final String ENTRY_SOURCE = "entrySource";
    static final String MANUAL_ENTRY = "manualEntry";
    static final String FORM_DATA = "formData";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";
    /** Only on a displaced copy, whose author per asset is the server's own record. */
    static final String FILLED_BY = "filledByUserId";

    private KeptPayload() {
    }

    /** The round's own readings, exactly as they stand, for the copy kept when they are replaced. */
    static List<Map<String, Object>> ofRound(List<LogSheetEntry> entries) {
        return entries.stream().filter(entry -> entry.getAssetId() != null).map(entry -> {
            Map<String, Object> element = new LinkedHashMap<>();
            element.put(ASSET_ID, entry.getAssetId());
            element.put(ASSET_NAME, entry.getAssetName());
            element.put(ENTRY_SOURCE, entry.getEntrySource() == null ? null : entry.getEntrySource().name());
            element.put(FORM_DATA, entry.getFormData() == null
                    ? new LinkedHashMap<>() : new LinkedHashMap<>(entry.getFormData()));
            element.put(CREATED_AT, entry.getCreatedAt());
            element.put(UPDATED_AT, entry.getUpdatedAt());
            element.put(FILLED_BY, entry.getFilledByUserId());
            return element;
        }).toList();
    }

    static Map<String, Object> formData(Map<String, Object> element) {
        if (!(element.get(FORM_DATA) instanceof Map<?, ?> map)) {
            return null;
        }
        Map<String, Object> typed = new LinkedHashMap<>();
        map.forEach((key, value) -> typed.put(String.valueOf(key), value));
        return typed;
    }

    /** Who answered the round's own questions in this submission, when, and where. */
    static RoundAnswerWriter.Author roundAuthor(LogSheetVoidSubmission submission) {
        LogSheetVoidSubmission.DisplacedRound round = submission.getDisplacedRound();
        return submission.isDisplaced() && round != null
                ? new RoundAnswerWriter.Author(round.sheetFormFilledByUserId(), round.sheetFormUpdatedAt(), round.sheetFormSource())
                : new RoundAnswerWriter.Author(submission.getSubmittedByUserId(), submission.getSyncedAt(), "MOBILE");
    }

    /** One element as the reading it is: whose, when and how, with {@code formData} as it will be stored. */
    static EntryReadingWriter.Reading reading(LogSheetVoidSubmission submission, Map<String, Object> element,
                                              Map<String, Object> formData) {
        Long createdAt = longOf(element.get(CREATED_AT));
        Long updatedAt = longOf(element.get(UPDATED_AT));
        Object source = element.get(ENTRY_SOURCE);
        if (submission.isDisplaced()) {
            return new EntryReadingWriter.Reading(formData, createdAt, updatedAt,
                    source == null ? null : LogSheetEntrySource.valueOf(String.valueOf(source)),
                    longOf(element.get(FILLED_BY)));
        }
        Long finished = submission.getCompletedAt() != null ? submission.getCompletedAt() : submission.getSyncedAt();
        updatedAt = updatedAt != null ? updatedAt : finished;
        return new EntryReadingWriter.Reading(formData, createdAt != null ? createdAt : updatedAt, updatedAt,
                LogSheetEntrySource.reported((String) source, (Boolean) element.get(MANUAL_ENTRY)),
                submission.getSubmittedByUserId());
    }

    static Long longOf(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return value == null ? null : Long.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
