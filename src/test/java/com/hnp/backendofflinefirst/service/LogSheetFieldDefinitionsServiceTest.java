package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetFieldResolver;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FieldSource;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LogSheetFieldDefinitionsServiceTest {

    @Mock FieldDefinitionRepository fieldDefinitionRepository;
    @Mock AssetClassRepository assetClassRepository;
    @InjectMocks LogSheetFieldDefinitionsService service;

    /**
     * Every resolution now asks for the class chain first. Most of these tests are about
     * flat classes, so the default answer is "no parents"; the sub-class tests override it.
     * Lenient because the tests that never resolve anything never ask.
     */
    @BeforeEach
    void noParentsByDefault() {
        lenient().when(assetClassRepository.findParentIdsByIdIn(org.mockito.ArgumentMatchers.anyCollection()))
                .thenReturn(List.of());
    }

    @Test
    void captureSnapshotExcludesDeletedFields() {
        FieldDefinition active = field("temp", false);
        active.setId(11L);
        FieldDefinition deleted = field("old", true);
        deleted.setId(12L);

        when(fieldDefinitionRepository.findByClassIdIn(Set.of(7L))).thenReturn(List.of(active, deleted));

        List<FieldDefinitionSnapshot> snapshot = service.captureSnapshot(7L);

        assertThat(snapshot).hasSize(1);
        assertThat(snapshot.get(0).getKey()).isEqualTo("temp");
        assertThat(snapshot.get(0).getId()).isEqualTo(11L);
    }

    @Test
    void captureSnapshotAcrossMultipleClasses() {
        FieldDefinition pumpTemp = field("temp", false);
        pumpTemp.setId(1L);
        pumpTemp.setClassId(7L);
        FieldDefinition motorRpm = field("rpm", false);
        motorRpm.setId(2L);
        motorRpm.setClassId(8L);
        motorRpm.setKey("rpm");
        motorRpm.setLabel("RPM");

        when(fieldDefinitionRepository.findByClassIdIn(Set.of(7L, 8L)))
                .thenReturn(List.of(pumpTemp, motorRpm));

        List<FieldDefinitionSnapshot> snapshot = service.captureSnapshot(Set.of(7L, 8L));

        assertThat(snapshot).hasSize(2);
        assertThat(snapshot).extracting(FieldDefinitionSnapshot::getClassId)
                .containsExactly(7L, 8L);
        assertThat(snapshot).extracting(FieldDefinitionSnapshot::getKey)
                .containsExactly("temp", "rpm");
    }

    @Test
    void captureSnapshotForEmptyClassSetReturnsEmpty() {
        assertThat(service.captureSnapshot((java.util.Collection<Long>) null)).isEmpty();
        assertThat(service.captureSnapshot(Set.of())).isEmpty();
        assertThat(service.captureSnapshot((Long) null)).isEmpty();
    }

    @Test
    void resolveUsesSnapshotWhenPresent() {
        FieldDefinition source = field("temp", false);
        source.setId(11L);
        FieldDefinitionSnapshot snap = FieldDefinitionSnapshot.from(source);
        LogSheet sheet = new LogSheet();
        sheet.setFieldDefinitionsSnapshot(List.of(snap));

        List<FieldDefinition> resolved = service.resolveForBundle(sheet, Set.of(7L));

        assertThat(resolved).hasSize(1);
        assertThat(resolved.get(0).getKey()).isEqualTo("temp");
        assertThat(resolved.get(0).getId()).isEqualTo(11L);
    }

    @Test
    void resolveFallsBackToLiveDefinitionsForLegacySheets() {
        FieldDefinition live = field("pressure", false);
        live.setId(99L);
        LogSheet sheet = new LogSheet();
        LogSheetEntry entry = new LogSheetEntry();
        entry.setClassId(7L);

        when(fieldDefinitionRepository.findByClassIdIn(Set.of(7L))).thenReturn(List.of(live));

        List<FieldDefinition> resolved = service.resolveForEntries(sheet, List.of(entry));

        assertThat(resolved).hasSize(1);
        assertThat(resolved.get(0).getKey()).isEqualTo("pressure");
        verify(fieldDefinitionRepository).findByClassIdIn(Set.of(7L));
    }

    @Test
    void resolveForBundleIgnoresLiveRepositoryWhenSnapshotHasIds() {
        FieldDefinition source = field("temp", false);
        source.setId(11L);
        FieldDefinitionSnapshot snap = FieldDefinitionSnapshot.from(source);
        LogSheet sheet = new LogSheet();
        sheet.setFieldDefinitionsSnapshot(List.of(snap));

        service.resolveForBundle(sheet, Set.of(7L));

        org.mockito.Mockito.verifyNoInteractions(fieldDefinitionRepository);
    }

    @Test
    void resolveEnrichesMissingIdsFromLiveDefinitions() {
        FieldDefinitionSnapshot snap = FieldDefinitionSnapshot.from(field("temp", false));
        snap.setId(null);
        FieldDefinitionSnapshot snapBar = FieldDefinitionSnapshot.from(field("bar", false));
        snapBar.setId(null);
        snapBar.setKey("bar");
        snapBar.setLabel("Bar");

        LogSheet sheet = new LogSheet();
        sheet.setFieldDefinitionsSnapshot(List.of(snap, snapBar));

        FieldDefinition liveTemp = field("temp", false);
        liveTemp.setId(101L);
        FieldDefinition liveBar = field("bar", false);
        liveBar.setId(102L);
        when(fieldDefinitionRepository.findByClassIdIn(Set.of(7L))).thenReturn(List.of(liveTemp, liveBar));

        List<FieldDefinition> resolved = service.resolveForBundle(sheet, Set.of(7L));

        assertThat(resolved).hasSize(2);
        assertThat(resolved).extracting(FieldDefinition::getId).containsExactlyInAnyOrder(101L, 102L);
    }

    @Test
    void anAssetRangeOverrideIsTheBandALineOffers() {
        FieldDefinition pressure = field("Discharge-Pressure", false);
        pressure.setValidation(null);
        pressure.setUnit("Barge");
        when(fieldDefinitionRepository.findByClassIdIn(Set.of(7L))).thenReturn(List.of(pressure));

        AssetEntry asset = new AssetEntry();
        asset.setClassId(7L);
        asset.setFieldSource("RANGES_ONLY");
        Map<String, Object> override = new java.util.LinkedHashMap<>();
        override.put("warning", Map.of("max", 27.7));
        override.put("danger", null);
        asset.setFieldOverrides(Map.of("Discharge-Pressure", override));

        List<FieldDefinition> live = service.liveForAsset(asset);
        assertThat(live).hasSize(1);
        assertThat(live.get(0).getValidation()).containsEntry("warning", Map.of("max", 27.7));
        assertThat(live.get(0).getValidation()).doesNotContainKey("danger");
    }

    @Test
    void aSheetWithNoFreezeOffersNoBand() {
        LogSheet sheet = new LogSheet();
        assertThat(service.frozenForAsset(sheet, 7L, 5L)).isEmpty();
    }

    @Test
    void anAssetRangeOverrideWinsOverTheClassBandFrozenOnTheSheet() {
        FieldDefinition temp = field("temp", false);
        temp.setValidation(Map.of("danger", Map.of("max", 80)));
        var delta = AssetFieldResolver.snapshotEntry(
                List.of(temp), FieldSource.RANGES_ONLY, Map.of("temp", Map.of("danger", Map.of("max", 40))), 7L);

        LogSheet sheet = new LogSheet();
        sheet.setFieldDefinitionsSnapshot(List.of(FieldDefinitionSnapshot.from(temp)));
        sheet.setFieldOverridesSnapshot(Map.of("5", delta));

        List<FieldDefinition> frozen = service.frozenForAsset(sheet, 7L, 5L);
        assertThat(frozen).hasSize(1);
        assertThat(frozen.get(0).getValidation()).containsEntry("danger", Map.of("max", 40));
    }

    private static FieldDefinition field(String key, boolean deleted) {
        FieldDefinition fd = new FieldDefinition();
        fd.setClassId(7L);
        fd.setKey(key);
        fd.setLabel(key);
        fd.setDataType("number");
        fd.setDeleted(deleted);
        fd.setValidation(Map.of());
        return fd;
    }
}
