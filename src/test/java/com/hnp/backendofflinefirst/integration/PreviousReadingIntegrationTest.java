package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormParameterReading;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.MainFunction;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.PlantSystem;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormParameterReadingRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.ParameterSampleHistory;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.util.DateUtils;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The previous reading shown beside a parameter is the later of the last thirty finished
 * rounds and the newest active form sample, and it is not the round currently open.
 */
@Transactional
class PreviousReadingIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired ParameterSampleHistory history;
    @Autowired DateUtils dateUtils;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired OperationalUnitRepository operationalUnitRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired LogSheetRepository logSheetRepository;
    @Autowired LogSheetEntryRepository entryRepository;
    @Autowired FormDefinitionRepository formDefinitionRepository;
    @Autowired FormSubmissionRepository formSubmissionRepository;
    @Autowired FormParameterReadingRepository formParameterReadingRepository;

    @Test
    void theLaterSampleWinsAndTheOpenRoundAndTheThirtyFirstRoundDoNot() {
        long now = System.currentTimeMillis();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OperationalUnit unit = unit("OU-PREV-" + suffix, now);
        AssetClass pump = assetClass("PrevPump-" + suffix, now);
        Location location = location(unit, "LOC-PREV-" + suffix, now);
        MainFunction main = main(location, "MF-PREV-" + suffix, now);
        AssetEntry asset = asset("P-PREV-" + suffix, pump.getId(), sub(main, "SF-PREV-" + suffix, now), now);

        // Older than the thirty-round window. Its key must not appear.
        sheet(unit, asset, 500L, LogSheetStatus.SUBMITTED, Map.of("ancient", "1", "temp", 0));
        for (int day = 1; day <= 30; day++) {
            Map<String, Object> values = new LinkedHashMap<>();
            values.put("temp", day);
            if (day == 1) {
                values.put("amp", 11);
            }
            if (day == 30) {
                values.put("person", Map.of("code", "P1", "label", "علی"));
                values.put("photo", Map.of("type", "attachment", "ids", List.of("file-1")));
            }
            sheet(unit, asset, day * 1_000L, LogSheetStatus.SUBMITTED, values);
        }
        // A cancelled round is not a sample, even when it is the newest.
        sheet(unit, asset, 60_000L, LogSheetStatus.CANCELLED, Map.of("temp", 888));
        // The round on screen. Its own answer must not be described as the previous one.
        LogSheet current = sheet(unit, asset, 50_000L, LogSheetStatus.SUBMITTED, Map.of("temp", 999));

        FormSubmission filing = filing(unit, 40_000L);
        formParameterReadingRepository.saveAndFlush(sample(filing, asset, 40_000L, true, "40"));
        formParameterReadingRepository.saveAndFlush(sample(filing, asset, 70_000L, false, "77"));

        Map<String, String> shown = history.displayByAsset(List.of(asset.getId()), Long.MAX_VALUE, current.getId())
                .get(asset.getId());

        assertThat(shown.get("temp")).isEqualTo("40 · " + dateUtils.format(40_000L));
        assertThat(shown.get("amp")).isEqualTo("11 · " + dateUtils.format(1_000L));
        assertThat(shown.get("person")).isEqualTo("علی · " + dateUtils.format(30_000L));
        assertThat(shown).doesNotContainKey("ancient");
        assertThat(shown).doesNotContainKey("photo");
        assertThat(shown.get("temp")).doesNotContain("999").doesNotContain("888").doesNotContain("77");
        var keys = List.of("temp", "amp", "missing");
        assertThat(history.previousNumbers(asset.getId(), keys, 30_000L, null, filing.getId()))
                .containsEntry("temp", 29.0).containsEntry("amp", 11.0).doesNotContainKey("missing");
        current.setStatus(LogSheetStatus.VOIDED);
        logSheetRepository.saveAndFlush(current);
        assertThat(history.previousNumbers(asset.getId(), keys, Long.MAX_VALUE, null, null))
                .containsEntry("temp", 40.0);
        current.setStatus(LogSheetStatus.APPROVED);
        current.setCompletedAt(80_000L);
        logSheetRepository.saveAndFlush(current);
        assertThat(history.previousNumbers(asset.getId(), keys, Long.MAX_VALUE, null, null))
                .containsEntry("temp", 999.0);

    }

    @Test
    void matureHistoryUsesThePerAssetIndexBeforeExpandingAnswers() throws Exception {
        long now = System.currentTimeMillis();
        OperationalUnit unit = unit("PERF-UNIT", now);
        AssetClass pump = assetClass("PERF-PUMP", now);
        MainFunction main = main(location(unit, "PERF-LOC", now), "PERF-MAIN", now);
        List<Long> assets = new java.util.ArrayList<>();
        for (int i = 0; i < 47; i++) {
            assets.add(asset("PERF-" + i, pump.getId(), sub(main, "PERF-SF-" + i, now), now).getId());
        }
        String ids = assets.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        jdbc.update("""
                INSERT INTO log_sheets(status, completed_at, template_name)
                SELECT 'SUBMITTED', n, 'history-plan-fixture' FROM generate_series(1,1150) n
                """);
        jdbc.update("""
                INSERT INTO log_sheet_entries(log_sheet_id,asset_id,form_data)
                SELECT s.id,a.id,jsonb_build_object('temp',s.completed_at)
                FROM log_sheets s CROSS JOIN asset_entries a
                WHERE s.template_name='history-plan-fixture' AND a.id IN (""" + ids + ")");
        jdbc.execute("ANALYZE log_sheet_entries");
        String query = LogSheetEntryRepository.class
                .getMethod("findRecentAcceptedAnswers", Long[].class, long.class, long.class)
                .getAnnotation(org.springframework.data.jpa.repository.Query.class).value()
                .replace(":assetIds", "ARRAY[" + ids + "]").replace(":before", "2000").replace(":excludeSheetId", "-1");
        String plan = String.join("\n", jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + query, String.class));
        assertThat(plan).containsPattern("Index Scan using idx_entries_accepted_history[^\n]*rows=30 loops=47");
        System.out.println(plan);
        assertThat(history.displayByAsset(assets, 2000, null)).hasSize(47);
    }

    private LogSheet sheet(OperationalUnit unit, AssetEntry asset, long completedAt,
                           LogSheetStatus status, Map<String, Object> values) {
        LogSheet sheet = new LogSheet();
        sheet.setTemplateName("قرائت قبلی");
        sheet.setOperationalUnitId(unit.getId());
        sheet.setStatus(status);
        sheet.setOrigin(GenerationMode.MANUAL);
        sheet.setCompletedAt(completedAt);
        sheet.setCreatedAt(completedAt);
        sheet.setUpdatedAt(completedAt);
        sheet = logSheetRepository.saveAndFlush(sheet);
        LogSheetEntry entry = new LogSheetEntry();
        entry.setLogSheetId(sheet.getId());
        entry.setAssetId(asset.getId());
        entry.setAssetName(asset.getAssetName());
        entry.setClassId(asset.getClassId());
        entry.setFormData(new LinkedHashMap<>(values));
        entry.setCreatedAt(completedAt);
        entry.setUpdatedAt(completedAt);
        entryRepository.saveAndFlush(entry);
        return sheet;
    }

    private FormSubmission filing(OperationalUnit unit, long at) {
        FormDefinition definition = new FormDefinition();
        definition.setCode("prev-" + UUID.randomUUID());
        definition.setTitle("فرم قبلی");
        definition.setActive(true);
        definition.setCreatedAt(at);
        definition.setUpdatedAt(at);
        definition = formDefinitionRepository.saveAndFlush(definition);
        FormSubmission submission = new FormSubmission();
        submission.setFormDefinitionId(definition.getId());
        submission.setStatus(FormSubmissionStatus.SUBMITTED);
        submission.setReporterUnitId(unit.getId());
        submission.setSubjectUnitId(unit.getId());
        submission.setSource(ActionSource.WEB);
        submission.setCreatedAt(at);
        submission.setUpdatedAt(at);
        submission.setSubmittedAt(at);
        return formSubmissionRepository.saveAndFlush(submission);
    }

    private FormParameterReading sample(FormSubmission filing, AssetEntry asset, long at,
                                        boolean active, String value) {
        FormParameterReading sample = new FormParameterReading();
        sample.setFormSubmissionId(filing.getId());
        sample.setAssetId(asset.getId());
        sample.setAssetName(asset.getAssetName());
        sample.setFieldDefinitionId(1L);
        sample.setFieldKey("temp");
        sample.setFieldLabel("دما");
        sample.setDataType("number");
        sample.setValueText(value);
        sample.setNumericValue(Double.valueOf(value));
        sample.setSeverity("OK");
        sample.setReadAt(at);
        sample.setOperationalUnitId(filing.getReporterUnitId());
        sample.setActive(active);
        return sample;
    }

    private OperationalUnit unit(String code, long now) {
        OperationalUnit unit = new OperationalUnit();
        unit.setCode(code);
        unit.setName(code);
        unit.setCreatedAt(now);
        unit.setUpdatedAt(now);
        return operationalUnitRepository.save(unit);
    }

    private AssetClass assetClass(String name, long now) {
        AssetClass assetClass = new AssetClass();
        assetClass.setName(name);
        assetClass.setCreatedAt(now);
        assetClass.setUpdatedAt(now);
        return assetClassRepository.save(assetClass);
    }

    private Location location(OperationalUnit unit, String code, long now) {
        Location location = new Location();
        location.setCode(code);
        location.setName(code);
        location.setCreatedAt(now);
        location.setUpdatedAt(now);
        return hierarchyService.saveLocation(location, List.of(unit.getId()));
    }

    private MainFunction main(Location location, String code, long now) {
        PlantSystem system = new PlantSystem();
        system.setCode("SYS-" + code);
        system.setName(code);
        system.setLocationId(location.getId());
        system.setCreatedAt(now);
        system.setUpdatedAt(now);
        system = hierarchyService.savePlantSystem(system);
        MainFunction main = new MainFunction();
        main.setCode(code);
        main.setName(code);
        main.setCreatedAt(now);
        main.setUpdatedAt(now);
        hierarchyService.applyMainFunctionParent(main, AssetHierarchyService.SCOPE_SYSTEM, system.getId());
        return hierarchyService.saveMainFunction(main);
    }

    private Long sub(MainFunction main, String code, long now) {
        SubFunction sub = new SubFunction();
        sub.setCode(code);
        sub.setName(code);
        sub.setTag("TAG-" + code);
        sub.setCreatedAt(now);
        sub.setUpdatedAt(now);
        hierarchyService.applySubFunctionParent(sub, AssetHierarchyService.SCOPE_MAIN_FUNCTION, main.getId());
        return hierarchyService.saveSubFunction(sub).getId();
    }

    private AssetEntry asset(String code, Long classId, Long subFunctionId, long now) {
        AssetEntry asset = new AssetEntry();
        asset.setAssetCode(code);
        asset.setAssetName(code);
        asset.setClassId(classId);
        asset.setSubFunctionId(subFunctionId);
        asset.setCreatedAt(now);
        asset.setUpdatedAt(now);
        return assetEntryRepository.saveAndFlush(asset);
    }
}
