package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.util.DateUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AssetParameterReportServiceTest {

    @Mock LogSheetEntryRepository logSheetEntryRepository;
    @Mock LogSheetRepository logSheetRepository;
    @Mock AssetEntryRepository assetEntryRepository;
    @Mock AssetAccessService assetAccessService;
    @Mock FieldDefinitionRepository fieldDefinitionRepository;
    @Mock DateUtils dateUtils;
    @Mock LogSheetFieldDefinitionsService fieldDefinitionsService;

    @InjectMocks AssetParameterReportService service;

    @Test
    void buildChartSeries_extractsNumericPoints() {
        AssetEntry asset = new AssetEntry();
        asset.setId(5L);
        asset.setClassId(2L);
        when(assetAccessService.findReportable(5L)).thenReturn(Optional.of(asset));

        FieldDefinition temp = new FieldDefinition();
        temp.setKey("temp");
        temp.setLabel("دما");
        temp.setDataType("number");
        temp.setUnit("°C");
        when(fieldDefinitionsService.resolveForReporting(asset)).thenReturn(List.of(temp));

        Map<String, Object> formData = new LinkedHashMap<>();
        formData.put("temp", 42.5);
        Object[] row = {1L, 10L, 1_700_000_000_000L, "Round A", "Ali", formData};
        when(logSheetEntryRepository.findSubmittedReadingRowsByAssetIdAsc(
                eq(5L), eq(LogSheetStatus.COMPLETED_STATUSES), isNull(), isNull()))
                .thenReturn(List.<Object[]>of(row));

        var series = service.buildChartSeries(5L, "temp", null, null);
        assertThat(series).isPresent();
        assertThat(series.get().points()).hasSize(1);
        assertThat(series.get().points().get(0).value()).isEqualTo(42.5);
        assertThat(series.get().fieldLabel()).isEqualTo("دما");
    }

    @Test
    void buildValueHistoryPage_flattensFormDataRows() {
        AssetEntry asset = new AssetEntry();
        asset.setId(5L);
        asset.setClassId(2L);
        when(assetAccessService.findReportable(5L)).thenReturn(Optional.of(asset));

        FieldDefinition temp = new FieldDefinition();
        temp.setKey("temp");
        temp.setLabel("دما");
        temp.setDataType("number");
        when(fieldDefinitionsService.resolveForReporting(asset)).thenReturn(List.of(temp));
        when(dateUtils.format(any())).thenReturn("۱۴۰۴/۰۱/۰۱ ۱۰:۰۰");

        Map<String, Object> formData = Map.of("temp", 40);
        Object[] row = {1L, 10L, 100L, "Round A", "Ali", formData};
        when(logSheetEntryRepository.findSubmittedReadingRowsByAssetId(
                eq(5L), eq(LogSheetStatus.COMPLETED_STATUSES), isNull(), isNull(), any()))
                .thenReturn(new PageImpl<>(List.<Object[]>of(row), PageRequest.of(0, 25), 1));

        var page = service.buildValueHistoryPage(5L, null, null, null, PageRequest.of(0, 25));
        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).fieldLabel()).isEqualTo("دما");
        assertThat(page.getContent().get(0).displayValue()).isEqualTo("40");
        assertThat(page.getContent().get(0).severity()).isEqualTo(FieldValidationSeverity.OK);
    }

    /**
     * Selecting a parameter pages the rounds that stored it. The unfiltered round count must
     * not become the page total, or a parameter nobody answered still has a page per round.
     */
    @Test
    void aSelectedParameterPagesOnlyRoundsThatStoredIt() {
        when(assetAccessService.findReportable(5L)).thenReturn(Optional.empty());
        when(logSheetEntryRepository.findSubmittedReadingsForField(
                eq(5L), eq(LogSheetStatus.COMPLETED_STATUSES), isNull(), isNull(), eq("pressure"), any()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 25), 0));

        var page = service.buildValueHistoryPage(5L, "pressure", null, null, PageRequest.of(0, 25));

        assertThat(page.getTotalElements()).isZero();
        assertThat(page.getContent()).isEmpty();
        verify(logSheetEntryRepository, never()).findSubmittedReadingRowsByAssetId(any(), any(), any(), any(), any());
    }

    @Test
    void valueHistoryForExportRefusesAnAssetOutsideReportingScope() {
        when(assetAccessService.findReportable(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.valueHistoryForExport(9L, "temp", null, null, 100))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(logSheetEntryRepository);
    }

    @Test
    void buildChartSeries_rejectsNonNumericField() {
        AssetEntry asset = new AssetEntry();
        asset.setId(5L);
        asset.setClassId(2L);
        when(assetAccessService.findReportable(5L)).thenReturn(Optional.of(asset));

        FieldDefinition note = new FieldDefinition();
        note.setKey("note");
        note.setLabel("یادداشت");
        note.setDataType("text");
        when(fieldDefinitionsService.resolveForReporting(asset)).thenReturn(List.of(note));

        assertThat(service.buildChartSeries(5L, "note", null, null)).isEmpty();
    }

    /**
     * A parameter that has been switched off still owns its readings.
     *
     * <p>Without its definition the history prints the bare key, no unit and {@code OK} for a
     * value that breached — which is the invisibility the whole disable feature exists to
     * remove, reappearing in the one place built to show history. The service is handed
     * disabled definitions deliberately (resolveForReporting), and must not filter them out
     * again on the way through.
     */
    @Test
    void aSwitchedOffParameterStillNamesAndJudgesItsReadings() {
        AssetEntry asset = new AssetEntry();
        asset.setId(5L);
        asset.setClassId(2L);
        when(assetAccessService.findReportable(5L)).thenReturn(Optional.of(asset));

        FieldDefinition retired = new FieldDefinition();
        retired.setKey("temp");
        retired.setLabel("دما");
        retired.setDataType("number");
        retired.setUnit("°C");
        retired.setDeleted(true);
        Map<String, Object> validation = new LinkedHashMap<>();
        validation.put(FieldValidationSupport.KEY_DANGER, Map.of("max", 50));
        retired.setValidation(validation);
        when(fieldDefinitionsService.resolveForReporting(asset)).thenReturn(List.of(retired));
        when(dateUtils.format(any())).thenReturn("۱۴۰۴/۰۱/۰۱");

        Object[] row = {1L, 10L, 100L, "Round A", "Ali", Map.of("temp", 80)};
        when(logSheetEntryRepository.findSubmittedReadingRowsByAssetId(
                eq(5L), eq(LogSheetStatus.COMPLETED_STATUSES), isNull(), isNull(), any()))
                .thenReturn(new PageImpl<>(List.<Object[]>of(row), PageRequest.of(0, 25), 1));

        var only = service.buildValueHistoryPage(5L, null, null, null, PageRequest.of(0, 25))
                .getContent().get(0);

        assertThat(only.fieldLabel()).isEqualTo("دما");
        assertThat(only.unit()).isEqualTo("°C");
        assertThat(only.severity()).isEqualTo(FieldValidationSeverity.DANGER);
        assertThat(only.disabled())
                .as("the page needs to say WHY the series stops, or it reads as missing data")
                .isTrue();
    }

    /** And the chart still draws it — a retired parameter's history is why you open this page. */
    @Test
    void aSwitchedOffParameterStillCharts() {
        AssetEntry asset = new AssetEntry();
        asset.setId(5L);
        asset.setClassId(2L);
        when(assetAccessService.findReportable(5L)).thenReturn(Optional.of(asset));

        FieldDefinition retired = new FieldDefinition();
        retired.setKey("temp");
        retired.setLabel("دما");
        retired.setDataType("number");
        retired.setDeleted(true);
        when(fieldDefinitionsService.resolveForReporting(asset)).thenReturn(List.of(retired));

        Object[] row = {1L, 10L, 1_700_000_000_000L, "Round A", "Ali", Map.of("temp", 42.5)};
        when(logSheetEntryRepository.findSubmittedReadingRowsByAssetIdAsc(
                eq(5L), eq(LogSheetStatus.COMPLETED_STATUSES), isNull(), isNull()))
                .thenReturn(List.<Object[]>of(row));

        assertThat(service.buildChartSeries(5L, "temp", null, null)).isPresent();
    }

    /**
     * Two rounds, two freezes. The line must step at the later reading, and today's live band
     * (999) must not appear on either point.
     */
    @Test
    void theChartStepsWhenALaterRoundFrozeADifferentBand() {
        stubNumericAsset();
        LogSheet earlier = sheet(10L);
        LogSheet later = sheet(11L);
        when(logSheetRepository.findAllById(any())).thenReturn(List.of(earlier, later));
        when(fieldDefinitionsService.frozenForAsset(eq(earlier), eq(2L), eq(5L)))
                .thenReturn(List.of(frozenTemp(40)));
        when(fieldDefinitionsService.frozenForAsset(eq(later), eq(2L), eq(5L)))
                .thenReturn(List.of(frozenTemp(55)));
        when(logSheetEntryRepository.findSubmittedReadingRowsByAssetIdAsc(
                eq(5L), eq(LogSheetStatus.COMPLETED_STATUSES), isNull(), isNull()))
                .thenReturn(List.<Object[]>of(
                        reading(1L, 10L, 1_000L, 70, 2L),
                        reading(2L, 11L, 2_000L, 75, 2L)));

        var points = service.buildChartSeries(5L, "temp", null, null).orElseThrow().points();
        assertThat(points).hasSize(2);
        assertThat(points.get(0).dangerMax()).isEqualTo(40.0);
        assertThat(points.get(1).dangerMax()).isEqualTo(55.0);
    }

    @Test
    void aRoundThatFrozeNothingDrawsNoThreshold() {
        stubNumericAsset();
        LogSheet bare = sheet(10L);
        when(logSheetRepository.findAllById(any())).thenReturn(List.of(bare));
        when(fieldDefinitionsService.frozenForAsset(eq(bare), eq(2L), eq(5L))).thenReturn(List.of());
        when(logSheetEntryRepository.findSubmittedReadingRowsByAssetIdAsc(
                eq(5L), eq(LogSheetStatus.COMPLETED_STATUSES), isNull(), isNull()))
                .thenReturn(List.<Object[]>of(reading(1L, 10L, 1_000L, 70, 2L)));

        var point = service.buildChartSeries(5L, "temp", null, null).orElseThrow().points().get(0);
        assertThat(point.warningMin()).isNull();
        assertThat(point.warningMax()).isNull();
        assertThat(point.dangerMin()).isNull();
        assertThat(point.dangerMax()).isNull();
    }

    @Test
    void aStateGateSuppressesTheBandAndAMatchingGateUsesItsOwn() {
        stubNumericAsset();
        LogSheet gated = sheet(10L);
        when(logSheetRepository.findAllById(any())).thenReturn(List.of(gated));
        when(fieldDefinitionsService.frozenForAsset(eq(gated), eq(2L), eq(5L)))
                .thenReturn(List.of(gatedTemp()));
        when(logSheetEntryRepository.findSubmittedReadingRowsByAssetIdAsc(
                eq(5L), eq(LogSheetStatus.COMPLETED_STATUSES), isNull(), isNull()))
                .thenReturn(List.<Object[]>of(
                        reading(1L, 10L, 1_000L, Map.of("temp", 12, "run", "off"), 2L),
                        reading(2L, 10L, 2_000L, Map.of("temp", 12, "run", "on"), 2L)));

        var points = service.buildChartSeries(5L, "temp", null, null).orElseThrow().points();
        assertThat(points.get(0).dangerMax()).isNull();
        assertThat(points.get(1).dangerMax()).isEqualTo(30.0);
    }

    private void stubNumericAsset() {
        AssetEntry asset = new AssetEntry();
        asset.setId(5L);
        asset.setClassId(2L);
        when(assetAccessService.findReportable(5L)).thenReturn(Optional.of(asset));
        FieldDefinition live = new FieldDefinition();
        live.setKey("temp");
        live.setLabel("دما");
        live.setDataType("number");
        live.setValidation(Map.of("danger", Map.of("max", 999)));
        when(fieldDefinitionsService.resolveForReporting(asset)).thenReturn(List.of(live));
    }

    private static LogSheet sheet(long id) {
        LogSheet sheet = new LogSheet();
        sheet.setId(id);
        return sheet;
    }

    private static FieldDefinition frozenTemp(int dangerMax) {
        FieldDefinition field = new FieldDefinition();
        field.setKey("temp");
        field.setDataType("number");
        field.setValidation(Map.of("danger", Map.of("max", dangerMax)));
        return field;
    }

    private static FieldDefinition gatedTemp() {
        FieldDefinition field = frozenTemp(100);
        field.setValidation(Map.of(
                "danger", Map.of("max", 100),
                "conditions", List.of(Map.of(
                        "when", Map.of("field", "run", "op", "in", "values", List.of("on")),
                        "danger", Map.of("max", 30)))));
        return field;
    }

    private static Object[] reading(long entryId, long sheetId, long at, double value, long classId) {
        return reading(entryId, sheetId, at, Map.of("temp", value), classId);
    }

    private static Object[] reading(long entryId, long sheetId, long at, Map<String, Object> form, long classId) {
        return new Object[] {entryId, sheetId, at, "Round", "Ali", form, classId};
    }
}
