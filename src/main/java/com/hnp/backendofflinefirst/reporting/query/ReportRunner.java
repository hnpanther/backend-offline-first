package com.hnp.backendofflinefirst.reporting.query;

import com.hnp.backendofflinefirst.reporting.ReportingProperties;
import com.hnp.backendofflinefirst.reporting.query.ReportRunException.Outcome;
import com.hnp.backendofflinefirst.reporting.schema.ReportSchemaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.util.PSQLException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Runs one statement as the report role, inside one scope. The only way to the views: the screen, the
 * Excel file, the author's test and the filter pickers all come through here.
 *
 * <p>The scope is written by the application under the hash of a random token, the token is given to
 * the transaction, and the views look it up. A run whose scope the database cannot see — a replica
 * that lags, a token that expired — is refused: an empty report that should not be empty is worse
 * than an error.
 */
@Slf4j
@Component
@ConditionalOnProperty("app.sql-reports.enabled")
@RequiredArgsConstructor
public class ReportRunner {

    /** All the text of one result, so that a report of long answers cannot fill the memory. */
    private static final long MAX_CHARACTERS = 30_000_000;
    private static final int MAX_COLUMNS = 200;
    private static final int QUEUE_SECONDS = 4;
    private static final int LONGEST_CELL = 32_000;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DataSource dataSource;
    private final ReportConnections connections;
    private final ReportSchemaService schema;
    private final ReportingProperties properties;
    private Semaphore running;

    /** A bound value and the SQL type it is bound as; a null value is «no filter». */
    public record Bound(String sqlType, Object value) {
    }

    /** @param limit rows to bring back at most */
    public ReportResult run(String text, Map<String, Bound> values, ReportScope scope, int limit, int seconds) {
        ReportSql sql = ReportSql.parse(text);
        for (String name : sql.orderedParameterNames()) {
            if (!values.containsKey(name)) {
                throw new IllegalArgumentException("فیلتر «:" + name + "» تعریف نشده است.");
            }
        }
        Semaphore places = places();
        if (!acquire(places)) {
            throw new ReportRunException(Outcome.BUSY, "گزارش دیگری در حال اجراست. چند ثانیه بعد دوباره امتحان کنید.", null, -1, null);
        }
        try {
            schema.ensureCurrent();
            try {
                return execute(sql.prepare(name -> values.get(name).sqlType()), values, scope, limit, seconds);
            } catch (ReportRunException e) {
                if (!viewsAreGone(e)) {
                    throw e;
                }
                // Somebody restored a backup or ran a migration beside us: put the views back, once.
                schema.reconcile();
                return execute(sql.prepare(name -> values.get(name).sqlType()), values, scope, limit, seconds);
            }
        } finally {
            places.release();
        }
    }

