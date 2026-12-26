package com.hnp.backendofflinefirst.deviceclock.domain;

/** Why the time of a piece of field work was not simply the tablet's own clock (V81). */
public enum ClockIssue {
    /** Offline, the tablet showed a time before its last contact with the server; that contact was stored. */
    BEHIND_SERVER("زمان قطعی نیست"),
    /** The reported time lay in the server's future; the receipt time was stored. */
    FUTURE_REPLACED("زمان آینده؛ زمان دریافت ثبت شد"),
    /** The clock was wrong and the app corrected it; the stored time is right. */
    CORRECTED("ساعت اشتباه؛ برنامه اصلاح کرد");

    private final String labelFa;

    ClockIssue(String labelFa) {
        this.labelFa = labelFa;
    }

    public String getLabelFa() {
        return labelFa;
    }

    /** The issue of that name, or null, which a list reads as «every one». */
    public static ClockIssue of(String name) {
        for (ClockIssue issue : values()) {
            if (issue.name().equals(name)) {
                return issue;
            }
        }
        return null;
    }
}
