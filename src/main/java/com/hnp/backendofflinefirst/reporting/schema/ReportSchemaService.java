package com.hnp.backendofflinefirst.reporting.schema;

import com.hnp.backendofflinefirst.reporting.ReportingProperties;
import com.hnp.backendofflinefirst.reporting.query.ReportSql;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the views of the schema «report» equal to the forms and parameters of this moment.
 *
 * <p>The definitions are read (four small queries) before every run and compared with the ones the
 * views were last built from; only then is anything done, and only to the views whose text changed.
 * Each view carries the hash of its text as its comment, so a restart rebuilds nothing. A rebuild is
 * one short transaction that locks the views and no table of the application.
 *
 * <p>One view that cannot be created — the only one that depends on what somebody typed into a form —
 * is recorded and leaves the others working.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty("app.sql-reports.enabled")
public class ReportSchemaService {

    /** Any number nobody else uses; two instances never rebuild at once. */
    private static final long LOCK = 0x5265_706F_7274L;

    private final DataSource dataSource;
    private final DefinitionReader reader;
    private final ReportViewFactory factory;
    private final ReportingProperties properties;

    private volatile State state;

    /** @param failed views that could not be created, with the database's words */
    private record State(Definitions definitions, List<ReportView> views, Map<String, String> failed, long revision) {
    }

    /** The views as the guide shows them. */
    public List<ReportView> views() {
        ensureCurrent();
        State now = state;
        return now.views().stream().filter(view -> !now.failed().containsKey(view.name())).toList();
    }

    public Map<String, String> failures() {
        State now = state;
        return now == null ? Map.of() : now.failed();
    }

    /** Rises whenever a view changed, whoever noticed first: a reader's run or the timer. */
    public long revision() {
        State now = state;
        return now == null ? 0 : now.revision();
    }

    /** «view.column» to its type, for every column a statement can be reading. */
    public Map<String, String> columnsOf(ReportSql sql) {
        ensureCurrent();
        Map<String, String> found = new LinkedHashMap<>();
        for (ReportView view : state.views()) {
            if (sql.mentions(view.name())) {
                for (ReportColumn column : view.columns()) {
                    if (sql.takesEverything() || sql.mentions(column.name())) {
                        found.put(view.name() + "." + column.name(), column.type().name());
                    }
                }
            }
        }
        return found;
    }

    /** Those of {@code published} whose type is another one now: the same statement would answer differently. */
    public List<String> retyped(Map<String, String> published) {
        ensureCurrent();
        Map<String, String> now = new HashMap<>();
        state.views().forEach(view -> view.columns().forEach(column -> now.put(view.name() + "." + column.name(), column.type().name())));
        return published.entrySet().stream().filter(one -> now.containsKey(one.getKey()) && !now.get(one.getKey()).equals(one.getValue()))
                .map(Map.Entry::getKey).sorted().toList();
    }

    /** Does nothing in the ordinary case beyond reading the definitions. */
    public void ensureCurrent() {
        Definitions definitions = reader.read();
        State before = state;
        if (before != null && before.definitions().equals(definitions)) {
            return;
        }
        rebuild(definitions);
    }

    /**
     * Compares with the database even when the definitions have not changed: something dropped the views.
     *
     * @return the views that were built again
     */
    public Set<String> reconcile() {
        return rebuild(reader.read());
    }

    private synchronized Set<String> rebuild(Definitions definitions) {
        List<ReportView> views = factory.build(definitions);
        State before = state;
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                Map<String, String> failed = new LinkedHashMap<>();
                Set<String> changed = apply(connection, views, failed);
                connection.commit();
                long revision = before == null ? 1 : changed.isEmpty() ? before.revision() : before.revision() + 1;
                state = new State(definitions, views, Map.copyOf(failed), revision);
                if (!changed.isEmpty()) {
                    log.info("Report views rebuilt: {}", changed);
                }
                return changed;
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (SQLException e) {
            if (before != null && "55P03".equals(e.getSQLState())) {
                // A running report holds the old view. The old view is still true for the columns it
                // has, so this run goes on with it and the next one tries again.
                log.info("Report views are in use; they will be rebuilt on the next check.");
                return Set.of();
            }
            throw new ReportSchemaException(e);
        }
    }

