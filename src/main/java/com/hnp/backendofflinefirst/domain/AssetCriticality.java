package com.hnp.backendofflinefirst.domain;

import java.util.Locale;

/**
 * How important a piece of equipment is, as a label beside the asset and on its alarms.
 *
 * <p>It does not change a band and it does not raise an alarm. Unset is the normal case:
 * most equipment has not been classified, and that is not the same as «عادی».
 */
public enum AssetCriticality {
    CRITICAL("حیاتی"),
    IMPORTANT("مهم"),
    NORMAL("عادی");

    private final String labelFa;

    AssetCriticality(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    /**
     * @return the stored name, or null when the field was left blank
     * @throws IllegalArgumentException when the value is not one of the three names
     */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String token = raw.trim().toUpperCase(Locale.ROOT);
        try {
            return valueOf(token).name();
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unknown asset criticality: " + raw.trim());
        }
    }

    /** Persian label for a stored name. An empty or unreadable value has no label. */
    public static String labelOf(String stored) {
        if (stored == null || stored.isBlank()) {
            return null;
        }
        try {
            return valueOf(stored.trim()).labelFa;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
