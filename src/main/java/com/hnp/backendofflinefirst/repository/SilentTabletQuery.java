package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.PersianSearchNormalizer;
import com.hnp.backendofflinefirst.domain.SilentTabletView;
import com.hnp.backendofflinefirst.domain.TabletIdentity;
import com.hnp.backendofflinefirst.domain.TabletLifecycle;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every tablet the server knows, with its last contact and the work waiting on it (V80), in one
 * statement shared by the list, its file and the dashboard count.
 *
 * <p>A tablet is an approved device, or — for a user whose newest session has no device — that
 * session. A user holds one live session at a time, so the newest one is the tablet in their hands.
 *
 * <p>The work waiting on a tablet is the open rounds of the users last signed in on it, plus what
 * the tablet itself last said it had not delivered. The second figure is as old as that report.
 */
@Repository
@RequiredArgsConstructor
public class SilentTabletQuery {

    private final JdbcClient jdbc;

    /** One tablet. Every nullable value is absent when the server was never told it. */
    public record Row(TabletIdentity identity, long id, String label, String userAgent, Long userId, String userName,
                      String username, Long lastContactAt, long openRounds, long undelivered, String inventory,
                      Long undeliveredOldestAt, Long reportedAt, String appVersion, Long inventoryItemId, String tag,
                      TabletLifecycle lifecycle, Long excludedAt, String excludedBy, String note,
                      boolean operational, boolean silent) {

        /** Set aside in the tablet register rather than here; the register is where it is changed. */
        public boolean setAsideByRegister() {
            return lifecycle != null && lifecycle != TabletLifecycle.IN_SERVICE;
        }

        /** Marked as not operational, and in touch since: somebody is using it unwatched. */
        public boolean usedSinceSetAside() {
            return excludedAt != null && lastContactAt != null && lastContactAt > excludedAt;
        }
    }

    private static final String NAME = "COALESCE(NULLIF(btrim(%1$s.full_name), ''), %1$s.username)";

    private static final String BACKLOG = """
            LEFT JOIN LATERAL (
                SELECT s.wipe_inventory, s.undelivered_oldest_at, s.backlog_reported_at,
                       COALESCE((SELECT sum(CAST(part AS bigint))
                                   FROM regexp_split_to_table(s.wipe_inventory, ' / ') part),
                                s.undelivered_count, 0) AS undelivered
                  FROM api_sessions s
                 WHERE %s AND s.backlog_reported_at IS NOT NULL
                 ORDER BY s.id DESC LIMIT 1) b ON TRUE
            """;

    private static final String TABLETS = """
            WITH newest AS (
                SELECT u.id AS user_id, u.username, %1$s AS user_name, s.id AS session_id, s.device_id,
                       s.device_label, s.user_agent, COALESCE(s.last_seen_at, s.issued_at) AS last_contact_at, s.app_version
                  FROM users u
                 CROSS JOIN LATERAL (SELECT * FROM api_sessions x WHERE x.user_id = u.id ORDER BY x.id DESC LIMIT 1) s
            ), open_rounds AS (
                SELECT assignee_user_id AS user_id, count(*) AS n
                  FROM log_sheets
                 WHERE status IN ('ASSIGNED', 'IN_PROGRESS') AND assignee_user_id IS NOT NULL
                 GROUP BY assignee_user_id
            ), known AS (
                SELECT 'DEVICE' AS identity, d.id, d.label, d.user_agent, c.user_id, c.user_name, c.username,
                       GREATEST(d.last_seen_at, c.last_contact_at) AS last_contact_at,
                       COALESCE(r.n, 0) AS open_rounds, COALESCE(b.undelivered, 0) AS undelivered, b.wipe_inventory,
                       b.undelivered_oldest_at, b.backlog_reported_at, c.app_version, i.id AS item_id, i.tag, i.lifecycle,
                       x.excluded_at, x.excluded_by_user_id, x.note
                  FROM devices d
                  LEFT JOIN LATERAL (
                      SELECT u.id AS user_id, u.username, %1$s AS user_name, s.last_seen_at AS last_contact_at, s.app_version
                        FROM api_sessions s JOIN users u ON u.id = s.user_id
                       WHERE s.device_id = d.id ORDER BY s.last_seen_at DESC NULLS LAST, s.id DESC LIMIT 1) c ON TRUE
                  LEFT JOIN LATERAL (
                      SELECT sum(o.n) AS n FROM newest w JOIN open_rounds o ON o.user_id = w.user_id
                       WHERE w.device_id = d.id) r ON TRUE
                  %2$s
                  LEFT JOIN mobile_inventory_enrolments e ON e.device_id = d.id AND e.unlinked_at IS NULL
                  LEFT JOIN mobile_inventory_items i ON i.id = e.inventory_id
                  LEFT JOIN tablet_watch_exclusions x ON x.device_id = d.id AND x.ended_at IS NULL
                 WHERE d.status = 'APPROVED'
                UNION ALL
                SELECT 'SESSION', w.session_id, w.device_label, w.user_agent, w.user_id, w.user_name, w.username, w.last_contact_at,
                       COALESCE(o.n, 0), COALESCE(b.undelivered, 0), b.wipe_inventory,
                       b.undelivered_oldest_at, b.backlog_reported_at, w.app_version, NULL, NULL, NULL,
                       x.excluded_at, x.excluded_by_user_id, x.note
                  FROM newest w
                  LEFT JOIN open_rounds o ON o.user_id = w.user_id
                  %3$s
                  LEFT JOIN tablet_watch_exclusions x ON x.session_id = w.session_id AND x.ended_at IS NULL
                 WHERE w.device_id IS NULL
            ), tablets AS (
                SELECT k.*, k.operational AND k.last_contact_at < :before
                            AND (k.open_rounds > 0 OR k.undelivered > 0) AS silent
                  FROM (SELECT known.*, excluded_at IS NULL
                               AND (lifecycle IS NULL OR lifecycle = 'IN_SERVICE') AS operational FROM known) k
            )
            """.formatted(NAME.formatted("u"), BACKLOG.formatted("s.device_id = d.id"),
            BACKLOG.formatted("s.user_id = w.user_id AND s.device_id IS NULL"));

