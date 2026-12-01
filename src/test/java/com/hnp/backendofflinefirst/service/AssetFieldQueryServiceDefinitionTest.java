package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldSource;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AssetFieldQueryServiceDefinitionTest {

    @Test
    void anAssetOverrideIsIndexedSeparatelyFromTheClassBrief() {
        FieldDefinition pressure = new FieldDefinition();
        pressure.setKey("pressure");
        pressure.setLabel("فشار");
        pressure.setDataType("number");
        pressure.setUnit("bar");
        pressure.setValidation(Map.of("warning", Map.of("max", 10), "danger", Map.of("max", 20)));

        AssetEntry plain = asset(4L, 7L, FieldSource.INHERIT, null);
        AssetEntry rebanded = asset(4L, 2541L, FieldSource.RANGES_ONLY, Map.of(
                "pressure", Map.of("warning", Map.of("max", 27.7), "danger", Map.of("max", 40))));

        var index = AssetFieldQueryService.definitionIndex(Map.of(4L, List.of(pressure)), List.of(plain, rebanded));

        assertThat(index.classDefinitions()).containsKey(4L);
        assertThat(index.classDefinitions().get(4L).get(0).warningMax()).isEqualTo(10d);
        assertThat(index.assetDefinitions()).doesNotContainKey(4L);
        assertThat(index.assetDefinitions()).doesNotContainKey(7L);
        assertThat(index.assetDefinitions()).containsKey(2541L);
        assertThat(index.assetDefinitions().get(2541L).get(0).warningMax()).isEqualTo(27.7d);
        assertThat(index.assetDefinitions().get(2541L).get(0).validation()).containsKey("warning");
    }

    @Test
    void theDirectoryPageKeepsTheLowestIdsAcrossArms() {
        AssetEntry first = asset(1L, 1L, FieldSource.INHERIT, null);
        AssetEntry middle = asset(1L, 2L, FieldSource.INHERIT, null);
        AssetEntry later = asset(1L, 3L, FieldSource.INHERIT, null);
        var page = AssetFieldQueryService.firstPage(List.of(
                List.of(first, later),
                List.of(middle)), 1);
        assertThat(page.assets()).extracting(AssetEntry::getId).containsExactly(1L);
        assertThat(page.hasMore()).isTrue();

        var next = AssetFieldQueryService.firstPage(List.of(
                List.of(later),
                List.of(middle)), 1);
        assertThat(next.assets()).extracting(AssetEntry::getId).containsExactly(2L);
    }

    private static AssetEntry asset(Long classId, Long id, FieldSource source, Map<String, Object> overrides) {
        AssetEntry asset = new AssetEntry();
        asset.setId(id);
        asset.setClassId(classId);
        asset.setFieldSource(source.name());
        asset.setFieldOverrides(overrides);
        return asset;
    }
}
