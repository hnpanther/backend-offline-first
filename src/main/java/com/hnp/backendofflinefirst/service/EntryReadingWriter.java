package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.EntrySeverityEvaluator;
import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetEntryRevision;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Puts one recorded reading on the row of its asset, and keeps the one it replaces.
 *
 * <p>The one writer of every supervisor's decision about a finished round: a whole submission accepted
 * (V79) and a single asset's reading chosen, rejected, put back or corrected (V87). The reading keeps its
 * own author, time and source, and is judged again with the bands frozen on the round.
 */
@Component
@RequiredArgsConstructor
class EntryReadingWriter {

    private final LogSheetEntryRevisionService revisionService;
    private final RateOfChangeApplier rateOfChangeApplier;

    /** One reading as it was recorded: its values, when, how and by whom. */
    record Reading(Map<String, Object> formData, Long createdAt, Long updatedAt, LogSheetEntrySource source,
                   Long filledByUserId) {

        /** No reading: the row then says what every report already reads as «nobody read this asset». */
        static Reading none() {
            return new Reading(new LinkedHashMap<>(), null, null, null, null);
        }
    }

    /**
     * @param comparedBefore the rate of change is measured against the asset's last reading before this moment
     * @return the reading that stood there, as it is kept now, or null when there was none
     */
    LogSheetEntryRevision put(LogSheet sheet, LogSheetEntry entry, List<FieldDefinition> fields, Reading reading,
                              long comparedBefore, Long actorUserId, long now) {
        LogSheetEntryRevision replaced =
                revisionService.keepSupersededValue(entry, sheet, actorUserId, ActionSource.WEB, now);
        entry.setFormData(reading.formData());
        entry.setBreachCauses(null);
        entry.setFilledByUserId(reading.filledByUserId());
        entry.setEntrySource(reading.source());
        entry.setCreatedAt(reading.createdAt());
        entry.setUpdatedAt(reading.updatedAt());
        EntrySeverityEvaluator.apply(entry, fields);
        rateOfChangeApplier.apply(entry, fields, comparedBefore);
        return replaced;
    }
}
