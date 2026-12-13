package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.ReadingBreachCause;
import com.hnp.backendofflinefirst.domain.ReadingSource;
import com.hnp.backendofflinefirst.dto.AssetParameterChartPoint;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormParameterReading;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormParameterReadingRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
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
    @Mock FormParameterReadingRepository formReadingRepository;
    @Mock FormSubmissionRepository formSubmissionRepository;
    @Mock FormDefinitionRepository formDefinitionRepository;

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

        var series = service.buildChartSeries(5L, "temp", null, null, ReadingSource.ROUND);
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

        var page = service.buildValueHistoryPage(5L, null, null, null, ReadingSource.ROUND, PageRequest.of(0, 25));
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

        var page = service.buildValueHistoryPage(5L, "pressure", null, null, ReadingSource.ROUND, PageRequest.of(0, 25));

        assertThat(page.getTotalElements()).isZero();
        assertThat(page.getContent()).isEmpty();
        verify(logSheetEntryRepository, never()).findSubmittedReadingRowsByAssetId(any(), any(), any(), any(), any());
    }

    @Test
    void valueHistoryForExportRefusesAnAssetOutsideReportingScope() {
        when(assetAccessService.findReportable(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.valueHistoryForExport(9L, "temp", null, null, ReadingSource.ROUND, 100))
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

        assertThat(service.buildChartSeries(5L, "note", null, null, ReadingSource.ROUND)).isEmpty();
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

        var only = service.buildValueHistoryPage(5L, null, null, null, ReadingSource.ROUND, PageRequest.of(0, 25))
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

        assertThat(service.buildChartSeries(5L, "temp", null, null, ReadingSource.ROUND)).isPresent();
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

        var points = service.buildChartSeries(5L, "temp", null, null, ReadingSource.ROUND).orElseThrow().points();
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

        var point = service.buildChartSeries(5L, "temp", null, null, ReadingSource.ROUND).orElseThrow().points().get(0);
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

        var points = service.buildChartSeries(5L, "temp", null, null, ReadingSource.ROUND).orElseThrow().points();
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

    // ------------------------------------------------------------------ the source (2026-12-13)

    /** An asset no filing ever touched is read by the round path, so «همه منابع» costs nothing. */
    @Test
    void bothSourcesOnAnAssetNoFormTouchedReadTheRoundPathUnchanged() {
        when(formReadingRepository.existsByAssetIdAndActiveTrue(5L)).thenReturn(false);
        when(assetAccessService.findReportable(5L)).thenReturn(Optional.empty());
        when(logSheetEntryRepository.findSubmittedReadingRowsByAssetId(
                eq(5L), eq(LogSheetStatus.COMPLETED_STATUSES), isNull(), isNull(), any()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 25), 0));

        service.buildValueHistoryPage(5L, null, null, null, ReadingSource.ALL, PageRequest.of(0, 25));

        verify(formReadingRepository, never()).findHistoryOccasions(any(), anyBoolean(), anyBoolean(), any(), any(), any(), anyInt(), anyLong());
    }

    @Test
    void onlyFormsOnAnAssetNoFormTouchedReadsNothingElse() {
        when(formReadingRepository.existsByAssetIdAndActiveTrue(5L)).thenReturn(false);

        var page = service.buildValueHistoryPage(5L, null, null, null, ReadingSource.FORM, PageRequest.of(0, 25));

        assertThat(page.getContent()).isEmpty();
        verifyNoInteractions(logSheetEntryRepository);
        assertThat(service.countSubmittedReadings(5L, null, null, ReadingSource.FORM)).isZero();
    }

    /**
     * Both sources: the occasions come in the union's order, a round row as before and a filing's
     * row with its frozen label, stored severity, form title, reporter and filing id.
     */
    @Test
    void bothSourcesInterleaveRoundsAndFilingsNewestFirst() {
        AssetEntry asset = new AssetEntry();
        asset.setId(5L);
        when(assetAccessService.findReportable(5L)).thenReturn(Optional.of(asset));
        FieldDefinition temp = new FieldDefinition();
        temp.setKey("temp");
        temp.setLabel("دما");
        temp.setDataType("number");
        when(fieldDefinitionsService.resolveForReporting(asset)).thenReturn(List.of(temp));
        when(dateUtils.format(any())).thenReturn("زمان");
        when(formReadingRepository.existsByAssetIdAndActiveTrue(5L)).thenReturn(true);
        when(formReadingRepository.findHistoryOccasions(eq(5L), eq(true), eq(true), isNull(), isNull(), isNull(), eq(25), eq(0L)))
                .thenReturn(List.of(new Object[] {"F", 70L, 300L}, new Object[] {"R", 1L, 200L}));
        when(logSheetEntryRepository.findReadingRowsByEntryIds(List.of(1L)))
                .thenReturn(List.<Object[]>of(reading(1L, 10L, 200L, 40.0, 2L)));
        FormParameterReading sample = new FormParameterReading();
        sample.setFormSubmissionId(70L);
        sample.setAssetId(5L);
        sample.setFieldKey("TEMP");
        sample.setFieldLabel("دمای بدنه");
        sample.setFieldUnit("°C");
        sample.setValueText("88");
        sample.setNumericValue(88.0);
        sample.setSeverity("DANGER");
        sample.setReadAt(300L);
        when(formReadingRepository.findActiveForAssetAndSubmissions(5L, List.of(70L))).thenReturn(List.of(sample));
        FormSubmission filing = new FormSubmission();
        filing.setId(70L);
        filing.setFormDefinitionId(4L);
        filing.setReportedByName("رضا");
        when(formSubmissionRepository.findAllById(List.of(70L))).thenReturn(List.of(filing));
        FormDefinition form = new FormDefinition();
        form.setId(4L);
        form.setTitle("بازدید ارتعاش");
        when(formDefinitionRepository.findAllById(List.of(4L))).thenReturn(List.of(form));

        var page = service.buildValueHistoryPage(5L, null, null, null, ReadingSource.ALL, PageRequest.of(0, 25));

        assertThat(page.getTotalElements()).isEqualTo(2);
        var first = page.getContent().get(0);
        assertThat(first.fromForm()).isTrue();
        assertThat(first.formSubmissionId()).isEqualTo(70L);
        assertThat(first.logSheetId()).isNull();
        assertThat(first.fieldKey()).isEqualTo("temp");
        assertThat(first.fieldLabel()).isEqualTo("دمای بدنه");
        assertThat(first.displayValue()).isEqualTo("88");
        assertThat(first.severity()).isEqualTo(FieldValidationSeverity.DANGER);
        assertThat(first.templateName()).isEqualTo("بازدید ارتعاش");
        assertThat(first.operatorName()).isEqualTo("رضا");
        var second = page.getContent().get(1);
        assertThat(second.fromForm()).isFalse();
        assertThat(second.logSheetId()).isEqualTo(10L);
        verify(formReadingRepository, never()).countHistoryOccasions(any(), anyBoolean(), anyBoolean(), any(), any(), any());
    }

    /** A filing's point continues the band of the round before it; before any round it has none. */
    @Test
    void aFormPointContinuesTheBandOfTheRoundBeforeIt() {
        FormParameterReading early = new FormParameterReading();
        early.setReadAt(50L);
        early.setNumericValue(3.0);
        early.setFormSubmissionId(8L);
        FormParameterReading later = new FormParameterReading();
        later.setReadAt(150L);
        later.setNumericValue(7.0);
        later.setFormSubmissionId(9L);
        var round = new AssetParameterChartPoint(100L, 5.0, 10L, null, 20.0, null, 40.0);

        List<AssetParameterChartPoint> merged = AssetParameterReportService.mergeFormPoints(
                List.of(round), List.of(early, later));

        assertThat(merged).extracting(AssetParameterChartPoint::timestamp).containsExactly(50L, 100L, 150L);
        assertThat(merged.get(0).dangerMax()).isNull();
        assertThat(merged.get(0).formSubmissionId()).isEqualTo(8L);
        assertThat(merged.get(2).dangerMax()).isEqualTo(40.0);
        assertThat(merged.get(2).logSheetId()).isNull();
    }

    /**
     * A rate jump is read from the cause stored when the reading was accepted — the round's
     * {@code breach_causes} and the sample's {@code breach_cause} — never recomputed from the
     * points the chart shows. A band-only breach is not a jump.
     */
    @Test
    void aPointCarriesTheStoredRateJudgement() {
        AssetEntry asset = new AssetEntry();
        asset.setId(5L);
        asset.setClassId(2L);
        when(assetAccessService.findReportable(5L)).thenReturn(Optional.of(asset));
        FieldDefinition temp = new FieldDefinition();
        temp.setKey("temp");
        temp.setDataType("number");
        when(fieldDefinitionsService.resolveForReporting(asset)).thenReturn(List.of(temp));
        Object[] calm = {1L, 10L, 100L, "R", "A", Map.of("temp", 40.0), null, Map.of("temp", "BAND_DANGER")};
        Object[] jump = {2L, 11L, 300L, "R", "A", Map.of("temp", 90.0), null, Map.of("TEMP", "BAND_DANGER_AND_RATE")};
        when(logSheetEntryRepository.findSubmittedReadingRowsByAssetIdAsc(
                eq(5L), eq(LogSheetStatus.COMPLETED_STATUSES), isNull(), isNull()))
                .thenReturn(List.<Object[]>of(calm, jump));
        FormParameterReading formJump = new FormParameterReading();
        formJump.setReadAt(200L);
        formJump.setNumericValue(10.0);
        formJump.setFormSubmissionId(7L);
        formJump.setBreachCause("RATE");
        when(formReadingRepository.existsByAssetIdAndActiveTrue(5L)).thenReturn(true);
        when(formReadingRepository.findNumericSeries(eq(5L), eq("temp"), isNull(), isNull()))
                .thenReturn(List.of(formJump));

        var points = service.buildChartSeries(5L, "temp", null, null, ReadingSource.ALL).orElseThrow().points();

        assertThat(points).extracting(AssetParameterChartPoint::timestamp).containsExactly(100L, 200L, 300L);
        assertThat(points).extracting(AssetParameterChartPoint::rateBreach).containsExactly(false, true, true);
    }

    @Test
    void onlyARateCauseIsAJump() {
        assertThat(ReadingBreachCause.includesRate("RATE")).isTrue();
        assertThat(ReadingBreachCause.includesRate("BAND_WARNING_AND_RATE")).isTrue();
        assertThat(ReadingBreachCause.includesRate("BAND_DANGER_AND_RATE")).isTrue();
        assertThat(ReadingBreachCause.includesRate("BAND_DANGER")).isFalse();
        assertThat(ReadingBreachCause.includesRate("nonsense")).isFalse();
        assertThat(ReadingBreachCause.includesRate(null)).isFalse();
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
