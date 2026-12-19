package com.hnp.backendofflinefirst.domain;

import java.util.Locale;

/**
 * The status filter of the filing list and its Excel file (V74). One value beyond the four
 * statuses: {@code AWAITING_APPROVAL}, a {@code SUBMITTED} filing of a form that requires
 * approval. {@code SUBMITTED} then means the accepted ones only, so a row the list labels
 * «در انتظار تأیید» never appears under «ثبت نهایی».
 *
 * @param status           the status, or null for every status
 * @param approvalRequired null for no constraint on the policy; true for REQUIRED only; false for
 *                         every policy but REQUIRED
 */
public record FormSubmissionListFilter(FormSubmissionStatus status, Boolean approvalRequired) {

    public static final String AWAITING_APPROVAL = "AWAITING_APPROVAL";

    public static final FormSubmissionListFilter ANY = new FormSubmissionListFilter(null, null);

    /** @throws IllegalArgumentException for a value that names nothing, as the list always did */
    public static FormSubmissionListFilter parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return ANY;
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (AWAITING_APPROVAL.equals(value)) {
            return new FormSubmissionListFilter(FormSubmissionStatus.SUBMITTED, Boolean.TRUE);
        }
        try {
            FormSubmissionStatus status = FormSubmissionStatus.valueOf(value);
            return new FormSubmissionListFilter(status,
                    status == FormSubmissionStatus.SUBMITTED ? Boolean.FALSE : null);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unknown form submission status: " + raw);
        }
    }

    public static FormSubmissionListFilter of(FormSubmissionStatus status) {
        return new FormSubmissionListFilter(status, null);
    }
}
