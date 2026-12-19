package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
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
 *   <li>a unit-scoped viewer: {@code idx_form_submissions_subject_unit (subject_unit_id, updated_at DESC)}.</li>
 * </ul>
 *
 * <p>The rows are {@link FormSubmissionListRow}: the list never reads the jsonb columns. The order
 * is always {@code updated_at DESC, id DESC}, so two filings saved in the same millisecond keep
 * their place between pages; a sort on the {@link Pageable} is not used.
 */
@Repository
public class FormSubmissionListQuery {

    private static final String SELECT = """
            SELECT new com.hnp.backendofflinefirst.repository.FormSubmissionListRow(
                s.id, s.formDefinitionId, s.status, s.reportedByName,
                s.reporterUnitId, s.subjectUnitId, s.submittedAt, s.updatedAt, s.approvalPolicy)
            FROM FormSubmission s
            """;
    private static final String COUNT = "SELECT count(s) FROM FormSubmission s ";
    private static final String ORDER = " ORDER BY s.updatedAt DESC, s.id DESC";

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * @param unitIds {@code null} for a plant-wide viewer; otherwise the subject units the viewer
     *                may see. An empty set sees nothing and costs no query.
     */
    public Page<FormSubmissionListRow> page(Collection<Long> unitIds, Long formId,
                                            FormSubmissionStatus status, Pageable pageable) {
        return pageFiltered(unitIds, formId, com.hnp.backendofflinefirst.domain.FormSubmissionListFilter.of(status), pageable);
    }

    /** As above, with the V74 approval constraint of {@code FormSubmissionListFilter}. */
    public Page<FormSubmissionListRow> pageFiltered(Collection<Long> unitIds, Long formId,
                                            com.hnp.backendofflinefirst.domain.FormSubmissionListFilter filter,
                                            Pageable pageable) {
        FormSubmissionStatus status = filter.status();
        if (unitIds != null && unitIds.isEmpty()) {
            return Page.empty(pageable);
        }
        Map<String, Object> parameters = new LinkedHashMap<>();
        List<String> predicates = new ArrayList<>();
        if (unitIds != null) {
            predicates.add("s.subjectUnitId IN :unitIds");
            parameters.put("unitIds", unitIds);
        }
        if (formId != null) {
            predicates.add("s.formDefinitionId = :formId");
            parameters.put("formId", formId);
        }
        if (status != null) {
            predicates.add("s.status = :status");
            parameters.put("status", status);
        }
        if (Boolean.TRUE.equals(filter.approvalRequired())) {
            // idx_form_submissions_awaiting_approval (V74)
            predicates.add("s.approvalPolicy = 'REQUIRED'");
        } else if (Boolean.FALSE.equals(filter.approvalRequired())) {
            predicates.add("(s.approvalPolicy IS NULL OR s.approvalPolicy <> 'REQUIRED')");
        }
        String where = predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates);

        TypedQuery<FormSubmissionListRow> rows = entityManager.createQuery(SELECT + where + ORDER, FormSubmissionListRow.class);
        TypedQuery<Long> count = entityManager.createQuery(COUNT + where, Long.class);
        parameters.forEach((name, value) -> {
            rows.setParameter(name, value);
            count.setParameter(name, value);
        });
        rows.setFirstResult((int) pageable.getOffset());
        rows.setMaxResults(pageable.getPageSize());
        List<FormSubmissionListRow> content = rows.getResultList();
        long total = content.size() < pageable.getPageSize() && pageable.getOffset() == 0
                ? content.size()
                : count.getSingleResult();
        return new PageImpl<>(content, pageable, total);
    }
}
