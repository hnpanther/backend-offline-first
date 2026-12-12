package com.hnp.backendofflinefirst.domain;

import java.util.Locale;

/**
 * The asset register's «تنظیمات اختصاصی» filter (2026-12-12): assets that carry something of their
 * own rather than only what their class gives them.
 *
 * <ul>
 *   <li>{@link #RULE} — alarm behaviour of its own: an asset rule (V65), an exception to a class
 *       rule's consecutive count (V42), or «only its own rules» switched on (V65).</li>
 *   <li>{@link #RANGES} — its own warning and danger bands over the class's parameters
 *       ({@code field_source = RANGES_ONLY}).</li>
 *   <li>{@link #FIELDS} — its own complete parameter list, detached from the class
 *       ({@code field_source = FULL}).</li>
 *   <li>{@link #ANY} — any of the three.</li>
 * </ul>
 *
 * <p>The query parameter value is the lower-case name; {@link #parse} reads anything else as «no
 * filter», never as a refusal, like the register's other filters.
 */
public enum AssetOwnSettingFilter {
    RULE, RANGES, FIELDS, ANY;

    /** The value written into the query string and compared in SQL. */
    public String param() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static AssetOwnSettingFilter parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
