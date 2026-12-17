package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.FormParameterReading;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface FormParameterReadingRepository extends JpaRepository<FormParameterReading, Long> {

    /** Whether anything of this kind was recorded for the asset — `MasterDataDeleteService` keeps such an asset. */
    boolean existsByAssetId(Long assetId);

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

    // ------------------------------------------------------------------ an asset's history

    /**
     * Whether any accepted filing recorded a reading on this asset — one index probe. Lets every
     * history read an asset no form ever touched exactly as it read it before V67.
     */
    boolean existsByAssetIdAndActiveTrue(Long assetId);

    /**
     * Shared by the page and its count: one asset's reading occasions — an accepted round's entry
     * ({@code R}, the entry id) or an accepted filing ({@code F}, the filing id) — in a window,
     * optionally only those that stored a value for one parameter.
     *
     * <p>The round branch is the same predicate as {@code LogSheetEntryRepository
     * .findSubmittedReadingRowsByAssetId} / {@code findSubmittedReadingsForField}, so «همه منابع»
     * shows exactly the rounds «فقط لاگ‌شیت» shows. The filing branch reads the asset's active
     * samples (V40) through {@code idx_form_parameter_readings_asset_history} (V67), or through
     * {@code idx_form_parameter_readings_asset_key} for one parameter. Each branch is switched off
     * by a bound boolean, which PostgreSQL folds into a one-time filter: the branch not asked for
     * is never read.
     */
    String OCCASIONS = """
            SELECT 'R' AS kind, e.id AS source_id, COALESCE(s.completed_at, s.submitted_at) AS read_at
              FROM log_sheet_entries e
              JOIN log_sheets s ON s.id = e.log_sheet_id
             WHERE CAST(:rounds AS boolean)
               AND e.asset_id = :assetId
               AND s.status IN ('SUBMITTED', 'APPROVED')
               AND (CAST(:fromAt AS bigint) IS NULL OR COALESCE(s.completed_at, s.submitted_at) >= CAST(:fromAt AS bigint))
               AND (CAST(:toAt AS bigint) IS NULL OR COALESCE(s.completed_at, s.submitted_at) <= CAST(:toAt AS bigint))
               AND (CAST(:fieldKey AS text) IS NULL OR (
                        e.form_data ->> CAST(:fieldKey AS text) IS NOT NULL
                    AND btrim(e.form_data ->> CAST(:fieldKey AS text)) <> ''
                    AND e.form_data ->> CAST(:fieldKey AS text) <> 'null'))
            UNION ALL
            SELECT 'F', r.form_submission_id, MAX(r.read_at)
              FROM form_parameter_readings r
             WHERE CAST(:forms AS boolean)
               AND r.asset_id = :assetId
               AND r.active
               AND (CAST(:fromAt AS bigint) IS NULL OR r.read_at >= CAST(:fromAt AS bigint))
               AND (CAST(:toAt AS bigint) IS NULL OR r.read_at <= CAST(:toAt AS bigint))
               AND (CAST(:fieldKey AS text) IS NULL OR lower(r.field_key) = lower(CAST(:fieldKey AS text)))
             GROUP BY r.form_submission_id
            """;

    /**
     * The newest accepted filings that recorded readings on one asset, for the asset history
     * timeline: {@code [filingId, readAt, readings, worst]} where {@code worst} is 2 for a danger
     * reading, 1 for a warning and 0 otherwise. Bounded by {@code limit}; the asset's samples are
     * read through {@code idx_form_parameter_readings_asset_history}.
     */
    @Query(value = """
            SELECT r.form_submission_id, MAX(r.read_at), count(*),
                   MAX(CASE r.severity WHEN 'DANGER' THEN 2 WHEN 'WARNING' THEN 1 ELSE 0 END)
              FROM form_parameter_readings r
             WHERE r.asset_id = :assetId
               AND r.active
             GROUP BY r.form_submission_id
             ORDER BY MAX(r.read_at) DESC, r.form_submission_id DESC
             LIMIT :limit
            """, nativeQuery = true)
    List<Object[]> findFilingEventsForAsset(@Param("assetId") Long assetId, @Param("limit") int limit);

    /** One page of occasions, newest first: {@code [kind, sourceId, readAt]}. */
    @Query(value = "SELECT o.kind, o.source_id, o.read_at FROM (" + OCCASIONS + """
            ) o
            ORDER BY o.read_at DESC NULLS LAST, o.kind DESC, o.source_id DESC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<Object[]> findHistoryOccasions(@Param("assetId") Long assetId,
                                        @Param("rounds") boolean rounds,
                                        @Param("forms") boolean forms,
                                        @Param("fromAt") Long fromAt,
                                        @Param("toAt") Long toAt,
                                        @Param("fieldKey") String fieldKey,
                                        @Param("limit") int limit,
                                        @Param("offset") long offset);

    @Query(value = "SELECT count(*) FROM (" + OCCASIONS + ") o", nativeQuery = true)
    long countHistoryOccasions(@Param("assetId") Long assetId,
                               @Param("rounds") boolean rounds,
                               @Param("forms") boolean forms,
                               @Param("fromAt") Long fromAt,
                               @Param("toAt") Long toAt,
                               @Param("fieldKey") String fieldKey);

    /** The accepted samples of one asset in these filings, newest filing first. */
    @Query("""
            SELECT r FROM FormParameterReading r
             WHERE r.assetId = :assetId
               AND r.active = true
               AND r.formSubmissionId IN :submissionIds
             ORDER BY r.readAt DESC, r.formSubmissionId DESC, r.id ASC
            """)
    List<FormParameterReading> findActiveForAssetAndSubmissions(@Param("assetId") Long assetId,
                                                                @Param("submissionIds") Collection<Long> submissionIds);

    /**
     * One asset's accepted numeric samples of one parameter, oldest first, for the trend chart.
     * Served by {@code idx_form_parameter_readings_asset_key}.
     */
    @Query("""
            SELECT r FROM FormParameterReading r
             WHERE r.assetId = :assetId
               AND lower(r.fieldKey) = lower(:key)
               AND r.active = true
               AND r.numericValue IS NOT NULL
               AND (:fromAt IS NULL OR r.readAt >= :fromAt)
               AND (:toAt IS NULL OR r.readAt <= :toAt)
             ORDER BY r.readAt ASC, r.id ASC
            """)
    List<FormParameterReading> findNumericSeries(@Param("assetId") Long assetId,
                                                 @Param("key") String key,
                                                 @Param("fromAt") Long fromAt,
                                                 @Param("toAt") Long toAt);

    /**
     * The newest accepted filings of each asset, at most {@code perAsset} each, newest first —
     * for the asset card (2026-12-13). One statement whatever the number of assets: a lateral,
     * bounded index scan per asset through {@code idx_form_parameter_readings_asset_history}.
     * Columns: asset id, filing id, read at.
     *
     * <p>{@code DISTINCT} on the index's own order, not {@code GROUP BY}: an index scan, a Unique
     * node and a Limit, so the scan stops after {@code perAsset} filings instead of aggregating the
     * asset's whole history. Every active sample of one filing carries the filing's one read time
     * ({@code FormParameterReadingService.collect}); if that ever stopped holding, a filing would be
     * listed twice and the caller keeps its first (newest) row.
     */
    @Query(value = """
            SELECT ids.asset_id, f.form_submission_id, f.read_at
              FROM unnest(CAST(:assetIds AS bigint[])) ids(asset_id)
              CROSS JOIN LATERAL (
                  SELECT DISTINCT r.read_at, r.form_submission_id
                    FROM form_parameter_readings r
                   WHERE r.asset_id = ids.asset_id
                     AND r.active
                   ORDER BY r.read_at DESC, r.form_submission_id DESC
                   LIMIT :perAsset
              ) f
            """, nativeQuery = true)
    List<Object[]> findRecentFilingsForAssets(@Param("assetIds") Long[] assetIds,
                                              @Param("perAsset") int perAsset);

    /** Every active sample of these (asset, filing) pairs' assets in these filings. */
    @Query("""
            SELECT r FROM FormParameterReading r
             WHERE r.assetId IN :assetIds
               AND r.active = true
               AND r.formSubmissionId IN :submissionIds
            """)
    List<FormParameterReading> findActiveForAssetsAndSubmissions(@Param("assetIds") Collection<Long> assetIds,
                                                                 @Param("submissionIds") Collection<Long> submissionIds);
}
