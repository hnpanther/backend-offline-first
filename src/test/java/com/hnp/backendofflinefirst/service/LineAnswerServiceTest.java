package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService.ClassParameter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LineAnswerServiceTest {

    @Mock
    private LookupAnswerService lookupAnswerService;
    @Mock
    private AssetAnswerService assetAnswerService;
    @Mock
    private AssetFieldQueryService assetFieldQueryService;
    @Mock
    private AssetAccessService assetAccessService;
    @Mock
    private ParameterSampleHistory parameterSampleHistory;

    private LineAnswerService service;

    @BeforeEach
    void setUp() {
        service = new LineAnswerService(lookupAnswerService, assetAnswerService,
                assetFieldQueryService, assetAccessService, parameterSampleHistory);
        lenient().when(lookupAnswerService.stamp(any(), any(), any())).thenAnswer(invocation -> {
            Map<String, Object> incoming = invocation.getArgument(0);
            if (!incoming.containsKey("person")) {
                return incoming;
            }
            return Map.of("person", Map.of("code", "A1", "label", "Ali", "state", "ACTIVE"));
        });
        lenient().when(assetAnswerService.stamp(any(), any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void anOnlineLookupColumnIsStampedInsideTheRow() {
        FieldDefinition group = group(LineGroups.definition("FREE", null, 0, 5, List.of(
                Map.of("key", "person", "label", "شخص", "dataType", "lookup",
                        "validation", Map.of("lookupList", "STAFF", "capture", "ONLINE")))));

        Map<String, Object> stamped = service.stamp(Map.of("obs", List.of(
                Map.of("rowId", "r1", "person", "A1"))), null, List.of(group));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) stamped.get("obs");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("person")).isEqualTo(Map.of("code", "A1", "label", "Ali", "state", "ACTIVE"));
    }

    @Test
    void anUnknownOrRepeatedParameterIsRefusedAndARetiredOneKeepsItsLabel() {
        FieldDefinition pump = asset("pump");
        FieldDefinition group = group(LineGroups.definition("ASSET_PARAMETERS", "pump", 0, 5, List.of(
                Map.of("key", "reading", "label", "مقدار", "dataType", "number", "followsParameter", true))));
        AssetEntry equipment = new AssetEntry();
        equipment.setId(7L);
        equipment.setClassId(3L);
        when(assetAccessService.visibleUnitIds()).thenReturn(null);
        when(assetFieldQueryService.resolve(eq("asset"), any(), eq(null), any())).thenReturn(equipment);
        when(assetFieldQueryService.parametersOf(equipment)).thenReturn(List.of(
                new ClassParameter("pressure", "فشار", "number", "bar", Map.of())));

        assertThatThrownBy(() -> service.stamp(Map.of(
                "pump", Map.of("assetId", 7),
                "faults", List.of(Map.of("rowId", "r1", "parameterKey", "missing"))),
                null, List.of(pump, group)))
                .hasMessageContaining("not on this equipment");

        assertThatThrownBy(() -> service.stamp(Map.of(
                "pump", Map.of("assetId", 7),
                "faults", List.of(
                        Map.of("rowId", "r1", "parameterKey", "pressure"),
                        Map.of("rowId", "r2", "parameterKey", "pressure"))),
                null, List.of(pump, group)))
                .hasMessageContaining("repeated");

        Map<String, Object> previous = Map.of("faults", List.of(Map.of(
                "rowId", "r1", "parameterKey", "gone", "parameterLabel", "نام قدیمی",
                "parameterDataType", "number", "reading", 12,
                "parameterSeverity", "WARNING", "parameterBand", "هشدار ≤ 10")));
        Map<String, Object> kept = service.stamp(Map.of(
                "pump", Map.of("assetId", 7),
                "faults", List.of(Map.of("rowId", "r1", "parameterKey", "gone", "reading", 12))),
                previous, List.of(pump, group));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) kept.get("faults");
        assertThat(rows.get(0)).containsEntry("parameterLabel", "نام قدیمی");
        assertThat(rows.get(0)).containsEntry("reading", 12);
        assertThat(rows.get(0)).containsEntry("parameterSeverity", "WARNING");
        assertThat(rows.get(0)).containsEntry("parameterBand", "هشدار ≤ 10");

        assertThatThrownBy(() -> service.stamp(Map.of(
                "pump", Map.of("assetId", 7),
                "faults", List.of(Map.of("rowId", "r1", "parameterKey", "gone", "reading", 99))),
                previous, List.of(pump, group)))
                .hasMessageContaining("no longer on this equipment");
    }

    @Test
    void aRetiredImplicitReadingKeepsTheValueTheClassNoLongerOffers() {
        FieldDefinition pump = asset("pump");
        FieldDefinition group = group(LineGroups.definition(
                "ASSET_PARAMETERS", "pump", 0, 5, List.<Map<String, Object>>of()));
        AssetEntry equipment = new AssetEntry();
        equipment.setId(7L);
        equipment.setClassId(3L);
        when(assetAccessService.visibleUnitIds()).thenReturn(null);
        when(assetFieldQueryService.resolve(eq("asset"), any(), eq(null), any())).thenReturn(equipment);
        when(assetFieldQueryService.parametersOf(equipment)).thenReturn(List.of());

        Map<String, Object> previous = Map.of("faults", List.of(Map.of(
                "rowId", "r1", "parameterKey", "gone", "parameterLabel", "نام قدیمی",
                "parameterDataType", "number", "parameterValue", 12,
                "parameterSeverity", "WARNING", "parameterBand", "هشدار ≤ 10")));
        Map<String, Object> kept = service.stamp(Map.of(
                "pump", Map.of("assetId", 7),
                "faults", List.of(Map.of("rowId", "r1", "parameterKey", "gone", "parameterValue", 12))),
                previous, List.of(pump, group));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) kept.get("faults");
        assertThat(rows.get(0)).containsEntry("parameterValue", 12);
        assertThat(rows.get(0)).containsEntry("parameterSeverity", "WARNING");
        assertThat(rows.get(0)).containsEntry("parameterBand", "هشدار ≤ 10");
    }

    @Test
    void anUnchangedReadingKeepsTheBandItWasJudgedWith() {
        FieldDefinition pump = asset("pump");
        FieldDefinition group = group(LineGroups.definition(
                "ASSET_PARAMETERS", "pump", 0, 5, List.<Map<String, Object>>of()));
        AssetEntry equipment = new AssetEntry();
        equipment.setId(7L);
        equipment.setClassId(3L);
        when(assetAccessService.visibleUnitIds()).thenReturn(null);
        when(assetFieldQueryService.resolve(eq("asset"), any(), eq(null), any())).thenReturn(equipment);
        when(assetFieldQueryService.parametersOf(equipment)).thenReturn(List.of(new ClassParameter(
                "pressure", "فشار", "number", "bar",
                Map.of("danger", Map.of("max", 100)))));

        Map<String, Object> previous = Map.of("faults", List.of(Map.of(
                "rowId", "r1", "parameterKey", "pressure", "parameterValue", 55,
                "parameterSeverity", "DANGER", "parameterBand", "خطر ≤ 40")));
        Map<String, Object> stamped = service.stamp(Map.of(
                "pump", Map.of("assetId", 7),
                "faults", List.of(Map.of("rowId", "r1", "parameterKey", "pressure", "parameterValue", 55))),
                previous, List.of(pump, group));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) stamped.get("faults");
        assertThat(rows.get(0)).containsEntry("parameterSeverity", "DANGER");
        assertThat(rows.get(0)).containsEntry("parameterBand", "خطر ≤ 40");
    }

    @Test
    void aStateGateUsesTheOtherParameterOnTheSameGroup() {
        FieldDefinition pump = asset("pump");
        FieldDefinition group = group(LineGroups.definition(
                "ASSET_PARAMETERS", "pump", 0, 5, List.<Map<String, Object>>of()));
        AssetEntry equipment = new AssetEntry();
        equipment.setId(7L);
        equipment.setClassId(3L);
        when(assetAccessService.visibleUnitIds()).thenReturn(null);
        when(assetFieldQueryService.resolve(eq("asset"), any(), eq(null), any())).thenReturn(equipment);
        Map<String, Object> gated = Map.of(
                "conditions", List.of(Map.of(
                        "when", Map.of("field", "state", "op", "in", "values", List.of("روشن")),
                        "danger", Map.of("max", 10))));
        when(assetFieldQueryService.parametersOf(equipment)).thenReturn(List.of(
                new ClassParameter("state", "وضعیت", "select", null, Map.of("options", List.of("روشن", "خاموش"))),
                new ClassParameter("current", "جریان", "number", "A", gated)));

        Map<String, Object> on = service.stamp(Map.of(
                "pump", Map.of("assetId", 7),
                "faults", List.of(
                        Map.of("rowId", "s", "parameterKey", "state", "parameterValue", "روشن"),
                        Map.of("rowId", "c", "parameterKey", "current", "parameterValue", 15))),
                null, List.of(pump, group));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> running = (List<Map<String, Object>>) on.get("faults");
        assertThat(running.get(1)).containsEntry("parameterSeverity", "DANGER");

        Map<String, Object> off = service.stamp(Map.of(
                "pump", Map.of("assetId", 7),
                "faults", List.of(
                        Map.of("rowId", "s", "parameterKey", "state", "parameterValue", "خاموش"),
                        Map.of("rowId", "c", "parameterKey", "current", "parameterValue", 15))),
                null, List.of(pump, group));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stopped = (List<Map<String, Object>>) off.get("faults");
        assertThat(stopped.get(1)).doesNotContainKey("parameterSeverity");
    }

    @Test
    void theParameterItselfIsTheReadingAndAnOutOfRangeValueIsKeptWithItsSeverity() {
        FieldDefinition pump = asset("pump");
        FieldDefinition group = group(LineGroups.definition(
                "ASSET_PARAMETERS", "pump", 0, 5, List.<Map<String, Object>>of()));
        AssetEntry equipment = new AssetEntry();
        equipment.setId(7L);
        equipment.setClassId(3L);
        when(assetAccessService.visibleUnitIds()).thenReturn(null);
        when(assetFieldQueryService.resolve(eq("asset"), any(), eq(null), any())).thenReturn(equipment);
        when(assetFieldQueryService.parametersOf(equipment)).thenReturn(List.of(new ClassParameter(
                "pressure", "فشار", "number", "bar",
                Map.of("warning", Map.of("max", 20), "danger", Map.of("max", 40)))));

        Map<String, Object> stamped = service.stamp(Map.of(
                "pump", Map.of("assetId", 7),
                "faults", List.of(Map.of("rowId", "r1", "parameterKey", "pressure", "parameterValue", 55))),
                null, List.of(pump, group));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) stamped.get("faults");
        assertThat(rows.get(0)).containsEntry("parameterValue", 55);
        assertThat(rows.get(0)).containsEntry("parameterSeverity", "DANGER");
        assertThat(rows.get(0)).containsEntry("parameterUnit", "bar");
        assertThat(String.valueOf(rows.get(0).get("parameterBand"))).contains("خطر");
    }

    @Test
    void aParameterValueOutsideItsEntryLimitIsRefused() {
        FieldDefinition pump = asset("pump");
        FieldDefinition group = group(LineGroups.definition(
                "ASSET_PARAMETERS", "pump", 0, 5, List.<Map<String, Object>>of()));
        AssetEntry equipment = new AssetEntry();
        equipment.setId(7L);
        equipment.setClassId(3L);
        when(assetAccessService.visibleUnitIds()).thenReturn(null);
        when(assetFieldQueryService.resolve(eq("asset"), any(), eq(null), any())).thenReturn(equipment);
        when(assetFieldQueryService.parametersOf(equipment)).thenReturn(List.of(new ClassParameter(
                "pressure", "فشار", "number", "bar",
                Map.of("entryRange", Map.of("max", 100)))));

        assertThatThrownBy(() -> service.stamp(Map.of(
                "pump", Map.of("assetId", 7),
                "faults", List.of(Map.of("rowId", "r1", "parameterKey", "pressure", "parameterValue", 150))),
                null, List.of(pump, group)))
                .hasMessageContaining("at most 100");
    }

    @Test
    void aParameterRowWithoutAResolvedAssetIsRefused() {
        FieldDefinition pump = asset("pump");
        FieldDefinition group = group(LineGroups.definition("ASSET_PARAMETERS", "pump", 0, 5, List.of(
                Map.of("key", "note", "label", "شرح", "dataType", "text"))));

        assertThatThrownBy(() -> service.stamp(Map.of(
                "faults", List.of(Map.of("rowId", "r1", "parameterKey", "pressure", "note", "hot"))),
                null, List.of(pump, group)))
                .hasMessageContaining("resolved asset");
    }

    @Test
    void aJumpPastThePreviousReadingIsDanger() {
        FieldDefinition pump = asset("pump");
        FieldDefinition group = group(LineGroups.definition(
                "ASSET_PARAMETERS", "pump", 0, 5, List.<Map<String, Object>>of()));
        AssetEntry equipment = new AssetEntry();
        equipment.setId(7L);
        equipment.setClassId(3L);
        when(assetAccessService.visibleUnitIds()).thenReturn(null);
        when(assetFieldQueryService.resolve(eq("asset"), any(), eq(null), any())).thenReturn(equipment);
        when(assetFieldQueryService.parametersOf(equipment)).thenReturn(List.of(new ClassParameter(
                "pressure", "فشار", "number", "bar",
                Map.of("rateOfChange", Map.of("maxDelta", 5)))));
        when(parameterSampleHistory.previousNumbers(7L, java.util.Set.of("pressure"), 1234L, null, 88L))
                .thenReturn(Map.of("pressure", 10.0));

        Map<String, Object> stamped = service.stamp(Map.of(
                "pump", Map.of("assetId", 7),
                "faults", List.of(Map.of("rowId", "r1", "parameterKey", "pressure", "parameterValue", 20))),
                null, List.of(pump, group), 1234L, 88L);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) stamped.get("faults");
        assertThat(rows.get(0)).containsEntry("parameterSeverity", "DANGER");
        assertThat(rows.get(0)).containsEntry("parameterBreachCause", "RATE");
        assertThat(rows.get(0).get("parameterBand").toString()).contains("تغییر نسبت به قرائت قبلی");
    }

    private static FieldDefinition group(Map<String, Object> validation) {
        FieldDefinition field = new FieldDefinition();
        field.setKey("obs".equals(validation.get("lineKind")) ? "obs" : "faults");
        field.setKey(LineGroups.isAssetParameters(validation) ? "faults" : "obs");
        field.setDataType(LineGroups.TYPE);
        field.setValidation(validation);
        return field;
    }

    private static FieldDefinition asset(String key) {
        FieldDefinition field = new FieldDefinition();
        field.setKey(key);
        field.setDataType("asset");
        field.setValidation(Map.of("capture", "ONLINE", "assetCoverage", "HIERARCHY"));
        return field;
    }
}
