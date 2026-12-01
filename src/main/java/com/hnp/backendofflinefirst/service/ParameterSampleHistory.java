package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.repository.FormParameterReadingRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The previous accepted number for one asset and one parameter.
 *
 * <p>Accepted means a finished log sheet ({@code SUBMITTED} or {@code APPROVED}) or an active
 * form-line sample. A draft, a void and a reopened filing are not samples. When this reading's
 * time is known, only a sample strictly earlier than that time counts, so a round delivered
 * late is compared with what was true before it, not with a later round already stored.
 */
@Service
@RequiredArgsConstructor
public class ParameterSampleHistory {

    private final LogSheetEntryRepository entryRepository;
    private final FormParameterReadingRepository formReadings;

    /**
     * @param beforeExclusive compare only with samples taken strictly before this instant;
     *                        {@link Long#MAX_VALUE} means the newest other sample
     * @param excludeEntryId the entry being written, so a resubmit is not its own previous
     * @param excludeSubmissionId the filing being written, for the same reason
     * @return null when there is no earlier numeric sample
     */
    public Double previousNumber(Long assetId, String key, long beforeExclusive,
                                 Long excludeEntryId, Long excludeSubmissionId) {
        if (assetId == null || key == null || key.isBlank()) {
            return null;
        }
        Sample sheet = sheetSample(entryRepository.findPreviousAcceptedNumber(
                assetId, key, beforeExclusive, excludeEntryId == null ? -1L : excludeEntryId));
        Sample form = formSample(formReadings.findPreviousNumber(
                assetId, key, beforeExclusive,
                excludeSubmissionId == null ? -1L : excludeSubmissionId));
        Sample chosen = later(sheet, form);
        return chosen == null ? null : chosen.number;
    }

    /** Sheet row: value text, completed-at. */
    private static Sample sheetSample(List<Object[]> rows) {
        if (rows == null || rows.isEmpty() || rows.get(0) == null || rows.get(0).length < 2) {
            return null;
        }
        Object[] row = rows.get(0);
        Double number = parse(row[0]);
        if (number == null || !(row[1] instanceof Number at)) {
            return null;
        }
        return new Sample(number, at.longValue());
    }

    /** Form row: value text, numeric value, read-at. The numeric column wins when it is set. */
    private static Sample formSample(List<Object[]> rows) {
        if (rows == null || rows.isEmpty() || rows.get(0) == null || rows.get(0).length < 3) {
            return null;
        }
        Object[] row = rows.get(0);
        Double number = row[1] instanceof Number numeric ? finite(numeric.doubleValue()) : parse(row[0]);
        if (number == null || !(row[2] instanceof Number at)) {
            return null;
        }
        return new Sample(number, at.longValue());
    }

    private static Sample later(Sample left, Sample right) {
        if (left == null) {
            return right;
        }
        if (right == null) {
            return left;
        }
        return right.readAt > left.readAt ? right : left;
    }

    private static Double parse(Object raw) {
        if (raw instanceof Number number) {
            return finite(number.doubleValue());
        }
        if (raw == null) {
            return null;
        }
        try {
            return finite(Double.parseDouble(raw.toString().trim()));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Double finite(double value) {
        return Double.isFinite(value) ? value : null;
    }

    private record Sample(double number, long readAt) {}
}
