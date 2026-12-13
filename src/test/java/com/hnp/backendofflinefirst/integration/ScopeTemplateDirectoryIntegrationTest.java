package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.AssetSelectionMode;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.MainFunction;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.PlantSystem;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The offline directory of SCOPE templates is one id-ordered page across every template,
 * not the first rows of the first template and not a cap of 200 template headers.
 */
@Transactional
class ScopeTemplateDirectoryIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired AssetFieldQueryService assets;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired LogSheetTemplateRepository templateRepository;
    @Autowired OperationalUnitRepository operationalUnitRepository;

    @Test
    void aLaterTemplatesLowerIdIsNotSkippedAndAWholeScopeIsNotRequiredToRecogniseOneAsset() {
        String previousRevision = assets.directoryRevision();
        long now = System.currentTimeMillis();
        OperationalUnit unit = unit("OU-SCOPE", now);
        AssetClass pump = assetClass("ScopePump", now);
        Location locA = location(unit, "LOC-A", now);
        Location locB = location(unit, "LOC-B", now);
        Location locC = location(unit, "LOC-C", now);
        MainFunction mainA = main(locA, "MF-A", now);
        MainFunction mainB = main(locB, "MF-B", now);
        MainFunction mainC = main(locC, "MF-C", now);

        AssetEntry first = asset("P-1", pump.getId(), sub(mainA, "SF-1", now), now);
        AssetEntry middle = asset("P-2", pump.getId(), sub(mainB, "SF-2", now), now);
        AssetEntry last = asset("P-3", pump.getId(), sub(mainA, "SF-3", now), now);
        AssetEntry outsider = asset("P-X", pump.getId(), sub(mainC, "SF-X", now), now);
        AssetEntry stopped = asset("P-OFF", pump.getId(), sub(mainA, "SF-OFF", now), now);
        stopped.setActive(false);
        assetEntryRepository.saveAndFlush(stopped);

        // The template that owns the middle id is saved first, so a walk in template order
        // would meet it before the template that owns both neighbours.
        scope(unit, locB, pump, "scope-b", now);
        scope(unit, locA, pump, "scope-a", now);

        Map<String, Object> coverage = Map.of("capture", "OFFLINE", "assetCoverage", "TEMPLATES");
        // The shared test database already holds SCOPE templates from tests that commit.
        // An unrestricted walk would page those lower ids first and never reach this unit.
        // Both templates belong to this unit, so the order assertion stays inside it.
        Set<Long> unitIds = Set.of(unit.getId());
        List<Long> seen = new ArrayList<>();
        long after = 0;
        for (int page = 0; page < 6; page++) {
            var directory = assets.directory("asset", coverage, unitIds, after, 1);
            if (directory.assets().isEmpty()) {
                break;
            }
            seen.add(directory.assets().get(0).assetId());
            after = directory.nextAfterId();
        }

        assertThat(assets.directoryRevision()).isNotBlank().isNotEqualTo(previousRevision);
        assertThat(seen).containsExactly(first.getId(), middle.getId(), last.getId());
        assertThat(seen).doesNotContain(outsider.getId(), stopped.getId());
        assertThat(assets.covers("asset", coverage, null, middle)).isTrue();
        assertThat(assets.covers("asset", coverage, null, outsider)).isFalse();
        assertThat(assets.covers("asset", coverage, Set.of(), middle)).isFalse();
    }

    /**
     * security.md F8, through the asset field's own search: neither the hierarchy arm nor the
     * two template arms read an underscore or a percent sign as a wildcard.
     */
    @Test
    void theFieldSearchTakesUnderscoreAndPercentLiterallyInEveryArm() {
        long now = System.currentTimeMillis();
        OperationalUnit unit = unit("OU-LIKE", now);
        AssetClass pump = assetClass("LikePump", now);
        Location loc = location(unit, "LOC-LIKE", now);
        MainFunction main = main(loc, "MF-LIKE", now);
        AssetEntry underscore = asset("Q_1", pump.getId(), sub(main, "SF-LIKE-1", now), now);
        asset("Q-1", pump.getId(), sub(main, "SF-LIKE-2", now), now);
        scope(unit, loc, pump, "scope-like", now);
        Set<Long> unitIds = Set.of(unit.getId());

        for (String coverage : List.of("HIERARCHY", "TEMPLATES", "BOTH")) {
            Map<String, Object> validation = Map.of("capture", "OFFLINE", "assetCoverage", coverage);
            assertThat(assets.search("asset", validation, unitIds, "Q_1", 20))
                    .as(coverage).extracting(AssetFieldQueryService.AssetHit::assetId)
                    .containsExactly(underscore.getId());
            assertThat(assets.search("asset", validation, unitIds, "%", 20)).as(coverage).isEmpty();
            assertThat(assets.search("asset", validation, unitIds, "_", 20))
                    .as(coverage).extracting(AssetFieldQueryService.AssetHit::assetId)
                    .containsExactly(underscore.getId());
        }
    }

    /**
     * 2026-12-13: a directory page may carry up to 500 assets, because a unit of 7,316 took 74
     * sequential requests at 100 at every sign-in. A search stays capped at 100.
     */
    @Test
    void aDirectoryPageCarriesMoreThanAHundredAssetsWhileASearchStaysAtAHundred() {
        long now = System.currentTimeMillis();
        OperationalUnit unit = unit("OU-PAGE", now);
        AssetClass pump = assetClass("PagePump", now);
        MainFunction main = main(location(unit, "LOC-PAGE", now), "MF-PAGE", now);
        int count = 130;
        for (int i = 0; i < count; i++) {
            asset("PG-" + i, pump.getId(), sub(main, "SF-PG-" + i, now), now);
        }
        Set<Long> unitIds = Set.of(unit.getId());
        Map<String, Object> coverage = Map.of("capture", "OFFLINE", "assetCoverage", "HIERARCHY");

        var page = assets.directory("asset", coverage, unitIds, 0, AssetFieldQueryService.DIRECTORY_MAX);
        assertThat(page.assets()).hasSize(count);
        assertThat(page.hasMore()).isFalse();

        var oldClient = assets.directory("asset", coverage, unitIds, 0, 100);
        assertThat(oldClient.assets()).hasSize(100);
        assertThat(oldClient.hasMore()).isTrue();

        var tooMany = assets.directory("asset", coverage, unitIds, 0, 100_000);
        assertThat(tooMany.assets()).hasSize(count);

        assertThat(assets.search("asset", coverage, unitIds, "PG-", 500))
                .hasSize(AssetFieldQueryService.DIRECTORY_LIMIT);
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

    private void scope(OperationalUnit unit, Location location, AssetClass assetClass, String name, long now) {
        LogSheetTemplate template = new LogSheetTemplate();
        template.setName(name + now);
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
        templateRepository.saveAndFlush(template);
    }
}
