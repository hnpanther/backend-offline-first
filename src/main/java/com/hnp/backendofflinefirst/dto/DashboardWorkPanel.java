package com.hnp.backendofflinefirst.dto;

/**
 * The landing dashboard's «کارهای مانده» section (2026-12-13): what is waiting on the people who see
 * this page, whatever the period chosen above — each count a link into the list filtered to it.
 *
 * <p>Each part is null when the viewer may not open the list it links to, and the template leaves
 * that tile out; the section is absent when all are null. Scoped exactly as each list is, so
 * the number and the length of the list it opens agree.
 *
 * @param openNeeds        live maintenance needs nobody has started — «تعیین تکلیف نشده»
 * @param inProgressNeeds  needs started and not finished
 * @param awaitingApproval rounds {@code SUBMITTED} and not yet approved or voided, of any age
 * @param silentTablets    operational tablets out of touch with work waiting on them (V80)
 */
public record DashboardWorkPanel(Long openNeeds, Long inProgressNeeds, Long awaitingApproval,
                                 Long silentTablets) {

    public boolean isEmpty() {
        return openNeeds == null && inProgressNeeds == null && awaitingApproval == null
                && silentTablets == null;
    }

    /**
     * The list's {@code status} value the awaiting-approval tile counts and links to, so neither the
     * controller nor the template spells the one status ({@code CompletedStatusConditionTest}).
     */
    public String awaitingApprovalStatus() {
        return com.hnp.backendofflinefirst.util.LogSheetViewHelper.AWAITING_APPROVAL_STATUS;
    }
}
