package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.config.RestoredDatabaseGuard;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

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
        assertThat(next("log_sheets")).isEqualTo(before + 100_002);
        assertThat(next("users")).isEqualTo(user + 100_001);

        guard.afterSingletonsInstantiated();
        assertThat(next("log_sheets")).as("once per restore").isEqualTo(before + 100_003);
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
        assertThat(next("log_sheets")).isEqualTo(before + 100_001);
    }

    private long next(String table) {
        return jdbc.queryForObject("SELECT nextval(pg_get_serial_sequence(?, 'id'))", Long.class, table);
    }
}
