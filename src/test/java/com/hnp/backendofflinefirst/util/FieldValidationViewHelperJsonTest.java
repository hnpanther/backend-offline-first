package com.hnp.backendofflinefirst.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The line-group JSON is written with {@code th:utext} into a
 * {@code <script type="application/json">} block. A cell an operator typed must neither end that
 * block nor change what the editor reads back.
 */
class FieldValidationViewHelperJsonTest {

    private final FieldValidationViewHelper helper = new FieldValidationViewHelper();

    @Test
    void aCellHoldingAClosingScriptTagCannotEndTheBlock() throws Exception {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("note", "</script><h1>x</h1> & <!--");
        row.put("value", "پمپ ۲ > ۱");

        String json = helper.lineRowsJson(List.of(row));

        assertThat(json).doesNotContain("<").doesNotContain(">").doesNotContain("&");
        // What JSON.parse (here Jackson) reads back is exactly what was stored.
        Object parsed = new ObjectMapper().readValue(json, Object.class);
        assertThat(parsed).isEqualTo(List.of(row));
    }

    @Test
    void ordinaryRowsAreWrittenAsBefore() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("temp", 42);
        row.put("state", "روشن");

        assertThat(helper.lineRowsJson(List.of(row))).isEqualTo("[{\"temp\":42,\"state\":\"روشن\"}]");
    }
}
