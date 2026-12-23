package com.hnp.backendofflinefirst.reporting.query;

import com.hnp.backendofflinefirst.reporting.ReportingProperties;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * The connections of the report role: a small pool of its own, so that a slow report never takes one
 * from the rounds. Not a {@code DataSource} bean — nothing else in the application may find it.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty("app.sql-reports.enabled")
public class ReportConnections {

    private final ReportingProperties properties;

    @Value("${spring.datasource.url}")
    private String applicationUrl;

    private HikariDataSource pool;
    private boolean checked;

    /**
     * @throws SQLException          no connection
     * @throws IllegalStateException the role may read more than the views; no report runs with it
     */
    public Connection open() throws SQLException {
        Connection connection = pool().getConnection();
        try {
            requireHarmless(connection);
            return connection;
        } catch (SQLException | RuntimeException e) {
            connection.close();
            throw e;
        }
    }

    private synchronized HikariDataSource pool() {
        if (pool == null) {
            ReportingProperties.Datasource settings = properties.getDatasource();
            HikariConfig config = new HikariConfig();
            config.setPoolName("reports");
            config.setJdbcUrl(settings.getUrl() == null || settings.getUrl().isBlank() ? applicationUrl : settings.getUrl());
            config.setUsername(settings.getUsername());
            config.setPassword(settings.getPassword());
            config.setMaximumPoolSize(Math.max(1, properties.getConcurrentRuns()) + 1);
            config.setMinimumIdle(0);
            config.setIdleTimeout(120_000);
            config.setConnectionTimeout(5_000);
            config.setInitializationFailTimeout(-1);
            config.setReadOnly(true);
            config.setAutoCommit(false);
            config.addDataSourceProperty("ApplicationName", "offline-first-reports");
            // Plan with the values of this run; a report is not a statement repeated all day.
            config.addDataSourceProperty("prepareThreshold", "0");
            pool = new HikariDataSource(config);
        }
        return pool;
    }

    /** Once per start: the mistake this catches is the application's own account in the report settings. */
    private synchronized void requireHarmless(Connection connection) throws SQLException {
        if (checked) {
            return;
        }
        try (Statement statement = connection.createStatement(); ResultSet row = statement.executeQuery("""
                SELECT r.rolsuper OR r.rolbypassrls OR r.rolcreaterole OR r.rolcreatedb OR r.rolreplication
                       OR EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.member = r.oid),
                       (SELECT string_agg(t.oid::regclass::text, ', ') FROM (
                           SELECT c.oid FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                            WHERE c.relkind IN ('r', 'p', 'm', 'v', 'f') AND n.nspname NOT IN ('pg_catalog', 'information_schema', 'report')
                              AND n.nspname NOT LIKE 'pg\\_%'
                              AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = c.oid AND d.classid = 'pg_class'::regclass AND d.deptype = 'e')
                              AND (has_table_privilege(c.oid, 'SELECT, INSERT, UPDATE, DELETE, TRUNCATE') OR has_any_column_privilege(c.oid, 'SELECT, UPDATE'))
                            LIMIT 5) t)
                  FROM pg_roles r WHERE r.rolname = current_user
                """)) {
            row.next();
            if (row.getBoolean(1) || row.getString(2) != null) {
                throw new IllegalStateException("The report role can do more than read the report views"
                        + (row.getString(2) == null ? "" : " (" + row.getString(2) + ")") + "; see docs/sql-reports.md.");
            }
        }
        connection.rollback();
        checked = true;
    }

    @PreDestroy
    synchronized void close() {
        if (pool != null) {
            pool.close();
        }
    }
}
