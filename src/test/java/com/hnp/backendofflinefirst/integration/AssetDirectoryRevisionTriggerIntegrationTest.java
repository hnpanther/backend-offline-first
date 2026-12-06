package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.AssetSelectionMode;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue R-30 (V49): the offline asset directory revision moves when what a directory serves
 * changes, and not when the scheduler advances a template's cursor or a statement changes
 * nothing. Every rotation makes each tablet download its directories again.
 */
@Transactional
class AssetDirectoryRevisionTriggerIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired AssetFieldQueryService assets;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired LogSheetTemplateRepository templateRepository;
    @Autowired OperationalUnitRepository operationalUnitRepository;
    @Autowired JdbcTemplate jdbc;

    @Test
    void theSchedulerCursorAndNoOpStatementsKeepTheRevision() {
        long now = System.currentTimeMillis();
        LogSheetTemplate template = template(now);
        String before = assets.directoryRevision();

        int advanced = templateRepository.advanceCursorIfUnchanged(
                template.getId(), template.getNextRunAt(), now + 3_600_000L, now);
        assertThat(advanced).isEqualTo(1);
        assertThat(assets.directoryRevision()).as("scheduler cursor").isEqualTo(before);

        jdbc.update("UPDATE log_sheet_templates SET name = name WHERE id = -1");
        jdbc.update("UPDATE log_sheet_templates SET name = name WHERE id = ?", template.getId());
        jdbc.update("DELETE FROM asset_classes WHERE id = -1");
        jdbc.update("INSERT INTO asset_classes (name, created_at, updated_at) SELECT 'never', 0, 0 WHERE false");
        assertThat(assets.directoryRevision()).as("statements that change nothing").isEqualTo(before);
    }

    @Test
    void aChangeTheDirectoryServesRotatesTheRevision() {
        long now = System.currentTimeMillis();
        LogSheetTemplate template = template(now);

        String beforeRename = assets.directoryRevision();
        jdbc.update("UPDATE log_sheet_templates SET name = ? WHERE id = ?", "renamed-" + now, template.getId());
        String afterRename = assets.directoryRevision();
        assertThat(afterRename).isNotEqualTo(beforeRename);

        // A cursor change carried in the same statement as a real change still counts.
        jdbc.update("UPDATE log_sheet_templates SET next_run_at = ?, active = false WHERE id = ?",
                now + 7_200_000L, template.getId());
        String afterDeactivate = assets.directoryRevision();
        assertThat(afterDeactivate).isNotEqualTo(afterRename);

        assetClass("Inserted-" + now, now);
        assertThat(assets.directoryRevision()).isNotEqualTo(afterDeactivate);
    }

    private LogSheetTemplate template(long now) {
        OperationalUnit unit = new OperationalUnit();
        unit.setCode("OU-REV-" + now);
        unit.setName("OU-REV-" + now);
        unit.setCreatedAt(now);
        unit.setUpdatedAt(now);
        unit = operationalUnitRepository.save(unit);
        AssetClass assetClass = assetClass("RevisionPump-" + now, now);
        Location location = new Location();
        location.setCode("LOC-REV-" + now);
        location.setName("LOC-REV-" + now);
        location.setCreatedAt(now);
        location.setUpdatedAt(now);
        location = hierarchyService.saveLocation(location, List.of(unit.getId()));

        LogSheetTemplate template = new LogSheetTemplate();
        template.setName("revision-" + now);
        template.setOperationalUnitId(unit.getId());
        template.setAssetSelectionMode(AssetSelectionMode.SCOPE);
        template.setScopeType(AssetHierarchyService.SCOPE_LOCATION);
        template.setScopeId(location.getId());
        template.setClassId(assetClass.getId());
        template.setActive(true);
        template.setGenerationMode(GenerationMode.MANUAL);
        template.setScheduleActive(false);
        template.setRestrictScopeToUnit(true);
        template.setCompletionWindowMinutes(60);
        template.setCreatedAt(now);
        template.setUpdatedAt(now);
        return templateRepository.saveAndFlush(template);
    }

    private AssetClass assetClass(String name, long now) {
        AssetClass assetClass = new AssetClass();
        assetClass.setName(name);
        assetClass.setCreatedAt(now);
        assetClass.setUpdatedAt(now);
        return assetClassRepository.saveAndFlush(assetClass);
    }
}
