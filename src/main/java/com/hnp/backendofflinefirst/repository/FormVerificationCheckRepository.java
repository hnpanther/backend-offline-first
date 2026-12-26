package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.FormVerificationCheck;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface FormVerificationCheckRepository extends JpaRepository<FormVerificationCheck, Long> {

    /** Lookups that found this filing, through {@code idx_form_verification_checks_submission}. */
    long countByFormSubmissionId(Long formSubmissionId);

    /** Serialises the photographs sent for one lookup, so its ceiling holds (issue R-55). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM FormVerificationCheck c WHERE c.id = :id")
    Optional<FormVerificationCheck> lockById(@Param("id") Long id);
}
