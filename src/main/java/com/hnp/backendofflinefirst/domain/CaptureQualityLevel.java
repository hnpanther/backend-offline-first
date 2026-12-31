package com.hnp.backendofflinefirst.domain;

/**
 * How finely a tablet captures a photo, a video or a voice recording (V85, roadmap §87). What a level
 * means in pixels and bits belongs to the app; {@code STANDARD} is what every tablet used before.
 */
public enum CaptureQualityLevel {
    LOW("کم‌حجم"), STANDARD("استاندارد"), HIGH("بالا");

    private final String label;

    CaptureQualityLevel(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    /** A stored value nobody recognises reads as the usual quality. */
    public static CaptureQualityLevel stored(String value) {
        for (CaptureQualityLevel level : values()) {
            if (level.name().equals(value)) return level;
        }
        return STANDARD;
    }

    /** {@code null} when the form did not carry the field; refused when it carries anything else. */
    public static CaptureQualityLevel submitted(String value) {
        if (value == null) return null;
        for (CaptureQualityLevel level : values()) {
            if (level.name().equals(value)) return level;
        }
        throw new IllegalArgumentException("سطح کیفیت ضبط معتبر نیست.");
    }
}
