package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.AlarmListFilter;
import com.hnp.backendofflinefirst.domain.AlarmState;
import com.hnp.backendofflinefirst.entity.Alarm;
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The alarm queue: live first, then by priority, severity and the newest reading.
 *
 * <p>Each filter enters the statement only when it is given (AGENTS.md #259). The previous query
 * kept every filter as {@code :x IS NULL OR …}; a generic plan keeps both branches of such an
 * {@code OR}, so no index can narrow the scan. The unit scope uses {@code idx_alarms_unit_state};
 * one asset uses {@code ux_alarms_one_live_per_asset_and_field} or
 * {@code idx_alarms_asset_field_last_reading}.
 *
 * <p>The text search matches the asset's <b>code</b> through the register (the alarm keeps the
 * asset's name but not its code), the name the alarm was raised with, and the parameter's label
 * and key. The code is matched by a correlated {@code EXISTS} on the asset's primary key, so its
 * cost follows the alarms already narrowed by scope and state, never the size of the register.
 * {@code %} and {@code _} typed by a user are letters, not wildcards.
 *
 * <p>The total is a second statement, never {@code count(*) over ()} on the rows: the window
 * makes PostgreSQL sort every matching alarm instead of keeping the top page, and on 205,000
 * alarms the unfiltered history went from 0.19 s (rows plus count) to 20 s (docs/performance.md
 * §4k). The count is skipped when the first page is not full, because the page is then the total.
 */
@Repository
public class AlarmListQuery {

    private static final String ORDER = """
             ORDER BY
              CASE a.state
                WHEN com.hnp.backendofflinefirst.domain.AlarmState.OPEN THEN 0
                WHEN com.hnp.backendofflinefirst.domain.AlarmState.ACKNOWLEDGED THEN 1
                ELSE 2 END,
              CASE a.priority
                WHEN com.hnp.backendofflinefirst.domain.AlarmPriority.HIGH THEN 0
                WHEN com.hnp.backendofflinefirst.domain.AlarmPriority.MEDIUM THEN 1
                ELSE 2 END,
              CASE a.severity
                WHEN com.hnp.backendofflinefirst.domain.FieldValidationSeverity.DANGER THEN 0
                ELSE 1 END,
              a.lastReadingAt DESC,
              a.id DESC
            """;

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * @param unitIds {@code null} for a plant-wide reader; otherwise the units the reader may see.
     *                An empty set sees nothing and costs no query.
     */
    public Page<Alarm> page(Collection<Long> unitIds, AlarmListFilter filter, Pageable pageable) {
        if (unitIds != null && unitIds.isEmpty()) {
            return Page.empty(pageable);
        }
        Map<String, Object> parameters = new LinkedHashMap<>();
        String where = where(unitIds, filter, parameters);

        TypedQuery<Alarm> rows = entityManager.createQuery("SELECT a FROM Alarm a" + where + ORDER, Alarm.class);
        parameters.forEach(rows::setParameter);
        rows.setFirstResult((int) pageable.getOffset());
        rows.setMaxResults(pageable.getPageSize());
        List<Alarm> content = rows.getResultList();
        if (pageable.getOffset() == 0 && content.size() < pageable.getPageSize()) {
            return new PageImpl<>(content, pageable, content.size());
        }
        TypedQuery<Long> count = entityManager.createQuery("SELECT count(a) FROM Alarm a" + where, Long.class);
        parameters.forEach(count::setParameter);
        return new PageImpl<>(content, pageable, count.getSingleResult());
    }

    static String where(Collection<Long> unitIds, AlarmListFilter filter, Map<String, Object> parameters) {
        List<String> predicates = new ArrayList<>();
        if (unitIds != null) {
            predicates.add("a.operationalUnitId IN :unitIds");
            parameters.put("unitIds", unitIds);
        }
        Set<AlarmState> states = filter.states();
        if (states != null) {
            predicates.add("a.state IN :states");
            parameters.put("states", states);
        }
        if (filter.severity() != null) {
            predicates.add("a.severity = :severity");
            parameters.put("severity", filter.severity());
        }
        if (filter.assetId() != null) {
            predicates.add("a.assetId = :assetId");
            parameters.put("assetId", filter.assetId());
        }
        if (filter.q() != null) {
            predicates.add("""
                    (LOWER(COALESCE(a.assetName, '')) LIKE :text ESCAPE '\\'
                     OR LOWER(COALESCE(a.fieldLabel, '')) LIKE :text ESCAPE '\\'
                     OR LOWER(a.fieldKey) LIKE :text ESCAPE '\\'
                     OR EXISTS (SELECT 1 FROM AssetSearchText e
                                WHERE e.id = a.assetId AND e.searchText LIKE :asset ESCAPE '\\'))""");
            parameters.put("asset", AssetSearchTerm.containing(filter.q()));
            parameters.put("text", "%" + PlantWideAssetSearchQuery.escapeLike(filter.q().toLowerCase(Locale.ROOT)) + "%");
        }
        return predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates);
    }
}
