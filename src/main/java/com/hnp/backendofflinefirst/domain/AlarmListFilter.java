package com.hnp.backendofflinefirst.domain;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What the alarm queue is showing, in one value shared by the page and {@code GET /alarms/export},
 * so the Excel file can never hold a different set of rows from the screen (the same reason as
 * {@link LogSheetListFilter}).
 *
 * <p>Bad input falls back to the default rather than failing: a list page answers a mistyped
 * query parameter with the default list, never an error page.
 *
 * @param state    {@code LIVE} (default: open and acknowledged), {@code OPEN}, {@code ACKNOWLEDGED},
 *                 {@code CLOSED} or {@code ALL}
 * @param severity null for both severities
 * @param assetId  one asset, from the register's badge or the asset card's link
 * @param q        free text matched against the asset's code and name and the parameter's label
 *                 and key; null when absent or blank
 */
public record AlarmListFilter(String state, FieldValidationSeverity severity, Long assetId, String q) {

    /** Longer text is cut, not refused: nobody types an asset code this long. */
    public static final int MAX_TEXT = 100;

    public static AlarmListFilter fromParameters(Map<String, String> params) {
        return new AlarmListFilter(
                normaliseState(params.get("state")),
                parseSeverity(params.get("severity")),
                parseId(params.get("assetId")),
                normaliseText(params.get("q")));
    }

    /** The states the filter keeps; null for {@code ALL}, which adds no predicate at all. */
    public Set<AlarmState> states() {
        return switch (state) {
            case "OPEN" -> EnumSet.of(AlarmState.OPEN);
            case "ACKNOWLEDGED" -> EnumSet.of(AlarmState.ACKNOWLEDGED);
            case "CLOSED" -> EnumSet.of(AlarmState.CLOSED);
            case "ALL" -> null;
            default -> EnumSet.of(AlarmState.OPEN, AlarmState.ACKNOWLEDGED);
        };
    }

    public String severityName() {
        return severity == null ? "" : severity.name();
    }

    static String normaliseState(String raw) {
        if (raw == null || raw.isBlank()) {
            return "LIVE";
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        return List.of("LIVE", "OPEN", "ACKNOWLEDGED", "CLOSED", "ALL").contains(value) ? value : "LIVE";
    }

    static FieldValidationSeverity parseSeverity(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (value.equals("WARNING")) {
            return FieldValidationSeverity.WARNING;
        }
        if (value.equals("DANGER")) {
            return FieldValidationSeverity.DANGER;
        }
        return null;
    }

    static Long parseId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long id = Long.parseLong(raw.trim());
            return id > 0 ? id : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static String normaliseText(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > MAX_TEXT ? trimmed.substring(0, MAX_TEXT) : trimmed;
    }
}
