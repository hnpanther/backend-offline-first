package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.LogSheetSizeLimits;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.RecurrenceUnit;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.logging.BusinessEventLogger;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.repository.SubFunctionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LogSheetGenerationServiceTest {

    @Mock LogSheetRepository logSheetRepository;
    @Mock LogSheetEntryRepository logSheetEntryRepository;
    @Mock LogSheetTemplateRepository templateRepository;
    @Mock SubFunctionRepository subFunctionRepository;
    @Mock AssetHierarchyService hierarchyService;
    @Mock LogSheetActionLogger actionLogger;
    @Mock BusinessEventLogger businessEventLogger;
    @Mock com.hnp.backendofflinefirst.util.ReferenceLabelService referenceLabelService;
    @Mock LogSheetFieldDefinitionsService fieldDefinitionsService;
    /** The round's own questions. Every test here raises sheets from templates that ask none,
     *  so the default empty answer is the whole of what this mock has to do. */
    @Mock LogSheetFieldService sheetFieldService;
    @Mock com.hnp.backendofflinefirst.repository.LogSheetTemplateAssetRepository templateAssetRepository;
    @Mock com.hnp.backendofflinefirst.repository.AssetEntryRepository assetEntryRepository;

    /**
     * A real instance, not a mock: the thresholds are the behaviour under test in the cases below
     * that exercise them, and a mocked {@code exceedsMax} would answer {@code false} to
     * everything — which is how a limit gets a green suite while enforcing nothing.
     */
    @Spy
    LogSheetSizeLimits sizeLimits = new LogSheetSizeLimits(300, 150);

    // V19: the category a round is frozen with. A mock answers null / does nothing, which is
    // «no category» — what every round in these tests is.
    @Mock LogSheetCategoryService categoryService;

    @Mock com.hnp.backendofflinefirst.excuse.service.ExcuseEvents excuseEvents;
    @InjectMocks LogSheetGenerationService service;

    /** A frozen-list template: no scope, no class — its assets come from the join table. */
    private LogSheetTemplate explicitTemplate() {
        LogSheetTemplate t = new LogSheetTemplate();
        t.setId(7L);
        t.setName("custom-scheduled");
        t.setAssetSelectionMode(com.hnp.backendofflinefirst.domain.AssetSelectionMode.EXPLICIT);
        t.setOperationalUnitId(10L);
        t.setCompletionWindowMinutes(60);
        t.setActive(true);
        return t;
    }

    private static AssetEntry asset(long id, String code, Long classId) {
        AssetEntry a = new AssetEntry();
        a.setId(id);
        a.setAssetCode(code);
        a.setAssetName(code);
        a.setClassId(classId);
        a.setActive(true);
        return a;
    }

    private void stubSheetSave() {
        when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> {
            LogSheet sheet = inv.getArgument(0);
            sheet.setId(99L);
            return sheet;
        });
    }

    @SuppressWarnings("unchecked")
    private List<LogSheetEntry> capturedEntries() {
        ArgumentCaptor<List<LogSheetEntry>> captor = ArgumentCaptor.forClass(List.class);
        verify(logSheetEntryRepository).saveAll(captor.capture());
        return captor.getValue();
    }

    @Test
    void explicitTemplateGeneratesExactlyTheFrozenAssetsAndNeverWalksTheHierarchy() {
        long now = System.currentTimeMillis();
        LogSheetTemplate t = explicitTemplate();
        AssetEntry a1 = asset(50L, "AST-1", 5L);
        AssetEntry a2 = asset(51L, "AST-2", 5L);

        when(templateAssetRepository.findAssetIdsByTemplateId(7L)).thenReturn(List.of(50L, 51L));
        when(assetEntryRepository.findActiveByIdIn(List.of(50L, 51L))).thenReturn(List.of(a1, a2));
        stubSheetSave();

        service.generateAt(t, GenerationMode.MANUAL, 1L, now, now);

        assertThat(capturedEntries()).extracting(LogSheetEntry::getAssetId).containsExactly(50L, 51L);
        // The whole point of EXPLICIT: the scope walk must not run, so assets added to the
        // template's location/class after creation can never leak into the sheet.
        verify(hierarchyService, org.mockito.Mockito.never()).findAssetsInScope(any(), any(), any());
    }

    @Test
    void aSheetOverTheMaximumIsStillGenerated() {
        long now = System.currentTimeMillis();
        LogSheetTemplate t = explicitTemplate();
        List<Long> ids = new java.util.ArrayList<>();
        List<AssetEntry> assets = new java.util.ArrayList<>();
        for (long i = 1; i <= 301; i++) {
            ids.add(i);
            assets.add(asset(i, "AST-" + i, 5L));
        }
        when(templateAssetRepository.findAssetIdsByTemplateId(7L)).thenReturn(ids);
        when(assetEntryRepository.findActiveByIdIn(ids)).thenReturn(assets);
        stubSheetSave();

        LogSheet created = service.generateAt(t, GenerationMode.SCHEDULED, 1L, now, now);

        // THE SCHEDULER NEVER REFUSES. A SCOPE template re-resolves its hierarchy on every run,
        // so a template that was inside the limit when it was saved crosses it the day the plant
        // grows — with nobody having edited anything. Refusing here would mean the round simply
        // does not happen and the shift finds no work, which is a far worse failure than a large
        // sheet because there is nothing to look at but an absence. The warning is the product.
        assertThat(created).isNotNull();
        assertThat(capturedEntries()).hasSize(301);
    }

    @Test
    void explicitTemplateKeepsTheAuthorsOrderAndDropsAssetsThatAreNoLongerActive() {
        long now = System.currentTimeMillis();
        LogSheetTemplate t = explicitTemplate();
        // 51 was deactivated after the template was saved -> findActiveByIdIn omits it.
        AssetEntry a3 = asset(52L, "AST-3", 5L);
        AssetEntry a1 = asset(50L, "AST-1", 5L);

        when(templateAssetRepository.findAssetIdsByTemplateId(7L)).thenReturn(List.of(52L, 51L, 50L));
        // Returned out of order on purpose: the saved order must win, not the query's.
        when(assetEntryRepository.findActiveByIdIn(List.of(52L, 51L, 50L))).thenReturn(List.of(a1, a3));
        stubSheetSave();

        service.generateAt(t, GenerationMode.MANUAL, 1L, now, now);

        assertThat(capturedEntries()).extracting(LogSheetEntry::getAssetId).containsExactly(52L, 50L);
    }

    @Test
    void explicitTemplateSnapshotsEveryClassPresentInTheFrozenList() {
        long now = System.currentTimeMillis();
        LogSheetTemplate t = explicitTemplate();
        AssetEntry pump = asset(50L, "AST-1", 5L);
        AssetEntry valve = asset(51L, "AST-2", 6L);

        FieldDefinitionSnapshot snap = new FieldDefinitionSnapshot();
        snap.setClassId(5L);
        snap.setKey("temp");

        when(templateAssetRepository.findAssetIdsByTemplateId(7L)).thenReturn(List.of(50L, 51L));
        when(assetEntryRepository.findActiveByIdIn(List.of(50L, 51L))).thenReturn(List.of(pump, valve));
        when(fieldDefinitionsService.captureSnapshot(Set.of(5L, 6L))).thenReturn(List.of(snap));
        stubSheetSave();

        LogSheet created = service.generateAt(t, GenerationMode.MANUAL, 1L, now, now);

        assertThat(created.getFieldDefinitionsSnapshot()).containsExactly(snap);
        // A hand-picked list may span classes, so the single-class overload must not be used.
        verify(fieldDefinitionsService, org.mockito.Mockito.never()).captureSnapshot(any(Long.class));
    }

    @Test
    void explicitTemplateWithNoRemainingActiveAssetsGeneratesAnEmptySheet() {
        long now = System.currentTimeMillis();
        LogSheetTemplate t = explicitTemplate();

        when(templateAssetRepository.findAssetIdsByTemplateId(7L)).thenReturn(List.of(50L));
        when(assetEntryRepository.findActiveByIdIn(List.of(50L))).thenReturn(List.of());
        stubSheetSave();

        LogSheet created = service.generateAt(t, GenerationMode.MANUAL, 1L, now, now);

        assertThat(created).isNotNull();
        verify(logSheetEntryRepository, org.mockito.Mockito.never()).saveAll(any());
    }

    @Test
    void explicitTemplateStoresNoScopeSummary() {
        long now = System.currentTimeMillis();
        LogSheetTemplate t = explicitTemplate();
        t.setScopeType("location");
        t.setScopeId(1L);

        when(templateAssetRepository.findAssetIdsByTemplateId(7L)).thenReturn(List.of());
        stubSheetSave();

        LogSheet created = service.generateAt(t, GenerationMode.MANUAL, 1L, now, now);

        // Stale scope columns must not describe a sheet whose assets were hand-picked.
        assertThat(created.getScopeSummary()).isNull();
    }

    @Test
    void explicitPreviewListsTheFrozenActiveAssets() {
        LogSheetTemplate t = explicitTemplate();
        AssetEntry a1 = asset(50L, "AST-1", 5L);

        when(templateAssetRepository.findAssetIdsByTemplateId(7L)).thenReturn(List.of(50L));
        when(assetEntryRepository.findActiveByIdIn(List.of(50L))).thenReturn(List.of(a1));

        assertThat(service.listAssetsInScope(t)).extracting(r -> r.getAssetCode()).containsExactly("AST-1");
    }

    /**
     * Every path through {@code runScheduled} now ends in a compare-and-set on the template's
     * cursor, and a Mockito mock answers {@code 0} to an {@code int} method by default — which
     * means "somebody else moved it" and would make every test in this file throw. Lenient
     * because a few of them never reach the statement.
     */
    @BeforeEach
    void theCursorAdvanceWinsUnlessATestSaysOtherwise() {
        lenient().when(templateRepository.advanceCursorIfUnchanged(any(), any(), anyLong(), anyLong()))
                .thenReturn(1);
    }

    // -- finding 18l: two instances must not both generate the same occurrence ---------------

    /**
     * The compare-and-set must be given the cursor <b>as the row had it</b>, not the boundary the
     * tick advanced to.
     *
     * <p>This is the one implementation mistake that would be a catastrophe rather than a bug: if
     * {@code expected} were the new boundary, every tick would lose its own race, every
     * transaction would roll back, and **no round would ever be generated again** — with no error
     * anywhere, because losing the race is deliberately only a WARN. A plant would go quiet and
     * the log would look healthy.
     */
    @Test
    void theCompareAndSetUsesTheCursorAsItWasRead() {
        long now = System.currentTimeMillis();
        long cursor = now - 3_600_000L;
        LogSheetTemplate t = hourlyTemplate(cursor);
        lenient().when(hierarchyService.findAssetsInScope(any(), any(), any())).thenReturn(List.of());

        service.runScheduled(t, now, 500);

        ArgumentCaptor<Long> expected = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Long> boundary = ArgumentCaptor.forClass(Long.class);
        verify(templateRepository).advanceCursorIfUnchanged(
                eq(1L), expected.capture(), boundary.capture(), anyLong());

        assertThat(expected.getValue()).as("the cursor as read").isEqualTo(cursor);
        assertThat(boundary.getValue()).as("where the tick parks it").isGreaterThan(now);
    }

    /**
     * A template whose schedule has never run carries a null cursor, and the comparison has to
     * survive that — hence the null-safe branch in the query, which
     * {@code ExplicitTemplateAssetIntegrationTest} exercises against the real database.
     */
    @Test
    void aTemplateWhoseScheduleNeverRanComparesAgainstNull() {
        long now = System.currentTimeMillis();
        LogSheetTemplate t = hourlyTemplate(now - 3_600_000L);
        t.setNextRunAt(null);
        lenient().when(hierarchyService.findAssetsInScope(any(), any(), any())).thenReturn(List.of());

        service.runScheduled(t, now, 0);

        verify(templateRepository).advanceCursorIfUnchanged(eq(1L), eq(null), anyLong(), anyLong());
    }

    /**
     * When the cursor has moved, the tick gives up everything: it throws, so the transaction that
     * wraps generation rolls back and the rounds it just created are undone. The rollback itself
     * is a transaction property and cannot be asserted against mocks — the live two-instance run
     * recorded in roadmap §18l is what proves that half. What is asserted here is the half this
     * class owns: the tick refuses, and it does not leave the in-memory cursor advanced.
     */
    @Test
    void aCursorSomebodyElseMovedAbandonsTheTick() {
        long now = System.currentTimeMillis();
        long cursor = now - 3_600_000L;
        LogSheetTemplate t = hourlyTemplate(cursor);
        lenient().when(hierarchyService.findAssetsInScope(any(), any(), any())).thenReturn(List.of());
        lenient().when(templateRepository.advanceCursorIfUnchanged(any(), any(), anyLong(), anyLong()))
                .thenReturn(0);

        assertThatThrownBy(() -> service.runScheduled(t, now, 500))
                .isInstanceOf(TemplateCursorMovedException.class)
                .hasMessageContaining(String.valueOf(cursor));

        assertThat(t.getNextRunAt()).as("not advanced").isEqualTo(cursor);
        assertThat(t.getLastRunAt()).as("not stamped").isNull();
    }

    /**
     * And the cursor is no longer written with {@code save()}, which was a {@code merge} of a
     * detached template and therefore wrote every column back from a stale snapshot — reverting
     * any edit made to the same template while the tick ran.
     */
    @Test
    void theTemplateIsNeverSavedWholesaleAnyMore() {
        long now = System.currentTimeMillis();
        LogSheetTemplate t = hourlyTemplate(now - 3_600_000L);
        lenient().when(hierarchyService.findAssetsInScope(any(), any(), any())).thenReturn(List.of());

        service.runScheduled(t, now, 500);

        verify(templateRepository, never()).save(any(LogSheetTemplate.class));
    }

    private LogSheetTemplate hourlyTemplate(long nextRunAt) {
        LogSheetTemplate t = new LogSheetTemplate();
        t.setId(1L);
        t.setName("hourly");
        t.setRecurrenceUnit(RecurrenceUnit.HOUR);
        t.setRecurrenceEvery(1);
        t.setCompletionWindowMinutes(60);
        t.setNextRunAt(nextRunAt);
        return t; // no scope -> no entries to pre-populate
    }

    @Test
    void backfillsMissedRunsAsExpiredAndLeavesCurrentPending() {
        long now = System.currentTimeMillis();
        long threeHoursAgo = now - 3 * 3_600_000L;
        LogSheetTemplate t = hourlyTemplate(threeHoursAgo);
        lenient().when(hierarchyService.findAssetsInScope(any(), any(), any())).thenReturn(List.of());

        service.runScheduled(t, now, 500);

        ArgumentCaptor<LogSheet> captor = ArgumentCaptor.forClass(LogSheet.class);
        verify(logSheetRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        List<LogSheet> saved = captor.getAllValues();

        // 3 missed hourly runs (all overdue) + the current live one.
        assertThat(saved).hasSize(4);
        assertThat(saved.subList(0, 3)).allMatch(s -> s.getStatus() == LogSheetStatus.EXPIRED);
        assertThat(saved.get(3).getStatus()).isEqualTo(LogSheetStatus.PENDING);
        // nextRunAt advanced into the future.
        assertThat(t.getNextRunAt()).isGreaterThan(now);
    }

    @Test
    void zeroBackfillSkipsOutageBacklogAndParksOnNextFutureOccurrence() {
        long hour = 3_600_000L;
        long now = 1_700_000_000_000L; // fixed instant
        long yesterdayCursor = now - 27 * hour;
        LogSheetTemplate t = hourlyTemplate(yesterdayCursor);
        lenient().when(hierarchyService.findAssetsInScope(any(), any(), any())).thenReturn(List.of());

        service.runScheduled(t, now, 0);

        verify(logSheetRepository, org.mockito.Mockito.never()).save(any(LogSheet.class));
        assertThat(t.getNextRunAt()).isEqualTo(now + hour);
        assertThat(t.getLastRunAt()).isEqualTo(now);
    }

    @Test
    void zeroBackfillStillGeneratesSingleLiveDueOccurrence() {
        long hour = 3_600_000L;
        long now = 1_700_000_000_000L;
        long dueAt = now; // exactly due, no backlog behind it
        LogSheetTemplate t = hourlyTemplate(dueAt);
        lenient().when(hierarchyService.findAssetsInScope(any(), any(), any())).thenReturn(List.of());

        service.runScheduled(t, now, 0);

        ArgumentCaptor<LogSheet> captor = ArgumentCaptor.forClass(LogSheet.class);
        verify(logSheetRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        assertThat(captor.getAllValues()).hasSize(1);
        assertThat(captor.getValue().getStatus()).isEqualTo(LogSheetStatus.PENDING);
        assertThat(t.getNextRunAt()).isEqualTo(now + hour);
    }

    @Test
    void zeroBackfillAfterResumeGeneratesWhenFutureOccurrenceBecomesDue() {
        long hour = 3_600_000L;
        long resumeAt = 1_700_000_000_000L; // 10:45 equivalent
        long cursorFromOutage = resumeAt - 27 * hour;
        LogSheetTemplate t = hourlyTemplate(cursorFromOutage);
        lenient().when(hierarchyService.findAssetsInScope(any(), any(), any())).thenReturn(List.of());

        service.runScheduled(t, resumeAt, 0);
        long parked = t.getNextRunAt();
        assertThat(parked).isEqualTo(resumeAt + hour); // 10:55 equivalent
        verify(logSheetRepository, org.mockito.Mockito.never()).save(any(LogSheet.class));

        // Later: that parked occurrence becomes due
        service.runScheduled(t, parked, 0);

        ArgumentCaptor<LogSheet> captor = ArgumentCaptor.forClass(LogSheet.class);
        verify(logSheetRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        assertThat(captor.getAllValues()).hasSize(1);
        assertThat(t.getNextRunAt()).isEqualTo(parked + hour);
    }

    @Test
    void zeroBackfillParksOnOccurrenceTwoMinutesAheadAndCreatesItWhenDue() {
        long hour = 3_600_000L;
        long twoMinutes = 2 * 60_000L;
        // Grid: ... , nextSlot-1h, nextSlot, nextSlot+1h
        long nextSlot = 1_700_001_200_000L; // upcoming occurrence (e.g. 10:55)
        long now = nextSlot - twoMinutes;   // resume 2 minutes before that slot (e.g. 10:53)
        long cursorFromOutage = nextSlot - 27 * hour;

        LogSheetTemplate t = hourlyTemplate(cursorFromOutage);
        lenient().when(hierarchyService.findAssetsInScope(any(), any(), any())).thenReturn(List.of());

        service.runScheduled(t, now, 0);

        verify(logSheetRepository, org.mockito.Mockito.never()).save(any(LogSheet.class));
        assertThat(t.getNextRunAt())
                .as("cursor must park on the next future slot even when it is only 2 minutes away")
                .isEqualTo(nextSlot);

        // Scheduler tick when that slot becomes due
        org.mockito.Mockito.clearInvocations(logSheetRepository);
        service.runScheduled(t, nextSlot, 0);

        ArgumentCaptor<LogSheet> captor = ArgumentCaptor.forClass(LogSheet.class);
        verify(logSheetRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        assertThat(captor.getAllValues()).hasSize(1);
        assertThat(captor.getValue().getCreatedAt()).isEqualTo(nextSlot);
        assertThat(captor.getValue().getStatus()).isEqualTo(LogSheetStatus.PENDING);
        assertThat(t.getNextRunAt()).isEqualTo(nextSlot + hour);
    }

    @Test
    void positiveBackfillCapGeneratesOldestFirstThenSkipsRemainder() {
        long hour = 3_600_000L;
        long now = 1_700_000_000_000L;
        long fourHoursAgo = now - 4 * hour;
        LogSheetTemplate t = hourlyTemplate(fourHoursAgo);
        lenient().when(hierarchyService.findAssetsInScope(any(), any(), any())).thenReturn(List.of());

        service.runScheduled(t, now, 2);

        ArgumentCaptor<LogSheet> captor = ArgumentCaptor.forClass(LogSheet.class);
        verify(logSheetRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        assertThat(captor.getAllValues()).hasSize(2);
        assertThat(t.getNextRunAt()).isGreaterThan(now);
    }

    @Test
    void listAssetsInScopeUsesEffectiveNfcFromSubFunctionWhenAssetNfcEmpty() {
        LogSheetTemplate t = new LogSheetTemplate();
        t.setScopeType("location");
        t.setScopeId(1L);
        t.setClassId(5L);

        SubFunction sf = new SubFunction();
        sf.setId(100L);
        sf.setCode("SF-1");
        sf.setTag("TAG-1");

        AssetEntry asset = new AssetEntry();
        asset.setId(50L);
        asset.setAssetCode("AST-1");
        asset.setAssetName("پمپ");
        asset.setClassId(5L);
        asset.setSubFunctionId(100L);

        when(hierarchyService.findAssetsInScope("location", 1L, 5L)).thenReturn(List.of(asset));
        when(subFunctionRepository.findAllById(Set.of(100L))).thenReturn(List.of(sf));

        assertThat(service.listAssetsInScope(t).get(0).getNfcTagId()).isEqualTo("TAG-1");
    }

    @Test
    void listAssetsInScopeReturnsMatchingAssets() {
        LogSheetTemplate t = new LogSheetTemplate();
        t.setScopeType("location");
        t.setScopeId(1L);
        t.setClassId(5L);

        SubFunction sf = new SubFunction();
        sf.setId(100L);
        sf.setCode("SF-1");
        sf.setTag("TAG-1");

        AssetEntry asset = new AssetEntry();
        asset.setId(50L);
        asset.setAssetCode("AST-1");
        asset.setAssetName("پمپ");
        asset.setNfcTagId("NFC-1");
        asset.setClassId(5L);
        asset.setSubFunctionId(100L);

        when(hierarchyService.findAssetsInScope("location", 1L, 5L)).thenReturn(List.of(asset));
        when(subFunctionRepository.findAllById(Set.of(100L))).thenReturn(List.of(sf));

        assertThat(service.listAssetsInScope(t)).hasSize(1);
        assertThat(service.listAssetsInScope(t).get(0).getAssetCode()).isEqualTo("AST-1");
        assertThat(service.listAssetsInScope(t).get(0).getSubFunctionCode()).isEqualTo("SF-1");
    }

    @Test
    void listAssetsInScopeReturnsEmptyWhenNoAssets() {
        LogSheetTemplate t = new LogSheetTemplate();
        t.setScopeType("location");
        t.setScopeId(1L);
        t.setClassId(5L);
        when(hierarchyService.findAssetsInScope("location", 1L, 5L)).thenReturn(List.of());

        assertThat(service.listAssetsInScope(t)).isEmpty();
    }

    @Test
    void listAssetsInScopeFiltersByHierarchyAndAssetClass() {
        LogSheetTemplate t = new LogSheetTemplate();
        t.setScopeType("location");
        t.setScopeId(1L);
        t.setClassId(7L);

        SubFunction sf = new SubFunction();
        sf.setId(100L);
        sf.setCode("SF-1");
        sf.setTag("TAG-1");

        AssetEntry inScope = new AssetEntry();
        inScope.setId(50L);
        inScope.setAssetCode("AST-1");
        inScope.setAssetName("پمپ");
        inScope.setClassId(7L);
        inScope.setSubFunctionId(100L);

        when(hierarchyService.findAssetsInScope("location", 1L, 7L)).thenReturn(List.of(inScope));
        when(subFunctionRepository.findAllById(Set.of(100L))).thenReturn(List.of(sf));

        assertThat(service.listAssetsInScope(t)).hasSize(1);
        assertThat(service.listAssetsInScope(t).get(0).getAssetCode()).isEqualTo("AST-1");
    }

    @Test
    void listAssetsInScopeReturnsEmptyWhenClassIdMissing() {
        LogSheetTemplate t = new LogSheetTemplate();
        t.setScopeType("location");
        t.setScopeId(1L);

        assertThat(service.listAssetsInScope(t)).isEmpty();
    }

    @Test
    void buildScopeDisplaySummaryDelegatesToLabels() {
        LogSheetTemplate t = new LogSheetTemplate();
        t.setScopeType("location");
        t.setScopeId(5L);
        t.setClassId(3L);
        when(referenceLabelService.templateAssetSourceLabel(
                com.hnp.backendofflinefirst.domain.AssetSelectionMode.SCOPE, "location", 5L, 3L))
                .thenReturn("مکان: LOC-A · کلاس: پمپ");

        assertThat(service.buildScopeDisplaySummary(t)).isEqualTo("مکان: LOC-A · کلاس: پمپ");
    }

    @Test
    void prepopulatedEntriesHaveNoTimestampsUntilDataSaved() {
        long now = System.currentTimeMillis();
        LogSheetTemplate t = new LogSheetTemplate();
        t.setId(1L);
        t.setName("hourly");
        t.setScopeType("location");
        t.setScopeId(1L);
        t.setClassId(5L);
        t.setOperationalUnitId(10L);
        t.setCompletionWindowMinutes(60);
        t.setActive(true);

        SubFunction sf = new SubFunction();
        sf.setId(100L);
        sf.setCode("SF-1");
        sf.setTag("TAG-1");

        AssetEntry asset = new AssetEntry();
        asset.setId(50L);
        asset.setAssetCode("AST-1");
        asset.setAssetName("پمپ");
        asset.setClassId(5L);
        asset.setSubFunctionId(100L);

        when(hierarchyService.findAssetsInScope("location", 1L, 5L)).thenReturn(List.of(asset));
        when(subFunctionRepository.findAllById(Set.of(100L))).thenReturn(List.of(sf));
        when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> {
            LogSheet sheet = inv.getArgument(0);
            sheet.setId(99L);
            return sheet;
        });

        service.generateAt(t, GenerationMode.MANUAL, 1L, now, now);

        ArgumentCaptor<java.util.List<LogSheetEntry>> captor = ArgumentCaptor.forClass(java.util.List.class);
        verify(logSheetEntryRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(captor.getValue().get(0).getCreatedAt()).isNull();
        assertThat(captor.getValue().get(0).getUpdatedAt()).isNull();
        assertThat(captor.getValue().get(0).getAssetId()).isEqualTo(50L);
        assertThat(captor.getValue().get(0).getNfcTagId()).isEqualTo("TAG-1");
    }

    @Test
    void generateFromTemplateAndPreviewResolveSameScopedAssets() {
        long now = System.currentTimeMillis();
        LogSheetTemplate t = new LogSheetTemplate();
        t.setId(1L);
        t.setName("pumps");
        t.setScopeType("system");
        t.setScopeId(20L);
        t.setClassId(5L);
        t.setOperationalUnitId(10L);
        t.setActive(true);

        SubFunction sf = new SubFunction();
        sf.setId(100L);
        sf.setCode("SF-1");
        sf.setTag("TAG-1");

        AssetEntry a1 = new AssetEntry();
        a1.setId(50L);
        a1.setAssetCode("AST-1");
        a1.setAssetName("پمپ ۱");
        a1.setClassId(5L);
        a1.setSubFunctionId(100L);

        AssetEntry a2 = new AssetEntry();
        a2.setId(51L);
        a2.setAssetCode("AST-2");
        a2.setAssetName("پمپ ۲");
        a2.setClassId(5L);
        a2.setSubFunctionId(100L);

        when(hierarchyService.findAssetsInScope("system", 20L, 5L)).thenReturn(List.of(a1, a2));
        when(subFunctionRepository.findAllById(Set.of(100L))).thenReturn(List.of(sf));
        when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> {
            LogSheet sheet = inv.getArgument(0);
            sheet.setId(99L);
            return sheet;
        });

        var preview = service.listAssetsInScope(t);
        service.generateFromTemplate(t, GenerationMode.MANUAL, 1L, now);

        ArgumentCaptor<java.util.List<LogSheetEntry>> captor = ArgumentCaptor.forClass(java.util.List.class);
        verify(logSheetEntryRepository).saveAll(captor.capture());

        assertThat(preview).extracting(r -> r.getAssetCode()).containsExactly("AST-1", "AST-2");
        assertThat(captor.getValue()).extracting(LogSheetEntry::getAssetId).containsExactly(50L, 51L);
        verify(hierarchyService, org.mockito.Mockito.times(2)).findAssetsInScope("system", 20L, 5L);
    }

    @Test
    void generateAtCapturesFieldDefinitionSnapshot() {
        long now = System.currentTimeMillis();
        LogSheetTemplate t = new LogSheetTemplate();
        t.setId(1L);
        t.setName("pumps");
        t.setScopeType("location");
        t.setScopeId(1L);
        t.setClassId(5L);
        t.setOperationalUnitId(10L);
        t.setCompletionWindowMinutes(60);
        t.setActive(true);

        FieldDefinitionSnapshot snap = new FieldDefinitionSnapshot();
        snap.setClassId(5L);
        snap.setKey("temp");
        // The scope resolves to no assets, so the per-asset capture finds no classes and the
        // template's own class is the fallback — an empty round still freezes the form it was
        // meant to carry. See LogSheetGenerationService.generateAt.
        when(fieldDefinitionsService.captureSnapshot(anyCollection())).thenReturn(List.of());
        when(fieldDefinitionsService.captureSnapshot(5L)).thenReturn(List.of(snap));
        lenient().when(hierarchyService.findAssetsInScope(any(), any(), any())).thenReturn(List.of());
        when(logSheetRepository.save(any(LogSheet.class))).thenAnswer(inv -> {
            LogSheet sheet = inv.getArgument(0);
            sheet.setId(99L);
            return sheet;
        });

        LogSheet created = service.generateAt(t, GenerationMode.MANUAL, 1L, now, now);

        assertThat(created.getFieldDefinitionsSnapshot()).containsExactly(snap);
        verify(fieldDefinitionsService).captureSnapshot(eq(5L));
    }
}
