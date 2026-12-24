package com.hnp.backendofflinefirst.excuse.repository;

import com.hnp.backendofflinefirst.excuse.domain.ExcuseKind;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseReason;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseSource;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseState;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The excuse lists and the report, one statement each. Every read takes the reader's units —
 * {@code null} for a reader without a unit limit, never an empty set, which the callers answer
 * themselves ({@code IN ()} is not SQL).
 */
@Repository
@RequiredArgsConstructor
public class ExcuseQueries {

    private static final String UNIT = " AND s.operational_unit_id IN (:units)";
    private static final String NAME = "COALESCE(NULLIF(btrim(%1$s.full_name), ''), %1$s.username)";

    private final JdbcClient jdbc;

    public record Filter(ExcuseState state, ExcuseKind kind, ExcuseReason reason, Long eventId, String text) {
    }

    /** One excuse as the queue, its file and the round's page show it. */
    public record Row(Long id, Long logSheetId, String templateName, Long unitId, String unitName, Long dueAt,
                      ExcuseKind kind, ExcuseState state, ExcuseReason reason, String comment, ExcuseSource source,
                      Long eventId, String eventTitle, Long requestedByUserId, String requestedBy, Long requestedAt,
                      Long deviceAt, Long decidedByUserId, String decidedBy, Long decidedAt, String decisionComment,
                      int assetsTotal, int assetsRead, Long lastReadingAt) {

        /** The same person asked and decided: allowed, and said wherever the verdict is shown. */
        public boolean selfDecided() {
            return source != ExcuseSource.EVENT && decidedByUserId != null && decidedByUserId.equals(requestedByUserId);
        }
    }

    public record EventRow(Long id, String title, ExcuseReason reason, String comment, Long fromAt, Long toAt,
                           boolean suspendGeneration, String units, String createdBy, Long createdAt,
                           Long cancelledAt, String cancelledBy, String cancelComment, long excused, long skippedRuns) {

        public boolean live() {
            return cancelledAt == null;
        }
    }

    /** One line of the report: a reason, a unit or a person, and what became of its excuses. */
    public record GroupRow(Long id, String label, long notDone, long unfinished, long approved, long rejected, long waiting) {

        public long total() {
            return approved + rejected + waiting;
        }
    }

    /** What a supervisor weighs an excuse against. */
    public record Evidence(Long claimedAt, String assignee, Long lastContactAt, long othersOwed, long othersDone) {
    }

    private static final String ROWS = """
            SELECT x.*, s.template_name, s.operational_unit_id, s.due_at, u.name AS unit_name, e.title AS event_title,
                   %s AS requested_by, %s AS decided_by
              FROM log_sheet_excuses x
              JOIN log_sheets s ON s.id = x.log_sheet_id
              LEFT JOIN operational_units u ON u.id = s.operational_unit_id
              LEFT JOIN log_sheet_excuse_events e ON e.id = x.event_id
              LEFT JOIN users r ON r.id = x.requested_by_user_id
              LEFT JOIN users d ON d.id = x.decided_by_user_id
            """.formatted(NAME.formatted("r"), NAME.formatted("d"));

