package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.PersianSearchNormalizer;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

/**
 * A search over every active asset in the plant, for an asset field whose author ticked
 * «search every asset while online» (roadmap §58 A, V56).
 *
 * <p>Each branch is a bounded index path, so the cost does not grow with the plant:
 * <ol>
 *   <li>an exact code or tag, through the unique {@code lower(...)} indexes;</li>
 *   <li>a code prefix, then a tag prefix, through the {@code "C"}-collation partial indexes,
 *       ordered by the same expression so a prefix that matches the whole plant still stops
 *       after one page;</li>
 *   <li>from three characters on, a substring of the normalised code, names and tag, through the
 *       trigram index. No ordering is asked of this branch: ordering it would read every match.
 *       Its first page is ordered for display after it has been cut.</li>
 * </ol>
 * The branches are merged by asset id, keeping the best rank, and ordered by rank, code and id.
 * Only the columns a picker shows are read. There is no count query and no offset.
 */
@Repository
public class PlantWideAssetSearchQuery {

    /** Below this a term would match most of the plant; the picker keeps its ordinary coverage. */
    public static final int MIN_TERM_LENGTH = 2;
    /** A trigram index cannot narrow a substring shorter than three characters. */
    public static final int MIN_CONTAINS_LENGTH = 3;

    private static final String SEARCH_TEXT = """
            asset_search_norm(asset_code || ' ' || coalesce(asset_name, '') || ' '
                || coalesce(asset_name_fa, '') || ' ' || coalesce(nfc_tag_id, ''))""";

    private static final String EXACT_AND_PREFIX = """
            (SELECT id, 0 AS rank FROM asset_entries
              WHERE active AND lower(asset_code) = :exact LIMIT :cap)
            UNION ALL
            (SELECT id, 0 FROM asset_entries
              WHERE active AND lower(nfc_tag_id) = :exact LIMIT :cap)
            UNION ALL
            (SELECT id, 1 FROM asset_entries
              WHERE active AND lower(asset_code) COLLATE "C" LIKE :prefix
              ORDER BY lower(asset_code) COLLATE "C", id LIMIT :cap)
            UNION ALL
            (SELECT id, 2 FROM asset_entries
              WHERE active AND nfc_tag_id IS NOT NULL AND lower(nfc_tag_id) COLLATE "C" LIKE :prefix
              ORDER BY lower(nfc_tag_id) COLLATE "C", id LIMIT :cap)
            """;

    private static final String CONTAINS = """
            UNION ALL
            (SELECT id, 3 FROM asset_entries
              WHERE active AND %s LIKE :contains LIMIT :cap)
            """.formatted(SEARCH_TEXT);

    @PersistenceContext
    private EntityManager entityManager;

    public record Row(long assetId, String code, String name, String tag, Long classId, Long positionId) {
    }

    /** The term as it is compared: {@link PersianSearchNormalizer}, the rule V56 indexes. */
    public static String normalise(String term) {
        return PersianSearchNormalizer.normalize(term);
    }

    /** Whether a term is long enough to be searched across the plant. */
    public static boolean isPlantWideTerm(String term) {
        String normalised = normalise(term);
        return normalised.codePointCount(0, normalised.length()) >= MIN_TERM_LENGTH;
    }

    /** {@code %} and {@code _} typed by an operator are letters, not wildcards. */
    static String escapeLike(String value) {
        StringBuilder out = new StringBuilder(value.length() + 4);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == '%' || c == '_') {
                out.append('\\');
            }
            out.append(c);
        }
        return out.toString();
    }

    static String sql(boolean contains) {
        return """
                SELECT a.id, a.asset_code, a.asset_name, a.nfc_tag_id, a.class_id, a.sub_function_id
                FROM (
                    SELECT id, min(rank) AS rank FROM (
                %s%s
                    ) branches GROUP BY id
                ) hits
                JOIN asset_entries a ON a.id = hits.id
                ORDER BY hits.rank, lower(a.asset_code), a.id
                LIMIT :limit
                """.formatted(EXACT_AND_PREFIX, contains ? CONTAINS : "");
    }

    /**
     * At most {@code limit} active assets matching {@code term}, best match first. A term
     * shorter than {@link #MIN_TERM_LENGTH} returns nothing: the caller decides what a short
     * term means.
     */
    public List<Row> search(String term, int limit) {
        String normalised = normalise(term);
        int length = normalised.codePointCount(0, normalised.length());
        if (length < MIN_TERM_LENGTH || limit <= 0) {
            return List.of();
        }
        boolean contains = length >= MIN_CONTAINS_LENGTH;
        String escaped = escapeLike(normalised);
        Query query = entityManager.createNativeQuery(sql(contains))
                .setParameter("exact", normalised)
                .setParameter("prefix", escaped + "%")
                .setParameter("cap", limit)
                .setParameter("limit", limit);
        if (contains) {
            query.setParameter("contains", "%" + escaped + "%");
        }
        List<?> rows = query.getResultList();
        List<Row> out = new ArrayList<>(rows.size());
        for (Object raw : rows) {
            Object[] row = (Object[]) raw;
            out.add(new Row(((Number) row[0]).longValue(), (String) row[1], (String) row[2], (String) row[3],
                    row[4] == null ? null : ((Number) row[4]).longValue(),
                    row[5] == null ? null : ((Number) row[5]).longValue()));
        }
        return out;
    }
}
