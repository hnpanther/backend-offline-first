package com.hnp.backendofflinefirst.excuse.repository;

import com.hnp.backendofflinefirst.excuse.domain.ExcuseKind;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseState;
import com.hnp.backendofflinefirst.excuse.entity.LogSheetExcuseEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * What the excuse module writes on rounds, as statements rather than entities: the current excuse
 * sits on {@code log_sheets} for the lists and the reports, several paths save a round whole, and an
 * event moves many rounds at once. Runs inside the caller's transaction.
 */
@Repository
@RequiredArgsConstructor
public class ExcuseRounds {

    private final JdbcClient jdbc;

    /** How much of a round is read, for the excuse to remember. */
    public record Progress(int total, int read, Long lastReadingAt) {
    }

    public Progress progress(Long sheetId) {
        return jdbc.sql("""
                SELECT count(*) AS total,
                       count(*) FILTER (WHERE form_data IS NOT NULL AND form_data <> '{}'::jsonb) AS read,
                       max(updated_at) FILTER (WHERE form_data IS NOT NULL AND form_data <> '{}'::jsonb) AS last_reading_at
                  FROM log_sheet_entries WHERE log_sheet_id = :id""")
                .param("id", sheetId)
                .query((rs, n) -> new Progress(rs.getInt("total"), rs.getInt("read"),
                        rs.getObject("last_reading_at", Long.class))).single();
    }

    /** Puts the current excuse on the round, or clears it when it was withdrawn. */
    public void mark(Long sheetId, ExcuseKind kind, ExcuseState state) {
        boolean none = state == ExcuseState.WITHDRAWN;
        jdbc.sql("UPDATE log_sheets SET excuse_kind = :kind, excuse_state = :state WHERE id = :id")
                .param("kind", none ? null : kind.name(), java.sql.Types.VARCHAR)
                .param("state", none ? null : state.name(), java.sql.Types.VARCHAR)
                .param("id", sheetId).update();
    }

    /**
     * The next expired rounds this event covers and has not excused yet, locked. A round whose
     * operator already asked is included, so one event settles the whole queue of a storm; a round
     * this event excused before and a supervisor took back is not. Rows another transaction holds are
     * left for the next pass.
     */
    public List<Long> lockUncovered(LogSheetExcuseEvent event, int limit) {
        return jdbc.sql("""
                SELECT s.id FROM log_sheets s
                 WHERE s.status = 'EXPIRED' AND s.due_at BETWEEN :from AND :to
                   AND s.operational_unit_id IN (SELECT unit_id FROM log_sheet_excuse_event_units WHERE event_id = :event)
                   AND (s.excuse_state IS NULL OR s.excuse_state = 'REQUESTED')
                   AND NOT EXISTS (SELECT 1 FROM log_sheet_excuses x WHERE x.log_sheet_id = s.id AND x.event_id = :event
                                      AND x.withdrawn_by_user_id IS NOT NULL)
                 ORDER BY s.id LIMIT :limit
                   FOR UPDATE OF s SKIP LOCKED""")
                .param("from", event.getFromAt()).param("to", event.getToAt())
                .param("event", event.getId()).param("limit", limit)
                .query(Long.class).list();
    }

    /** Excuses these rounds by the event, with one line in each round's history. */
    public void excuseBy(LogSheetExcuseEvent event, List<Long> sheetIds, String line, long now) {
        jdbc.sql("UPDATE log_sheet_excuses SET state = 'WITHDRAWN', updated_at = :now WHERE state = 'REQUESTED' AND log_sheet_id IN (:ids)")
                .param("now", now).param("ids", sheetIds).update();
        jdbc.sql("""
                INSERT INTO log_sheet_excuses (log_sheet_id, kind, state, reason_code, comment, source, event_id,
                       requested_by_user_id, requested_at, decided_by_user_id, decided_at,
                       assets_total, assets_read, last_reading_at, updated_at)
                SELECT s.id, 'NOT_DONE', 'APPROVED', :reason, :comment, 'EVENT', :event, :actor, :now, :actor, :now,
                       count(e.id),
                       count(e.id) FILTER (WHERE e.form_data IS NOT NULL AND e.form_data <> '{}'::jsonb),
                       max(e.updated_at) FILTER (WHERE e.form_data IS NOT NULL AND e.form_data <> '{}'::jsonb), :now
                  FROM log_sheets s LEFT JOIN log_sheet_entries e ON e.log_sheet_id = s.id
                 WHERE s.id IN (:ids) GROUP BY s.id""")
                .param("reason", event.getReason().name()).param("comment", event.getComment(), java.sql.Types.VARCHAR)
                .param("event", event.getId()).param("actor", event.getCreatedByUserId())
                .param("now", now).param("ids", sheetIds).update();
        jdbc.sql("UPDATE log_sheets SET excuse_kind = 'NOT_DONE', excuse_state = 'APPROVED' WHERE id IN (:ids)")
                .param("ids", sheetIds).update();
        record(sheetIds, "EXCUSE_APPROVE", event.getCreatedByUserId(), line, now);
    }

    /** Rounds this event still excuses although it no longer reaches their deadline. */
    public List<Long> lockNoLongerCovered(LogSheetExcuseEvent event) {
        return jdbc.sql("""
                SELECT s.id FROM log_sheets s
                 WHERE s.id IN (SELECT x.log_sheet_id FROM log_sheet_excuses x
                                 WHERE x.event_id = :event AND x.state <> 'WITHDRAWN')
                   AND (:cancelled OR s.due_at IS NULL OR s.due_at NOT BETWEEN :from AND :to)
                 ORDER BY s.id FOR UPDATE OF s""")
                .param("event", event.getId()).param("cancelled", event.isCancelled())
                .param("from", event.getFromAt()).param("to", event.getToAt())
                .query(Long.class).list();
    }

    public void withdrawFrom(LogSheetExcuseEvent event, List<Long> sheetIds, Long actorUserId, String line, long now) {
        jdbc.sql("UPDATE log_sheet_excuses SET state = 'WITHDRAWN', updated_at = :now WHERE event_id = :event AND log_sheet_id IN (:ids)")
                .param("now", now).param("event", event.getId()).param("ids", sheetIds).update();
        jdbc.sql("UPDATE log_sheets SET excuse_kind = NULL, excuse_state = NULL WHERE id IN (:ids)")
                .param("ids", sheetIds).update();
        record(sheetIds, "EXCUSE_WITHDRAW", actorUserId, line, now);
    }

    public void skipped(Long eventId, Long templateId, long occurrence, long now) {
        jdbc.sql("""
                INSERT INTO log_sheet_excuse_skipped_runs (event_id, template_id, occurrence_at, skipped_at)
                VALUES (:event, :template, :occurrence, :now) ON CONFLICT (template_id, occurrence_at) DO NOTHING""")
                .param("event", eventId).param("template", templateId)
                .param("occurrence", occurrence).param("now", now).update();
    }

    private void record(List<Long> sheetIds, String action, Long actorUserId, String line, long now) {
        jdbc.sql("""
                INSERT INTO log_sheet_action_log (log_sheet_id, action, actor_user_id, source, action_at, recorded_at, comment)
                SELECT id, :action, :actor, 'SERVER', :now, :now, :line FROM log_sheets WHERE id IN (:ids)""")
                .param("action", action).param("actor", actorUserId).param("now", now)
                .param("line", line).param("ids", sheetIds).update();
    }
}
