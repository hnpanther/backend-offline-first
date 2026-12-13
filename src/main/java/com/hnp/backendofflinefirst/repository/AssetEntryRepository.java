package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.AssetUnitScopeSql;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AssetEntryRepository extends JpaRepository<AssetEntry, Long> {
    @Query(value = "SELECT md5(string_agg(CAST(revision AS text), ',' ORDER BY source_table)) FROM asset_directory_revision", nativeQuery = true)
    String directoryRevision();


    @Query("""
            SELECT a FROM AssetEntry a
            WHERE LOWER(a.assetCode) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                OR LOWER(a.assetName) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                OR LOWER(COALESCE(a.nfcTagId, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
            """)
    Page<AssetEntry> search(@Param("q") String q, Pageable pageable);

    /**
     * The admin list's filter: free text and/or asset class, either of which may be absent.
     *
     * <p>One query rather than a method per combination, because the two are independent and the
     * caller should not have to pick. {@code classId} is covered by
     * {@code idx_asset_entries_class_id}, so narrowing to a class stays cheap on a large registry.
     *
     * <p><b>{@code COALESCE(:q, '')} rather than a {@code :q IS NULL OR …} branch, and that is not
     * a style choice.</b> With a bare null parameter inside {@code LOWER(CONCAT(…))} PostgreSQL
     * has no type to infer and Hibernate binds an untyped null, which fails at plan time with
     * {@code function lower(bytea) does not exist} — before the {@code IS NULL} branch can
     * short-circuit anything, because function resolution happens while the statement is being
     * planned, not while it runs. It only shows up when **both** filters are absent, which is the
     * default page load and therefore the one request that mattered most. The empty-string
     * fallback gives the parameter a text type, and {@code LIKE '%%'} matches every row, which is
     * exactly what "no search term" means. {@code asset_code} is NOT NULL, so that first branch
     * always decides it.
     */
    @Query("""
            SELECT a FROM AssetEntry a
            WHERE (:classId IS NULL OR a.classId = :classId)
              AND (LOWER(a.assetCode) LIKE LOWER(CONCAT('%', COALESCE(:q, ''), '%')) ESCAPE '\\'
                   OR LOWER(a.assetName) LIKE LOWER(CONCAT('%', COALESCE(:q, ''), '%')) ESCAPE '\\'
                   OR LOWER(COALESCE(a.assetNameFa, '')) LIKE LOWER(CONCAT('%', COALESCE(:q, ''), '%')) ESCAPE '\\'
                   OR LOWER(COALESCE(a.nfcTagId, '')) LIKE LOWER(CONCAT('%', COALESCE(:q, ''), '%')) ESCAPE '\\')
            """)
    Page<AssetEntry> filterList(@Param("q") String q,
                                @Param("classId") Long classId,
                                Pageable pageable);

    /**
     * The registry's own filter — free text and asset class — narrowed to the units the caller
     * may see. The unit-scoped twin of {@link #filterList}.
     *
     * <p>Deliberately a <strong>separate</strong> query rather than a {@code :unitIds IS NULL}
     * branch inside {@code filterList}: a plant-wide administrator must keep running exactly
     * the statement they run today, with the same plan and the same three table scans
     * ({@code docs/performance.md}). Folding the recursive CTE into one query would make every
     * administrator pay for a scope they do not have.
     *
     * <p>{@code AssetAccessService.findVisibleFiltered} chooses between the two, and it is the
     * only thing that should: {@code visibleUnitIds()} returns <strong>null for unrestricted</strong>
     * (AGENTS.md #58), and binding that null here would match nothing rather than everything.
     */
    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE (CAST(:classId AS BIGINT) IS NULL OR a.class_id = :classId)
              AND (LOWER(a.asset_code) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\'
                   OR LOWER(a.asset_name) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\'
                   OR LOWER(COALESCE(a.asset_name_fa, '')) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\'
                   OR LOWER(COALESCE(a.nfc_tag_id, '')) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\')
            """,
            countQuery = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT count(*) FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE (CAST(:classId AS BIGINT) IS NULL OR a.class_id = :classId)
              AND (LOWER(a.asset_code) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\'
                   OR LOWER(a.asset_name) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\'
                   OR LOWER(COALESCE(a.asset_name_fa, '')) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\'
                   OR LOWER(COALESCE(a.nfc_tag_id, '')) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\')
            """,
            nativeQuery = true)
    Page<AssetEntry> filterVisibleByUnitIds(@Param("unitIds") Collection<Long> unitIds,
                                             @Param("q") String q,
                                             @Param("classId") Long classId,
                                             Pageable pageable);

    /**
     * {@link #filterList} narrowed — the register's «فقط دارای آلارم باز» and «تنظیمات اختصاصی»
     * filters. A separate statement rather than flags inside {@code filterList}, for the reason
     * that query and its scoped twin are separate: the default page keeps its measured plan, and
     * only a page that asked for a narrowing pays for one.
     *
     * <p>The live-alarm subquery reads {@code ux_alarms_one_live_per_asset_and_field}, a partial
     * index over live alarms only. The own-setting branch is {@link #OWN_SETTING_SQL}: a
     * {@code field_source} comparison on the row already read, or three EXISTS on the asset's id,
     * each over a table with an index leading on {@code asset_id}.
     */
    @Query(value = """
            SELECT a.* FROM asset_entries a
            WHERE (CAST(:classId AS BIGINT) IS NULL OR a.class_id = :classId)
            """ + LIVE_ALARM_SQL + OWN_SETTING_SQL + TEXT_SQL,
            countQuery = """
            SELECT count(*) FROM asset_entries a
            WHERE (CAST(:classId AS BIGINT) IS NULL OR a.class_id = :classId)
            """ + LIVE_ALARM_SQL + OWN_SETTING_SQL + TEXT_SQL,
            nativeQuery = true)
    Page<AssetEntry> filterListNarrowed(@Param("q") String q,
                                        @Param("classId") Long classId,
                                        @Param("liveOnly") boolean liveOnly,
                                        @Param("own") String own,
                                        Pageable pageable);

    /** {@link #filterVisibleByUnitIds} narrowed the same way as {@link #filterListNarrowed}. */
    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE (CAST(:classId AS BIGINT) IS NULL OR a.class_id = :classId)
            """ + LIVE_ALARM_SQL + OWN_SETTING_SQL + TEXT_SQL,
            countQuery = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT count(*) FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE (CAST(:classId AS BIGINT) IS NULL OR a.class_id = :classId)
            """ + LIVE_ALARM_SQL + OWN_SETTING_SQL + TEXT_SQL,
            nativeQuery = true)
    Page<AssetEntry> filterVisibleByUnitIdsNarrowed(@Param("unitIds") Collection<Long> unitIds,
                                                    @Param("q") String q,
                                                    @Param("classId") Long classId,
                                                    @Param("liveOnly") boolean liveOnly,
                                                    @Param("own") String own,
                                                    Pageable pageable);

    /** «فقط دارای آلارم باز». */
    String LIVE_ALARM_SQL = """
              AND (:liveOnly = FALSE OR a.id IN (SELECT al.asset_id FROM alarms al WHERE al.state <> 'CLOSED'))
            """;

    /**
     * «تنظیمات اختصاصی» — {@code :own} is {@code AssetOwnSettingFilter.param()} or null. «rule»
     * is alarm behaviour of the asset's own: an asset rule (V65), an exception (V42), or «only its
     * own rules» (V65).
     */
    String OWN_SETTING_SQL = """
              AND (CAST(:own AS TEXT) IS NULL
                   OR (CAST(:own AS TEXT) IN ('ranges', 'any') AND a.field_source = 'RANGES_ONLY')
                   OR (CAST(:own AS TEXT) IN ('fields', 'any') AND a.field_source = 'FULL')
                   OR (CAST(:own AS TEXT) IN ('rule', 'any')
                       AND (EXISTS (SELECT 1 FROM alarm_rules r WHERE r.asset_id = a.id)
                            OR EXISTS (SELECT 1 FROM alarm_rule_asset_exceptions x WHERE x.asset_id = a.id)
                            OR EXISTS (SELECT 1 FROM alarm_asset_settings st
                                       WHERE st.asset_id = a.id AND st.own_rules_only))))
            """;

    /** The register's free-text search, as in {@link #filterVisibleByUnitIds}. */
    String TEXT_SQL = """
              AND (LOWER(a.asset_code) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\'
                   OR LOWER(a.asset_name) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\'
                   OR LOWER(COALESCE(a.asset_name_fa, '')) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\'
                   OR LOWER(COALESCE(a.nfc_tag_id, '')) LIKE LOWER(CONCAT('%', COALESCE(CAST(:q AS TEXT), ''), '%')) ESCAPE '\\')
            """;


    /** Unrestricted listing (admin). Prefer {@link #findVisibleByUnitIds} for unit-scoped users. */
    @Query("""
            SELECT a FROM AssetEntry a
            WHERE (:subFunctionIds IS NULL OR a.subFunctionId IN :subFunctionIds)
            """)
    Page<AssetEntry> findVisible(@Param("subFunctionIds") Collection<Long> subFunctionIds, Pageable pageable);

    /** Unrestricted search (admin). Prefer {@link #searchVisibleByUnitIds} for unit-scoped users. */
    @Query("""
            SELECT a FROM AssetEntry a
            WHERE (:subFunctionIds IS NULL OR a.subFunctionId IN :subFunctionIds)
              AND (LOWER(a.assetCode) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                OR LOWER(a.assetName) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                OR LOWER(COALESCE(a.nfcTagId, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\')
            """)
    Page<AssetEntry> searchVisible(@Param("subFunctionIds") Collection<Long> subFunctionIds,
                                     @Param("q") String q,
                                     Pageable pageable);

    @Query("""
            SELECT a FROM AssetEntry a
            WHERE (:subFunctionIds IS NULL OR a.subFunctionId IN :subFunctionIds)
              AND LOWER(a.assetCode) = LOWER(:assetCode)
            """)
    Optional<AssetEntry> findVisibleByAssetCodeIgnoreCase(@Param("subFunctionIds") Collection<Long> subFunctionIds,
                                                           @Param("assetCode") String assetCode);

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            """,
            countQuery = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT count(*) FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            """,
            nativeQuery = true)
    Page<AssetEntry> findVisibleByUnitIds(@Param("unitIds") Collection<Long> unitIds, Pageable pageable);

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE LOWER(a.asset_code) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(a.asset_name) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(COALESCE(a.nfc_tag_id, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
            """,
            countQuery = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT count(*) FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE LOWER(a.asset_code) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(a.asset_name) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(COALESCE(a.nfc_tag_id, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
            """,
            nativeQuery = true)
    Page<AssetEntry> searchVisibleByUnitIds(@Param("unitIds") Collection<Long> unitIds,
                                            @Param("q") String q,
                                            Pageable pageable);

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE LOWER(a.asset_code) = LOWER(:assetCode)
            LIMIT 1
            """, nativeQuery = true)
    Optional<AssetEntry> findVisibleByAssetCodeIgnoreCaseAndUnitIds(@Param("unitIds") Collection<Long> unitIds,
                                                                     @Param("assetCode") String assetCode);

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE a.id = :assetId
            LIMIT 1
            """, nativeQuery = true)
    Optional<AssetEntry> findVisibleByIdAndUnitIds(@Param("unitIds") Collection<Long> unitIds,
                                                     @Param("assetId") Long assetId);

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT EXISTS (
                SELECT 1 FROM asset_entries a
                INNER JOIN scoped_sf s ON a.sub_function_id = s.id
                WHERE a.id = :assetId
            )
            """, nativeQuery = true)
    boolean existsVisibleByIdAndUnitIds(@Param("unitIds") Collection<Long> unitIds,
                                        @Param("assetId") Long assetId);

    // ── Reporting scope ───────────────────────────────────────────────────────
    // Wider than the registry queries above: also reaches assets the user is
    // responsible for through an accessible log sheet. See AssetUnitScopeSql
    // .REPORTABLE_ASSETS_CTE for why the two scopes differ.

    @Query(value = AssetUnitScopeSql.REPORTABLE_ASSETS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN reportable_assets r ON a.id = r.id
            WHERE a.id = :assetId
            LIMIT 1
            """, nativeQuery = true)
    Optional<AssetEntry> findReportableByIdAndUnitIds(@Param("unitIds") Collection<Long> unitIds,
                                                      @Param("assetId") Long assetId);

    /**
     * Assets with no submitted reading since {@code since}, worst first — the silent-asset
     * section of the data-quality report.
     *
     * <p>Answered entirely in SQL on purpose. The previous shape fetched {@code limit * 4}
     * assets and filtered them in Java, which does not scale and, worse, is not even correct at
     * scale: past a few hundred assets it reported a slice of whatever the paging query
     * happened to return rather than the plant's actual worst offenders. Ordering and limiting
     * must happen where the whole set is visible.
     *
     * <p>Two conditions matter as much as the join:
     * <ul>
     *   <li><b>{@code max_severity IS NOT NULL}</b> — only entries that carry a reading count as
     *       having been read. Appearing on a submitted sheet the operator never reached is
     *       exactly the case this report exists to catch.</li>
     *   <li><b>{@code a.active}</b> — an inactive asset is excluded from generation, so it
     *       cannot have readings; listing it as silent is a false positive that buries the
     *       real ones.</li>
     * </ul>
     *
     * <p>Nulls sort first: an asset that has never once been read is the most urgent row, not
     * the least.
     */
    @Query(value = AssetUnitScopeSql.REPORTABLE_ASSETS_CTE + """
            SELECT a.id, a.asset_code, a.asset_name, a.sub_function_id, last_read.last_at
            FROM asset_entries a
            INNER JOIN reportable_assets r ON a.id = r.id
            LEFT JOIN LATERAL (
                SELECT MAX(COALESCE(ls.completed_at, ls.submitted_at)) AS last_at
                FROM log_sheet_entries e
                INNER JOIN log_sheets ls ON ls.id = e.log_sheet_id
                WHERE e.asset_id = a.id
                  AND ls.status IN ('SUBMITTED', 'APPROVED')
                  AND e.max_severity IS NOT NULL
            ) last_read ON TRUE
            WHERE a.active = TRUE
              AND (last_read.last_at IS NULL OR last_read.last_at < :since)
            ORDER BY last_read.last_at ASC NULLS FIRST, a.id ASC
            LIMIT :limit
            """, nativeQuery = true)
    List<Object[]> findSilentAssets(@Param("unitIds") Collection<Long> unitIds,
                                    @Param("since") long since,
                                    @Param("limit") int limit);

    /**
     * The same question for an unrestricted viewer (admin), where {@code visibleUnitIds()}
     * returns null.
     *
     * <p>A separate query rather than a nullable parameter: the scoped version is built on a
     * recursive CTE that binds {@code :unitIds}, and SQL has no way to express "match every
     * unit" through that binding — passing null silently matches nothing, which is how the
     * whole section came back empty for an admin. {@code findReportableAssets} splits the two
     * cases the same way for the same reason.
     *
     * <p>The three unrestricted queries read the last reading with one grouped pass over the
     * accepted entries, joined by hash, rather than a {@code LATERAL} probe per asset: on 234,411
     * active assets the probe cost about 0.8 s a query and the page ran two of them, while the
     * grouped pass took 0.14 s on 169,000 entries (docs/performance.md §4k). Both read every
     * accepted entry; the grouped one skips an index probe for each of the many assets never read.
     * The scoped queries keep the probe, which suits a unit of a few thousand assets better than
     * aggregating the whole plant.
     */
    @Query(value = """
            SELECT a.id, a.asset_code, a.asset_name, a.sub_function_id, last_read.last_at
            FROM asset_entries a
            LEFT JOIN (
                SELECT e.asset_id, MAX(COALESCE(ls.completed_at, ls.submitted_at)) AS last_at
                FROM log_sheet_entries e
                INNER JOIN log_sheets ls ON ls.id = e.log_sheet_id
                WHERE ls.status IN ('SUBMITTED', 'APPROVED')
                  AND e.max_severity IS NOT NULL
                GROUP BY e.asset_id
            ) last_read ON last_read.asset_id = a.id
            WHERE a.active = TRUE
              AND (last_read.last_at IS NULL OR last_read.last_at < :since)
            ORDER BY last_read.last_at ASC NULLS FIRST, a.id ASC
            LIMIT :limit
            """, nativeQuery = true)
    List<Object[]> findSilentAssetsUnrestricted(@Param("since") long since,
                                                @Param("limit") int limit);

    /**
     * The silent-asset list as a page, plus the counts a pager needs.
     *
     * <p>Four queries rather than one paged abstraction, and deliberately: the ranking lives in
     * SQL (`ORDER BY last_at NULLS FIRST`), so the offset has to be applied by the database or
     * page two would be a different ranking of a different slice. The scoped/unrestricted split
     * is the same one the `LIMIT`-only versions above make, for the same reason — an admin's
     * {@code visibleUnitIds()} is null, and binding null to the CTE matches nothing.
     *
     * <p>The counts are separate because a windowed count over the LATERAL join costs as much as
     * the page itself; the page query stays narrow and the count is the aggregate it should be.
     */
    @Query(value = AssetUnitScopeSql.REPORTABLE_ASSETS_CTE + """
            SELECT a.id, a.asset_code, a.asset_name, a.sub_function_id, last_read.last_at
            FROM asset_entries a
            INNER JOIN reportable_assets r ON a.id = r.id
            LEFT JOIN LATERAL (
                SELECT MAX(COALESCE(ls.completed_at, ls.submitted_at)) AS last_at
                FROM log_sheet_entries e
                INNER JOIN log_sheets ls ON ls.id = e.log_sheet_id
                WHERE e.asset_id = a.id
                  AND ls.status IN ('SUBMITTED', 'APPROVED')
                  AND e.max_severity IS NOT NULL
            ) last_read ON TRUE
            WHERE a.active = TRUE
              AND (last_read.last_at IS NULL OR last_read.last_at < :since)
            ORDER BY last_read.last_at ASC NULLS FIRST, a.id ASC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<Object[]> findSilentAssetsPage(@Param("unitIds") Collection<Long> unitIds,
                                        @Param("since") long since,
                                        @Param("limit") int limit,
                                        @Param("offset") int offset);

    @Query(value = AssetUnitScopeSql.REPORTABLE_ASSETS_CTE + """
            SELECT count(*)
            FROM asset_entries a
            INNER JOIN reportable_assets r ON a.id = r.id
            LEFT JOIN LATERAL (
                SELECT MAX(COALESCE(ls.completed_at, ls.submitted_at)) AS last_at
                FROM log_sheet_entries e
                INNER JOIN log_sheets ls ON ls.id = e.log_sheet_id
                WHERE e.asset_id = a.id
                  AND ls.status IN ('SUBMITTED', 'APPROVED')
                  AND e.max_severity IS NOT NULL
            ) last_read ON TRUE
            WHERE a.active = TRUE
              AND (last_read.last_at IS NULL OR last_read.last_at < :since)
            """, nativeQuery = true)
    long countSilentAssets(@Param("unitIds") Collection<Long> unitIds, @Param("since") long since);

    /**
     * No {@code count(*) OVER ()} here, although it would save the separate count: the window
     * forces a full sort of every silent asset instead of a top-N heapsort of one page, and on
     * 234,411 assets the page went from 0.39 s to 2.6 s (docs/performance.md §4k).
     */
    @Query(value = """
            SELECT a.id, a.asset_code, a.asset_name, a.sub_function_id, last_read.last_at
            FROM asset_entries a
            LEFT JOIN (
                SELECT e.asset_id, MAX(COALESCE(ls.completed_at, ls.submitted_at)) AS last_at
                FROM log_sheet_entries e
                INNER JOIN log_sheets ls ON ls.id = e.log_sheet_id
                WHERE ls.status IN ('SUBMITTED', 'APPROVED')
                  AND e.max_severity IS NOT NULL
                GROUP BY e.asset_id
            ) last_read ON last_read.asset_id = a.id
            WHERE a.active = TRUE
              AND (last_read.last_at IS NULL OR last_read.last_at < :since)
            ORDER BY last_read.last_at ASC NULLS FIRST, a.id ASC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<Object[]> findSilentAssetsPageUnrestricted(@Param("since") long since,
                                                    @Param("limit") int limit,
                                                    @Param("offset") int offset);

    @Query(value = """
            SELECT count(*)
            FROM asset_entries a
            LEFT JOIN (
                SELECT e.asset_id, MAX(COALESCE(ls.completed_at, ls.submitted_at)) AS last_at
                FROM log_sheet_entries e
                INNER JOIN log_sheets ls ON ls.id = e.log_sheet_id
                WHERE ls.status IN ('SUBMITTED', 'APPROVED')
                  AND e.max_severity IS NOT NULL
                GROUP BY e.asset_id
            ) last_read ON last_read.asset_id = a.id
            WHERE a.active = TRUE
              AND (last_read.last_at IS NULL OR last_read.last_at < :since)
            """, nativeQuery = true)
    long countSilentAssetsUnrestricted(@Param("since") long since);

    @Query(value = AssetUnitScopeSql.REPORTABLE_ASSETS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN reportable_assets r ON a.id = r.id
            """,
            countQuery = AssetUnitScopeSql.REPORTABLE_ASSETS_CTE + """
            SELECT count(*) FROM asset_entries a
            INNER JOIN reportable_assets r ON a.id = r.id
            """,
            nativeQuery = true)
    Page<AssetEntry> findReportableByUnitIds(@Param("unitIds") Collection<Long> unitIds, Pageable pageable);

    @Query(value = AssetUnitScopeSql.REPORTABLE_ASSETS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN reportable_assets r ON a.id = r.id
            WHERE LOWER(a.asset_code) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(a.asset_name) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(COALESCE(a.nfc_tag_id, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
            """,
            countQuery = AssetUnitScopeSql.REPORTABLE_ASSETS_CTE + """
            SELECT count(*) FROM asset_entries a
            INNER JOIN reportable_assets r ON a.id = r.id
            WHERE LOWER(a.asset_code) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(a.asset_name) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(COALESCE(a.nfc_tag_id, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
            """,
            nativeQuery = true)
    Page<AssetEntry> searchReportableByUnitIds(@Param("unitIds") Collection<Long> unitIds,
                                               @Param("q") String q,
                                               Pageable pageable);

    /**
     * The report pages' asset suggestions (2026-12-13), every asset: matches on code, name, Persian
     * name or tag, ranked so the code a person is typing comes first — the exact code, then codes
     * starting with it, then codes containing it, then a name or tag match — and by code within a
     * rank. {@code q} is already LIKE-escaped.
     */
    @Query(value = """
            SELECT a.* FROM asset_entries a
            WHERE LOWER(a.asset_code) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(a.asset_name) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(COALESCE(a.asset_name_fa, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(COALESCE(a.nfc_tag_id, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
            ORDER BY CASE
                       WHEN LOWER(a.asset_code) = LOWER(:exact) THEN 0
                       WHEN LOWER(a.asset_code) LIKE LOWER(CONCAT(:q, '%')) ESCAPE '\\' THEN 1
                       WHEN LOWER(a.asset_code) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\' THEN 2
                       ELSE 3
                     END, a.asset_code, a.id
            LIMIT :limit
            """, nativeQuery = true)
    List<AssetEntry> suggestAll(@Param("q") String q, @Param("exact") String exact, @Param("limit") int limit);

    /** {@link #suggestAll} within the reporting scope of these units. */
    @Query(value = AssetUnitScopeSql.REPORTABLE_ASSETS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN reportable_assets r ON a.id = r.id
            WHERE LOWER(a.asset_code) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(a.asset_name) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(COALESCE(a.asset_name_fa, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
               OR LOWER(COALESCE(a.nfc_tag_id, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
            ORDER BY CASE
                       WHEN LOWER(a.asset_code) = LOWER(:exact) THEN 0
                       WHEN LOWER(a.asset_code) LIKE LOWER(CONCAT(:q, '%')) ESCAPE '\\' THEN 1
                       WHEN LOWER(a.asset_code) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\' THEN 2
                       ELSE 3
                     END, a.asset_code, a.id
            LIMIT :limit
            """, nativeQuery = true)
    List<AssetEntry> suggestReportableByUnitIds(@Param("unitIds") Collection<Long> unitIds, @Param("q") String q,
                                                @Param("exact") String exact, @Param("limit") int limit);

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            ORDER BY a.id DESC
            """, nativeQuery = true)
    List<AssetEntry> findAllVisibleByUnitIds(@Param("unitIds") Collection<Long> unitIds);

    /**
     * Active assets among {@code assetIds} that also fall within the given unit scope —
     * used to validate a supervisor's hand-picked asset selection for custom log sheets.
     */
    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE a.id IN (:assetIds)
              AND a.active = TRUE
            ORDER BY a.id
            """, nativeQuery = true)
    List<AssetEntry> findVisibleActiveByIdInAndUnitIds(@Param("unitIds") Collection<Long> unitIds,
                                                       @Param("assetIds") Collection<Long> assetIds);

    /**
     * Active assets among the given ids, ignoring unit scope. Used for an EXPLICIT
     * template's frozen list: the selection is authoritative (it may deliberately include
     * assets outside the owning unit), so the only generation-time filter is "still active".
     */
    @Query("SELECT a FROM AssetEntry a WHERE a.id IN :assetIds AND a.active = true")
    List<AssetEntry> findActiveByIdIn(@Param("assetIds") Collection<Long> assetIds);

    @Query("SELECT a FROM AssetEntry a WHERE a.active = true AND a.id > :afterId ORDER BY a.id")
    List<AssetEntry> pageActiveAfter(@Param("afterId") long afterId, Pageable pageable);

    @Query(value = AssetUnitScopeSql.SCOPED_SUBFUNCTIONS_CTE + """
            SELECT a.* FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE a.active = true AND a.id > :afterId
            ORDER BY a.id
            """, nativeQuery = true)
    List<AssetEntry> pageActiveVisibleAfter(@Param("unitIds") Collection<Long> unitIds,
                                            @Param("afterId") long afterId,
                                            Pageable pageable);

    @Query("""
            SELECT a FROM AssetEntry a
            WHERE a.active = true AND a.id > :afterId
              AND a.id IN (SELECT ta.assetId FROM LogSheetTemplateAsset ta WHERE ta.templateId IN :templateIds)
            ORDER BY a.id
            """)
    List<AssetEntry> pageActiveOnTemplatesAfter(@Param("templateIds") Collection<Long> templateIds,
                                                @Param("afterId") long afterId,
                                                Pageable pageable);

    /**
     * Next explicit-template assets by id, for every template in the caller's units.
     * {@code unrestricted} does not stop at a page of template rows.
     */
    @Query("""
            SELECT a FROM AssetEntry a
            WHERE a.active = true AND a.id > :afterId
              AND EXISTS (
                SELECT ta.assetId FROM LogSheetTemplateAsset ta, LogSheetTemplate t
                WHERE ta.templateId = t.id AND ta.assetId = a.id
                  AND t.assetSelectionMode = com.hnp.backendofflinefirst.domain.AssetSelectionMode.EXPLICIT
                  AND (:unrestricted = TRUE OR t.operationalUnitId IN :unitIds)
              )
            ORDER BY a.id
            """)
    List<AssetEntry> pageActiveOnExplicitTemplatesAfter(@Param("unrestricted") boolean unrestricted,
                                                        @Param("unitIds") Collection<Long> unitIds,
                                                        @Param("afterId") long afterId,
                                                        Pageable pageable);

    @Query("""
            SELECT a FROM AssetEntry a
            WHERE a.active = true
              AND EXISTS (
                SELECT ta.assetId FROM LogSheetTemplateAsset ta, LogSheetTemplate t
                WHERE ta.templateId = t.id AND ta.assetId = a.id
                  AND t.assetSelectionMode = com.hnp.backendofflinefirst.domain.AssetSelectionMode.EXPLICIT
                  AND (:unrestricted = TRUE OR t.operationalUnitId IN :unitIds)
              )
              AND (LOWER(a.assetCode) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                OR LOWER(a.assetName) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                OR LOWER(COALESCE(a.nfcTagId, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\')
            ORDER BY a.assetCode, a.id
            """)
    List<AssetEntry> searchActiveOnExplicitTemplates(@Param("unrestricted") boolean unrestricted,
                                                     @Param("unitIds") Collection<Long> unitIds,
                                                     @Param("q") String q,
                                                     Pageable pageable);

    @Query("""
            SELECT CASE WHEN COUNT(a) > 0 THEN true ELSE false END FROM AssetEntry a
            WHERE a.id = :assetId AND a.active = true
              AND EXISTS (
                SELECT ta.assetId FROM LogSheetTemplateAsset ta, LogSheetTemplate t
                WHERE ta.templateId = t.id AND ta.assetId = a.id
                  AND t.assetSelectionMode = com.hnp.backendofflinefirst.domain.AssetSelectionMode.EXPLICIT
                  AND (:unrestricted = TRUE OR t.operationalUnitId IN :unitIds)
              )
            """)
    boolean existsActiveOnExplicitTemplates(@Param("unrestricted") boolean unrestricted,
                                            @Param("unitIds") Collection<Long> unitIds,
                                            @Param("assetId") Long assetId);

    @Query("""
            SELECT a FROM AssetEntry a
            WHERE a.id = :assetId AND a.active = true
              AND a.id IN (SELECT ta.assetId FROM LogSheetTemplateAsset ta WHERE ta.templateId IN :templateIds)
            """)
    Optional<AssetEntry> findActiveOnTemplates(@Param("templateIds") Collection<Long> templateIds,
                                               @Param("assetId") Long assetId);

    @Query("""
            SELECT a FROM AssetEntry a
            WHERE a.active = true
              AND a.id IN (SELECT ta.assetId FROM LogSheetTemplateAsset ta WHERE ta.templateId IN :templateIds)
              AND (LOWER(a.assetCode) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                OR LOWER(a.assetName) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                OR LOWER(COALESCE(a.nfcTagId, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\')
            ORDER BY a.assetCode
            """)
    List<AssetEntry> searchActiveOnTemplates(@Param("templateIds") Collection<Long> templateIds,
                                             @Param("q") String q,
                                             Pageable pageable);

    Optional<AssetEntry> findByNfcTagId(String nfcTagId);
    Optional<AssetEntry> findByNfcTagIdIgnoreCase(String nfcTagId);
    /** Physical chip serial — unique when present, backed by {@code ux_asset_entries_nfc_serial_lower}. */
    Optional<AssetEntry> findByNfcSerialIgnoreCase(String nfcSerial);
    boolean existsByNfcSerialIgnoreCase(String nfcSerial);
    Optional<AssetEntry> findFirstByAssetCodeIgnoreCase(String assetCode);
    boolean existsByAssetCodeIgnoreCase(String assetCode);
    boolean existsByNfcTagIdIgnoreCase(String nfcTagId);
    boolean existsByNfcTagIdIgnoreCaseAndIdNot(String nfcTagId, Long id);
    List<AssetEntry> findAllByOrderByIdDesc();
    /**
     * Assets of exactly this class — <strong>not</strong> including its sub-classes.
     *
     * <p>Kept narrow on purpose. Use it when the question really is "which assets carry this
     * class id", such as checking whether a class may be deleted. When the question is "which
     * assets would a template scoped to this class pick up", that includes sub-classes and the
     * method you want is {@link #findByClassOrSubClass(Long)}.
     */
    List<AssetEntry> findByClassId(Long classId);

    /**
     * Assets of this class <strong>or any of its sub-classes</strong>.
     *
     * <p>Selecting "Pumps" on a template has to bring in the assets sitting under "Pumps — high
     * pressure" as well, and selecting the sub-class directly must bring only that one. Both
     * fall out of the same predicate: a sub-class matches on {@code parent_id}, the class itself
     * on {@code id}.
     *
     * <p>Nesting is capped at one level by {@code trg_asset_classes_single_level} (V5), which is
     * what lets this be a flat sub-select instead of a recursive CTE. The sub-select is backed
     * by {@code idx_asset_classes_parent_id} over a table with a handful of rows.
     */
    @Query(value = """
            SELECT a.* FROM asset_entries a
            WHERE a.class_id IN (SELECT c.id FROM asset_classes c
                                  WHERE c.id = :classId OR c.parent_id = :classId)
            ORDER BY a.id
            """, nativeQuery = true)
    List<AssetEntry> findByClassOrSubClass(@Param("classId") Long classId);

    /** Sub-class aware counterpart of {@link #findByClassId}, narrowed to a set of positions. */
    @Query(value = """
            SELECT a.* FROM asset_entries a
            WHERE a.class_id IN (SELECT c.id FROM asset_classes c
                                  WHERE c.id = :classId OR c.parent_id = :classId)
              AND a.sub_function_id IN (:subFunctionIds)
            ORDER BY a.id
            """, nativeQuery = true)
    List<AssetEntry> findByClassOrSubClassAndSubFunctionIdIn(@Param("classId") Long classId,
                                                              @Param("subFunctionIds") Collection<Long> subFunctionIds);

    List<AssetEntry> findBySubFunctionIdIn(Collection<Long> subFunctionIds);

    List<AssetEntry> findBySubFunctionId(Long subFunctionId);
    Optional<AssetEntry> findFirstBySubFunctionId(Long subFunctionId);

    /**
     * The single asset currently occupying a sub-function. Inactive assets may pile up on the
     * same sub-function (replaced equipment kept for history), so only the active one is
     * unique — matching the partial index {@code ux_asset_entries_active_sub_function}.
     */
    Optional<AssetEntry> findFirstBySubFunctionIdAndActiveTrue(Long subFunctionId);
    boolean existsBySubFunctionId(Long subFunctionId);

    /**
     * Assets of {@code classId} under a location tree (same scope rules as
     * {@code AssetHierarchyService.subFunctionIdsInScope(location, …)}).
     * Hierarchy + class filter run entirely in SQL — no large ID list in Java.
     */
    @Query(value = """
            WITH RECURSIVE loc_tree AS (
                SELECT id FROM locations WHERE id = :scopeId
                UNION ALL
                SELECT l.id FROM locations l INNER JOIN loc_tree t ON l.parent_id = t.id
            ),
            systems AS (
                SELECT id FROM plant_systems WHERE location_id IN (SELECT id FROM loc_tree)
            ),
            main_roots AS (
                SELECT id FROM main_functions
                WHERE location_id IN (SELECT id FROM loc_tree)
                   OR system_id IN (SELECT id FROM systems)
            ),
            main_tree AS (
                SELECT id FROM main_functions WHERE id IN (SELECT id FROM main_roots)
                UNION ALL
                SELECT mf.id FROM main_functions mf INNER JOIN main_tree t ON mf.parent_id = t.id
            ),
            scoped_sf AS (
                SELECT id FROM sub_functions
                WHERE location_id IN (SELECT id FROM loc_tree)
                   OR system_id IN (SELECT id FROM systems)
                   OR main_function_id IN (SELECT id FROM main_tree)
            )
            SELECT a.* FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE a.class_id IN (SELECT c.id FROM asset_classes c
                                  WHERE c.id = :classId OR c.parent_id = :classId)
              AND a.active = TRUE
            ORDER BY a.id
            """, nativeQuery = true)
    List<AssetEntry> findByClassIdInLocationScope(@Param("classId") Long classId,
                                                    @Param("scopeId") Long scopeId);

    @Query(value = """
            WITH RECURSIVE sys_tree AS (
                SELECT id FROM plant_systems WHERE id = :scopeId
                UNION ALL
                SELECT ps.id FROM plant_systems ps INNER JOIN sys_tree t ON ps.parent_id = t.id
            ),
            main_roots AS (
                SELECT id FROM main_functions WHERE system_id IN (SELECT id FROM sys_tree)
            ),
            main_tree AS (
                SELECT id FROM main_functions WHERE id IN (SELECT id FROM main_roots)
                UNION ALL
                SELECT mf.id FROM main_functions mf INNER JOIN main_tree t ON mf.parent_id = t.id
            ),
            scoped_sf AS (
                SELECT id FROM sub_functions
                WHERE system_id IN (SELECT id FROM sys_tree)
                   OR main_function_id IN (SELECT id FROM main_tree)
            )
            SELECT a.* FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE a.class_id IN (SELECT c.id FROM asset_classes c
                                  WHERE c.id = :classId OR c.parent_id = :classId)
              AND a.active = TRUE
            ORDER BY a.id
            """, nativeQuery = true)
    List<AssetEntry> findByClassIdInSystemScope(@Param("classId") Long classId,
                                                  @Param("scopeId") Long scopeId);

    @Query(value = """
            WITH RECURSIVE main_tree AS (
                SELECT id FROM main_functions WHERE id = :scopeId
                UNION ALL
                SELECT mf.id FROM main_functions mf INNER JOIN main_tree t ON mf.parent_id = t.id
            )
            SELECT a.* FROM asset_entries a
            WHERE a.class_id IN (SELECT c.id FROM asset_classes c
                                  WHERE c.id = :classId OR c.parent_id = :classId)
              AND a.active = TRUE
              AND a.sub_function_id IN (
                  SELECT id FROM sub_functions WHERE main_function_id IN (SELECT id FROM main_tree)
              )
            ORDER BY a.id
            """, nativeQuery = true)
    List<AssetEntry> findByClassIdInMainFunctionScope(@Param("classId") Long classId,
                                                        @Param("scopeId") Long scopeId);

    @Query(value = """
            WITH RECURSIVE sf_tree AS (
                SELECT id FROM sub_functions WHERE id = :scopeId
                UNION ALL
                SELECT sf.id FROM sub_functions sf INNER JOIN sf_tree t ON sf.parent_id = t.id
            )
            SELECT a.* FROM asset_entries a
            WHERE a.class_id IN (SELECT c.id FROM asset_classes c
                                  WHERE c.id = :classId OR c.parent_id = :classId)
              AND a.active = TRUE
              AND a.sub_function_id IN (SELECT id FROM sf_tree)
            ORDER BY a.id
            """, nativeQuery = true)
    List<AssetEntry> findByClassIdInSubFunctionScope(@Param("classId") Long classId,
                                                       @Param("scopeId") Long scopeId);
}
