package com.hnp.backendofflinefirst.reporting.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.reporting.query.ReportScope;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** Who ran which report, when, over which units and with which filters. Plain JDBC: a log is not itself audited. */
@Component
@RequiredArgsConstructor
public class ReportRunLog {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int LONGEST_ERROR = 1000;

    private final JdbcTemplate jdbc;

    public enum Purpose { SCREEN, EXCEL, PRINT, TEST }

    public record Run(long id, Long reportId, String reportTitle, String purpose, String username, boolean allUnits, Integer unitCount,
                      String filters, long startedAt, long durationMs, Integer rowCount, String outcome, String error) {
        public String purposeLabel() {
            return switch (purpose) {
                case "EXCEL" -> "اکسل";
                case "PRINT" -> "چاپ";
                case "TEST" -> "آزمایش";
                default -> "صفحه";
            };
        }

        public String outcomeLabel() {
            return switch (outcome) {
                case "OK" -> "موفق";
                case "BUSY" -> "صف پر";
                case "TIMEOUT" -> "زمان تمام شد";
                default -> "خطا";
            };
        }
    }

    void write(Long reportId, String title, Long versionId, Purpose purpose, ReportScope scope, Map<String, String> filters,
               long startedAt, Integer rows, String outcome, String error) {
        AppUserDetails user = SecurityUtils.currentUser();
        jdbc.update("""
                        INSERT INTO custom_report_runs (report_id, report_title, version_id, purpose, user_id, username, all_units, unit_count,
                                                        filters, started_at, duration_ms, row_count, outcome, error_text)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?)""",
                reportId, title, versionId, purpose.name(), SecurityUtils.currentUserId(), user == null ? null : user.getUsername(),
                scope.allUnits(), scope.allUnits() ? null : scope.unitIds().size(), json(filters), startedAt,
                System.currentTimeMillis() - startedAt, rows, outcome,
                error == null ? null : error.length() > LONGEST_ERROR ? error.substring(0, LONGEST_ERROR) : error);
    }

    /** @param reportId one report's runs, or null for all */
    public List<Run> latest(Long reportId, int limit) {
        return jdbc.query("""
                        SELECT id, report_id, report_title, purpose, username, all_units, unit_count, filters::text AS filters, started_at,
                               duration_ms, row_count, outcome, error_text
                          FROM custom_report_runs WHERE CAST(? AS bigint) IS NULL OR report_id = ? ORDER BY started_at DESC, id DESC LIMIT ?""",
                (rs, n) -> new Run(rs.getLong("id"), rs.getObject("report_id", Long.class), rs.getString("report_title"), rs.getString("purpose"),
                        rs.getString("username"), rs.getBoolean("all_units"), rs.getObject("unit_count", Integer.class), readable(rs.getString("filters")),
                        rs.getLong("started_at"), rs.getLong("duration_ms"), rs.getObject("row_count", Integer.class), rs.getString("outcome"), rs.getString("error_text")),
                reportId, reportId, limit);
    }

    int deleteBefore(long time) {
        return jdbc.update("DELETE FROM custom_report_runs WHERE started_at < ?", time);
    }

    private static String readable(String json) {
        try {
            Map<?, ?> filters = json == null ? Map.of() : JSON.readValue(json, Map.class);
            return filters.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue()).collect(java.util.stream.Collectors.joining(" · "));
        } catch (JsonProcessingException e) {
            return json;
        }
    }

    private static String json(Map<String, String> filters) {
        try {
            return JSON.writeValueAsString(filters);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
