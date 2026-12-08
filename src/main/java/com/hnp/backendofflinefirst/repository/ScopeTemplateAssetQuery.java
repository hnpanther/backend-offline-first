package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.AssetEntry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Active assets of {@code SCOPE} templates, paged and tested by id, without loading a scope
 * into memory and without stopping after the first templates.
 *
 * <p>Each template contributes at most one page, ordered by asset id. The smallest ids across
 * those pages are the next directory page: an asset past a template's own page cannot sort
 * ahead of that page. Membership uses the same class and tree rules as
 * {@code findByClassIdInLocationScope} and its three siblings, including a direct sub-class.
 */
@Repository
public class ScopeTemplateAssetQuery {

    private static final String UNIT = """
            AND (CAST(:unrestricted AS boolean) OR t.operational_unit_id IN (:unitIds))
            """;

    private static final String CLASS_MATCH = """
            AND a.class_id IN (
                SELECT c.id FROM asset_classes c
                WHERE c.id = t.class_id OR c.parent_id = t.class_id)
            """;

    private static final String LOCATION = """
            WITH RECURSIVE loc_tree AS (
                SELECT id FROM locations WHERE id = t.scope_id
                UNION ALL
                SELECT l.id FROM locations l INNER JOIN loc_tree p ON l.parent_id = p.id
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
                SELECT mf.id FROM main_functions mf INNER JOIN main_tree p ON mf.parent_id = p.id
            ),
            scoped_sf AS (
                SELECT id FROM sub_functions
                WHERE location_id IN (SELECT id FROM loc_tree)
                   OR system_id IN (SELECT id FROM systems)
                   OR main_function_id IN (SELECT id FROM main_tree)
            )
            SELECT a.id FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE a.active = TRUE
            """ + CLASS_MATCH;

    private static final String SYSTEM = """
            WITH RECURSIVE sys_tree AS (
                SELECT id FROM plant_systems WHERE id = t.scope_id
                UNION ALL
                SELECT ps.id FROM plant_systems ps INNER JOIN sys_tree p ON ps.parent_id = p.id
            ),
            main_roots AS (
                SELECT id FROM main_functions WHERE system_id IN (SELECT id FROM sys_tree)
            ),
            main_tree AS (
                SELECT id FROM main_functions WHERE id IN (SELECT id FROM main_roots)
                UNION ALL
                SELECT mf.id FROM main_functions mf INNER JOIN main_tree p ON mf.parent_id = p.id
            ),
            scoped_sf AS (
                SELECT id FROM sub_functions
                WHERE system_id IN (SELECT id FROM sys_tree)
                   OR main_function_id IN (SELECT id FROM main_tree)
            )
            SELECT a.id FROM asset_entries a
            INNER JOIN scoped_sf s ON a.sub_function_id = s.id
            WHERE a.active = TRUE
            """ + CLASS_MATCH;

    private static final String MAIN_FUNCTION = """
            WITH RECURSIVE main_tree AS (
                SELECT id FROM main_functions WHERE id = t.scope_id
                UNION ALL
                SELECT mf.id FROM main_functions mf INNER JOIN main_tree p ON mf.parent_id = p.id
            )
            SELECT a.id FROM asset_entries a
            WHERE a.active = TRUE
            """ + CLASS_MATCH + """
              AND a.sub_function_id IN (
                  SELECT id FROM sub_functions WHERE main_function_id IN (SELECT id FROM main_tree))
            """;

    private static final String SUB_FUNCTION = """
            WITH RECURSIVE sf_tree AS (
                SELECT id FROM sub_functions WHERE id = t.scope_id
                UNION ALL
                SELECT sf.id FROM sub_functions sf INNER JOIN sf_tree p ON sf.parent_id = p.id
            )
            SELECT a.id FROM asset_entries a
            WHERE a.active = TRUE
            """ + CLASS_MATCH + """
              AND a.sub_function_id IN (SELECT id FROM sf_tree)
            """;

    private static final String PAGE_IDS = wrapPage(pageBranches("AND a.id > :afterId", "a.id"));
    private static final String SEARCH_IDS = wrapSearch(pageBranches(searchPredicate(), "a.asset_code, a.id"));
    private static final String EXISTS = existsAny();

    private final EntityManager entityManager;

