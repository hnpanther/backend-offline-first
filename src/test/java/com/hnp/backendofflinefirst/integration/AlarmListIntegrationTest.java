package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.AlarmListFilter;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.UnitOperator;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UnitOperatorRepository;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.alarm.AlarmService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The alarm queue's text search (the asset's code, its name, the parameter) and its Excel file,
 * which must hold exactly the rows the page shows — in the reader's scope, never wider.
 */
@Transactional
@WithAppUser(authorities = {"GET:/alarms"})
class AlarmListIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long VIEWER_ID = 1L;

    @Autowired AlarmService alarmService;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired UnitOperatorRepository unitOperatorRepository;
    @Autowired AssetEntryRepository assetEntryRepository;

    String suffix;
    OperationalUnit mine;
    OperationalUnit theirs;
    AssetEntry pump;
    AssetEntry fan;
    AssetEntry foreign;
    Long ruleId;

    @BeforeEach
    void seed() {
        suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        mine = unit("OU-AL-A-" + suffix);
        theirs = unit("OU-AL-B-" + suffix);
        UnitOperator link = new UnitOperator();
        link.setUnitId(mine.getId());
        link.setUserId(VIEWER_ID);
        unitOperatorRepository.saveAndFlush(link);

        Long here = location("LOC-AL-A-" + suffix, List.of(mine.getId()));
        Long there = location("LOC-AL-B-" + suffix, List.of(theirs.getId()));
        pump = asset("P-101_" + suffix, "پمپ تغذیه", here);
        fan = asset("F-202-" + suffix, "فن خنک‌کن", here);
        foreign = asset("P-101-X" + suffix, "پمپ واحد دیگر", there);
        ruleId = jdbc.queryForObject("""
                INSERT INTO alarm_rules (scope, name, trigger_severity, consecutive_readings, clear_after_readings,
                    priority, expected_action, active, created_at, updated_at)
                VALUES ('FIELDS', ?, 'WARNING', 1, 1, 'MEDIUM', 'بررسی', true, 1, 1) RETURNING id
                """, Long.class, "list-rule-" + suffix);

        alarm(pump, 1L, "amp", "جریان موتور", "DANGER", "OPEN", mine.getId());
        alarm(pump, 2L, "temp", "دمای یاتاقان", "WARNING", "CLOSED", mine.getId());
        alarm(fan, 3L, "vib", "ارتعاش", "WARNING", "ACKNOWLEDGED", mine.getId());
        alarm(foreign, 4L, "amp", "جریان موتور", "DANGER", "OPEN", theirs.getId());
    }

    @Test
    void theAssetCodeFindsItsAlarmsAndNeverAnotherUnits() {
        // «P-101» is a prefix of the foreign pump's code too; scope keeps it out.
        assertThat(keys(filter("LIVE", "p-101"))).containsExactly(pump.getAssetCode() + "/amp");
        assertThat(keys(filter("ALL", "P-101"))).containsExactlyInAnyOrder(
                pump.getAssetCode() + "/amp", pump.getAssetCode() + "/temp");
    }

    @Test
    void theNameAndTheParameterAreSearchedToo() {
        assertThat(keys(filter("LIVE", "خنک"))).containsExactly(fan.getAssetCode() + "/vib");
        assertThat(keys(filter("LIVE", "جریان"))).containsExactly(pump.getAssetCode() + "/amp");
        assertThat(keys(filter("LIVE", "VIB"))).containsExactly(fan.getAssetCode() + "/vib");
    }

    @Test
    void anUnderscoreOrPercentIsALetterNotAWildcard() {
        // As wildcards, «F_202» would match «F-202-…» and «P%1» would match «P-101…»; as letters, nothing.
        assertThat(keys(filter("ALL", "101_"))).hasSize(2);
        assertThat(keys(filter("ALL", "P%1"))).isEmpty();
        assertThat(keys(filter("ALL", "F_202"))).isEmpty();
    }

    @Test
    @WithAppUser(authorities = {"GET:/alarms", "CAP:SCOPE_PLANT_WIDE"})
    void aPlantWideReaderFindsEveryUnitsAlarm() {
        assertThat(keys(filter("LIVE", "P-101"))).containsExactlyInAnyOrder(
                pump.getAssetCode() + "/amp", foreign.getAssetCode() + "/amp");
    }

    @Test
    void thePageAndItsFileHoldTheSameRowsInTheSameOrder() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String html = mvc.perform(get("/alarms").param("q", suffix).param("state", "ALL"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("value=\"" + suffix + "\"")
                .contains("/alarms/export?").contains("q=" + suffix)
                .doesNotContain(foreign.getAssetCode());

        byte[] file = mvc.perform(get("/alarms/export").param("q", suffix).param("state", "ALL"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        List<List<String>> rows = read(file);
        assertThat(rows.getFirst()).startsWith("شناسه", "شدت", "اولویت", "کد تجهیز")
                // The source was added last, so a sheet built on the earlier positions still reads.
                .endsWith("یادداشت بستن", "منبع آخرین قرائت");
        List<String> codes = rows.stream().skip(1).map(row -> row.get(3) + "/" + row.get(6)).toList();
        assertThat(codes).containsExactly(
                pump.getAssetCode() + "/جریان موتور",      // OPEN first
                fan.getAssetCode() + "/ارتعاش",            // then ACKNOWLEDGED
                pump.getAssetCode() + "/دمای یاتاقان");     // CLOSED last
        assertThat(rows.get(1).get(14)).isEqualTo("تعیین تکلیف نشده");
        assertThat(rows.get(3).get(19)).isEqualTo("بازگشت به حالت عادی");

        // The same filter narrows the file: one severity, one asset.
        List<List<String>> danger = read(mvc.perform(get("/alarms/export").param("q", suffix)
                .param("severity", "DANGER")).andReturn().getResponse().getContentAsByteArray());
        assertThat(danger).hasSize(2);
        List<List<String>> fanOnly = read(mvc.perform(get("/alarms/export")
                .param("assetId", String.valueOf(fan.getId()))).andReturn().getResponse().getContentAsByteArray());
        assertThat(fanOnly).hasSize(2);
        assertThat(fanOnly.get(1).get(3)).isEqualTo(fan.getAssetCode());
    }

    /**
     * The first page that is not full is its own total; every other page, and one past the last
     * row, asks for the count. All must agree, or pagination offers pages that do not exist.
     */
    @Test
    void theTotalIsTheSameOnEveryPageAndPastTheLast() {
        AlarmListFilter all = filter("ALL", suffix);
        var first = alarmService.findVisible(all, PageRequest.of(0, 2));
        var second = alarmService.findVisible(all, PageRequest.of(1, 2));
        var beyond = alarmService.findVisible(all, PageRequest.of(5, 2));
        assertThat(first.getContent()).hasSize(2);
        assertThat(second.getContent()).hasSize(1);
        assertThat(beyond.getContent()).isEmpty();
        assertThat(List.of(first.getTotalElements(), second.getTotalElements(), beyond.getTotalElements()))
                .containsOnly(3L);
        assertThat(alarmService.findVisible(filter("ALL", "no-such-text-" + suffix), PageRequest.of(0, 2))
                .getTotalElements()).isZero();
    }

    @Test
    void badParametersFallBackToTheDefaultQueue() {
        AlarmListFilter filter = AlarmListFilter.fromParameters(Map.of(
                "state", "nonsense", "severity", "HUGE", "assetId", "-4", "q", "   "));
        assertThat(filter).isEqualTo(new AlarmListFilter("LIVE", null, null, null));
        assertThat(AlarmListFilter.fromParameters(Map.of("assetId", "abc", "q", "x".repeat(300))).q())
                .hasSize(AlarmListFilter.MAX_TEXT);
    }

    // ------------------------------------------------------------------ fixture

    private AlarmListFilter filter(String state, String q) {
        return new AlarmListFilter(state, null, null, q);
    }

    private List<String> keys(AlarmListFilter filter) {
        return alarmService.findVisible(filter, PageRequest.of(0, 50)).getContent().stream()
                .map(alarm -> code(alarm) + "/" + alarm.getFieldKey()).toList();
    }

    private String code(Alarm alarm) {
        return assetEntryRepository.findById(alarm.getAssetId()).orElseThrow().getAssetCode();
    }

    private static List<List<String>> read(byte[] xlsx) throws Exception {
        List<List<String>> rows = new ArrayList<>();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = workbook.getSheetAt(0);
            for (Row row : sheet) {
                List<String> cells = new ArrayList<>();
                for (int i = 0; i < row.getLastCellNum(); i++) {
                    cells.add(row.getCell(i) == null ? "" : row.getCell(i).getStringCellValue());
                }
                rows.add(cells);
            }
        }
        return rows;
    }

    private void alarm(AssetEntry asset, long fieldDefinitionId, String key, String label, String severity,
                       String state, Long unitId) {
        boolean closed = "CLOSED".equals(state);
        jdbc.update("""
                INSERT INTO alarms(alarm_rule_id, asset_id, field_definition_id, field_key, field_label,
                    asset_name, operational_unit_id, state, severity, priority, trigger_severity,
                    consecutive_readings, clear_after_readings, expected_action, occurrence_count,
                    condition_met_at, first_reading_at, last_reading_at, last_value, created_at, updated_at,
                    close_reason, closed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'MEDIUM', ?, 1, 1, 'x', 1, 5000, 5000, 5000, '9', 5000, 5000, ?, ?)
                """, ruleId, asset.getId(), fieldDefinitionId, key, label, asset.getAssetName(), unitId, state, severity,
                severity, closed ? "RETURNED_TO_NORMAL" : null, closed ? 6000L : null);
    }

    private OperationalUnit unit(String code) {
        OperationalUnit unit = new OperationalUnit();
        unit.setCode(code);
        unit.setName(code);
        unit.setCreatedAt(1L);
        unit.setUpdatedAt(1L);
        return unitRepository.save(unit);
    }

    private Long location(String code, List<Long> unitIds) {
        Location location = new Location();
        location.setCode(code);
        location.setName(code);
        location.setCreatedAt(1L);
        location.setUpdatedAt(1L);
        return hierarchyService.saveLocation(location, unitIds).getId();
    }

    private AssetEntry asset(String code, String name, Long locationId) {
        SubFunction sf = new SubFunction();
        sf.setCode("SF-" + code);
        sf.setName(code);
        sf.setTag("TAG-" + code);
        sf.setCreatedAt(1L);
        sf.setUpdatedAt(1L);
        hierarchyService.applySubFunctionParent(sf, AssetHierarchyService.SCOPE_LOCATION, locationId);
        AssetEntry asset = new AssetEntry();
        asset.setAssetCode(code);
        asset.setAssetName(name);
        asset.setSubFunctionId(hierarchyService.saveSubFunction(sf).getId());
        asset.setActive(true);
        asset.setCreatedAt(1L);
        asset.setUpdatedAt(1L);
        return assetEntryRepository.saveAndFlush(asset);
    }
}
