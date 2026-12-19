package com.hnp.backendofflinefirst.domain;

/**
 * The answer to «is this number valid now?» (V74). Only {@link #VALID} authorises anything; every
 * other verdict says why not, and none of them shows the filing's answers except
 * {@link #NOT_YET_VALID}, whose verifier needs to see what it will allow once it opens, and
 * {@link #CLOSED} (V75), whose verifier needs to see what was recorded before it closed.
 *
 * <p>{@link #OUT_OF_SCOPE} is written to the audit and never returned: the caller is told
 * {@link #NOT_FOUND}, so a number cannot be probed for existence outside one's units.
 */
public enum VerificationVerdict {

    VALID("معتبر", true),
    NOT_YET_VALID("هنوز معتبر نشده", false),
    EXPIRED("منقضی شده", false),
    PENDING_APPROVAL("در انتظار تأیید — معتبر نیست", false),
    UNDER_REVISION("در حال اصلاح — معتبر نیست", false),
    REVOKED("ابطال شده", false),
    /** A closing stage was recorded (V75): the work is over; the record stays readable. */
    CLOSED("بسته شده", false),
    NOT_FOUND("یافت نشد", false),
    OUT_OF_SCOPE("یافت نشد", false),
    AMBIGUOUS("این شماره در چند فرم هست؛ فرم را انتخاب کنید", false);

    private final String labelFa;
    private final boolean authorises;

    VerificationVerdict(String labelFa, boolean authorises) {
        this.labelFa = labelFa;
        this.authorises = authorises;
    }

    public String labelFa() {
        return labelFa;
    }

    /** True only for {@link #VALID}: the one verdict a use may be recorded against. */
    public boolean authorises() {
        return authorises;
    }

    /** Whether the verifier is shown the filing's chosen answers. */
    public boolean showsContents() {
        return this == VALID || this == NOT_YET_VALID || this == CLOSED;
    }

    /** What the caller is told for this verdict. */
    public VerificationVerdict answered() {
        return this == OUT_OF_SCOPE ? NOT_FOUND : this;
    }
}