    public List<Row> list(Filter filter, Set<Long> unitIds, long offset, int limit) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = where(filter, unitIds, params);
        params.put("offset", offset);
        params.put("limit", limit);
        return jdbc.sql(ROWS + where + " ORDER BY x.id DESC OFFSET :offset LIMIT :limit")
                .params(params).query(ExcuseQueries::row).list();
    }

    public long count(Filter filter, Set<Long> unitIds) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = where(filter, unitIds, params);
        return jdbc.sql("SELECT count(*) FROM log_sheet_excuses x JOIN log_sheets s ON s.id = x.log_sheet_id" + where)
                .params(params).query(Long.class).single();
    }

    /** Everything ever said about one round, the current one first. */
    public List<Row> ofRound(Long sheetId) {
        return jdbc.sql(ROWS + " WHERE x.log_sheet_id = :id ORDER BY (x.state = 'WITHDRAWN'), x.id DESC")
                .param("id", sheetId).query(ExcuseQueries::row).list();
    }

    private static String where(Filter filter, Set<Long> unitIds, Map<String, Object> params) {
        StringBuilder sql = new StringBuilder(" WHERE TRUE");
        if (unitIds != null) {
            sql.append(UNIT);
            params.put("units", unitIds);
        }
        if (filter.state() != null) {
            sql.append(" AND x.state = :state");
            params.put("state", filter.state().name());
        }
        if (filter.kind() != null) {
            sql.append(" AND x.kind = :kind");
            params.put("kind", filter.kind().name());
        }
        if (filter.reason() != null) {
            sql.append(" AND x.reason_code = :reason");
            params.put("reason", filter.reason().name());
        }
        if (filter.eventId() != null) {
            sql.append(" AND x.event_id = :event");
            params.put("event", filter.eventId());
        }
        if (filter.text() != null) {
            sql.append(" AND (s.template_name ILIKE :text ESCAPE '!' OR x.comment ILIKE :text ESCAPE '!' OR CAST(s.id AS text) = :exact")
                    .append(" OR EXISTS (SELECT 1 FROM users w WHERE w.id = x.requested_by_user_id")
                    .append(" AND (w.full_name ILIKE :text ESCAPE '!' OR w.username ILIKE :text ESCAPE '!')))");
            params.put("text", "%" + filter.text().replaceAll("([!%_])", "!$1") + "%");
            params.put("exact", filter.text());
        }
        return sql.toString();
    }

    private static Row row(ResultSet rs, int n) throws SQLException {
        return new Row(rs.getLong("id"), rs.getLong("log_sheet_id"), rs.getString("template_name"),
                longOf(rs, "operational_unit_id"), rs.getString("unit_name"), longOf(rs, "due_at"),
                ExcuseKind.valueOf(rs.getString("kind")), ExcuseState.valueOf(rs.getString("state")),
                ExcuseReason.valueOf(rs.getString("reason_code")), rs.getString("comment"),
                ExcuseSource.valueOf(rs.getString("source")), longOf(rs, "event_id"), rs.getString("event_title"),
                longOf(rs, "requested_by_user_id"), rs.getString("requested_by"), longOf(rs, "requested_at"),
                longOf(rs, "device_at"), longOf(rs, "decided_by_user_id"), rs.getString("decided_by"),
                longOf(rs, "decided_at"), rs.getString("decision_comment"), rs.getInt("assets_total"),
                rs.getInt("assets_read"), longOf(rs, "last_reading_at"));
    }

    private static Long longOf(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, Long.class);
    }

    // ------------------------------------------------------------------ events

    /** Events touching a unit the reader sees, the newest first; the counts are of their own units too. */
    public List<EventRow> events(Set<Long> unitIds, long offset, int limit) {
        Map<String, Object> params = eventParams(unitIds);
        params.put("offset", offset);
        params.put("limit", limit);
        String seen = unitIds == null ? "" : " AND eu.unit_id IN (:units)";
        return jdbc.sql("""
                SELECT e.*, %s AS created_by, %s AS cancelled_by,
                       (SELECT string_agg(u.name, '، ' ORDER BY u.name) FROM log_sheet_excuse_event_units eu
                          JOIN operational_units u ON u.id = eu.unit_id WHERE eu.event_id = e.id%s) AS units,
                       (SELECT count(*) FROM log_sheet_excuses x JOIN log_sheets s ON s.id = x.log_sheet_id
                         WHERE x.event_id = e.id AND x.state = 'APPROVED'%s) AS excused,
                       (SELECT count(*) FROM log_sheet_excuse_skipped_runs k JOIN log_sheet_templates s ON s.id = k.template_id
                         WHERE k.event_id = e.id%s) AS skipped
                  FROM log_sheet_excuse_events e
                  JOIN users c ON c.id = e.created_by_user_id
                  LEFT JOIN users w ON w.id = e.cancelled_by_user_id
                """.formatted(NAME.formatted("c"), NAME.formatted("w"), seen,
                        unitIds == null ? "" : UNIT, unitIds == null ? "" : UNIT)
                + eventWhere(unitIds) + " ORDER BY e.id DESC OFFSET :offset LIMIT :limit")
                .params(params)
                .query((rs, n) -> new EventRow(rs.getLong("id"), rs.getString("title"),
                        ExcuseReason.valueOf(rs.getString("reason_code")), rs.getString("comment"),
                        longOf(rs, "from_at"), longOf(rs, "to_at"), rs.getBoolean("suspend_generation"),
                        rs.getString("units"), rs.getString("created_by"), longOf(rs, "created_at"),
                        longOf(rs, "cancelled_at"), rs.getString("cancelled_by"), rs.getString("cancel_comment"),
                        rs.getLong("excused"), rs.getLong("skipped")))
                .list();
    }

    public long countEvents(Set<Long> unitIds) {
        return jdbc.sql("SELECT count(*) FROM log_sheet_excuse_events e" + eventWhere(unitIds))
                .params(eventParams(unitIds)).query(Long.class).single();
    }

    private static String eventWhere(Set<Long> unitIds) {
        return unitIds == null ? ""
                : " WHERE EXISTS (SELECT 1 FROM log_sheet_excuse_event_units eu WHERE eu.event_id = e.id AND eu.unit_id IN (:units))";
    }

    private static Map<String, Object> eventParams(Set<Long> unitIds) {
        Map<String, Object> params = new LinkedHashMap<>();
        if (unitIds != null) {
            params.put("units", unitIds);
        }
        return params;
    }

    // ------------------------------------------------------------------ report

    /** What the report's excuses are counted by. */
    public enum GroupBy {
        REASON("NULL::bigint", "x.reason_code", ""),
        UNIT("s.operational_unit_id", "u.name", " LEFT JOIN operational_units u ON u.id = s.operational_unit_id"),
        REQUESTER("x.requested_by_user_id", NAME.formatted("p"), " LEFT JOIN users p ON p.id = x.requested_by_user_id"),
        DECIDER("x.decided_by_user_id", NAME.formatted("p"), " JOIN users p ON p.id = x.decided_by_user_id");

        private final String id;
        private final String label;
        private final String join;

        GroupBy(String id, String label, String join) {
            this.id = id;
            this.label = label;
            this.join = join;
        }
    }

    /** Current excuses of rounds raised from {@code from} on, the compliance report's own window. */
    public List<GroupRow> grouped(GroupBy by, Set<Long> unitIds, long from) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("from", from);
        if (unitIds != null) {
            params.put("units", unitIds);
        }
        List<GroupRow> rows = jdbc.sql("""
                SELECT %s AS id, %s AS label,
                       count(*) FILTER (WHERE x.kind = 'NOT_DONE') AS not_done,
                       count(*) FILTER (WHERE x.kind = 'UNFINISHED') AS unfinished,
                       count(*) FILTER (WHERE x.state = 'APPROVED') AS approved,
                       count(*) FILTER (WHERE x.state = 'REJECTED') AS rejected,
                       count(*) FILTER (WHERE x.state = 'REQUESTED') AS waiting
                  FROM log_sheet_excuses x JOIN log_sheets s ON s.id = x.log_sheet_id%s
                 WHERE x.state <> 'WITHDRAWN' AND s.created_at >= :from%s
                 GROUP BY 1, 2 ORDER BY count(*) DESC, 2""".formatted(by.id, by.label, by.join, unitIds == null ? "" : UNIT))
                .params(params)
                .query((rs, n) -> new GroupRow(longOf(rs, "id"), rs.getString("label"), rs.getLong("not_done"),
                        rs.getLong("unfinished"), rs.getLong("approved"), rs.getLong("rejected"), rs.getLong("waiting")))
                .list();
        if (by != GroupBy.REASON) {
            return rows;
        }
        List<GroupRow> named = new ArrayList<>(rows.size());
        rows.forEach(r -> named.add(new GroupRow(null, ExcuseReason.valueOf(r.label()).label(), r.notDone(),
                r.unfinished(), r.approved(), r.rejected(), r.waiting())));
        return named;
    }

    public long skippedRuns(Set<Long> unitIds, long from) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("from", from);
        if (unitIds != null) {
            params.put("units", unitIds);
        }
        return jdbc.sql("SELECT count(*) FROM log_sheet_excuse_skipped_runs k JOIN log_sheet_templates s ON s.id = k.template_id"
                        + " WHERE k.occurrence_at >= :from" + (unitIds == null ? "" : UNIT))
                .params(params).query(Long.class).single();
    }

    // ------------------------------------------------------------------ evidence

    /**
     * Who held the round, when they last reached the server, and how the rest of the plant did over the
     * same hours: rounds of other units due within {@code window} of this one's deadline.
     */
    public Evidence evidence(Long sheetId, long window) {
        return jdbc.sql("""
                SELECT s.claimed_at, %s AS assignee,
                       (SELECT max(a.last_seen_at) FROM api_sessions a WHERE a.user_id = s.assignee_user_id) AS last_contact,
                       others.owed, others.done
                  FROM log_sheets s
                  LEFT JOIN users p ON p.id = s.assignee_user_id
                  LEFT JOIN LATERAL (
                       SELECT count(*) AS owed, count(*) FILTER (WHERE o.status IN ('SUBMITTED', 'APPROVED')) AS done
                         FROM log_sheets o
                        WHERE o.due_at BETWEEN s.due_at - :window AND s.due_at + :window
                          AND o.operational_unit_id IS DISTINCT FROM s.operational_unit_id
                          AND o.status IN ('SUBMITTED', 'APPROVED', 'EXPIRED')) others ON TRUE
                 WHERE s.id = :id""".formatted(NAME.formatted("p")))
                .param("id", sheetId).param("window", window)
                .query((rs, n) -> new Evidence(longOf(rs, "claimed_at"), rs.getString("assignee"),
                        longOf(rs, "last_contact"), rs.getLong("owed"), rs.getLong("done"))).single();
    }
}
