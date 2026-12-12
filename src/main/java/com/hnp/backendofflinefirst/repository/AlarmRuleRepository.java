package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.AlarmRuleScope;
import com.hnp.backendofflinefirst.entity.AlarmRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * The rules alone. A rule's parameter list lives in {@code alarm_rule_fields}; read rules through
 * {@code AlarmRuleService.all()}, which attaches it — a rule read straight from here has an empty
 * list, which for a specific rule is never true.
 */
public interface AlarmRuleRepository extends JpaRepository<AlarmRule, Long> {

    List<AlarmRule> findAllByOrderByIdAsc();

    /** The default rule, if one has been written. V18 allows at most one. */
    Optional<AlarmRule> findFirstByScope(AlarmRuleScope scope);

    /**
     * Per asset of one register page: its own alarm rules (V65), its exceptions to a class rule
     * (V42) and whether it follows only its own rules (V65). Columns: asset id, rules, exceptions,
     * own-rules-only. An asset with none of the three has no row. One statement for the page,
     * each branch on an index leading on {@code asset_id}.
     */
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT t.asset_id, SUM(t.rules), SUM(t.exceptions), BOOL_OR(t.own_only)
            FROM (SELECT r.asset_id, 1 AS rules, 0 AS exceptions, FALSE AS own_only
                  FROM alarm_rules r WHERE r.asset_id IN (:ids)
                  UNION ALL
                  SELECT x.asset_id, 0, 1, FALSE FROM alarm_rule_asset_exceptions x WHERE x.asset_id IN (:ids)
                  UNION ALL
                  SELECT st.asset_id, 0, 0, TRUE FROM alarm_asset_settings st
                  WHERE st.asset_id IN (:ids) AND st.own_rules_only) t
            GROUP BY t.asset_id
            """, nativeQuery = true)
    List<Object[]> ownAlarmSettingsFor(
            @org.springframework.data.repository.query.Param("ids") java.util.Collection<Long> ids);
}
