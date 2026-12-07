package com.hnp.backendofflinefirst.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FieldHelpTextsTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void persianMultilineTextIsKeptAndTheEdgesAreTrimmed() {
        String hint = FieldHelpTexts.normalise("  روی گیج بعد از شیر خروجی بخوانید\nواحد bar  ");
        assertThat(hint).isEqualTo("روی گیج بعد از شیر خروجی بخوانید\nواحد bar");
    }

    @Test
    void blankIsAbsent() {
        assertThat(FieldHelpTexts.normalise(null)).isNull();
        assertThat(FieldHelpTexts.normalise("   \n  ")).isNull();
    }

    @Test
    void moreThanFiveHundredCodePointsIsRefusedWhole() {
        String tooLong = "ن".repeat(FieldHelpTexts.MAX_CODE_POINTS + 1);
        assertThatThrownBy(() -> FieldHelpTexts.normalise(tooLong))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Field help text is too long.");
        assertThat(FieldHelpTexts.normalise("ن".repeat(FieldHelpTexts.MAX_CODE_POINTS))).hasSize(500);
    }

    @Test
    void htmlIsLeftAsText() {
        assertThat(FieldHelpTexts.normalise("  <b>نخوانید</b>  ")).isEqualTo("<b>نخوانید</b>");
    }

    @Test
    void aSnapshotOmitsAnAbsentHintAndKeepsOneThatWasWritten() throws Exception {
        FieldDefinition source = new FieldDefinition();
        source.setKey("pressure");
        source.setLabel("فشار خروجی");
        source.setDataType("number");
        FieldDefinitionSnapshot bare = FieldDefinitionSnapshot.from(source);
        assertThat(json.writeValueAsString(bare)).doesNotContain("helpText");

        source.setHelpText("روی گیج");
        FieldDefinitionSnapshot hinted = FieldDefinitionSnapshot.from(source);
        assertThat(json.writeValueAsString(hinted)).contains("روی گیج");
        assertThat(hinted.toFieldDefinition().getHelpText()).isEqualTo("روی گیج");

        FieldDefinitionSnapshot old = json.readValue(
                "{\"key\":\"pressure\",\"label\":\"فشار خروجی\",\"dataType\":\"number\",\"required\":false}",
                FieldDefinitionSnapshot.class);
        assertThat(old.getHelpText()).isNull();
        assertThat(json.writeValueAsString(old)).doesNotContain("helpText");
        assertThat(List.of(bare)).isEqualTo(List.of(old));
        assertThat(List.of(hinted)).isNotEqualTo(List.of(old));
    }

    @Test
    void aPerAssetCopyKeepsTheClassHintUnlessTheOverrideReplacesIt() {
        FieldDefinition pressure = new FieldDefinition();
        pressure.setKey("pressure");
        pressure.setLabel("فشار");
        pressure.setDataType("number");
        pressure.setHelpText("روی گیج");
        pressure.setDeleted(false);

        List<FieldDefinition> banded = AssetFieldResolver.applyAssetOverrides(
                List.of(pressure), FieldSource.RANGES_ONLY,
                Map.of("pressure", Map.of("warning", Map.of("min", 1, "max", 9))), 1L);
        assertThat(banded.get(0).getHelpText()).isEqualTo("روی گیج");
        assertThat(banded.get(0)).isNotSameAs(pressure);

        List<FieldDefinition> replaced = AssetFieldResolver.applyAssetOverrides(
                List.of(pressure), FieldSource.FULL,
                Map.of("pressure", Map.of("helpText", "  کنار کوپلینگ  ")), 1L);
        assertThat(replaced.get(0).getHelpText()).isEqualTo("کنار کوپلینگ");

        List<FieldDefinition> rebandedHint = AssetFieldResolver.applyAssetOverrides(
                List.of(pressure), FieldSource.RANGES_ONLY,
                Map.of("pressure", Map.of("helpText", "کنار کوپلینگ")), 1L);
        assertThat(rebandedHint.get(0).getHelpText()).isEqualTo("کنار کوپلینگ");

        Map<String, Object> hintOnly = AssetFieldResolver.snapshotEntry(
                List.of(pressure), FieldSource.RANGES_ONLY,
                Map.of("pressure", Map.of("helpText", "کنار کوپلینگ")), 1L);
        @SuppressWarnings("unchecked")
        Map<String, Object> hintFields =
                (Map<String, Object>) hintOnly.get(AssetFieldResolver.SNAPSHOT_FIELDS);
        assertThat((Map<String, Object>) hintFields.get("pressure"))
                .containsOnlyKeys("helpText")
                .containsEntry("helpText", "کنار کوپلینگ");

        Map<String, Object> bandOnly = AssetFieldResolver.snapshotEntry(
                List.of(pressure), FieldSource.RANGES_ONLY,
                Map.of("pressure", Map.of("warning", Map.of("min", 1, "max", 9))), 1L);
        @SuppressWarnings("unchecked")
        Map<String, Object> bandFields =
                (Map<String, Object>) bandOnly.get(AssetFieldResolver.SNAPSHOT_FIELDS);
        assertThat((Map<String, Object>) bandFields.get("pressure")).doesNotContainKey("helpText");

        Map<String, Object> clearedValue = new LinkedHashMap<>();
        clearedValue.put("helpText", null);
        Map<String, Object> clearedOverrides = new LinkedHashMap<>();
        clearedOverrides.put("pressure", clearedValue);
        Map<String, Object> cleared = AssetFieldResolver.snapshotEntry(
                List.of(pressure), FieldSource.RANGES_ONLY, clearedOverrides, 1L);
        @SuppressWarnings("unchecked")
        Map<String, Object> clearedFields =
                (Map<String, Object>) cleared.get(AssetFieldResolver.SNAPSHOT_FIELDS);
        assertThat((Map<String, Object>) clearedFields.get("pressure")).containsEntry("helpText", null);
        assertThat(AssetFieldResolver.applyFrozenDelta(List.of(pressure), cleared).get(0).getHelpText())
                .isNull();

        List<FieldDefinition> added = AssetFieldResolver.applyAssetOverrides(
                List.of(), FieldSource.FULL,
                Map.of("note", Map.of("label", "یادداشت", "dataType", "text", "helpText", "یک خط")), 1L);
        assertThat(added).singleElement().extracting(FieldDefinition::getHelpText).isEqualTo("یک خط");
    }

    @Test
    void aLineColumnKeepsItsHintOnlyWhenOneWasWritten() {
        Map<String, Object> stored = LineGroups.definition("FREE", null, 0, 5, List.of(
                Map.of("key", "temp", "label", "دما", "dataType", "number",
                        "helpText", "  روی بدنه  "),
                Map.of("key", "note", "label", "یادداشت", "dataType", "text", "helpText", "  ")));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> columns = (List<Map<String, Object>>) stored.get("columns");
        assertThat(columns.get(0)).containsEntry("helpText", "روی بدنه");
        assertThat(columns.get(1)).doesNotContainKey("helpText");
        assertThat(LineGroups.columns(stored)).extracting(LineGroups.Column::helpText)
                .containsExactly("روی بدنه", null);
    }
}
