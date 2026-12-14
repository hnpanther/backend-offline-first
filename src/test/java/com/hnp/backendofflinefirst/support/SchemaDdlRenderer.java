package com.hnp.backendofflinefirst.support;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Renders the {@code public} schema of a migrated database as plain DDL, one {@code CREATE TABLE}
 * per table with its constraints inline, then its indexes, triggers and comments.
 *
 * <p>It is the source of the appendix at the end of {@code docs/schema.md}: the migrations say how
 * the schema got here, this says what it is. The output depends only on the catalogue — every list
 * is ordered by name, columns by their position — so two runs on the same migrations give the same
 * text and the documentation test can compare it byte for byte.
 *
 * <p>Read from {@code pg_catalog} rather than {@code pg_dump}: a dump spreads one table over
 * {@code CREATE TABLE}, {@code ALTER TABLE ... ADD CONSTRAINT} and ownership lines, which is the
 * shape a restore needs and the wrong one for a reader.
 */
public final class SchemaDdlRenderer {

    /** Flyway's bookkeeping, not part of the application's schema. */
    private static final String EXCLUDED_TABLE = "flyway_schema_history";

    private final JdbcTemplate jdbc;

    public SchemaDdlRenderer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String render() {
        StringBuilder out = new StringBuilder();
        renderExtensions(out);
        renderFunctions(out);
        renderStandaloneSequences(out);
        for (Map<String, Object> table : tables()) {
            renderTable(out, ((Number) table.get("oid")).longValue(), (String) table.get("relname"));
        }
        // A function body keeps the line endings of the migration file it came from (CRLF on a
        // Windows checkout), and an editor may trim trailing spaces in the markdown: normalise both,
        // so the text does not depend on the machine that generated it.
        return out.toString().replace("\r\n", "\n").replace('\r', '\n')
                .replaceAll("[ \t]+\n", "\n").stripTrailing() + "\n";
    }

    private void renderExtensions(StringBuilder out) {
        List<String> names = jdbc.queryForList(
                "SELECT extname FROM pg_extension WHERE extname <> 'plpgsql' ORDER BY extname", String.class);
        if (names.isEmpty()) return;
        out.append("-- Extensions. pg_trgm is optional: V56 creates it when it can, and the upgrade\n")
                .append("-- continues without it (only idx_asset_entries_active_search_trgm depends on it).\n");
        for (String name : names) out.append("CREATE EXTENSION IF NOT EXISTS ").append(name).append(";\n");
        out.append('\n');
    }

    private void renderFunctions(StringBuilder out) {
        List<String> definitions = jdbc.queryForList("""
                SELECT pg_get_functiondef(p.oid)
                FROM pg_proc p
                JOIN pg_namespace n ON n.oid = p.pronamespace
                WHERE n.nspname = 'public'
                  AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = p.oid AND d.deptype = 'e')
                ORDER BY p.proname, pg_get_function_identity_arguments(p.oid)
                """, String.class);
        if (definitions.isEmpty()) return;
        out.append("-- Functions (used by the triggers below and by asset search).\n");
        for (String definition : definitions) {
            out.append(definition.stripTrailing()).append(";\n\n");
        }
    }

    private void renderStandaloneSequences(StringBuilder out) {
        List<String> names = jdbc.queryForList("""
                SELECT c.relname
                FROM pg_class c
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind = 'S'
                  AND NOT EXISTS (SELECT 1 FROM pg_depend d
                                  WHERE d.objid = c.oid AND d.deptype IN ('a', 'i'))
                ORDER BY c.relname
                """, String.class);
        if (names.isEmpty()) return;
        out.append("-- Sequences not owned by a column.\n");
        for (String name : names) out.append("CREATE SEQUENCE ").append(name).append(";\n");
        out.append('\n');
    }

    private List<Map<String, Object>> tables() {
        return jdbc.queryForList("""
                SELECT c.oid, c.relname
                FROM pg_class c
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') AND c.relname <> ?
                ORDER BY c.relname
                """, EXCLUDED_TABLE);
    }

