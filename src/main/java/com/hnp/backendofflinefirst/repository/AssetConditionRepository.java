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

    // -- searching the dashboard (2026-12-13) -------------------------------------------------

    /**
     * The text test of a dashboard search: code, name, Persian name or tag contains {@code :q},
     * which the caller has lower-cased, LIKE-escaped and wrapped in {@code %}. The same four columns
     * as the report pages' asset suggestions.
     */
    String SEARCH_TEXT = """
            (LOWER(a.asset_code) LIKE :q ESCAPE '\\'
             OR LOWER(a.asset_name) LIKE :q ESCAPE '\\'
             OR LOWER(COALESCE(a.asset_name_fa, '')) LIKE :q ESCAPE '\\'
             OR LOWER(COALESCE(a.nfc_tag_id, '')) LIKE :q ESCAPE '\\')
            """;

    /**
     * A search reaches every active asset, NORMAL included — a healthy asset has no row here, or a
     * NORMAL one — so a person looking up their pump learns it is sound instead of finding nothing.
     * {@code allStates} lists every state; otherwise only {@code states}, which then never holds
     * NORMAL. Worst first, then by code.
     */
    String SEARCH_FROM = """
            FROM asset_entries a
            LEFT JOIN asset_conditions c ON c.asset_id = a.id
            """;
    String SEARCH_WHERE = " WHERE a.active AND " + SEARCH_TEXT + """
              AND (:allStates OR c.effective_state IN (:states))
            """;
    String SEARCH_ORDER = """
            ORDER BY CASE COALESCE(c.effective_state, 'NORMAL')
                       WHEN 'CRITICAL' THEN 0 WHEN 'DANGER' THEN 1 WHEN 'WARNING' THEN 2
                       WHEN 'MONITORING' THEN 3 WHEN 'UNKNOWN' THEN 4 ELSE 5 END,
                     a.asset_code, a.id
            LIMIT :limit OFFSET :offset
            """;

    @Query(value = "SELECT a.id " + SEARCH_FROM + SEARCH_WHERE + SEARCH_ORDER, nativeQuery = true)
    List<Long> searchAssetIds(@Param("q") String q, @Param("allStates") boolean allStates,
                              @Param("states") Collection<String> states,
                              @Param("limit") int limit, @Param("offset") long offset);

    @Query(value = "SELECT count(*) " + SEARCH_FROM + SEARCH_WHERE, nativeQuery = true)
    long countSearch(@Param("q") String q, @Param("allStates") boolean allStates,
                     @Param("states") Collection<String> states);

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + "SELECT a.id " + SEARCH_FROM
            + " JOIN scoped_sf s ON s.id = a.sub_function_id " + SEARCH_WHERE + SEARCH_ORDER, nativeQuery = true)
    List<Long> searchAssetIdsInUnits(@Param("unitIds") Collection<Long> unitIds, @Param("q") String q,
                                     @Param("allStates") boolean allStates,
                                     @Param("states") Collection<String> states,
                                     @Param("limit") int limit, @Param("offset") long offset);

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + "SELECT count(*) " + SEARCH_FROM
            + " JOIN scoped_sf s ON s.id = a.sub_function_id " + SEARCH_WHERE, nativeQuery = true)
    long countSearchInUnits(@Param("unitIds") Collection<Long> unitIds, @Param("q") String q,
                            @Param("allStates") boolean allStates,
                            @Param("states") Collection<String> states);
}
