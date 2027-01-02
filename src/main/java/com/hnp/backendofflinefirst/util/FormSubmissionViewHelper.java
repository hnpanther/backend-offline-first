package com.hnp.backendofflinefirst.util;

import com.hnp.backendofflinefirst.domain.FormApprovalPolicy;
import com.hnp.backendofflinefirst.domain.FormSubmissionActionType;
import com.hnp.backendofflinefirst.domain.VerificationVerdict;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import org.springframework.stereotype.Component;

/** Persian labels for ad-hoc form submission status and review actions. */
@Component("formSubmissionView")
public class FormSubmissionViewHelper {

    public String statusLabel(FormSubmissionStatus status) {
        if (status == null) {
            return "—";
        }
        return switch (status) {
            case DRAFT -> "پیش‌نویس";
            case SUBMITTED -> "ثبت نهایی";
            case APPROVED -> "تأییدشده";
            case VOIDED -> "ابطال‌شده";
        };
    }

    public String statusBadgeClass(FormSubmissionStatus status) {
        if (status == null) {
            return "bg-secondary";
        }
        return switch (status) {
            case DRAFT -> "bg-warning text-dark";
            case SUBMITTED -> "bg-primary";
            case APPROVED -> "bg-success";
            case VOIDED -> "bg-dark";
        };
    }

    public String actionLabel(FormSubmissionActionType action) {
        if (action == null) {
            return "—";
        }
        return switch (action) {
            case APPROVE -> "تأیید";
            case UNAPPROVE -> "لغو تأیید";
            case VOID -> "ابطال";
            case UNVOID -> "لغو ابطال";
            case REOPEN -> "باز کردن مجدد";
            case SUBMIT -> "ثبت نهایی";
            case IDENTIFY_ASSET -> "شناسایی تجهیز";
            case EXTERNAL_REQUEST -> "درخواست به سامانهٔ دیگر";
        };
    }

    public boolean canReopen(FormSubmissionStatus status) {
        return status == FormSubmissionStatus.SUBMITTED;
    }

    public boolean canApprove(FormSubmissionStatus status) {
        return status == FormSubmissionStatus.SUBMITTED;
    }

    public boolean canVoid(FormSubmissionStatus status) {
        return status == FormSubmissionStatus.SUBMITTED;
    }

    public boolean canUnapprove(FormSubmissionStatus status) {
        return status == FormSubmissionStatus.APPROVED;
    }

    public boolean canUnvoid(FormSubmissionStatus status) {
        return status == FormSubmissionStatus.VOIDED;
    }

    public boolean isDraft(FormSubmissionStatus status) {
        return status == FormSubmissionStatus.DRAFT;
    }

    /**
     * The status as a filing's page and list say it (V74): a filing submitted to a form that
     * requires approval is «در انتظار تأیید», not «ثبت نهایی» — it is not yet a fact.
     */
    public String statusLabelOf(FormSubmissionStatus status, String approvalPolicy) {
        return awaiting(status, approvalPolicy) ? "در انتظار تأیید" : statusLabel(status);
    }

    public String statusBadgeClassOf(FormSubmissionStatus status, String approvalPolicy) {
        return awaiting(status, approvalPolicy) ? "bg-warning text-dark" : statusBadgeClass(status);
    }

    /** The policy a filing was submitted under, in words; null for the ordinary optional approval. */
    public String policyLabel(String approvalPolicy) {
        FormApprovalPolicy policy = FormApprovalPolicy.of(approvalPolicy);
        return policy == FormApprovalPolicy.OPTIONAL ? null : policy.labelFa();
    }

    /** A verdict in words, for the filing's number on its page. */
    public String verdictLabel(VerificationVerdict verdict) {
        return verdict == null ? "—" : verdict.labelFa();
    }

    public String verdictBadgeClass(VerificationVerdict verdict) {
        if (verdict == null) {
            return "bg-secondary";
        }
        return switch (verdict) {
            case VALID -> "bg-success";
            case NOT_YET_VALID, PENDING_APPROVAL, UNDER_REVISION -> "bg-warning text-dark";
            case EXPIRED, REVOKED -> "bg-danger";
            default -> "bg-secondary";
        };
    }

    private static boolean awaiting(FormSubmissionStatus status, String approvalPolicy) {
        return status == FormSubmissionStatus.SUBMITTED
                && FormApprovalPolicy.of(approvalPolicy) == FormApprovalPolicy.REQUIRED;
    }
}
