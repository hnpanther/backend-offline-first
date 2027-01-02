package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.config.RestoredDatabaseGuard;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Issue R-72: an id a tablet may still hold is never given to another record. */
class RestoredDatabaseIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RestoredDatabaseGuard guard;

    @Test
    void theFirstStartOnARestoredDatabaseLeavesTheLostIdsBehind() {
        long before = next("log_sheets");
        guard.afterSingletonsInstantiated();
        assertThat(next("log_sheets")).as("an ordinary restart moves nothing").isEqualTo(before + 1);

        // What a dump taken in another life of the database carries.
        jdbc.update("UPDATE app_settings SET value = 'another life' WHERE setting_key = 'sync.database_life'");
        long user = next("users");
        guard.afterSingletonsInstantiated();
        long first = next("log_sheets");
        assertThat(first).isGreaterThan(before + 100_001);
        assertThat(next("users")).isGreaterThan(user + 100_000);

        guard.afterSingletonsInstantiated();
        assertThat(next("log_sheets")).as("once per restore").isEqualTo(first + 1);
    }

    /** Issue R-79: what the first restore gave out is as much in tablets' hands as what the lost days did. */
    @Test
    void theSameBackupRestoredAgainLandsAboveEverythingGivenSinceTheFirstTime() {
        long inTheBackup = next("log_sheets");
        restoredAt(inTheBackup, 0);
        long lastGiven = jdbc.queryForObject(
                "SELECT max(nextval(pg_get_serial_sequence('log_sheets', 'id'))) FROM generate_series(1, 2000)", Long.class);

        // One hour later: two thousand rounds were created in between.
        restoredAt(inTheBackup, 3_600);
        assertThat(next("log_sheets")).isGreaterThan(lastGiven);
    }

    /** Issue R-85: a backup taken before the first round was ever created gave out 1, 2, 3 again. */
    @Test
    void aCounterNobodyHadUsedMovesToo() {
        jdbc.execute("CREATE SEQUENCE public.never_used START 7");
        jdbc.execute("CREATE SEQUENCE public.no_room AS integer");
        try {
            jdbc.update("UPDATE app_settings SET value = 'another life' WHERE setting_key = 'sync.database_life'");
            jdbc.queryForObject("SELECT setval('public.no_room', 2147483000)", Long.class);
            assertThatThrownBy(() -> guard.afterSingletonsInstantiated()).hasMessageContaining("no_room");
            assertThat(jdbc.queryForObject("SELECT value FROM app_settings WHERE setting_key = 'sync.database_life'", String.class))
                    .as("nothing is remembered of a start that failed").isEqualTo("another life");

            jdbc.execute("DROP SEQUENCE public.no_room");
            guard.afterSingletonsInstantiated();
            assertThat(jdbc.queryForObject("SELECT nextval('public.never_used')", Long.class)).isGreaterThan(100_007);
        } finally {
            jdbc.execute("DROP SEQUENCE IF EXISTS public.never_used");
            jdbc.execute("DROP SEQUENCE IF EXISTS public.no_room");
        }
    }

    /** The backup's own counter and settings, started on a server whose clock is this much further. */
    private void restoredAt(long counter, long secondsLater) {
        jdbc.update("UPDATE app_settings SET value = 'another life' WHERE setting_key = 'sync.database_life'");
        jdbc.queryForObject("SELECT setval(pg_get_serial_sequence('log_sheets', 'id'), ?)", Long.class, counter);
        // The jump reads the clock; moving its zero back is the clock moved on.
        String body = jdbc.queryForObject("SELECT pg_get_functiondef('skip_ids_after_restore'::regproc)", String.class);
        jdbc.execute(body.replace("1798761600", String.valueOf(1798761600L - secondsLater)));
        try {
            guard.afterSingletonsInstantiated();
        } finally {
            jdbc.execute(body);
        }
    }

    @Test
    void aRoleThatMayOnlyUseTheSequencesIsEnough() {
        jdbc.execute("DROP ROLE IF EXISTS restore_app");
        jdbc.execute("CREATE ROLE restore_app");
        jdbc.update("UPDATE app_settings SET value = 'another life' WHERE setting_key = 'sync.database_life'");
        long before = next("log_sheets");
        jdbc.execute((java.sql.Connection connection) -> {
            try (var statement = connection.createStatement()) {
                statement.execute("GRANT USAGE ON SCHEMA public TO restore_app");
                statement.execute("SET ROLE restore_app");
                try {
                    statement.execute("SELECT public.skip_ids_after_restore()");
                } finally {
                    statement.execute("RESET ROLE");
                    statement.execute("DROP OWNED BY restore_app");
                    statement.execute("DROP ROLE restore_app");
                }
            }
            return null;
        });
        assertThat(next("log_sheets")).isGreaterThan(before + 100_000);
    }

    private long next(String table) {
        return jdbc.queryForObject("SELECT nextval(pg_get_serial_sequence(?, 'id'))", Long.class, table);
    }
}
