package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.FormParameterReading;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface FormParameterReadingRepository extends JpaRepository<FormParameterReading, Long> {

    List<FormParameterReading> findByFormSubmissionId(Long formSubmissionId);

    void deleteByFormSubmissionId(Long formSubmissionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE FormParameterReading r
               SET r.active = false
             WHERE r.formSubmissionId = :submissionId
               AND r.active = true
            """)
    int deactivateBySubmissionId(@Param("submissionId") Long submissionId);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE FormParameterReading r SET r.active = true WHERE r.formSubmissionId = :submissionId AND r.active = false AND r.superseded = false")
    int activateBySubmissionId(@Param("submissionId") Long submissionId);

    @Query("""
            SELECT r FROM FormParameterReading r
             WHERE r.assetId = :assetId
               AND lower(r.fieldKey) = lower(:key)
               AND r.active = true
               AND r.readAt > :after
             ORDER BY r.readAt DESC, r.id DESC
            """)
    List<FormParameterReading> findActiveReadings(@Param("assetId") Long assetId,
                                                  @Param("key") String key,
                                                  @Param("after") long after,
                                                  org.springframework.data.domain.Pageable pageable);

    /**
     * The newest active numeric sample of this asset and parameter strictly before {@code before}.
     * {@code excludeSubmissionId} of {@code -1} excludes nothing.
     */
    @Query(value = """
            SELECT r.value_text, r.numeric_value, r.read_at
              FROM form_parameter_readings r
             WHERE r.asset_id = :assetId
               AND lower(r.field_key) = lower(CAST(:key AS text))
               AND r.active = true
               AND r.read_at < :before
               AND r.form_submission_id <> :excludeSubmissionId
             ORDER BY r.read_at DESC, r.id DESC
             LIMIT 1
            """, nativeQuery = true)
    List<Object[]> findPreviousNumber(@Param("assetId") Long assetId,
                                      @Param("key") String key,
                                      @Param("before") long before,
                                      @Param("excludeSubmissionId") long excludeSubmissionId);

    /**
     * The newest active sample of every parameter on these assets, one row per asset and key.
     * The partial index {@code idx_form_parameter_readings_asset_key} serves this.
     */
    @Query(value = """
            SELECT DISTINCT ON (r.asset_id, lower(r.field_key))
                   r.asset_id, r.field_key, r.value_text, r.numeric_value, r.read_at
              FROM form_parameter_readings r
             WHERE r.asset_id IN (:assetIds)
               AND r.active = true
               AND r.read_at < :before
             ORDER BY r.asset_id, lower(r.field_key), r.read_at DESC, r.id DESC
            """, nativeQuery = true)
    List<Object[]> findLatestActiveForAssets(@Param("assetIds") Collection<Long> assetIds,
                                             @Param("before") long before);
}
