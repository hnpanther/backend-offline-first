package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** V86: the database keeps field records unless the transaction says that it means the delete. */
class RecordDeleteGuardIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;

    private long unit;
    private long form;
    private long user;
    private long round;
    private long filing;
    private long draft;

    @BeforeEach
    void records() {
        String mark = "DG-" + System.nanoTime();
        user = jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", Long.class);
        unit = id("INSERT INTO operational_units (code, name) VALUES (?, ?) RETURNING id", mark, mark);
        form = id("INSERT INTO form_definitions (code, title, created_at, updated_at) VALUES (?, ?, 1, 1) RETURNING id", mark, mark);
        round = id("INSERT INTO log_sheets (operational_unit_id, status, created_at, updated_at) VALUES (?, 'SUBMITTED', 1, 1) RETURNING id", unit);
        jdbc.update("INSERT INTO log_sheet_action_log (log_sheet_id, action, source, action_at, recorded_at) VALUES (?, 'COMPLETE', 'WEB', 1, 1)", round);
        filing = filing("SUBMITTED", mark + "-1");
        draft = filing("DRAFT", mark + "-2");
    }

    @AfterEach
    void remove() {
        purge(jdbc, "DELETE FROM log_sheets WHERE id = ?", round);
        purge(jdbc, "DELETE FROM form_submissions WHERE form_definition_id = ?", form);
        jdbc.update("DELETE FROM form_definitions WHERE id = ?", form);
        jdbc.update("DELETE FROM operational_units WHERE id = ?", unit);
    }

    @Test
    void aRoundAndAHandedInFilingAreKeptWithEverythingBelowThem() {
        assertThatThrownBy(() -> jdbc.update("DELETE FROM log_sheets WHERE id = ?", round))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Void it instead");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM form_submissions WHERE id = ?", filing))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Void it instead");
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE log_sheets CASCADE"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("not truncated");
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE form_submissions CASCADE"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("not truncated");

        assertThat(count("log_sheets", "id", round)).isOne();
        assertThat(count("log_sheet_action_log", "log_sheet_id", round)).isOne();
        assertThat(count("form_submissions", "id", filing)).isOne();
    }

    @Test
    void aDraftIsStillDiscarded() {
        assertThat(jdbc.update("DELETE FROM form_submissions WHERE id = ?", draft)).isOne();
    }

    @Test
    void aTransactionThatMeansItDeletesAndTheNextOneIsRefusedAgain() {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL app.record_purge = 'on'");
            assertThat(jdbc.update("DELETE FROM log_sheets WHERE id = ?", round)).isOne();
            status.setRollbackOnly();
        });

        assertThat(count("log_sheets", "id", round)).isOne();
        assertThatThrownBy(() -> jdbc.update("DELETE FROM log_sheets WHERE id = ?", round))
                .isInstanceOf(DataAccessException.class);
    }

    private long filing(String status, String localId) {
        return id("""
                INSERT INTO form_submissions (form_definition_id, reported_by_user_id, reporter_unit_id, subject_unit_id,
                                              status, local_id, source, form_data, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'WEB', '{}'::jsonb, 1, 1) RETURNING id
                """, form, user, unit, unit, status, localId);
    }

    private long id(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private int count(String table, String column, long value) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Integer.class, value);
    }
}