    private void renderTable(StringBuilder out, long oid, String name) {
        List<String> lines = new ArrayList<>();
        List<Map<String, Object>> columns = jdbc.queryForList("""
                SELECT a.attname, format_type(a.atttypid, a.atttypmod) AS type, a.attnotnull,
                       pg_get_expr(ad.adbin, ad.adrelid) AS default_expr, a.attidentity, a.attgenerated
                FROM pg_attribute a
                LEFT JOIN pg_attrdef ad ON ad.adrelid = a.attrelid AND ad.adnum = a.attnum
                WHERE a.attrelid = ? AND a.attnum > 0 AND NOT a.attisdropped
                ORDER BY a.attnum
                """, oid);
        int width = columns.stream().mapToInt(c -> ((String) c.get("attname")).length()).max().orElse(0);
        for (Map<String, Object> column : columns) {
            lines.add(columnLine(column, width));
        }
        List<Map<String, Object>> constraints = jdbc.queryForList("""
                SELECT conname, pg_get_constraintdef(oid) AS definition
                FROM pg_constraint
                WHERE conrelid = ? AND contype IN ('p', 'u', 'f', 'c', 'x')
                ORDER BY CASE contype WHEN 'p' THEN 0 WHEN 'u' THEN 1 WHEN 'x' THEN 2
                                      WHEN 'f' THEN 3 ELSE 4 END, conname
                """, oid);
        for (Map<String, Object> constraint : constraints) {
            lines.add("CONSTRAINT " + constraint.get("conname") + " " + constraint.get("definition"));
        }
        out.append("CREATE TABLE ").append(name).append(" (\n");
        for (int i = 0; i < lines.size(); i++) {
            out.append("    ").append(lines.get(i)).append(i < lines.size() - 1 ? ",\n" : "\n");
        }
        out.append(");\n");

        for (String index : jdbc.queryForList("""
                SELECT pg_get_indexdef(i.indexrelid)
                FROM pg_index i
                JOIN pg_class ic ON ic.oid = i.indexrelid
                WHERE i.indrelid = ?
                  AND NOT EXISTS (SELECT 1 FROM pg_constraint c
                                  WHERE c.conindid = i.indexrelid AND c.conrelid = i.indrelid
                                    AND c.contype IN ('p', 'u', 'x'))
                ORDER BY ic.relname
                """, String.class, oid)) {
            out.append(unqualified(index)).append(";\n");
        }
        for (String trigger : jdbc.queryForList("""
                SELECT pg_get_triggerdef(t.oid)
                FROM pg_trigger t
                WHERE t.tgrelid = ? AND NOT t.tgisinternal
                ORDER BY t.tgname
                """, String.class, oid)) {
            out.append(unqualified(trigger)).append(";\n");
        }
        for (Map<String, Object> comment : jdbc.queryForList("""
                SELECT d.objsubid, a.attname, d.description
                FROM pg_description d
                LEFT JOIN pg_attribute a ON a.attrelid = d.objoid AND a.attnum = d.objsubid
                WHERE d.classoid = 'pg_class'::regclass AND d.objoid = ?
                ORDER BY d.objsubid
                """, oid)) {
            int sub = ((Number) comment.get("objsubid")).intValue();
            String target = sub == 0 ? "TABLE " + name : "COLUMN " + name + "." + comment.get("attname");
            out.append("COMMENT ON ").append(target).append(" IS ")
                    .append(literal((String) comment.get("description"))).append(";\n");
        }
        out.append('\n');
    }

    private static String columnLine(Map<String, Object> column, int width) {
        String name = (String) column.get("attname");
        StringBuilder line = new StringBuilder(name).append(" ".repeat(width - name.length() + 1))
                .append(column.get("type"));
        String identity = String.valueOf(column.get("attidentity"));
        String generated = String.valueOf(column.get("attgenerated"));
        Object defaultExpr = column.get("default_expr");
        if ("d".equals(identity)) {
            line.append(" GENERATED BY DEFAULT AS IDENTITY");
        } else if ("a".equals(identity)) {
            line.append(" GENERATED ALWAYS AS IDENTITY");
        } else if ("s".equals(generated) && defaultExpr != null) {
            line.append(" GENERATED ALWAYS AS (").append(defaultExpr).append(") STORED");
        } else if (defaultExpr != null) {
            line.append(" DEFAULT ").append(defaultExpr);
        }
        if (Boolean.TRUE.equals(column.get("attnotnull"))) line.append(" NOT NULL");
        return line.toString();
    }

    /** {@code pg_get_indexdef} and {@code pg_get_triggerdef} always qualify; the rest of the file does not. */
    private static String unqualified(String definition) {
        return definition.replace(" ON public.", " ON ").replace("FUNCTION public.", "FUNCTION ");
    }

    private static String literal(String text) {
        return "'" + text.replace("'", "''") + "'";
    }
}
