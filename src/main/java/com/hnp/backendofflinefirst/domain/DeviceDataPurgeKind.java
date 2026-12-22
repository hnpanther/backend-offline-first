package com.hnp.backendofflinefirst.domain;

/** What a tablet removed under the data-age ceiling (V77). */
public enum DeviceDataPurgeKind {
    ROUND("راند"),
    /** The copy of a round kept for the previous operator after it was handed to somebody else. */
    ARCHIVE("نسخهٔ راندِ واگذارشده"),
    FORM("فرم"),
    /** A photograph, sound or video whose owner was no longer on the tablet. */
    FILE("فایل"),
    NFC_FAULT("گزارش خرابی NFC"),
    /** Text typed into a form that was never saved, not even as a draft. */
    EDITOR("نوشتهٔ ذخیره‌نشده");

    private final String labelFa;

    DeviceDataPurgeKind(String labelFa) {
        this.labelFa = labelFa;
    }

    public String getLabelFa() {
        return labelFa;
    }
}
