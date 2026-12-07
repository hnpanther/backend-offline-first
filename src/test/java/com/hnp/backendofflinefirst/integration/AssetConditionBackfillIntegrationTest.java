package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.AssetConditionState;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetCondition;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetConditionRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.AssetConditionService;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V59: an alarm already live when V58 was installed must give its asset a condition. The
 * migration is {@code AssetConditionService.suggest} written in SQL, so this test runs the
 * migration file over assets with no row and then the Java refresh over the same assets: if the
 * two disagreed in state, label order, de-duplication or the 500-character cut, the refresh would
 * rewrite a row or add an event, and the test fails.
 */
@Transactional
class AssetConditionBackfillIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String BACKFILL = "db/migration/V59__asset_condition_backfill.sql";

    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @Autowired AssetConditionService conditionService;
    @Autowired AssetConditionRepository conditionRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired AssetEntryRepository assetEntryRepository;

    Long unitId;
    Long classId;
    Long locationId;
    Long ruleId;
    String suffix;
    long nextFieldId = 9_000;

    @BeforeEach
    void seed() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        OperationalUnit unit = new OperationalUnit();
        unit.setCode("OU-BF-" + suffix);
        unit.setName("OU-BF-" + suffix);
        unit.setCreatedAt(1L);
        unit.setUpdatedAt(1L);
        unitId = unitRepository.save(unit).getId();
        AssetClass pumps = new AssetClass();
        pumps.setName("BackfillPump-" + suffix);
        pumps.setCreatedAt(1L);
        pumps.setUpdatedAt(1L);
        classId = assetClassRepository.save(pumps).getId();
        Location location = new Location();
        location.setCode("LOC-BF-" + suffix);
        location.setName("LOC-BF-" + suffix);
        location.setCreatedAt(1L);
        location.setUpdatedAt(1L);
        locationId = hierarchyService.saveLocation(location, List.of(unitId)).getId();
        ruleId = jdbc.queryForObject("""
                INSERT INTO alarm_rules (scope, name, trigger_severity, consecutive_readings, clear_after_readings,
                    priority, expected_action, active, created_at, updated_at)
                VALUES ('FIELDS', ?, 'WARNING', 1, 1, 'MEDIUM', 'بررسی', true, 1, 1) RETURNING id
                """, Long.class, "backfill-rule-" + suffix);
    }

    @Test
    @DisplayName("the backfill writes exactly what the Java refresh would, and leaves every existing row alone")
    void theBackfillEqualsTheJavaSuggestion() throws IOException {
        AssetEntry danger = asset("BF-D");
        alarm(danger, "temp", "دما", "WARNING", "OPEN");
        alarm(danger, "press", "فشار", "DANGER", "OPEN");
        alarm(danger, "temp2", "دما", "DANGER", "ACKNOWLEDGED");   // a label already named: once
        alarm(danger, "amp", "جریان", "DANGER", "OPEN");
        alarm(danger, "vib", "ارتعاش", "DANGER", "CLOSED");          // closed: not named

        AssetEntry warning = asset("BF-W");
        alarm(warning, "level", null, "WARNING", "OPEN");             // no label: the key

        AssetEntry closedOnly = asset("BF-C");
        alarm(closedOnly, "temp", "دما", "DANGER", "CLOSED");

        AssetEntry longReason = asset("BF-L");
        for (int i = 0; i < 3; i++) {
            alarm(longReason, "p" + i, String.valueOf((char) ('ا' + i)).repeat(240), "DANGER", "OPEN");
        }

        AssetEntry reviewed = asset("BF-R");
        alarm(reviewed, "temp", "دما", "DANGER", "OPEN");
        jdbc.update("""
                INSERT INTO asset_conditions (asset_id, suggested_state, suggested_reason, suggested_at,
                    reviewed_state, review_note, review_basis, reviewed_at, effective_state, updated_at)
                VALUES (?, 'NORMAL', NULL, 10, 'CRITICAL', 'بازرسی میدانی', 'NORMAL', 10, 'CRITICAL', 10)
                """, reviewed.getId());

        List<Long> ids = List.of(danger.getId(), warning.getId(), closedOnly.getId(), longReason.getId(), reviewed.getId());
        jdbc.execute(new ClassPathResource(BACKFILL).getContentAsString(StandardCharsets.UTF_8));
        entityManager.clear();

        Map<Long, AssetCondition> after = rows(ids);
        assertThat(after.get(danger.getId()).getSuggestedState()).isEqualTo(AssetConditionState.DANGER);
        assertThat(after.get(danger.getId()).getSuggestedReason()).isEqualTo("آلارم خطر باز: فشار، دما، جریان");
        assertThat(after.get(danger.getId()).getEffectiveState()).isEqualTo(AssetConditionState.DANGER);
        assertThat(after.get(warning.getId()).getSuggestedReason()).isEqualTo("آلارم هشدار باز: level");
        assertThat(after).doesNotContainKey(closedOnly.getId());
        assertThat(after.get(longReason.getId()).getSuggestedReason()).hasSize(500).endsWith("…");
        AssetCondition untouched = after.get(reviewed.getId());
        assertThat(untouched.getSuggestedState()).isEqualTo(AssetConditionState.NORMAL);
        assertThat(untouched.getUpdatedAt()).isEqualTo(10L);
        assertThat(events(ids)).isEqualTo(Map.of(danger.getId(), 1, warning.getId(), 1, longReason.getId(), 1));

        // The Java refresh over the backfilled assets must find nothing to change.
        Map<Long, Long> stamps = after.values().stream()
                .collect(Collectors.toMap(AssetCondition::getAssetId, AssetCondition::getSuggestedAt));
        conditionService.refresh(List.of(danger.getId(), warning.getId(), closedOnly.getId(), longReason.getId()));
        entityManager.flush();
        entityManager.clear();
        Map<Long, AssetCondition> refreshed = rows(ids);
        for (Long id : List.of(danger.getId(), warning.getId(), longReason.getId())) {
            assertThat(refreshed.get(id).getSuggestedAt()).as("asset %s rewritten by the refresh", id).isEqualTo(stamps.get(id));
            assertThat(refreshed.get(id).getSuggestedReason()).isEqualTo(after.get(id).getSuggestedReason());
        }
        assertThat(refreshed).doesNotContainKey(closedOnly.getId());
        assertThat(events(ids)).isEqualTo(Map.of(danger.getId(), 1, warning.getId(), 1, longReason.getId(), 1));
    }

    @Test
    @DisplayName("running the backfill twice adds nothing")
    void theBackfillIsIdempotent() throws IOException {
        AssetEntry pump = asset("BF-I");
        alarm(pump, "temp", "دما", "WARNING", "OPEN");
        String sql = new ClassPathResource(BACKFILL).getContentAsString(StandardCharsets.UTF_8);
        jdbc.execute(sql);
        jdbc.execute(sql);
        assertThat(events(List.of(pump.getId()))).isEqualTo(Map.of(pump.getId(), 1));
    }

    private Map<Long, AssetCondition> rows(List<Long> ids) {
        return conditionRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(AssetCondition::getAssetId, row -> row));
    }

    private Map<Long, Integer> events(List<Long> ids) {
        String in = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        return jdbc.queryForList("SELECT asset_id, count(*) AS n FROM asset_condition_events WHERE asset_id IN (" + in + ") GROUP BY asset_id")
                .stream()
                .collect(Collectors.toMap(row -> ((Number) row.get("asset_id")).longValue(),
                        row -> ((Number) row.get("n")).intValue()));
    }

    private void alarm(AssetEntry asset, String key, String label, String severity, String state) {
        boolean closed = "CLOSED".equals(state);
        jdbc.update("""
                INSERT INTO alarms(alarm_rule_id, asset_id, field_definition_id, field_key, field_label,
                    asset_name, operational_unit_id, state, severity, priority, trigger_severity,
                    consecutive_readings, clear_after_readings, expected_action, occurrence_count,
                    condition_met_at, first_reading_at, last_reading_at, last_value, created_at, updated_at,
                    close_reason, closed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'MEDIUM', ?, 1, 1, 'x', 1, 5000, 5000, 5000, '1', 5000, 5000, ?, ?)
                """, ruleId, asset.getId(), nextFieldId++, key, label, asset.getAssetName(), unitId, state, severity,
                severity, closed ? "RETURNED_TO_NORMAL" : null, closed ? 6000L : null);
    }

    private AssetEntry asset(String code) {
        String full = code + "-" + suffix;
        SubFunction sf = new SubFunction();
        sf.setCode("SF-" + full);
        sf.setName(full);
        sf.setTag("TAG-" + full);
        sf.setCreatedAt(1L);
        sf.setUpdatedAt(1L);
        hierarchyService.applySubFunctionParent(sf, AssetHierarchyService.SCOPE_LOCATION, locationId);
        AssetEntry asset = new AssetEntry();
        asset.setAssetCode(full);
        asset.setAssetName(full);
        asset.setClassId(classId);
        asset.setSubFunctionId(hierarchyService.saveSubFunction(sf).getId());
        asset.setActive(true);
        asset.setCreatedAt(1L);
        asset.setUpdatedAt(1L);
        return assetEntryRepository.saveAndFlush(asset);
    }
}
