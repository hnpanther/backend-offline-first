package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.LookupValues;
import com.hnp.backendofflinefirst.domain.SignatureValues;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One stored answer as a reader should see it in a report or an Excel file — never a Java map.
 *
 * <p>Shared by the asset parameter report and the form-filing export so the two print the same
 * answer the same way: a reference is not a reading («۲ پیوست», «امضا» — a signature's map would
 * print an internal user id, roadmap §32); a reference-list answer reads as its recorded label and
 * code; an asset answer as the asset's label and code; a line group as its number of rows; a date
 * and time ({@code {type:"datetime", epochMs}}) as its Jalali date and time in the plant's zone, and
 * a yes/no as «بله» / «خیر» — before 2026-12-20 the first printed the raw map with its epoch
 * milliseconds and the second «true», which made a permit's Excel file unreadable.
 */
public final class AnswerText {

    private AnswerText() {
    }

    /** {@code null} for no answer, so each caller picks its own placeholder. */
    public static String of(Object value) {
        if (value == null) {
            return null;
        }
        if (AttachmentReferences.looksLikeAttachmentValue(value)) {
            int count = AttachmentReferences.idsOf(value).size();
            return SignatureValues.isSignatureValue(value) ? "امضا" : count + " پیوست";
        }
        if (value instanceof Boolean yes) {
            return yes ? "بله" : "خیر";
        }
        if (isDateTimeValue(value)) {
            Long epoch = com.hnp.backendofflinefirst.domain.DateTimeValues.parseEpoch(value);
            return epoch == null ? null : com.hnp.backendofflinefirst.util.DateUtils.jalaliDateTime(epoch);
        }
        if (com.hnp.backendofflinefirst.domain.CalculatedValues.isStamp(value)) {
            return com.hnp.backendofflinefirst.domain.CalculatedValues.display(value);
        }
        String unit = com.hnp.backendofflinefirst.domain.UnitValues.displayOf(value);
        if (unit != null) {
            return unit;
        }
        String lookup = LookupValues.displayOfValue(value);
        if (lookup != null) {
            return lookup;
        }
        String asset = AssetValues.displayOf(value);
        if (asset != null) {
            return asset;
        }
        if (value instanceof Iterable<?> iterable) {
            List<String> parts = new ArrayList<>();
            int rows = 0;
            for (Object item : iterable) {
                if (item instanceof Map<?, ?>) {
                    rows++;
                } else {
                    parts.add(String.valueOf(item));
                }
            }
            // A line group (rows of answers) is summarised, not flattened into one cell.
            return rows > 0 ? rows + " ردیف" : String.join("، ", parts);
        }
        return String.valueOf(value);
    }

    /** The stored shape of a {@code datetime} answer; a bare number is never guessed to be a date. */
    static boolean isDateTimeValue(Object value) {
        return value instanceof Map<?, ?> map
                && com.hnp.backendofflinefirst.domain.DateTimeValues.TYPE_VALUE.equals(
                        map.get(com.hnp.backendofflinefirst.domain.DateTimeValues.TYPE_KEY))
                && map.containsKey(com.hnp.backendofflinefirst.domain.DateTimeValues.EPOCH_KEY);
    }
}
