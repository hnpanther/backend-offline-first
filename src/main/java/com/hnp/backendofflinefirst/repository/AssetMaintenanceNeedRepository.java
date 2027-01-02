package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface AssetMaintenanceNeedRepository extends JpaRepository<AssetMaintenanceNeed, Long> {

    /** Whether anything of this kind was recorded for the asset — `MasterDataDeleteService` keeps such an asset. */
    boolean existsByAssetId(Long assetId);

    List<AssetMaintenanceNeed> findByFormSubmissionIdIn(java.util.Collection<Long> formSubmissionIds);

    List<AssetMaintenanceNeed> findByFormSubmissionId(Long formSubmissionId);

    /** The needs raised from one alarm (V67), newest first; {@code ux_maintenance_needs_alarm_type} serves it. */
    List<AssetMaintenanceNeed> findByAlarmIdOrderByIdDesc(Long alarmId);

    java.util.Optional<AssetMaintenanceNeed> findByAlarmIdAndNeedTypeCode(Long alarmId, String needTypeCode);

    /** Empty for a need raised from an alarm, or for none. */
    @Query("SELECT n.formSubmissionId FROM AssetMaintenanceNeed n WHERE n.id = :id AND n.formSubmissionId IS NOT NULL")
    java.util.Optional<Long> findFormSubmissionIdOf(@Param("id") Long id);

    /** Row-locked read for a transition: two supervisors finishing the same need, one wins. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT n FROM AssetMaintenanceNeed n WHERE n.id = :id")
    java.util.Optional<AssetMaintenanceNeed> findByIdForUpdate(@Param("id") Long id);

    /** Live needs of these assets, most urgent first. Served by {@code idx_maintenance_needs_live_asset}. */
    @Query("""
            SELECT n FROM AssetMaintenanceNeed n
            WHERE n.assetId IN :assetIds
              AND n.state IN (com.hnp.backendofflinefirst.domain.MaintenanceNeedState.OPEN,
                              com.hnp.backendofflinefirst.domain.MaintenanceNeedState.IN_PROGRESS)
            ORDER BY CASE n.priority
                       WHEN com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority.HIGH THEN 0
                       WHEN com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority.MEDIUM THEN 1
                       ELSE 2 END,
                     n.raisedAt, n.id
            """)
    List<AssetMaintenanceNeed> findLiveForAssets(@Param("assetIds") Collection<Long> assetIds);

    /**
     * One page of needs in scope: live before closed, then priority, then the newest.
     * {@code unitIds == null} is unrestricted (the {@code visibleUnitIds()} convention), and {@code role}
     * then narrows nothing: what the reader's own units are to the need (V92), or null for either. A need with
     * no unit is then visible only to an unrestricted reader.
     */
    @Query(value = """
            SELECT n FROM AssetMaintenanceNeed n
            WHERE (:unitIds IS NULL OR EXISTS (SELECT 1 FROM n.units u WHERE KEY(u) IN :unitIds
                          AND (:role IS NULL OR VALUE(u) = :role)))
              AND (:states IS NULL OR n.state IN :states)
              AND (:assetId IS NULL OR n.assetId = :assetId)
              AND (:source IS NULL
                   OR (:source = 'ALARM' AND n.alarmId IS NOT NULL)
                   OR (:source = 'FORM' AND n.formSubmissionId IS NOT NULL))
            ORDER BY
              CASE n.state
                WHEN com.hnp.backendofflinefirst.domain.MaintenanceNeedState.OPEN THEN 0
                WHEN com.hnp.backendofflinefirst.domain.MaintenanceNeedState.IN_PROGRESS THEN 1
                ELSE 2 END,
              CASE n.priority
                WHEN com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority.HIGH THEN 0
                WHEN com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority.MEDIUM THEN 1
                ELSE 2 END,
              n.raisedAt DESC,
              n.id DESC
            """,
            countQuery = """
            SELECT COUNT(n) FROM AssetMaintenanceNeed n
            WHERE (:unitIds IS NULL OR EXISTS (SELECT 1 FROM n.units u WHERE KEY(u) IN :unitIds
                          AND (:role IS NULL OR VALUE(u) = :role)))
              AND (:states IS NULL OR n.state IN :states)
              AND (:assetId IS NULL OR n.assetId = :assetId)
              AND (:source IS NULL
                   OR (:source = 'ALARM' AND n.alarmId IS NOT NULL)
                   OR (:source = 'FORM' AND n.formSubmissionId IS NOT NULL))
            """)
    Page<AssetMaintenanceNeed> search(@Param("unitIds") Collection<Long> unitIds,
                                      @Param("states") Collection<MaintenanceNeedState> states,
                                      @Param("assetId") Long assetId,
                                      @Param("source") String source,
                                      @Param("role") com.hnp.backendofflinefirst.domain.NeedUnitRole role,
                                      Pageable pageable);

    @Query("""
            SELECT COUNT(n) FROM AssetMaintenanceNeed n
            WHERE (:unitIds IS NULL OR EXISTS (SELECT 1 FROM n.units u WHERE KEY(u) IN :unitIds
                          AND (:role IS NULL OR VALUE(u) = :role)))
              AND n.state = :state
            """)
    long countInScope(@Param("unitIds") Collection<Long> unitIds, @Param("state") MaintenanceNeedState state,
                      @Param("role") com.hnp.backendofflinefirst.domain.NeedUnitRole role);

    /** The newest needs — where an outbound action's preview looks for one its button would show on (V71). */
    List<AssetMaintenanceNeed> findTop50ByOrderByIdDesc();

    /** The need types of the latest 2,000 needs, newest first: {code, label}. Bounded, never a scan of the table. */
    @Query(value = """
            SELECT recent.need_type_code, max(recent.need_type_label)
            FROM (SELECT id, need_type_code, need_type_label FROM asset_maintenance_needs ORDER BY id DESC LIMIT 2000) recent
            GROUP BY recent.need_type_code ORDER BY max(recent.id) DESC LIMIT 100
            """, nativeQuery = true)
    List<Object[]> findRecentTypes();
}
