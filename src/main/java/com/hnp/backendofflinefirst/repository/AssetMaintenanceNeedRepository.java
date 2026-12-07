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

    List<AssetMaintenanceNeed> findByFormSubmissionId(Long formSubmissionId);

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
     * {@code unitIds == null} is unrestricted (the {@code visibleUnitIds()} convention); a need with
     * no unit is then visible only to an unrestricted reader.
     */
    @Query(value = """
            SELECT n FROM AssetMaintenanceNeed n
            WHERE (:unitIds IS NULL OR n.operationalUnitId IN :unitIds)
              AND (:states IS NULL OR n.state IN :states)
              AND (:assetId IS NULL OR n.assetId = :assetId)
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
            WHERE (:unitIds IS NULL OR n.operationalUnitId IN :unitIds)
              AND (:states IS NULL OR n.state IN :states)
              AND (:assetId IS NULL OR n.assetId = :assetId)
            """)
    Page<AssetMaintenanceNeed> search(@Param("unitIds") Collection<Long> unitIds,
                                      @Param("states") Collection<MaintenanceNeedState> states,
                                      @Param("assetId") Long assetId,
                                      Pageable pageable);

    @Query("""
            SELECT COUNT(n) FROM AssetMaintenanceNeed n
            WHERE (:unitIds IS NULL OR n.operationalUnitId IN :unitIds)
              AND n.state = :state
            """)
    long countInScope(@Param("unitIds") Collection<Long> unitIds, @Param("state") MaintenanceNeedState state);
}
