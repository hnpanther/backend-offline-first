package com.hnp.backendofflinefirst.domain;

import java.util.Locale;

/**
 * Where an asset's parameter readings in a history come from (2026-12-13): accepted log-sheet
 * rounds, accepted form filings (an asset-parameter line, V40's {@code form_parameter_readings}),
 * or both.
 *
 * <p>The same three choices on every surface that shows an asset's readings — the parameter
 * report, the asset history report, their Excel files, and the tablet's asset card — so «فقط
 * فرم» means the same rows everywhere.
 */
public enum ReadingSource {
    ALL("همه منابع"),
    ROUND("فقط لاگ‌شیت"),
    FORM("فقط فرم");

    private final String labelFa;

    ReadingSource(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    /** The lower-case value a URL carries. */
    public String param() {
        return name().toLowerCase(Locale.ROOT);
    }

    public boolean includesRounds() {
        return this != FORM;
    }

    public boolean includesForms() {
        return this != ROUND;
    }

    /**
     * Reads a request parameter, case-insensitively; anything blank or unknown is
     * {@code fallback}. Never an error: a stale bookmark must still open the page.
     */
    public static ReadingSource parse(String raw, ReadingSource fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }
}
