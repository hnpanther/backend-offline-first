package com.hnp.backendofflinefirst.domain;

/** What a supervisor decided about the reading of one asset in a finished round (V87). */
public enum ReadingDecisionKind {
    /** No reading of this asset stands. */
    REJECT("رد شد"),
    /** An earlier reading of the same round was put back. */
    RESTORE("بازگردانده شد"),
    /** The reading of a kept submission stands. */
    TAKE("از ثبت ابطال‌شده جایگزین شد"),
    /** The supervisor wrote the value themself. */
    CORRECT("توسط سرپرست اصلاح شد");

    private final String label;

    ReadingDecisionKind(String label) {
        this.label = label;
    }

    /** As it stands after «ثبت …». */
    public String label() {
        return label;
    }
}
