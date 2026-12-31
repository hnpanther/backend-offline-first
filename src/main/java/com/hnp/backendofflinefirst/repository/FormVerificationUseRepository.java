package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.FormVerificationUse;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface FormVerificationUseRepository extends JpaRepository<FormVerificationUse, Long> {

    /** Newest first, bounded by the page: a permit used a thousand times is not read whole. */
    List<FormVerificationUse> findByFormSubmissionIdOrderByUsedAtDescIdDesc(Long formSubmissionId, Pageable page);

    long countByFormSubmissionId(Long formSubmissionId);

    Optional<FormVerificationUse> findByUsedByUserIdAndClientActionId(Long usedByUserId, String clientActionId);

    /**
     * The stages already recorded on one filing (V75), for {@code once} and {@code requires}: one
     * row per distinct label, read from {@code idx_form_verification_uses_submission}.
     */
    @Query("SELECT DISTINCT u.actionLabel FROM FormVerificationUse u WHERE u.formSubmissionId = :submissionId")
    List<String> recordedStages(@Param("submissionId") Long submissionId);

    /**
     * For {@code blockedAfterDanger}: of each number field of the named stages, the severity it was
     * last recorded with. A use that left the field empty carries none and so changes nothing.
     */
    @Query(value = """
            SELECT DISTINCT ON (u.action_label, f ->> 'key')
                   u.action_label AS stage, f ->> 'key' AS fieldKey, f ->> 'severity' AS severity
              FROM form_verification_uses u
             CROSS JOIN LATERAL jsonb_array_elements(u.stage_fields) AS f
             WHERE u.form_submission_id = :submissionId
               AND u.action_label IN (:stages)
               AND f ->> 'severity' IS NOT NULL
             ORDER BY u.action_label, f ->> 'key', u.used_at DESC, u.id DESC
            """, nativeQuery = true)
    List<LastSeverity> lastSeverities(@Param("submissionId") Long submissionId, @Param("stages") Collection<String> stages);

    interface LastSeverity {
        String getStage();

        String getFieldKey();

        String getSeverity();
    }
}
