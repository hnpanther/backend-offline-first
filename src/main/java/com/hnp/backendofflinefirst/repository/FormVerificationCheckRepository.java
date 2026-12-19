package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.FormVerificationCheck;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FormVerificationCheckRepository extends JpaRepository<FormVerificationCheck, Long> {

    /** Lookups that found this filing, through {@code idx_form_verification_checks_submission}. */
    long countByFormSubmissionId(Long formSubmissionId);
}
