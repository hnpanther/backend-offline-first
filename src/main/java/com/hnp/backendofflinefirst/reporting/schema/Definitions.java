package com.hnp.backendofflinefirst.reporting.schema;

import java.util.List;
import java.util.Map;

/**
 * What the views depend on besides the tables: the forms, classes and templates with their questions,
 * the switched-off ones too. Compared by value to decide whether anything has to be rebuilt.
 */
public record Definitions(List<Owner> forms, List<Owner> classes, List<Owner> templates) {

    public record Owner(long id, String name, List<Question> questions) {
    }

    /**
     * @param columns  the columns of a line group
     * @param formerly the types it had in earlier published versions of the form, other than today's
     */
    public record Question(long id, String key, String label, String type, String unit, boolean enabled,
                           Map<String, Object> validation, List<String> formerly) {
    }
}
