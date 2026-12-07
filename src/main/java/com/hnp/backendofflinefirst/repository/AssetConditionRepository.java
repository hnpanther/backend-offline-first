package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.AssetUnitScopeSql;
import com.hnp.backendofflinefirst.entity.AssetCondition;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/**
 * The condition dashboard reads only rows that exist — assets that ever had a live alarm, a live
 * need or a review — plus one count of active assets for the NORMAL remainder. Neither touches a
 * reading, so the page costs the same whatever the plant has recorded.
 */
public interface AssetConditionRepository extends JpaRepository<AssetCondition, Long> {

    /** {@code [effective_state, count]} over active assets, unrestricted. */
    @Query(value = """
            SELECT c.effective_state, count(*) FROM asset_conditions c
            JOIN asset_entries a ON a.id = c.asset_id AND a.active
            GROUP BY c.effective_state
            """, nativeQuery = true)
    List<Object[]> countByEffectiveState();

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT c.effective_state, count(*) FROM asset_conditions c
            JOIN asset_entries a ON a.id = c.asset_id AND a.active
            JOIN scoped_sf s ON s.id = a.sub_function_id
            GROUP BY c.effective_state
            """, nativeQuery = true)
    List<Object[]> countByEffectiveStateInUnits(@Param("unitIds") Collection<Long> unitIds);

    @Query(value = "SELECT count(*) FROM asset_entries a WHERE a.active", nativeQuery = true)
    long countActiveAssets();

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT count(*) FROM asset_entries a
            JOIN scoped_sf s ON s.id = a.sub_function_id
            WHERE a.active
            """, nativeQuery = true)
    long countActiveAssetsInUnits(@Param("unitIds") Collection<Long> unitIds);

    /**
     * Non-NORMAL conditions of active assets, worst first, newest change first within a state.
     * {@code states} is never empty: the caller passes every non-NORMAL state when unfiltered.
     */
    @Query(value = """
            SELECT c.* FROM asset_conditions c
            JOIN asset_entries a ON a.id = c.asset_id AND a.active
            WHERE c.effective_state IN (:states)
            ORDER BY CASE c.effective_state
                       WHEN 'CRITICAL' THEN 0 WHEN 'DANGER' THEN 1 WHEN 'WARNING' THEN 2
                       WHEN 'MONITORING' THEN 3 WHEN 'UNKNOWN' THEN 4 ELSE 5 END,
                     c.updated_at DESC, c.asset_id
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<AssetCondition> pageByState(@Param("states") Collection<String> states,
                                     @Param("limit") int limit, @Param("offset") long offset);

    @Query(value = """
            SELECT count(*) FROM asset_conditions c
            JOIN asset_entries a ON a.id = c.asset_id AND a.active
            WHERE c.effective_state IN (:states)
            """, nativeQuery = true)
    long countByStates(@Param("states") Collection<String> states);

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT c.* FROM asset_conditions c
            JOIN asset_entries a ON a.id = c.asset_id AND a.active
            JOIN scoped_sf s ON s.id = a.sub_function_id
            WHERE c.effective_state IN (:states)
            ORDER BY CASE c.effective_state
                       WHEN 'CRITICAL' THEN 0 WHEN 'DANGER' THEN 1 WHEN 'WARNING' THEN 2
                       WHEN 'MONITORING' THEN 3 WHEN 'UNKNOWN' THEN 4 ELSE 5 END,
                     c.updated_at DESC, c.asset_id
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<AssetCondition> pageByStateInUnits(@Param("unitIds") Collection<Long> unitIds,
                                            @Param("states") Collection<String> states,
                                            @Param("limit") int limit, @Param("offset") long offset);

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT count(*) FROM asset_conditions c
            JOIN asset_entries a ON a.id = c.asset_id AND a.active
            JOIN scoped_sf s ON s.id = a.sub_function_id
            WHERE c.effective_state IN (:states)
            """, nativeQuery = true)
    long countByStatesInUnits(@Param("unitIds") Collection<Long> unitIds,
                              @Param("states") Collection<String> states);
}
