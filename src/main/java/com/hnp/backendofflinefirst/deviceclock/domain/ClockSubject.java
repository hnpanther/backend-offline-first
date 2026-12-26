package com.hnp.backendofflinefirst.deviceclock.domain;

/** The kinds of field work a clock report can be about. */
public enum ClockSubject {
    ROUND("لاگ‌شیت"),
    FORM("فرم");

    private final String labelFa;

    ClockSubject(String labelFa) {
        this.labelFa = labelFa;
    }

    public String getLabelFa() {
        return labelFa;
    }

    /** The subject of that name, or null, which a list reads as «both». */
    public static ClockSubject of(String name) {
        for (ClockSubject subject : values()) {
            if (subject.name().equals(name)) {
                return subject;
            }
        }
        return null;
    }
}
