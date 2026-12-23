package com.hnp.backendofflinefirst.reporting.schema;

/**
 * One column of a report view: how it is computed and what the guide says about it, side by side so
 * that the two cannot drift apart.
 *
 * @param type what the author can do with it, in the guide's words
 * @param sql  the expression over the application's own tables
 */
public record ReportColumn(String name, String label, Type type, String sql) {

    public enum Type {
        NUMBER("عدد"), TEXT("متن"), BOOLEAN("بله/خیر"), TIME("زمان"), LIST("فهرست");

        private final String labelFa;

        Type(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }
    }
}