    private Set<String> apply(Connection connection, List<ReportView> views, Map<String, String> failed) throws SQLException {
        String base = base();
        String role = quoted(properties.getDatasource().getUsername());
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET LOCAL lock_timeout = '3s'");
            statement.execute("SET LOCAL statement_timeout = '60s'");
            statement.execute("SELECT pg_advisory_xact_lock(" + LOCK + ")");
            if (!schemaExists(connection)) {
                statement.execute("CREATE SCHEMA report");
            }
            String baseMark = hash(base + role);
            boolean baseChanged = !baseMark.equals(comment(connection, "report.scope_ready()"));
            Map<String, String> existing = baseChanged ? Map.of() : existing(connection);
            if (baseChanged) {
                statement.execute(DROP_ALL);
                statement.execute(base);
                statement.execute("REVOKE ALL ON ALL FUNCTIONS IN SCHEMA report FROM PUBLIC");
                statement.execute("GRANT USAGE ON SCHEMA report TO " + role);
                statement.execute("GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA report TO " + role);
                statement.execute("COMMENT ON FUNCTION report.scope_ready() IS '" + baseMark + "'");
            }
            Set<String> changed = new LinkedHashSet<>();
            Set<String> wanted = new LinkedHashSet<>();
            for (ReportView view : views) {
                wanted.add(view.name());
                String mark = hash(view.ddl());
                if (mark.equals(existing.get(view.name()))) {
                    continue;
                }
                Savepoint savepoint = connection.setSavepoint();
                try {
                    statement.execute("DROP VIEW IF EXISTS report." + view.name());
                    statement.execute(view.ddl());
                    statement.execute("COMMENT ON VIEW report." + view.name() + " IS '" + mark + "'");
                    statement.execute("GRANT SELECT ON report." + view.name() + " TO " + role);
                    connection.releaseSavepoint(savepoint);
                    changed.add(view.name());
                } catch (SQLException e) {
                    if ("55P03".equals(e.getSQLState())) {
                        throw e;
                    }
                    connection.rollback(savepoint);
                    log.error("Report view {} could not be created: {}", view.name(), e.getMessage());
                    failed.put(view.name(), e.getMessage());
                }
            }
            for (String name : existing.keySet()) {
                if (!wanted.contains(name) && !name.startsWith("_")) {
                    statement.execute("DROP VIEW report." + quoted(name));
                    changed.add(name);
                }
            }
            return changed;
        }
    }

    /** Every view and function of the schema, so that a migration may change any column they read. */
    static final String DROP_ALL = """
            DO $$
            DECLARE item text;
            BEGIN
                -- The names are taken before the first drop: CASCADE takes others along, and a dropped
                -- object no longer has a name to read.
                FOREACH item IN ARRAY ARRAY(SELECT format('VIEW IF EXISTS report.%I', c.relname) FROM pg_class c
                                            WHERE c.relnamespace = to_regnamespace('report') AND c.relkind = 'v')
                    || ARRAY(SELECT format('FUNCTION IF EXISTS report.%I(%s)', p.proname, pg_get_function_identity_arguments(p.oid)) FROM pg_proc p
                             WHERE p.pronamespace = to_regnamespace('report')) LOOP
                    EXECUTE 'DROP ' || item || ' CASCADE';
                END LOOP;
            END $$""";

    private static boolean schemaExists(Connection connection) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement("SELECT to_regnamespace('report') IS NOT NULL"); ResultSet row = query.executeQuery()) {
            return row.next() && row.getBoolean(1);
        }
    }

    private static String comment(Connection connection, String function) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement("SELECT obj_description(to_regprocedure(?), 'pg_proc')")) {
            query.setString(1, function);
            try (ResultSet row = query.executeQuery()) {
                return row.next() ? row.getString(1) : null;
            }
        }
    }

    private static Map<String, String> existing(Connection connection) throws SQLException {
        Map<String, String> existing = new LinkedHashMap<>();
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT relname, obj_description(oid, 'pg_class') FROM pg_class WHERE relnamespace = to_regnamespace('report') AND relkind = 'v'");
             ResultSet rows = query.executeQuery()) {
            while (rows.next()) {
                existing.put(rows.getString(1), rows.getString(2) == null ? "" : rows.getString(2));
            }
        }
        return existing;
    }

    private static String base() {
        try {
            return new ClassPathResource("reporting/base.sql").getContentAsString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String quoted(String identifier) {
        return '"' + identifier.replace("\"", "\"\"") + '"';
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The views could not be prepared; the message is the database's and goes to the log and the author's page. */
    public static class ReportSchemaException extends RuntimeException {
        ReportSchemaException(SQLException cause) {
            super(cause.getMessage(), cause);
        }
    }
}
