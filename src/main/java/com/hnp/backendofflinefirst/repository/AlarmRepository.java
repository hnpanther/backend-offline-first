package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.AlarmState;
import com.hnp.backendofflinefirst.entity.Alarm;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AlarmRepository extends JpaRepository<Alarm, Long> {

    /** Whether anything of this kind was recorded for the asset — `MasterDataDeleteService` keeps such an asset. */
    boolean existsByAssetId(Long assetId);

    /**
     * The live alarm for one parameter of one asset, if any. The partial unique index
     * {@code ux_alarms_one_live_per_asset_and_field} (V18) allows at most one — whichever rule
     * raised it.
     */
    @Query("""
            SELECT a FROM Alarm a
            WHERE a.assetId = :assetId AND a.fieldDefinitionId = :fieldDefinitionId
              AND a.state <> com.hnp.backendofflinefirst.domain.AlarmState.CLOSED
            """)
    Optional<Alarm> findLive(@Param("assetId") Long assetId,
                             @Param("fieldDefinitionId") Long fieldDefinitionId);

    /**
     * Every live alarm of these assets — one query for a whole round, so the evaluation knows
     * which (asset, parameter) pairs need re-judging before it asks anything else.
     *
     * <p>Ordered by id, oldest first: the asset condition (V58) joins these labels into its
     * reason, and an unordered result would give the same alarms a different reason on the next
     * refresh — a row rewritten for nothing. V59's backfill uses the same order.
     */
    @Query("""
            SELECT a FROM Alarm a
            WHERE a.assetId IN :assetIds
              AND a.state <> com.hnp.backendofflinefirst.domain.AlarmState.CLOSED
            ORDER BY a.id
            """)
    List<Alarm> findLiveForAssets(@Param("assetIds") Collection<Long> assetIds);

    /**
     * The newest reading any closed alarm of this parameter on this asset has already used up.
     *
     * <p>Readings at or before it cannot raise a new alarm — otherwise closing an alarm whose
     * parameter is still out of range would see it raised again by the very readings it was
     * closed over. Withdrawn evidence is excluded: those readings were taken back, not used.
     * Asked per (asset, parameter), whichever rule raised the closed alarm: a reading spent is
     * spent, even if the parameter has since moved under another rule.
     */
    @Query("""
            SELECT MAX(a.lastReadingAt) FROM Alarm a
            WHERE a.assetId = :assetId AND a.fieldDefinitionId = :fieldDefinitionId
              AND a.state = com.hnp.backendofflinefirst.domain.AlarmState.CLOSED
              AND a.closeReason <> com.hnp.backendofflinefirst.domain.AlarmCloseReason.EVIDENCE_WITHDRAWN
            """)
    Long consumedWatermark(@Param("assetId") Long assetId,
                           @Param("fieldDefinitionId") Long fieldDefinitionId);

    boolean existsByAlarmRuleId(Long alarmRuleId);

    List<Alarm> findByAlarmRuleIdAndStateIn(Long alarmRuleId, Collection<AlarmState> states);

    // The queue's page query is AlarmListQuery: it adds only the filters given (AGENTS.md #259).

    @Query("""
            SELECT COUNT(a) FROM Alarm a
            WHERE (:unitIds IS NULL OR a.operationalUnitId IN :unitIds)
              AND a.state = :state
            """)
    long countInScope(@Param("unitIds") Collection<Long> unitIds, @Param("state") AlarmState state);

    /** Live alarms (either state) of one severity, in scope — the dashboard's «باز در محدوده خطر». */
    @Query("""
            SELECT COUNT(a) FROM Alarm a
            WHERE (:unitIds IS NULL OR a.operationalUnitId IN :unitIds)
              AND a.state <> com.hnp.backendofflinefirst.domain.AlarmState.CLOSED
              AND a.severity = :severity
            """)
    long countLiveInScopeWithSeverity(@Param("unitIds") Collection<Long> unitIds,
                                      @Param("severity") com.hnp.backendofflinefirst.domain.FieldValidationSeverity severity);

    /**
     * Alarm ids tied to one round: the alarm's current round, or any event that names it.
     * Indexed on both columns (V61). Capped by the caller. Does not load alarm rows.
     */
    @Query(value = """
            SELECT id FROM (
                SELECT a.id AS id FROM alarms a WHERE a.log_sheet_id = :sheetId
                UNION
                SELECT e.alarm_id AS id FROM alarm_events e WHERE e.log_sheet_id = :sheetId
            ) related
            ORDER BY id DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<Long> findIdsRelatedToLogSheet(@Param("sheetId") long sheetId, @Param("limit") int limit);

    /**
     * Alarm ids tied to one form filing: the alarm's newest filing, or any event that names it.
     * Indexed on both columns (V66). Capped by the caller. Does not load alarm rows.
     */
    @Query(value = """
            SELECT id FROM (
                SELECT a.id AS id FROM alarms a WHERE a.form_submission_id = :submissionId
                UNION
                SELECT e.alarm_id AS id FROM alarm_events e WHERE e.form_submission_id = :submissionId
            ) related
            ORDER BY id DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<Long> findIdsRelatedToFormSubmission(@Param("submissionId") long submissionId, @Param("limit") int limit);
}
