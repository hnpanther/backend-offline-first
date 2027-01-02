package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface FormSubmissionRepository extends JpaRepository<FormSubmission, Long> {

    @Query(value = "SELECT coalesce(max(position), 0) FROM form_history_counters WHERE reporter_id = :userId", nativeQuery = true)
    long historyHead(Long userId);

    /** Which life of the database the positions belong to (issue R-66); see {@code database_life()} in V85. */
    @Query(value = "SELECT database_life()", nativeQuery = true)
    String historyGeneration();

    @Query(value = """
            SELECT submission_id AS id, local_id AS "localId", history_position AS position
              FROM form_submission_removals
             WHERE reporter_id = :userId AND history_position > :after AND history_position <= :through
             ORDER BY history_position
            """, nativeQuery = true)
    List<Removal> historyRemovals(Long userId, long after, long through, Pageable limit);

    interface Removal {
        Long getId();
        String getLocalId();
        Long getPosition();
    }

    List<FormSubmission> findByReportedByUserIdAndIdIn(Long userId, List<Long> ids);

    @Query("""
            SELECT s FROM FormSubmission s WHERE s.reportedByUserId = :userId
            AND s.historyPosition > :after AND s.historyPosition <= :through
            AND (s.status = com.hnp.backendofflinefirst.domain.FormSubmissionStatus.DRAFT
                 OR :since = 0 OR coalesce(s.syncedAt, s.submittedAt, s.updatedAt) >= :since)
            ORDER BY s.historyPosition
            """)
    List<FormSubmission> historyPage(Long userId, long after, long through, long since, Pageable limit);

    /** Filings whose equipment nobody has recognised; {@code idx_form_submissions_awaiting_asset} holds only these. */
    @Query("""
            SELECT s FROM FormSubmission s WHERE s.awaitingAsset = true
            AND s.status IN (com.hnp.backendofflinefirst.domain.FormSubmissionStatus.SUBMITTED,
                             com.hnp.backendofflinefirst.domain.FormSubmissionStatus.APPROVED)
            AND (:unitIds IS NULL OR s.subjectUnitId IN :unitIds)
            ORDER BY s.submittedAt DESC, s.id DESC
            """)
    org.springframework.data.domain.Page<FormSubmission> findAwaitingAsset(java.util.Collection<Long> unitIds, Pageable pageable);

    /**
     * Puts the filing in its author's next history pull, and nothing else: its version stays, so an open
     * edit is no conflict. The position itself is stamped by {@code trg_form_history_position}.
     */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @Query(value = "UPDATE form_submissions SET history_position = history_position WHERE id = :id", nativeQuery = true)
    int advanceHistory(Long id);

    Optional<FormSubmission> findByReportedByUserIdAndLocalId(Long userId, String localId);

    // A first delivery has no row to lock. Hash collisions only serialize unrelated creations.
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(:namespace, hashtext(:key))", nativeQuery = true)
    Integer lockDeliveryKey(int namespace, String key);

    boolean existsByFormDefinitionId(Long formDefinitionId);

    /**
     * Filings of these forms holding this number (V74), through
     * {@code ux_form_submissions_verification_key}: at most one per form.
     */
    List<FormSubmission> findByFormDefinitionIdInAndVerificationKey(java.util.Collection<Long> formDefinitionIds,
                                                                    String verificationKey);

    /** Whether another filing of this form already holds the number — never reused, voided ones included. */
    boolean existsByFormDefinitionIdAndVerificationKeyAndIdNot(Long formDefinitionId, String verificationKey, Long id);

    boolean existsByFormDefinitionIdAndVerificationKey(Long formDefinitionId, String verificationKey);

    boolean existsByFormDefinitionIdAndVerificationKeyIsNotNull(Long formDefinitionId);

    /**
     * Whether a filing of this form holds a number that is not its own id — one typed by a filer.
     * Switching such a form to id numbers could give a new filing an id someone already typed.
     */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM form_submissions
                            WHERE form_definition_id = :formId
                              AND verification_key IS NOT NULL
                              AND verification_key <> CAST(id AS text))
            """, nativeQuery = true)
    boolean hasTypedVerificationNumbers(@org.springframework.data.repository.query.Param("formId") Long formId);

    List<FormSubmission> findByReportedByUserIdAndStatusOrderByUpdatedAtDesc(
            Long userId, FormSubmissionStatus status);

    // The panel list is FormSubmissionListQuery (issue R-20): unit-scoped on subject_unit_id
    // only, mirroring a log sheet's operational_unit_id. Author is not a list predicate; own work
    // reaches the tablet through the owner history feed, like «کارتابل من» for assignees.

    List<FormSubmission> findTop30ByFormDefinitionIdAndStatusInOrderByIdDesc(
            Long formDefinitionId, java.util.Collection<FormSubmissionStatus> statuses);
}