    /** {@code before} is the moment a tablet must have been in touch since not to be silent. */
    public List<Row> list(SilentTabletView view, String text, long before, long offset, int limit) {
        Map<String, Object> params = params(text, before);
        params.put("offset", offset);
        params.put("limit", limit);
        return jdbc.sql(TABLETS + "SELECT t.*, " + NAME.formatted("m") + " AS excluded_by FROM tablets t"
                        + " LEFT JOIN users m ON m.id = t.excluded_by_user_id" + where(view, text)
                        + " ORDER BY t.last_contact_at NULLS LAST, t.identity, t.id OFFSET :offset LIMIT :limit")
                .params(params).query(SilentTabletQuery::row).list();
    }

    public long count(SilentTabletView view, String text, long before) {
        return jdbc.sql(TABLETS + "SELECT count(*) FROM tablets t" + where(view, text))
                .params(params(text, before)).query(Long.class).single();
    }

    private static Map<String, Object> params(String text, long before) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("before", before);
        if (hasText(text)) {
            params.put("text", AssetSearchTerm.containing(text));
        }
        return params;
    }

    private static boolean hasText(String text) {
        return !PersianSearchNormalizer.normalize(text).isEmpty();
    }

    private static String where(SilentTabletView view, String text) {
        String shown = switch (view) {
            case SILENT -> " WHERE t.silent";
            case SET_ASIDE -> " WHERE NOT t.operational";
            case ALL -> " WHERE TRUE";
        };
        return !hasText(text) ? shown : shown
                + " AND asset_search_norm(concat_ws(' ', t.id, t.label, t.user_name, t.username, t.tag)) LIKE :text ESCAPE '\\'";
    }

    private static Row row(ResultSet rs, int n) throws SQLException {
        String lifecycle = rs.getString("lifecycle");
        return new Row(TabletIdentity.valueOf(rs.getString("identity")), rs.getLong("id"), rs.getString("label"),
                rs.getString("user_agent"), longOf(rs, "user_id"), rs.getString("user_name"), rs.getString("username"),
                longOf(rs, "last_contact_at"), rs.getLong("open_rounds"), rs.getLong("undelivered"),
                rs.getString("wipe_inventory"), longOf(rs, "undelivered_oldest_at"), longOf(rs, "backlog_reported_at"),
                rs.getString("app_version"), longOf(rs, "item_id"), rs.getString("tag"),
                lifecycle == null ? null : TabletLifecycle.valueOf(lifecycle), longOf(rs, "excluded_at"),
                rs.getString("excluded_by"), rs.getString("note"), rs.getBoolean("operational"), rs.getBoolean("silent"));
    }

    private static Long longOf(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, Long.class);
    }
}
