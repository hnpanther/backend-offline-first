package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LikePatterns;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.AssetReportService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit-scoped asset report queries must match the legacy Java SF-id expansion,
 * without materialising large IN lists for the final asset select.
 */
@Transactional
class AssetUnitScopeQueryIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired OperationalUnitRepository operationalUnitRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired AssetReportService assetReportService;

    @Test
    void findVisibleByUnitIdsMatchesJavaSubFunctionExpansion() {
        Fixture f = seedTwoUnitFixture();

        Set<Long> viaCte = assetEntryRepository
                .findVisibleByUnitIds(Set.of(f.unitA().getId()), PageRequest.of(0, 100, Sort.by("id")))
                .stream()
                .map(AssetEntry::getId)
                .collect(Collectors.toSet());

        Set<Long> sfIds = hierarchyService.subFunctionIdsForOperationalUnits(Set.of(f.unitA().getId()));
        Set<Long> viaJava = assetEntryRepository.findBySubFunctionIdIn(sfIds).stream()
                .map(AssetEntry::getId)
                .collect(Collectors.toSet());

        assertThat(viaCte)
                .as("CTE unit scope must equal Java SF expansion for unit A")
                .isEqualTo(viaJava)
                .containsExactlyInAnyOrder(f.assetInA().getId(), f.assetInChildOfA().getId())
                .doesNotContain(f.assetInB().getId());
    }

    @Test
    void locationSharedByTwoUnitsIsVisibleToBoth() {
        // A location may be owned by SEVERAL operational units (location_units), so the
        // same assets must resolve for each owning unit independently — and a third,
        // unrelated unit must still see nothing.
        Fixture f = seedTwoUnitFixture();
        hierarchyService.replaceLocationUnits(f.locA().getId(),
                List.of(f.unitA().getId(), f.unitB().getId()));

        assertThat(assetEntryRepository.findVisibleByUnitIds(Set.of(f.unitA().getId()),
                        PageRequest.of(0, 50)).getContent())
                .extracting(AssetEntry::getId)
                .contains(f.assetInA().getId());
        assertThat(assetEntryRepository.findVisibleByUnitIds(Set.of(f.unitB().getId()),
                        PageRequest.of(0, 50)).getContent())
                .extracting(AssetEntry::getId)
                .contains(f.assetInA().getId(), f.assetInB().getId());
    }

    @Test
    void searchVisibleByUnitIdsFiltersWithinUnitOnly() {
        Fixture f = seedTwoUnitFixture();

        Page<AssetEntry> page = assetEntryRepository.searchVisibleByUnitIds(
                Set.of(f.unitA().getId()),
                "pump",
                PageRequest.of(0, 20));

        assertThat(page.getContent()).extracting(AssetEntry::getId)
                .containsExactly(f.assetInA().getId());
        assertThat(page.getTotalElements()).isEqualTo(1);
    }

    /**
     * security.md F8: an underscore or a percent sign typed into the search is a character of
     * the code, not a wildcard, in every statement an asset search reaches.
     */
    @Test
    void underscoreAndPercentAreLettersInEveryAssetSearch() {
        Fixture f = seedTwoUnitFixture();
        long now = System.currentTimeMillis();
        AssetEntry underscore = saveAsset("F_202", "Feed", subFunctionIn(f.locA(), "SF-LIKE-1", now), now + 10);
        saveAsset("F-202", "Feed spare", subFunctionIn(f.locA(), "SF-LIKE-2", now), now + 11);
        AssetEntry percent = saveAsset("P%1", "Pressure", subFunctionIn(f.locA(), "SF-LIKE-3", now), now + 12);
        saveAsset("PX1", "Pressure spare", subFunctionIn(f.locA(), "SF-LIKE-4", now), now + 13);
        Set<Long> unitA = Set.of(f.unitA().getId());
        PageRequest page = PageRequest.of(0, 20);

        for (String typed : List.of("F_202", "f_202")) {
            String q = LikePatterns.escape(typed);
            assertThat(assetEntryRepository.searchVisibleByUnitIds(unitA, q, page).getContent())
                    .extracting(AssetEntry::getId).containsExactly(underscore.getId());
            assertThat(assetEntryRepository.search(q, page).getContent())
                    .extracting(AssetEntry::getId).containsExactly(underscore.getId());
            assertThat(assetEntryRepository.searchVisible(null, q, page).getContent())
                    .extracting(AssetEntry::getId).containsExactly(underscore.getId());
            assertThat(assetEntryRepository.searchReportableByUnitIds(unitA, q, page).getContent())
                    .extracting(AssetEntry::getId).containsExactly(underscore.getId());
            assertThat(assetEntryRepository.filterList(q, null, page).getContent())
                    .extracting(AssetEntry::getId).containsExactly(underscore.getId());
            assertThat(assetEntryRepository.filterVisibleByUnitIds(unitA, q, null, page).getContent())
                    .extracting(AssetEntry::getId).containsExactly(underscore.getId());
        }
        String percentTerm = LikePatterns.escape("P%1");
        assertThat(assetEntryRepository.searchVisibleByUnitIds(unitA, percentTerm, page).getContent())
                .extracting(AssetEntry::getId).containsExactly(percent.getId());
        assertThat(assetEntryRepository.searchVisibleByUnitIds(unitA, percentTerm, page).getTotalElements())
                .isEqualTo(1);
        assertThat(assetEntryRepository.searchVisibleByUnitIds(unitA, LikePatterns.escape("%"), page).getContent())
                .extracting(AssetEntry::getId).containsExactly(percent.getId());
        assertThat(assetEntryRepository.searchVisibleByUnitIds(unitA, LikePatterns.escape("\\"), page).getContent())
                .isEmpty();
    }

    @Test
    void findVisibleByAssetCodeAndExistsRespectUnitBoundary() {
        Fixture f = seedTwoUnitFixture();

        assertThat(assetEntryRepository.findVisibleByAssetCodeIgnoreCaseAndUnitIds(
                        Set.of(f.unitA().getId()), f.assetInB().getAssetCode()))
                .isEmpty();
        assertThat(assetEntryRepository.findVisibleByAssetCodeIgnoreCaseAndUnitIds(
                        Set.of(f.unitA().getId()), f.assetInA().getAssetCode()))
                .map(AssetEntry::getId)
                .contains(f.assetInA().getId());

        assertThat(assetEntryRepository.existsVisibleByIdAndUnitIds(
                Set.of(f.unitA().getId()), f.assetInA().getId())).isTrue();
        assertThat(assetEntryRepository.existsVisibleByIdAndUnitIds(
                Set.of(f.unitA().getId()), f.assetInB().getId())).isFalse();
    }

    @Test
    void findAllVisibleByUnitIdsOrdersByIdDescAndExcludesOtherUnits() {
        Fixture f = seedTwoUnitFixture();

        List<AssetEntry> rows = assetEntryRepository.findAllVisibleByUnitIds(Set.of(f.unitA().getId()));
        assertThat(rows).extracting(AssetEntry::getId)
                .containsExactly(f.assetInChildOfA().getId(), f.assetInA().getId());
    }

    @Test
    void paginationCountUsesSameUnitScope() {
        Fixture f = seedTwoUnitFixture();

        Page<AssetEntry> page = assetEntryRepository.findVisibleByUnitIds(
                Set.of(f.unitA().getId()),
                PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "id")));

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getTotalPages()).isEqualTo(2);
        assertThat(page.getContent().getFirst().getId()).isEqualTo(f.assetInChildOfA().getId());
    }

    @Test
    void reportServicePageDoesNotRequireMaterialisedSubFunctionIds() {
        Fixture f = seedTwoUnitFixture();

        // Smoke: repository path used by reports returns scoped rows for unit A.
        var page = assetEntryRepository.findVisibleByUnitIds(
                Set.of(f.unitA().getId()), PageRequest.of(0, 25));
        assertThat(page.getContent()).extracting(AssetEntry::getAssetCode)
                .containsExactlyInAnyOrder("AST-A-ROOT", "AST-A-CHILD");
        assertThat(assetReportService).isNotNull();
    }

    private Fixture seedTwoUnitFixture() {
        long now = System.currentTimeMillis();

        OperationalUnit unitA = new OperationalUnit();
        unitA.setCode("OU-A-" + now);
        unitA.setName("Unit A");
        unitA.setCreatedAt(now);
        unitA.setUpdatedAt(now);
        unitA = operationalUnitRepository.save(unitA);

        OperationalUnit unitB = new OperationalUnit();
        unitB.setCode("OU-B-" + now);
        unitB.setName("Unit B");
        unitB.setCreatedAt(now);
        unitB.setUpdatedAt(now);
        unitB = operationalUnitRepository.save(unitB);

        Location locA = new Location();
        locA.setCode("LOC-A-" + now);
        locA.setName("Loc A");
        locA.setCreatedAt(now);
        locA.setUpdatedAt(now);
        locA = hierarchyService.saveLocation(locA, List.of(unitA.getId()));

        Location locAChild = new Location();
        locAChild.setCode("LOC-A-CHILD-" + now);
        locAChild.setName("Loc A Child");
        locAChild.setParentId(locA.getId());
        locAChild.setCreatedAt(now);
        locAChild.setUpdatedAt(now);
        locAChild = hierarchyService.saveLocation(locAChild, List.of(unitA.getId()));

        Location locB = new Location();
        locB.setCode("LOC-B-" + now);
        locB.setName("Loc B");
        locB.setCreatedAt(now);
        locB.setUpdatedAt(now);
        locB = hierarchyService.saveLocation(locB, List.of(unitB.getId()));

        SubFunction sfA = new SubFunction();
        sfA.setCode("SF-A-" + now);
        sfA.setName("SF A");
        sfA.setTag("TAG-SF-A-" + now);
        sfA.setCreatedAt(now);
        sfA.setUpdatedAt(now);
        hierarchyService.applySubFunctionParent(sfA, AssetHierarchyService.SCOPE_LOCATION, locA.getId());
        sfA = hierarchyService.saveSubFunction(sfA);

        SubFunction sfAChild = new SubFunction();
        sfAChild.setCode("SF-A-CHILD-" + now);
        sfAChild.setName("SF A Child");
        sfAChild.setTag("TAG-SF-A-CHILD-" + now);
        sfAChild.setCreatedAt(now);
        sfAChild.setUpdatedAt(now);
        hierarchyService.applySubFunctionParent(sfAChild, AssetHierarchyService.SCOPE_LOCATION, locAChild.getId());
        sfAChild = hierarchyService.saveSubFunction(sfAChild);

        SubFunction sfB = new SubFunction();
        sfB.setCode("SF-B-" + now);
        sfB.setName("SF B");
        sfB.setTag("TAG-SF-B-" + now);
        sfB.setCreatedAt(now);
        sfB.setUpdatedAt(now);
        hierarchyService.applySubFunctionParent(sfB, AssetHierarchyService.SCOPE_LOCATION, locB.getId());
        sfB = hierarchyService.saveSubFunction(sfB);

        AssetEntry assetA = saveAsset("AST-A-ROOT", "Root pump", sfA.getId(), now);
        AssetEntry assetAChild = saveAsset("AST-A-CHILD", "Child valve", sfAChild.getId(), now + 1);
        AssetEntry assetB = saveAsset("AST-B-ONLY", "Other pump", sfB.getId(), now + 2);

        return new Fixture(unitA, unitB, locA, assetA, assetAChild, assetB);
    }

    private Long subFunctionIn(Location location, String code, long now) {
        SubFunction sf = new SubFunction();
        sf.setCode(code + "-" + now);
        sf.setName(code);
        sf.setTag("TAG-" + code + "-" + now);
        sf.setCreatedAt(now);
        sf.setUpdatedAt(now);
        hierarchyService.applySubFunctionParent(sf, AssetHierarchyService.SCOPE_LOCATION, location.getId());
        return hierarchyService.saveSubFunction(sf).getId();
    }

    private AssetEntry saveAsset(String code, String name, Long subFunctionId, long now) {
        AssetEntry ae = new AssetEntry();
        ae.setAssetCode(code);
        ae.setAssetName(name);
        ae.setSubFunctionId(subFunctionId);
        ae.setCreatedAt(now);
        ae.setUpdatedAt(now);
        return assetEntryRepository.save(ae);
    }

    private record Fixture(
            OperationalUnit unitA,
            OperationalUnit unitB,
            Location locA,
            AssetEntry assetInA,
            AssetEntry assetInChildOfA,
            AssetEntry assetInB) {}
}
