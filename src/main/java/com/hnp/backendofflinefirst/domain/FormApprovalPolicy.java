package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FormSubmission;

import java.util.Locale;

/**
 * What approval means for a field form (V74), stored on {@code form_definitions.approval_policy}
 * and frozen onto {@code form_submissions.approval_policy} at final submit.
 *
 * <p>The one question every effect of a filing asks is {@link #accepted(FormSubmission)}: is this
 * filing a fact the plant acts on? Maintenance needs (V58) and form-line alarm samples (V40) are
 * both raised from an accepted filing and withdrawn from one that stops being accepted. Before V74
 * «accepted» was «SUBMITTED or APPROVED»; it still is for {@link #NONE} and {@link #OPTIONAL}, and
 * for {@link #REQUIRED} it is «APPROVED» alone — a permit nobody has approved raises nothing.
 */
public enum FormApprovalPolicy {

    /** Final at submit; there is no approval at all. */
    NONE("بدون تأیید"),
    /** Accepted at submit; an approval is a signature after it. The behaviour before V74. */
    OPTIONAL("تأیید اختیاری"),
    /** Waits for a supervisor of its unit — not its filer or last editor — before it counts. */
    REQUIRED("نیازمند تأیید");

    private final String labelFa;

    FormApprovalPolicy(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    /**
     * A stored value. Null — a draft, or a filing submitted before V74 — and anything unreadable
     * is {@link #OPTIONAL}, the behaviour those filings were submitted under.
     */
    public static FormApprovalPolicy of(String stored) {
        if (stored == null || stored.isBlank()) {
            return OPTIONAL;
        }
        try {
            return valueOf(stored.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return OPTIONAL;
        }
    }

    /**
     * The editor's value. Unlike {@link #of} an unknown value is refused: a typo must not quietly
     * become «optional» on a form that was meant to require approval.
     */
    public static FormApprovalPolicy parseChoice(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("سیاست تأیید فرم را انتخاب کنید.");
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("سیاست تأیید فرم نامعتبر است: " + raw);
        }
    }

    /** The policy this filing was submitted under. */
    public static FormApprovalPolicy ofSubmission(FormSubmission submission) {
        return submission == null ? OPTIONAL : of(submission.getApprovalPolicy());
    }

    /**
     * Whether a filing is an accepted fact: the predicate behind maintenance needs and form-line
     * alarm samples. A draft and a voided filing never are.
     */
    public static boolean accepted(FormSubmission submission) {
        if (submission == null || submission.getStatus() == null) {
            return false;
        }
        return switch (submission.getStatus()) {
            case APPROVED -> true;
            case SUBMITTED -> ofSubmission(submission) != REQUIRED;
            default -> false;
        };
    }

    /** Submitted under {@link #REQUIRED} and not yet decided — «در انتظار تأیید». */
    public static boolean awaitingApproval(FormSubmission submission) {
        return submission != null
                && submission.getStatus() == FormSubmissionStatus.SUBMITTED
                && ofSubmission(submission) == REQUIRED;
    }
}
