package com.hnp.backendofflinefirst.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LineGroupsTest {

    @Test
    void anAssetColumnKeepsThePlantWideTickAndATextColumnLosesIt() {
        Map<String, Object> definition = LineGroups.definition("FREE", null, 0, 5, List.of(
                column("pump", "تجهیز", "asset", false, false, Map.of(
                        "capture", "ONLINE", "assetCoverage", "TEMPLATES",
                        FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE, FieldCaptureSupport.ALL_ACTIVE)),
                column("note", "توضیح", "text", false, false, Map.of(
                        FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE, FieldCaptureSupport.ALL_ACTIVE)),
                column("other", "تجهیز دیگر", "asset", false, false, Map.of(
                        FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE, "EVERYTHING"))));

        LineGroups.Column pump = LineGroups.column(definition, "pump");
        assertThat(pump.validation())
                .containsEntry(FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE, FieldCaptureSupport.ALL_ACTIVE)
                .containsEntry("assetCoverage", "TEMPLATES");
        assertThat(FieldCaptureSupport.searchesAllActiveOnline("asset", pump.validation())).isTrue();
        assertThat(LineGroups.column(definition, "note").validation())
                .doesNotContainKey(FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE);
        assertThat(LineGroups.column(definition, "other").validation())
                .doesNotContainKey(FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE);
    }

    @Test
    void freeGroupKeepsOrdinaryColumnsIncludingAnOnlineLookup() {
        Map<String, Object> definition = LineGroups.definition("FREE", null, 0, 5, List.of(
                column("title", "عنوان", "text", false, false, Map.of()),
                column("person", "شخص", "lookup", false, false, Map.of(
                        "lookupList", "STAFF", "capture", "ONLINE"))));

        LineGroups.Column lookup = LineGroups.column(definition, "person");
        assertThat(lookup).isNotNull();
        assertThat(lookup.validation()).containsEntry("lookupList", "STAFF");
        assertThat(lookup.validation()).containsEntry("capture", "ONLINE");
        assertThat(LineGroups.kind(definition)).isEqualTo(LineGroups.KIND_FREE);
    }

    @Test
    void assetParameterGroupRequiresTheHeaderFieldAndOneFollowingColumn() {
        assertThatThrownBy(() -> LineGroups.definition("ASSET_PARAMETERS", " ", 0, 5, List.of(
                column("note", "شرح", "text", false, false, Map.of()))))
                .hasMessageContaining("header asset field");

        assertThatThrownBy(() -> LineGroups.definition("FREE", null, 0, 5, List.of(
                column("value", "مقدار", "number", false, true, Map.of()))))
                .hasMessageContaining("asset-parameter");

        Map<String, Object> definition = LineGroups.definition("ASSET_PARAMETERS", "pump", 1, 3, List.of(
                column("value", "مقدار", "number", false, true, Map.of()),
                column("photo", "تصویر", "image", false, false, Map.of())));
        assertThat(LineGroups.isAssetParameters(definition)).isTrue();
        assertThat(LineGroups.assetFieldKey(definition)).isEqualTo("pump");
        assertThat(LineGroups.column(definition, "value").followsParameter()).isTrue();
        assertThat(LineGroups.valueKey(definition)).isEqualTo("value");
    }

    @Test
    void anAssetParameterGroupNeedsNoColumnBecauseTheParameterIsTheReading() {
        Map<String, Object> definition = LineGroups.definition(
                "ASSET_PARAMETERS", "pump", 0, 5, List.<Map<String, Object>>of());
        assertThat(LineGroups.valueKey(definition)).isEqualTo(LineGroups.VALUE);
        assertThat(LineGroups.columns(definition)).isEmpty();

        List<Map<String, Object>> rows = List.of(Map.of("rowId", "a", "parameterKey", "pressure"));
        assertThat(LineGroups.shapeProblems(definition, rows, false)).isEmpty();
        assertThat(LineGroups.shapeProblems(definition, rows, true))
                .anyMatch(problem -> problem.contains("parameter value"));
        assertThat(LineGroups.shapeProblems(definition, List.of(Map.of(
                "rowId", "a", "parameterKey", "pressure", LineGroups.VALUE, 90)), true)).isEmpty();
    }

    @Test
    void rejectsANestedGroupADuplicateKeyAndALookupWithoutAList() {
        assertThatThrownBy(() -> LineGroups.definition("FREE", null, 0, 2, List.of(
                column("again", "دوباره", "lines", false, false, Map.of()))))
                .hasMessageContaining("cannot use this type");
        assertThatThrownBy(() -> LineGroups.definition("FREE", null, 0, 2, List.of(
                column("title", "یک", "text", false, false, Map.of()),
                column("title", "دو", "text", false, false, Map.of()))))
                .hasMessageContaining("Duplicate");
        assertThatThrownBy(() -> LineGroups.definition("FREE", null, 0, 2, List.of(
                column("person", "شخص", "lookup", false, false, Map.of()))))
                .hasMessageContaining("reference list");
    }

    @Test
    void aRequiredEmptyGroupFailsOnlyWhenTheMinimumIsEnforced() {
        Map<String, Object> definition = LineGroups.definition("FREE", null, 0, 5, List.of(
                column("title", "عنوان", "text", false, false, Map.of())));

        assertThat(LineGroups.shapeProblems(definition, List.of(), false)).isEmpty();
        assertThat(LineGroups.shapeProblems(definition, List.of(), true))
                .anyMatch(problem -> problem.contains("at least 1"));
    }

    @Test
    void aRepeatedParameterAndAnUnreadableValueAreRefused() {
        Map<String, Object> definition = LineGroups.definition("ASSET_PARAMETERS", "pump", 0, 5, List.of(
                column("note", "شرح", "text", false, false, Map.of())));
        List<Map<String, Object>> rows = List.of(
                Map.of("rowId", "a", "parameterKey", "pressure", "note", "hot"),
                Map.of("rowId", "b", "parameterKey", "pressure", "note", "again"));

        assertThat(LineGroups.shapeProblems(definition, rows, false))
                .anyMatch(problem -> problem.contains("repeated"));
        assertThat(LineGroups.shapeProblems(definition, "not-json", true))
                .anyMatch(problem -> problem.contains("list of rows"));
    }

    @Test
    void anImageParameterReadingIsMediaOnTheValueKey() {
        Map<String, Object> definition = LineGroups.definition("ASSET_PARAMETERS", "pump", 0, 5, List.of(
                column("note", "شرح", "text", false, false, Map.of())));
        var rows = List.of(Map.of(
                "rowId", "row-1",
                "parameterKey", "photo",
                "parameterDataType", "image"));

        assertThat(LineGroups.readingMediaKind(definition, rows, "row-1", "parameterValue"))
                .isEqualTo(AttachmentKind.IMAGE);
        assertThat(LineGroups.readingMediaKind(definition, rows, "row-1", "note")).isNull();
        assertThat(LineGroups.readingMediaKind(definition, rows, "missing", "parameterValue")).isNull();
    }

    @Test
    void blankRowsDoNotCountAndAJsonStringIsAccepted() {
        Map<String, Object> definition = LineGroups.definition("FREE", null, 0, 5, List.of(
                column("title", "عنوان", "text", false, false, Map.of())));
        assertThat(LineGroups.isBlank(List.of(Map.of("rowId", "a")))).isTrue();
        assertThat(LineGroups.parseRows("[{\"rowId\":\"a\",\"title\":\"leak\"}]")).hasSize(1);
        assertThat(LineGroups.shapeProblems(definition,
                "[{\"rowId\":\"a\",\"title\":\"leak\"}]", true)).isEmpty();
    }

    private static Map<String, Object> column(String key, String label, String dataType,
                                              boolean required, boolean follows,
                                              Map<String, Object> validation) {
        return Map.of("key", key, "label", label, "dataType", dataType,
                "required", required, "followsParameter", follows, "validation", validation);
    }
}
