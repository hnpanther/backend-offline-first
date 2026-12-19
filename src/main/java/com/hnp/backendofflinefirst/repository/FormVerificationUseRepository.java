package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.FormVerificationUse;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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
}
