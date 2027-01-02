package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import lombok.Value;

/**
 * One row of the panel's form-submission list (issue R-20).
 *
 * <p>Only what the list shows. The entity also carries {@code form_data} and the frozen field
 * definitions, both jsonb and the bulk of each row, and the list used to load both for every
 * filing it showed.
 */
@Value
public class FormSubmissionListRow {
    Long id;
    Long formDefinitionId;
    FormSubmissionStatus status;
    String reportedByName;
    Long reporterUnitId;
    Long subjectUnitId;
    Long submittedAt;
    Long updatedAt;
    /** The policy frozen at final submit (V74); null on a draft and before V74. */
    String approvalPolicy;
    /** The unit it was referred to (V92); null for most. */
    Long followUpUnitId;
}
