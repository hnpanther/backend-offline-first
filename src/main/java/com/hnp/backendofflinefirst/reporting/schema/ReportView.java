package com.hnp.backendofflinefirst.reporting.schema;

import java.util.List;
import java.util.stream.Collectors;

/**
 * One view of the schema «report».
 *
 * @param group     the guide's heading
 * @param rowIs     one sentence: what one row is, and which records are left out
 * @param from      everything after the column list
 */
public record ReportView(String name, String group, String title, String rowIs, List<ReportColumn> columns, String from) {

    public ReportView {
        columns = List.copyOf(columns);
    }

    /** {@code security_invoker} stays off on purpose: the view reads with its owner's rights, the reader has none. */
    public String ddl() {
        return "CREATE VIEW report." + name + " AS\nSELECT " + columns.stream()
                .map(column -> column.sql() + " AS " + column.name()).collect(Collectors.joining(",\n       ")) + "\n" + from;
    }
}
