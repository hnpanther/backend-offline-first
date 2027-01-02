package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The panel's form-submission list, newest change first (issue R-20).
 *
 * <p>Each filter is added to the statement only when it is given. The previous single query kept
 * every filter as {@code :x IS NULL OR …} and the unit scope as {@code :unrestricted = TRUE OR
 * s.subjectUnitId IN …}. Once PostgreSQL switches a prepared statement to a generic plan, it cannot
 * drop a branch like that, so a plant-wide viewer sorted the whole table on every page. Each shape
 * now has an index that already holds the order (V51):
 *
 * <ul>
 *   <li>everything: {@code idx_form_submissions_updated (updated_at DESC, id DESC)};</li>
 *   <li>one form: {@code idx_form_submissions_form_updated (form_definition_id, updated_at DESC, id DESC)};</li>
 *   <li>a unit-scoped viewer: {@code idx_form_submissions_subject_unit (subject_unit_id, updated_at DESC)}, and
 *       for filings referred to their units (V92) {@code idx_form_submissions_follow_up}.</li>
 * </ul>
 *
 * <p>The rows are {@link FormSubmissionListRow}: the list never reads the jsonb columns. The order
 * is always {@code updated_at DESC, id DESC}, so two filings saved in the same millisecond keep
 * their place between pages; a sort on the {@link Pageable} is not used.
 */
@Repository
public class FormSubmissionListQuery {

    private static final String COLUMNS = "s.id, s.form_definition_id, s.status, s.reported_by_name, s.reporter_unit_id, "
            + "s.subject_unit_id, s.submitted_at, s.updated_at, s.approval_policy, s.follow_up_unit_id";
    private static final String FROM = " FROM form_submissions s";
    private static final String ORDER = " ORDER BY s.updated_at DESC, s.id DESC";
    /** What one branch may contribute up to the end of the asked page. */
    private static final String SHORT = ORDER + " LIMIT :rows";

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * @param unitIds {@code null} for a plant-wide viewer; otherwise the viewer's units: a filing of one of
     *                them, or referred to one of them, is listed. An empty set sees nothing and costs no query.
     */
    public Page<FormSubmissionListRow> page(Collection<Long> unitIds, Long formId,
                                            FormSubmissionStatus status, Pageable pageable) {
        return pageFiltered(unitIds, formId, com.hnp.backendofflinefirst.domain.FormSubmissionListFilter.of(status), pageable);
    }

    /** As above, with the V74 approval constraint of {@code FormSubmissionListFilter}. */
    public Page<FormSubmissionListRow> pageFiltered(Collection<Long> unitIds, Long formId,
                                            com.hnp.backendofflinefirst.domain.FormSubmissionListFilter filter,
                                            Pageable pageable) {
        if (unitIds != null && unitIds.isEmpty()) {
            return Page.empty(pageable);
        }
        Map<String, Object> parameters = new LinkedHashMap<>();
        List<String> shared = new ArrayList<>();
        if (formId != null) {
            shared.add("s.form_definition_id = :formId");
            parameters.put("formId", formId);
        }
        if (filter.status() != null) {
            shared.add("s.status = :status");
            parameters.put("status", filter.status().name());
        }
        if (Boolean.TRUE.equals(filter.approvalRequired())) {
            // idx_form_submissions_awaiting_approval (V74)
            shared.add("s.approval_policy = 'REQUIRED'");
        } else if (Boolean.FALSE.equals(filter.approvalRequired())) {
            shared.add("(s.approval_policy IS NULL OR s.approval_policy <> 'REQUIRED')");
        }
        if (unitIds != null) {
            parameters.put("unitIds", unitIds);
        }
        String rows;
        String count;
        if (unitIds == null) {
            String where = where(shared, filter.referred() ? "s.follow_up_unit_id IS NOT NULL" : null);
            rows = "SELECT " + COLUMNS + FROM + where + ORDER;
            count = "SELECT count(*)" + FROM + where;
        } else if (filter.referred()) {
            String where = where(shared, "s.follow_up_unit_id IN (:unitIds)");
            rows = "SELECT " + COLUMNS + FROM + where + ORDER;
            count = "SELECT count(*)" + FROM + where;
        } else {
            // Two short scans and not one OR: each keeps the order of its own index, and the second reads
            // only filings that were referred at all. UNION drops the filing that is both.
            rows = "SELECT * FROM ((SELECT " + COLUMNS + FROM + where(shared, "s.subject_unit_id IN (:unitIds)") + SHORT
                    + ") UNION (SELECT " + COLUMNS + FROM + where(shared, "s.follow_up_unit_id IN (:unitIds)") + SHORT + ")) s" + ORDER;
            count = "SELECT (SELECT count(*)" + FROM + where(shared, "s.subject_unit_id IN (:unitIds)") + ") + (SELECT count(*)" + FROM
                    + where(shared, "s.follow_up_unit_id IN (:unitIds) AND s.subject_unit_id NOT IN (:unitIds)") + ")";
        }

        Query page = entityManager.createNativeQuery(rows + " LIMIT :size OFFSET :skip", Object[].class);
        parameters.forEach(page::setParameter);
        if (rows.contains(":rows")) {
            page.setParameter("rows", pageable.getOffset() + pageable.getPageSize());
        }
        page.setParameter("size", pageable.getPageSize());
        page.setParameter("skip", pageable.getOffset());
        List<FormSubmissionListRow> content = ((List<?>) page.getResultList()).stream().map(row -> rowOf((Object[]) row)).toList();
        if (content.size() < pageable.getPageSize() && pageable.getOffset() == 0) {
            return new PageImpl<>(content, pageable, content.size());
        }
        Query total = entityManager.createNativeQuery(count, Long.class);
        parameters.forEach(total::setParameter);
        return new PageImpl<>(content, pageable, ((Number) total.getSingleResult()).longValue());
    }

    private static String where(List<String> shared, String own) {
        List<String> all = new ArrayList<>(shared);
        if (own != null) {
            all.addFirst(own);
        }
        return all.isEmpty() ? "" : " WHERE " + String.join(" AND ", all);
    }

    private static FormSubmissionListRow rowOf(Object[] row) {
        return new FormSubmissionListRow(number(row[0]), number(row[1]), FormSubmissionStatus.valueOf((String) row[2]), (String) row[3],
                number(row[4]), number(row[5]), number(row[6]), number(row[7]), (String) row[8], number(row[9]));
    }

    private static Long number(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }
}
