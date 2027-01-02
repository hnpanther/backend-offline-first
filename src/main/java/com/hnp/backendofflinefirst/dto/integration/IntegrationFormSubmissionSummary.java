package com.hnp.backendofflinefirst.dto.integration;

/**
 * One finished form filing as the list endpoint publishes it (V68).
 *
 * <p>Every timestamp is an ISO-8601 instant in UTC. {@code submittedAt}, {@code approvedAt} and
 * {@code updatedAt} are server time; {@code observedAt} is the time the device recorded for the
 * observation — replaced by the server's time when the device sent none or one in the server's
 * future — and is the time the filing's readings are dated by in the asset history and alarms.
 *
 * @param id              the filing's id — stable, and what the detail endpoint takes
 * @param status          SUBMITTED, APPROVED or VOIDED
 * @param form            which form
 * @param unit            the unit the filing was made for, which is the unit that reviews it
 * @param reportedBy      who filed it
 * @param lastSavedBy     who last changed its answers — not necessarily who filed it, when a
 *                        supervisor reopened and corrected it
 * @param approvedBy      who approved it; null unless APPROVED
 * @param source          WEB or MOBILE — the surface the filing was made on
 * @param submittedAt     when it was last finally submitted
 * @param approvedAt      when it was approved; null unless APPROVED
 * @param updatedAt       the last change of any kind; the key of an incremental pull
 * @param observedAt      device time of the observation, or the server's when that was missing
 *                        or in the future; null only on a filing older than the column
 * @param attachmentCount live photos, voice notes and signatures on it
 * @param approvalPolicy  NONE, OPTIONAL or REQUIRED, as frozen when the filing was submitted
 *                        (V74; OPTIONAL for a filing older than the column). A SUBMITTED filing
 *                        with REQUIRED is waiting for approval: it is published so that no window
 *                        passes it by, but it is not yet accepted — wait for APPROVED
 * @param verificationNumber the number the filing is looked up by on a tablet (V74), as the
 *                        filer wrote it, or the filing's id for a form numbered by id; null when
 *                        the form is not looked up
 * @param validFrom       start of the filing's validity window (V74), inclusive; null when none
 * @param validUntil      end of the validity window, exclusive; null when none
 * @param followUpUnit    the unit its filer named to follow it up (V92), when the form lets that unit see
 *                        the filing; null otherwise. {@code unitIds} never asks about it
 */
public record IntegrationFormSubmissionSummary(
        Long id,
        String status,
        IntegrationReferences.Form form,
        IntegrationReferences.Unit unit,
        IntegrationReferences.Person reportedBy,
        IntegrationReferences.Person lastSavedBy,
        IntegrationReferences.Person approvedBy,
        String source,
        String submittedAt,
        String approvedAt,
        String updatedAt,
        String observedAt,
        int attachmentCount,
        String approvalPolicy,
        String verificationNumber,
        String validFrom,
        String validUntil,
        IntegrationReferences.Unit followUpUnit) {
}
