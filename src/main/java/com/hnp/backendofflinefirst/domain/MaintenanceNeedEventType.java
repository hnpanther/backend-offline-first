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
    SOURCE_RESTORED("فرم مبدأ بازگردانده شد"),
    /** V71: a person pressed an outbound action; the note names the action and the request. */
    ACTION_REQUESTED("درخواست به سامانهٔ دیگر ثبت شد"),
    ACTION_RESENT("درخواست دوباره فرستاده شد"),
    ACTION_SENT("درخواست ارسال شد"),
    ACTION_ACCEPTED("درخواست پذیرفته شد"),
    ACTION_REJECTED("درخواست رد شد"),
    ACTION_FAILED("ارسال درخواست ناموفق ماند"),
    /** Reported by the target system (§66 phase 3). The need itself does not move. */
    ACTION_COMPLETED("انجام شد در سامانهٔ مقصد");

    private final String labelFa;

    MaintenanceNeedEventType(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }
}
