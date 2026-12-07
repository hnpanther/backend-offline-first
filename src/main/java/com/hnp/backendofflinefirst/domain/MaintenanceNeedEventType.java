package com.hnp.backendofflinefirst.domain;

/** One line of a maintenance need's timeline (V58). */
public enum MaintenanceNeedEventType {
    RAISED("ثبت از فرم"),
    STARTED("شروع کار"),
    DONE("انجام شد"),
    CANCELLED("لغو"),
    /** The filing was voided or reopened without this type before the work started. */
    SOURCE_WITHDRAWN("فرم مبدأ پس گرفته شد"),
    /** The voided filing was restored, so the need it had raised is open again. */
    SOURCE_RESTORED("فرم مبدأ بازگردانده شد");

    private final String labelFa;

    MaintenanceNeedEventType(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }
}
