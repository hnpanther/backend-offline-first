package com.hnp.backendofflinefirst.domain;

/**
 * Why one stored reading of one parameter counts as a breach.
 *
 * <p>Stamped when the reading is accepted and copied onto the alarm that reading sustains, so
 * the queue can say which of the two rules fired: the warning or danger band, the change from
 * the previous accepted sample, or both. A reading that is inside both stays unmarked.
 */
public enum ReadingBreachCause {

    BAND_WARNING("خارج از بازهٔ هشدار"),
    BAND_DANGER("خارج از بازهٔ خطر"),
    RATE("تغییر نسبت به قرائت قبلی"),
    BAND_WARNING_AND_RATE("خارج از بازهٔ هشدار و تغییر نسبت به قرائت قبلی"),
    BAND_DANGER_AND_RATE("خارج از بازهٔ خطر و تغییر نسبت به قرائت قبلی");

    private final String labelFa;

    ReadingBreachCause(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    /**
     * The cause of one parameter, or null when neither rule fired.
     *
     * @param band the band judgement alone, before a rate jump is allowed to upgrade it
     * @param rate true when the absolute change from the previous accepted sample exceeds the limit
     */
    public static ReadingBreachCause of(FieldValidationSeverity band, boolean rate) {
        boolean warning = band == FieldValidationSeverity.WARNING;
        boolean danger = band == FieldValidationSeverity.DANGER;
        if (danger && rate) {
            return BAND_DANGER_AND_RATE;
        }
        if (warning && rate) {
            return BAND_WARNING_AND_RATE;
        }
        if (danger) {
            return BAND_DANGER;
        }
        if (warning) {
            return BAND_WARNING;
        }
        if (rate) {
            return RATE;
        }
        return null;
    }

    /** A stored code, or null when it is blank or not one of these values. */
    public static String stored(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim()).name();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * True when a stored cause says the reading jumped further than its rate limit from the
     * previous accepted sample — alone or together with a band. The trend chart colours the
     * segment that leads into such a reading.
     */
    public static boolean includesRate(String raw) {
        String code = stored(raw);
        return code != null && (code.equals(RATE.name())
                || code.equals(BAND_WARNING_AND_RATE.name())
                || code.equals(BAND_DANGER_AND_RATE.name()));
    }

    /** The Persian label, or null when {@code raw} is not a known cause. */
    public static String labelOf(String raw) {
        String code = stored(raw);
        return code == null ? null : valueOf(code).labelFa;
    }
}
