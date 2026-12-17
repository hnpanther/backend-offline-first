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
 * code; an asset answer as the asset's label and code; a line group as its number of rows.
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
        if (com.hnp.backendofflinefirst.domain.CalculatedValues.isStamp(value)) {
            return com.hnp.backendofflinefirst.domain.CalculatedValues.display(value);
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
}
