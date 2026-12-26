package com.hnp.backendofflinefirst.deviceclock.repository;

import com.hnp.backendofflinefirst.deviceclock.domain.ClockEvidence;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockIssue;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockReport;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockReportFilter;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockSubject;
import com.hnp.backendofflinefirst.repository.AssetSearchTerm;
import com.hnp.backendofflinefirst.domain.PersianSearchNormalizer;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The table {@code device_clock_reports} (V81): insert-only, and read for one page and one note. */
@Repository
@RequiredArgsConstructor
public class ClockReportStore {

    private final JdbcClient jdbc;

    private static final String FROM = """
              FROM device_clock_reports r
              LEFT JOIN log_sheets s ON s.id = r.log_sheet_id
              LEFT JOIN form_submissions f ON f.id = r.form_submission_id
              LEFT JOIN form_definitions d ON d.id = f.form_definition_id
              LEFT JOIN operational_units ou ON ou.id = COALESCE(s.operational_unit_id, f.reporter_unit_id)
              LEFT JOIN users u ON u.id = r.user_id
             WHERE TRUE
            """;

    /** The tablet is the one of the sender's newest session: signing in ends every earlier one. */
    public void insert(ClockSubject subject, long subjectId, boolean keptForReview, ClockEvidence evidence,
                       Long userId, long receivedAt) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("issue", evidence.issue().name());
        params.put("logSheetId", subject == ClockSubject.ROUND ? subjectId : null);
        params.put("formSubmissionId", subject == ClockSubject.FORM ? subjectId : null);
        params.put("kept", keptForReview);
        params.put("userId", userId);
        params.put("storedAt", evidence.storedAt());
        params.put("reportedAt", evidence.reportedAt());
        params.put("behindMs", evidence.behindMs());
        params.put("offsetMs", evidence.offsetMs());
        params.put("receivedAt", receivedAt);
        jdbc.sql("""
                INSERT INTO device_clock_reports (issue, log_sheet_id, form_submission_id, kept_for_review, user_id,
                                                  device_id, device_label, stored_at, reported_at, behind_ms, offset_ms,
                                                  received_at)
                SELECT :issue, CAST(:logSheetId AS bigint), CAST(:formSubmissionId AS bigint), :kept,
                       CAST(:userId AS bigint), a.device_id, a.device_label, :storedAt, CAST(:reportedAt AS bigint),
                       CAST(:behindMs AS bigint), CAST(:offsetMs AS bigint), :receivedAt
                  FROM (VALUES (1)) one
                  LEFT JOIN LATERAL (SELECT x.device_id, x.device_label FROM api_sessions x
                                      WHERE x.user_id = CAST(:userId AS bigint) ORDER BY x.id DESC LIMIT 1) a ON TRUE
                """).params(params).update();
    }

    /** Whether the completion time that now stands on the round was recorded by a clock left behind. */
    public boolean isUncertain(long logSheetId, long completedAt) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM device_clock_reports
                                        WHERE log_sheet_id = :id AND issue = 'BEHIND_SERVER' AND stored_at = :completedAt)
                        """)
                .param("id", logSheetId).param("completedAt", completedAt).query(Boolean.class).single();
    }

    /** Newest arrival first. */
    public List<ClockReport> list(ClockReportFilter filter, long offset, int limit) {
        Map<String, Object> params = params(filter);
        params.put("offset", offset);
        params.put("limit", limit);
        return jdbc.sql("""
                        SELECT r.*, COALESCE(s.template_name, d.title) AS title, ou.name AS unit_name,
                               COALESCE(NULLIF(btrim(u.full_name), ''), u.username) AS user_name
                        """ + FROM + where(filter) + " ORDER BY r.received_at DESC, r.id DESC OFFSET :offset LIMIT :limit")
                .params(params).query(ClockReportStore::row).list();
    }

    public long count(ClockReportFilter filter) {
        return jdbc.sql("SELECT count(*) " + FROM + where(filter)).params(params(filter)).query(Long.class).single();
    }

    private static String where(ClockReportFilter filter) {
        StringBuilder where = new StringBuilder();
        if (filter.issue() != null) {
            where.append(" AND r.issue = :issue");
        }
        if (filter.subject() != null) {
            where.append(filter.subject() == ClockSubject.ROUND
                    ? " AND r.log_sheet_id IS NOT NULL" : " AND r.form_submission_id IS NOT NULL");
        }
        if (filter.unitId() != null) {
            where.append(" AND ou.id = :unitId");
        }
        if (filter.fromAt() != null) {
            where.append(" AND r.received_at >= :fromAt");
        }
        if (filter.toAt() != null) {
            where.append(" AND r.received_at < :toAt");
        }
        if (hasText(filter)) {
            where.append(" AND asset_search_norm(concat_ws(' ', s.id, f.id, s.template_name, d.title, r.device_label,"
                    + " u.full_name, u.username)) LIKE :text ESCAPE '\\'");
        }
        return where.toString();
    }

    private static Map<String, Object> params(ClockReportFilter filter) {
        Map<String, Object> params = new LinkedHashMap<>();
        if (filter.issue() != null) {
            params.put("issue", filter.issue().name());
        }
        if (filter.unitId() != null) {
            params.put("unitId", filter.unitId());
        }
        if (filter.fromAt() != null) {
            params.put("fromAt", filter.fromAt());
        }
        if (filter.toAt() != null) {
            params.put("toAt", filter.toAt());
        }
        if (hasText(filter)) {
            params.put("text", AssetSearchTerm.containing(filter.text()));
        }
        return params;
    }

    private static boolean hasText(ClockReportFilter filter) {
        return !PersianSearchNormalizer.normalize(filter.text()).isEmpty();
    }

    private static ClockReport row(ResultSet rs, int n) throws SQLException {
        Long logSheetId = longOf(rs, "log_sheet_id");
        return new ClockReport(rs.getLong("id"), ClockIssue.valueOf(rs.getString("issue")),
                logSheetId != null ? ClockSubject.ROUND : ClockSubject.FORM,
                logSheetId != null ? logSheetId : rs.getLong("form_submission_id"), rs.getString("title"),
                rs.getBoolean("kept_for_review"), rs.getString("unit_name"), rs.getString("user_name"),
                longOf(rs, "device_id"), rs.getString("device_label"), rs.getLong("stored_at"),
                longOf(rs, "reported_at"), longOf(rs, "behind_ms"), longOf(rs, "offset_ms"), rs.getLong("received_at"));
    }

    private static Long longOf(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, Long.class);
    }
}