    /** The author's text as the database would plan it, without running it or reading a row. */
    public void check(String text, Map<String, Bound> values) {
        schema.ensureCurrent();
        ReportSql.Prepared prepared = ReportSql.parse(text).prepare(name -> values.get(name).sqlType());
        ReportSql.Prepared explained = new ReportSql.Prepared("EXPLAIN " + prepared.sql(), prepared.names(), prepared.positions());
        execute(explained, values.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                entry -> new Bound(entry.getValue().sqlType(), null))), new ReportScope(false, java.util.Set.of()), 10_000, 10);
    }

    private static boolean viewsAreGone(ReportRunException e) {
        return e.getCause() instanceof SQLException sql && ("42P01".equals(sql.getSQLState()) || "3F000".equals(sql.getSQLState()) || "42883".equals(sql.getSQLState()))
                && e.getDetail() != null && e.getDetail().contains("report.");
    }

    /** Waits a moment for a place: a page's own pickers ask together, and each needs only an instant. */
    private static boolean acquire(Semaphore places) {
        try {
            return places.tryAcquire(QUEUE_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private synchronized Semaphore places() {
        if (running == null) {
            running = new Semaphore(Math.max(1, properties.getConcurrentRuns()));
        }
        return running;
    }

    private ReportResult execute(ReportSql.Prepared prepared, Map<String, Bound> values, ReportScope scope, int limit, int seconds) {
        long started = System.nanoTime();
        long deadline = started + TimeUnit.SECONDS.toNanos(seconds);
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String token = HexFormat.of().formatHex(secret);
        byte[] key = sha256(token);
        openScope(key, scope, seconds);
        try (Connection connection = connections.open()) {
            try {
                begin(connection, token, seconds);
                try (PreparedStatement statement = connection.prepareStatement(prepared.sql(), ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                    bind(connection, statement, prepared.names(), values);
                    statement.setMaxRows(limit + 1);
                    statement.setFetchSize(500);
                    try (ResultSet rows = statement.executeQuery()) {
                        return read(rows, limit, deadline, started);
                    }
                }
            } finally {
                connection.rollback();
            }
        } catch (SQLException e) {
            throw translate(e, prepared, seconds);
        } finally {
            closeScope(key);
        }
    }

    private static void begin(Connection connection, String token, int seconds) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET TRANSACTION READ ONLY");
            statement.execute("SET LOCAL statement_timeout = " + seconds * 1000L);
            statement.execute("SET LOCAL idle_in_transaction_session_timeout = " + (seconds + 30) * 1000L);
            statement.execute("SET LOCAL search_path = report, pg_catalog");
            statement.execute("SET LOCAL TIME ZONE 'Asia/Tehran'");
            // Compiling a view of many small expressions cost four times what it saved (docs/performance.md).
            statement.execute("SET LOCAL jit = off");
        }
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('app.report_token', ?, true)")) {
            statement.setString(1, token);
            statement.execute();
        }
        // READ COMMITTED: each look takes a new snapshot, so a replica a moment behind is waited for.
        for (int attempt = 0; attempt < 10; attempt++) {
            try (Statement statement = connection.createStatement(); ResultSet row = statement.executeQuery("SELECT report.scope_ready()")) {
                if (row.next() && row.getBoolean(1)) {
                    return;
                }
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new ReportRunException(Outcome.FAILED, "گزارش اجرا نشد، چون محدودهٔ دسترسی به پایگاه داده نرسید. دوباره امتحان کنید.",
                "scope not visible on the report connection", -1, null);
    }

    private static void bind(Connection connection, PreparedStatement statement, List<String> names, Map<String, Bound> values) throws SQLException {
        for (int i = 0; i < names.size(); i++) {
            Object value = values.get(names.get(i)).value();
            if (value instanceof java.util.Collection<?> list) {
                Array array = connection.createArrayOf("bigint", list.toArray());
                statement.setArray(i + 1, array);
            } else if (value instanceof java.time.Instant instant) {
                statement.setObject(i + 1, instant.atOffset(java.time.ZoneOffset.UTC));
            } else if (value == null) {
                statement.setNull(i + 1, Types.NULL);
            } else {
                statement.setObject(i + 1, value);
            }
        }
    }

    private static ReportResult read(ResultSet rows, int limit, long deadline, long started) throws SQLException {
        ResultSetMetaData meta = rows.getMetaData();
        int width = meta.getColumnCount();
        if (width > MAX_COLUMNS) {
            throw new ReportRunException(Outcome.FAILED, "گزارش بیش از " + MAX_COLUMNS + " ستون دارد. ستون‌های لازم را نام ببرید.", null, -1, null);
        }
        List<String> columns = new ArrayList<>();
        List<Boolean> numeric = new ArrayList<>();
        for (int i = 1; i <= width; i++) {
            columns.add(meta.getColumnLabel(i));
            numeric.add(isNumber(meta.getColumnType(i)));
        }
        List<Object[]> found = new ArrayList<>();
        long characters = 0;
        boolean more = false;
        while (rows.next()) {
            if (found.size() == limit) {
                more = true;
                break;
            }
            if (System.nanoTime() > deadline) {
                throw new SQLException("total time", "57014");
            }
            Object[] row = new Object[width];
            for (int i = 0; i < width; i++) {
                row[i] = cell(rows, i + 1, meta.getColumnType(i + 1), meta.getColumnTypeName(i + 1));
                characters += row[i] instanceof String text ? text.length() : 8;
            }
            if (characters > MAX_CHARACTERS) {
                throw new ReportRunException(Outcome.FAILED, "نتیجهٔ گزارش بزرگ‌تر از اندازهٔ مجاز است. بازهٔ زمانی را کوتاه‌تر کنید.", "result too large", -1, null);
            }
            found.add(row);
        }
        return new ReportResult(List.copyOf(columns), List.copyOf(numeric), found, more, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
    }

    private static boolean isNumber(int type) {
        return switch (type) {
            case Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.NUMERIC, Types.DECIMAL, Types.REAL, Types.FLOAT, Types.DOUBLE -> true;
            default -> false;
        };
    }

    private static Object cell(ResultSet rows, int i, int type, String name) throws SQLException {
        if (isNumber(type)) {
            String text = rows.getString(i);
            // NaN and Infinity are answers of a calculation, not numbers a cell can hold.
            return text == null ? null : text.matches("[-+0-9.eE]+") ? new BigDecimal(text) : text;
        }
        Object value = switch (type) {
            case Types.BIT, Types.BOOLEAN -> "bool".equals(name) ? rows.getObject(i, Boolean.class) : rows.getString(i);
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> {
                String text = rows.getString(i);
                if (text == null || text.contains("infinity")) {
                    yield text;
                }
                if ("timestamptz".equals(name)) {
                    OffsetDateTime at = rows.getObject(i, OffsetDateTime.class);
                    yield at.toInstant();
                }
                yield rows.getObject(i, LocalDateTime.class);
            }
            case Types.DATE -> {
                String text = rows.getString(i);
                yield text == null || text.contains("infinity") ? text : rows.getObject(i, LocalDate.class);
            }
            case Types.ARRAY -> {
                Array array = rows.getArray(i);
                yield array == null ? null : Arrays.stream((Object[]) array.getArray()).filter(Objects::nonNull).map(String::valueOf).collect(Collectors.joining("، "));
            }
            case Types.BINARY, Types.VARBINARY -> rows.getBytes(i) == null ? null : "(داده)";
            default -> rows.getString(i);
        };
        return value instanceof String text && text.length() > LONGEST_CELL ? text.substring(0, LONGEST_CELL) + "…" : value;
    }

    private static RuntimeException translate(SQLException e, ReportSql.Prepared prepared, int seconds) {
        if ("57014".equals(e.getSQLState())) {
            return new ReportRunException(Outcome.TIMEOUT, "گزارش در " + seconds + " ثانیه تمام نشد و متوقف شد. بازهٔ زمانی را کوتاه‌تر کنید.", null, -1, e);
        }
        String detail = e.getMessage();
        int position = -1;
        if (e instanceof PSQLException postgres && postgres.getServerErrorMessage() != null) {
            detail = postgres.getServerErrorMessage().getMessage()
                    + (postgres.getServerErrorMessage().getHint() == null ? "" : " — " + postgres.getServerErrorMessage().getHint());
            int explain = prepared.sql().startsWith("EXPLAIN ") ? "EXPLAIN ".length() : 0;
            int sent = postgres.getServerErrorMessage().getPosition() - 1 - explain;
            position = sent >= 0 && sent < prepared.positions().length ? prepared.positions()[sent] + 1 : -1;
        }
        log.warn("A report failed [{}]: {}", e.getSQLState(), detail);
        return new ReportRunException(Outcome.FAILED, "گزارش اجرا نشد. مدیر سیستم دلیل آن را در فهرست اجراها می‌بیند.", detail, position, e);
    }

    // ------------------------------------------------------------------ scope

    /**
     * On a connection of its own, committed at once: the report role reads it from another session, and
     * a caller's open transaction would keep it invisible.
     */
    private void openScope(byte[] key, ReportScope scope, int seconds) {
        long now = System.currentTimeMillis();
        try (Connection connection = dataSource.getConnection();
             PreparedStatement expired = connection.prepareStatement("DELETE FROM custom_report_scopes WHERE expires_at < ?");
             PreparedStatement insert = connection.prepareStatement(
                     "INSERT INTO custom_report_scopes (token_hash, all_units, unit_ids, expires_at) VALUES (?, ?, ?, ?)")) {
            connection.setAutoCommit(true);
            expired.setLong(1, now);
            expired.executeUpdate();
            insert.setBytes(1, key);
            insert.setBoolean(2, scope.allUnits());
            insert.setArray(3, connection.createArrayOf("bigint", scope.unitIds().toArray()));
            insert.setLong(4, now + (seconds * 2L + 60) * 1000);
            insert.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("The report scope could not be written", e);
        }
    }

    /** Never hides the run's own failure: a row left behind expires by itself. */
    private void closeScope(byte[] key) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement delete = connection.prepareStatement("DELETE FROM custom_report_scopes WHERE token_hash = ?")) {
            connection.setAutoCommit(true);
            delete.setBytes(1, key);
            delete.executeUpdate();
        } catch (SQLException e) {
            log.warn("A report scope was left to expire: {}", e.getMessage());
        }
    }

    private static byte[] sha256(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