    public ScopeTemplateAssetQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public List<Long> pageIds(boolean unrestricted, Collection<Long> unitIds, long afterId, int limit) {
        Query query = entityManager.createNativeQuery(PAGE_IDS);
        bind(query, unrestricted, unitIds);
        query.setParameter("afterId", afterId);
        query.setParameter("pageLimit", limit);
        return asLongs(query.getResultList());
    }

    public boolean contains(boolean unrestricted, Collection<Long> unitIds, long assetId) {
        Query query = entityManager.createNativeQuery(EXISTS);
        bind(query, unrestricted, unitIds);
        query.setParameter("assetId", assetId);
        Object value = query.getSingleResult();
        return Boolean.TRUE.equals(value) || (value instanceof Boolean flag && flag);
    }

    @SuppressWarnings("unchecked")
    public List<AssetEntry> search(boolean unrestricted, Collection<Long> unitIds, String term, int limit) {
        Query query = entityManager.createNativeQuery(SEARCH_IDS, AssetEntry.class);
        bind(query, unrestricted, unitIds);
        query.setParameter("q", term == null ? "" : LikePatterns.escape(term));
        query.setParameter("pageLimit", limit);
        return query.getResultList();
    }

    private void bind(Query query, boolean unrestricted, Collection<Long> unitIds) {
        query.setParameter("unrestricted", unrestricted);
        query.setParameter("unitIds", unitIds);
    }

    private static List<Long> asLongs(List<?> rows) {
        List<Long> ids = new ArrayList<>();
        if (rows == null) {
            return ids;
        }
        for (Object row : rows) {
            if (row instanceof Number number) {
                ids.add(number.longValue());
            }
        }
        return ids;
    }

    private static String pageBranches(String extra, String orderBy) {
        return branch("location", LOCATION, extra, orderBy)
                + " UNION "
                + branch("system", SYSTEM, extra, orderBy)
                + " UNION "
                + branch("mainFunction", MAIN_FUNCTION, extra, orderBy)
                + " UNION "
                + branch("subFunction", SUB_FUNCTION, extra, orderBy);
    }

    private static String branch(String scopeType, String lateral, String extra, String orderBy) {
        return """
                SELECT a.id
                FROM log_sheet_templates t
                JOIN LATERAL (
                """
                + lateral
                + extra
                + " ORDER BY " + orderBy + " LIMIT :pageLimit) a ON TRUE"
                + " WHERE t.asset_selection_mode = 'SCOPE'"
                + " AND t.scope_type = '" + scopeType + "'"
                + """
                   AND t.scope_id IS NOT NULL
                   AND t.class_id IS NOT NULL
                """
                + UNIT;
    }

    private static String wrapPage(String branches) {
        return "SELECT id FROM (" + branches + ") ids ORDER BY id LIMIT :pageLimit";
    }

    private static String wrapSearch(String branches) {
        return """
                SELECT a.* FROM asset_entries a
                WHERE a.id IN (SELECT id FROM (
                """
                + branches
                + """
                ) ids)
                ORDER BY a.asset_code, a.id
                LIMIT :pageLimit
                """;
    }

    private static String searchPredicate() {
        return """
                  AND (LOWER(a.asset_code) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                    OR LOWER(a.asset_name) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                    OR LOWER(COALESCE(a.nfc_tag_id, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\')
                """;
    }

    private static String existsAny() {
        return "SELECT ("
                + existsBranch("location", LOCATION)
                + " OR "
                + existsBranch("system", SYSTEM)
                + " OR "
                + existsBranch("mainFunction", MAIN_FUNCTION)
                + " OR "
                + existsBranch("subFunction", SUB_FUNCTION)
                + ")";
    }

    private static String existsBranch(String scopeType, String lateral) {
        return """
                EXISTS (
                    SELECT 1
                    FROM log_sheet_templates t
                    JOIN LATERAL (
                """
                + lateral
                + """
                      AND a.id = :assetId
                    LIMIT 1) hit ON TRUE
                    WHERE t.asset_selection_mode = 'SCOPE'
                """
                + " AND t.scope_type = '" + scopeType + "'"
                + """
                      AND t.scope_id IS NOT NULL
                      AND t.class_id IS NOT NULL
                """
                + UNIT
                + ")";
    }
}
