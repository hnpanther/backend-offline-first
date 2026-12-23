package com.hnp.backendofflinefirst.reporting;

import com.hnp.backendofflinefirst.reporting.query.ReportSql;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the author's text may be before a database sees it; the read-only role is the wall behind this. */
class ReportSqlTest {

    @ParameterizedTest
    @ValueSource(strings = {"", "  \n ", "-- فقط توضیح", "UPDATE rounds SET status = 'X'", "DELETE FROM rounds", "EXPLAIN SELECT 1", "SET ROLE postgres", "COPY users TO STDOUT",
            "SELECT 1; SELECT 2", "SELECT 1; DROP TABLE users", "/* x */ INSERT INTO a VALUES (1)", "; ; COMMIT", "DO $$ BEGIN END $$",
            "SELECT set_config('app.report_token', 'x', false)", "SELECT pg_catalog . set_config ('a','b',true)", "SELECT \"set_config\"('a','b',true)",
            "SELECT pg_sleep(10)", "SELECT pg_sleep_for('1 min')", "SELECT query_to_xml('select 1', true, true, '')", "SELECT current_setting('app.report_token')",
            "SELECT scope_units()", "SELECT report.scope_all ()", "SELECT lo_import('/etc/passwd')", "SELECT pg_read_file('x')", "SELECT 'باز", "SELECT /* باز", "SELECT $a$ x"})
    void refused(String text) {
        assertThatThrownBy(() -> ReportSql.parse(text)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT 1", "  select 1 ;  ", "(SELECT 1) UNION (SELECT 2)", "WITH a AS (SELECT 1) SELECT * FROM a", "SELECT 'a;b -- c'", "SELECT E'it\\'s; x'",
            "SELECT $$a;b$$", "SELECT \"a;b\" FROM x -- ;", "SELECT 1 /* a /* nested ; */ b */ ;"})
    void accepted(String text) {
        assertThat(ReportSql.parse(text).orderedParameterNames()).isEmpty();
    }

    @Test
    @DisplayName("a filter is a bound value wherever it stands, and nothing inside text, a name or a comment is one")
    void filters() {
        ReportSql sql = ReportSql.parse("SELECT ':a', \":b\", x::text, y[1:2] -- :c\nFROM t WHERE d >= :From_Date AND (:unit IS NULL OR u = :unit) /* :e */");
        assertThat(sql.orderedParameterNames()).containsExactly("from_date", "unit");
        ReportSql.Prepared prepared = sql.prepare(name -> name.equals("unit") ? "bigint" : "timestamptz");
        assertThat(prepared.names()).containsExactly("from_date", "unit", "unit");
        assertThat(prepared.sql()).contains("d >= CAST(? AS timestamptz)", "(CAST(? AS bigint) IS NULL OR u = CAST(? AS bigint))", "x::text", "':a'").doesNotContain(":c", ":e");
        assertThat(prepared.positions()).hasSize(prepared.sql().length());
    }

    @Test
    @DisplayName("an error position of the database leads back to the author's own text")
    void positions() {
        String text = "SELECT /* یک توضیح */ :a, bad_column FROM t";
        ReportSql.Prepared prepared = ReportSql.parse(text).prepare(name -> "text");
        assertThat(prepared.positions()[prepared.sql().indexOf("bad_column")]).isEqualTo(text.indexOf("bad_column"));
    }

    @Test
    @DisplayName("a question mark is jsonb's operator, never a parameter of the driver; a long Persian heading is refused before it is cut")
    void theTwoSilentTraps() {
        assertThat(ReportSql.parse("SELECT a ? 'k' FROM t").prepare(name -> "text").sql()).contains("a ?? 'k'");
        assertThatThrownBy(() -> ReportSql.parse("SELECT 1 AS \"" + "ب".repeat(32) + "\"")).hasMessageContaining("بلند");
        ReportSql.parse("SELECT 1 AS \"" + "ب".repeat(31) + "\"");
    }

    @Test
    @DisplayName("a star that takes every column is told from a count and a product")
    void everyColumn() {
        for (String text : List.of("SELECT * FROM rounds", "SELECT r.* FROM rounds r", "SELECT 1, * FROM rounds", "SELECT DISTINCT * FROM rounds")) {
            assertThat(ReportSql.parse(text).takesEverything()).as(text).isTrue();
        }
        for (String text : List.of("SELECT count(*) FROM rounds", "SELECT 100 * round_id FROM rounds", "SELECT '*' FROM rounds")) {
            assertThat(ReportSql.parse(text).takesEverything()).as(text).isFalse();
        }
    }
}
