package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.controller.LogSheetController;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.dto.AssetCardDto;
import com.hnp.backendofflinefirst.dto.LogSheetEntryDto;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.UnitOperator;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UnitOperatorRepository;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.AssetCardService;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.LogSheetBundleService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import com.hnp.backendofflinefirst.util.DateUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The asset card (V57) beside every asset being filled: criticality, status, live alarms with
 * another unit's alarm reduced to its parameter and severity, and the last accepted rounds.
 */
@Transactional
@WithAppUser(authorities = {"GET:/api/log-sheets/{id}/bundle", "GET:/asset-entries", "CAP:TABLET_ASSET_HISTORY"})
class AssetCardIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long VIEWER_ID = 1L;

    @Autowired AssetCardService cards;
    @Autowired LogSheetBundleService bundles;
    @Autowired LogSheetController mobileSheets;
    @Autowired AppSettingsService settings;
    @Autowired DateUtils dateUtils;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired UnitOperatorRepository unitOperatorRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired LogSheetRepository logSheetRepository;
    @Autowired LogSheetEntryRepository entryRepository;
    @Autowired com.hnp.backendofflinefirst.service.alarm.AlarmService alarmService;
    @Autowired com.hnp.backendofflinefirst.repository.FormDefinitionRepository formDefinitionRepository;
    @Autowired com.hnp.backendofflinefirst.repository.FormSubmissionRepository formSubmissionRepository;
    @Autowired com.hnp.backendofflinefirst.repository.FormParameterReadingRepository formReadingRepository;
    @Autowired com.hnp.backendofflinefirst.service.AssetParameterReportService parameterReport;
    @Autowired com.hnp.backendofflinefirst.service.AssetHistoryViewService historyView;

    OperationalUnit mine;
    OperationalUnit theirs;
    AssetEntry pump;
    AssetEntry other;
    LogSheet current;
    List<LogSheet> accepted;
    Long ruleId;

    @BeforeEach
    void seed() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        mine = unit("OU-CARD-A-" + suffix);
        theirs = unit("OU-CARD-B-" + suffix);
        UnitOperator link = new UnitOperator();
        link.setUnitId(mine.getId());
        link.setUserId(VIEWER_ID);
        unitOperatorRepository.saveAndFlush(link);

        AssetClass pumps = new AssetClass();
        pumps.setName("CardPump-" + suffix);
        pumps.setCreatedAt(1L);
        pumps.setUpdatedAt(1L);
        pumps = assetClassRepository.save(pumps);
        Long location = location("LOC-CARD-" + suffix, List.of(mine.getId()));
        pump = asset("P-CARD-" + suffix, pumps.getId(), location, "CRITICAL", "در سرویس");
        other = asset("Q-CARD-" + suffix, pumps.getId(), location, null, null);

        accepted = new java.util.ArrayList<>();
        for (int round = 1; round <= 4; round++) {
            Map<String, Object> values = new LinkedHashMap<>();
            values.put("temp", round * 10);
            values.put("mode", "AUTO");
            values.put("photo", Map.of("type", "attachment", "ids", List.of("f-" + round)));
            accepted.add(sheet(round * 1_000L, LogSheetStatus.SUBMITTED, values,
                    round == 4 ? "DANGER" : "OK", round == 4 ? List.of("temp") : null));
        }
        ruleId = jdbc.queryForObject("""
                INSERT INTO alarm_rules (scope, name, trigger_severity, consecutive_readings, clear_after_readings,
                    priority, expected_action, active, created_at, updated_at)
                VALUES ('FIELDS', ?, 'WARNING', 1, 1, 'MEDIUM', 'بررسی', true, 1, 1) RETURNING id
                """, Long.class, "card-rule-" + suffix);
        sheet(9_000L, LogSheetStatus.CANCELLED, Map.of("temp", 888), null, null);
        current = sheet(10_000L, LogSheetStatus.IN_PROGRESS, Map.of("temp", 999), null, null);
    }

    // ------------------------------------------------------------------ the card

    @Test
    @DisplayName("the last three accepted rounds, newest first, never the round being filled")
    void theCardCarriesTheRecentRounds() {
        AssetCardDto card = cards.cardsFor(List.of(pump.getId()), current.getId()).get(pump.getId());

        assertThat(card.criticality()).isEqualTo("CRITICAL");
        assertThat(card.operationalStatus()).isEqualTo("در سرویس");
        assertThat(card.asOf()).isCloseTo(System.currentTimeMillis(), org.assertj.core.data.Offset.offset(60_000L));
        assertThat(card.alarmLevel()).isEqualTo("NORMAL");
        assertThat(card.alarms()).isNull();
        assertThat(card.recentRounds()).extracting(AssetCardDto.RecentRound::acceptedAt)
                .containsExactly(4_000L, 3_000L, 2_000L);
        AssetCardDto.RecentRound newest = card.recentRounds().getFirst();
        assertThat(newest.logSheetId()).isEqualTo(accepted.get(3).getId());
        // jsonb stores keys in its own order; the panel orders columns by the field list, not by this map.
        assertThat(newest.values()).containsOnly(Map.entry("temp", "40"), Map.entry("mode", "AUTO"));
        assertThat(newest.maxSeverity()).isEqualTo("DANGER");
        assertThat(newest.breachedFields()).containsExactly("temp");
        assertThat(card.recentRounds().get(1).breachedFields()).isNull();
    }

    @Test
    void anAssetWithNoHistoryHasAnEmptyListAndNoCriticality() {
        AssetCardDto card = cards.cardsFor(List.of(other.getId()), current.getId()).get(other.getId());
        assertThat(card.criticality()).isNull();
        assertThat(card.operationalStatus()).isNull();
        assertThat(card.recentRounds()).isEmpty();
    }

    @Test
    void zeroRoundsKeepsTheCardWithoutHistory() {
        settings.saveAssetCardRecentRounds(0);
        AssetCardDto card = cards.cardsFor(List.of(pump.getId()), current.getId()).get(pump.getId());
        assertThat(card.recentRounds()).isNull();
        assertThat(card.criticality()).isEqualTo("CRITICAL");
    }

    @Test
    void theCountIsBoundedWhateverTheRowHolds() {
        jdbc.update("UPDATE app_settings SET value = '500' WHERE setting_key = 'asset_card.recent_rounds'");
        assertThat(settings.getAssetCardRecentRounds()).isEqualTo(AppSettingsService.MAX_ASSET_CARD_RECENT_ROUNDS);
        assertThatThrownBy(() -> settings.saveAssetCardRecentRounds(11)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> settings.saveAssetCardRecentRounds(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------------ alarms

    @Test
    @DisplayName("another unit's alarm shows its parameter and severity only")
    void anotherUnitsAlarmIsReduced() {
        alarm(pump, 101L, "temp", "دما", "DANGER", "OPEN", theirs.getId(), "95", "خاموش کنید");
        alarm(pump, 102L, "amp", "جریان", "WARNING", "ACKNOWLEDGED", mine.getId(), "41", "بررسی یاتاقان");
        alarm(pump, 103L, "vib", "ارتعاش", "DANGER", "CLOSED", mine.getId(), "9", "x");

        AssetCardDto card = cards.cardsFor(List.of(pump.getId()), current.getId()).get(pump.getId());

        assertThat(card.alarmLevel()).isEqualTo("DANGER");
        assertThat(card.alarms()).hasSize(2);
        AssetCardDto.LiveAlarm foreign = card.alarms().getFirst();
        assertThat(foreign.fieldKey()).isEqualTo("temp");
        assertThat(foreign.severity()).isEqualTo("DANGER");
        assertThat(foreign.restricted()).isTrue();
        assertThat(foreign.alarmId()).isNull();
        assertThat(foreign.lastValue()).isNull();
        assertThat(foreign.expectedAction()).isNull();
        assertThat(foreign.state()).isNull();

        AssetCardDto.LiveAlarm own = card.alarms().get(1);
        assertThat(own.restricted()).isFalse();
        assertThat(own.alarmId()).isNotNull();
        assertThat(own.state()).isEqualTo("ACKNOWLEDGED");
        assertThat(own.lastValue()).isEqualTo("41");
        assertThat(own.expectedAction()).isEqualTo("بررسی یاتاقان");
    }

    @Test
    @WithAppUser(authorities = {"GET:/api/log-sheets/{id}/bundle", "CAP:SCOPE_PLANT_WIDE"})
    void aPlantWideViewerSeesEveryAlarmWhole() {
        alarm(pump, 101L, "temp", "دما", "DANGER", "OPEN", theirs.getId(), "95", "خاموش کنید");
        AssetCardDto card = cards.cardsFor(List.of(pump.getId()), current.getId()).get(pump.getId());
        assertThat(card.alarms().getFirst().restricted()).isFalse();
        assertThat(card.alarms().getFirst().expectedAction()).isEqualTo("خاموش کنید");
    }

    @Test
    void theRegisterLevelIsOneQueryForThePage() {
        alarm(pump, 102L, "amp", "جریان", "WARNING", "OPEN", mine.getId(), "41", "x");
        assertThat(cards.alarmLevels(List.of(pump.getId(), other.getId())))
                .containsEntry(pump.getId(), "WARNING").containsEntry(other.getId(), "NORMAL");
    }

    @Test
    @WithAppUser(authorities = {"GET:/alarms"})
    @DisplayName("the alarm list narrows to one asset and never past the reader's units")
    void theAlarmListNarrowsToOneAssetWithinScope() throws Exception {
        alarm(pump, 101L, "temp", "دما", "DANGER", "OPEN", theirs.getId(), "95", "x");
        alarm(pump, 102L, "amp", "جریان", "WARNING", "OPEN", mine.getId(), "41", "x");
        alarm(other, 103L, "vib", "ارتعاش", "WARNING", "OPEN", mine.getId(), "7", "x");

        var page = alarmService.findVisible(new com.hnp.backendofflinefirst.domain.AlarmListFilter("LIVE", null, pump.getId(), null),
                org.springframework.data.domain.PageRequest.of(0, 20));
        assertThat(page.getContent()).extracting(com.hnp.backendofflinefirst.entity.Alarm::getFieldKey)
                .containsExactly("amp");

        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/alarms").param("assetId", String.valueOf(pump.getId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-asset-filter")))
                .andExpect(content().string(containsString("name=\"assetId\"")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("ارتعاش"))));
    }

    @Test
    @WithAppUser(authorities = {"GET:/alarms", "GET:/maintenance-needs"})
    @DisplayName("the asset picker of the alarm and need lists offers only assets in the reader's scope")
    void theAssetPickerStaysInsideTheReadersScope() throws Exception {
        AssetEntry stranger = asset("S-PICK-" + UUID.randomUUID().toString().substring(0, 6),
                pump.getClassId(), location("LOC-PICK-" + UUID.randomUUID().toString().substring(0, 6), List.of()),
                null, null);
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (String list : List.of("/alarms", "/maintenance-needs")) {
            mvc.perform(get(list + "/options/assets").param("q", pump.getAssetCode()))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("\"value\":\"" + pump.getId() + "\"")));
            mvc.perform(get(list + "/options/assets").param("q", stranger.getAssetCode()))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString(stranger.getAssetCode()))));
            // No alarm or need on the pump yet: the picker still names the chosen asset.
            mvc.perform(get(list).param("assetId", String.valueOf(pump.getId())))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString(pump.getAssetCode() + " — ")));
            // One the reader may not see shows only its id.
            mvc.perform(get(list).param("assetId", String.valueOf(stranger.getId())))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("#" + stranger.getId())))
                    .andExpect(content().string(not(containsString(stranger.getAssetCode()))));
        }
    }

    // ------------------------------------------------------------------ the bundle and history

    @Test
    void theBundleCarriesTheCardOnTheEntry() {
        LogSheetEntryDto entry = bundles.buildFullBundle(current).getEntries().stream()
                .filter(row -> pump.getId().equals(row.getAssetId())).findFirst().orElseThrow();
        assertThat(entry.getAssetCard()).isNotNull();
        assertThat(entry.getAssetCard().recentRounds()).hasSize(3);
    }

    /** V83. The alarm stays: hiding history must never hide what is wrong with the asset now. */
    private void assertNoHistoryOnTheTablet() {
        alarm(pump, 101L, "temp", "دما", "DANGER", "OPEN", mine.getId(), "95", "خاموش کنید");
        LogSheetEntryDto entry = bundles.buildFullBundle(current).getEntries().stream()
                .filter(row -> pump.getId().equals(row.getAssetId())).findFirst().orElseThrow();
        AssetCardDto card = entry.getAssetCard();
        assertThat(card.recentRounds()).isNull();
        assertThat(card.recentFilings()).isNull();
        assertThat(card.historyMaxRounds()).isZero();
        assertThat(entry.getPreviousReadings()).isNull();
        assertThat(card.alarmLevel()).isEqualTo("DANGER");
        assertThat(card.alarms()).hasSize(1);
        assertThat(card.criticality()).isEqualTo("CRITICAL");
        assertThatThrownBy(() -> mobileSheets.assetHistory(current.getId(), pump.getId(), null, null, null, null, 2))
                .isInstanceOf(AccessDeniedException.class);
        // The panel's card is not the tablet's.
        assertThat(cards.cardsFor(List.of(pump.getId()), current.getId()).get(pump.getId()).recentRounds()).hasSize(3);
    }

    @Test
    @DisplayName("the site's switch hides history from a user who holds the capability (V83)")
    void theSwitchHidesHistoryFromEveryTablet() {
        LogSheetEntryDto before = bundles.buildFullBundle(current).getEntries().stream()
                .filter(row -> pump.getId().equals(row.getAssetId())).findFirst().orElseThrow();
        assertThat(before.getPreviousReadings().get("temp")).startsWith("40");
        settings.saveTabletAssetHistoryEnabled(false);
        assertNoHistoryOnTheTablet();
    }

    @Test
    @WithAppUser(authorities = {"GET:/api/log-sheets/{id}/bundle"})
    @DisplayName("a role without the capability sees no history while the switch is on (V83)")
    void aRoleWithoutTheCapabilitySeesNoHistory() {
        assertThat(settings.isTabletAssetHistoryEnabled()).isTrue();
        assertNoHistoryOnTheTablet();
    }

    @Test
    @DisplayName("more history pages strictly older rounds, then stops")
    void historyPagesWithAKeysetCursor() {
        var first = mobileSheets.assetHistory(current.getId(), pump.getId(), null, null, null, null, 2).getBody();
        assertThat(first.rounds()).extracting(AssetCardDto.RecentRound::acceptedAt).containsExactly(4_000L, 3_000L);
        assertThat(first.next()).isEqualTo(new AssetCardDto.Cursor(3_000L, accepted.get(2).getId()));

        var second = mobileSheets.assetHistory(current.getId(), pump.getId(),
                first.next().beforeAt(), first.next().beforeSheetId(), null, null, 2).getBody();
        assertThat(second.rounds()).extracting(AssetCardDto.RecentRound::acceptedAt).containsExactly(2_000L, 1_000L);
        assertThat(second.next()).isNull();
    }

    @Test
    @DisplayName("more history stops at the ceiling counted from the newest round, and says so (V66)")
    void historyStopsAtTheCeilingCountedFromTheNewestRound() {
        settings.saveAssetCardRecentRounds(2);
        settings.saveAssetCardHistoryMaxRounds(3, 2);
        AssetCardDto card = cards.cardsFor(List.of(pump.getId()), current.getId()).get(pump.getId());
        assertThat(card.historyMaxRounds()).isEqualTo(3);

        // From the card's last round: only the third newest is inside the ceiling; the fourth is not.
        AssetCardDto.RecentRound lastOnCard = card.recentRounds().getLast();
        var page = mobileSheets.assetHistory(current.getId(), pump.getId(),
                lastOnCard.acceptedAt(), lastOnCard.logSheetId(), null, null, null).getBody();
        assertThat(page.rounds()).extracting(AssetCardDto.RecentRound::acceptedAt).containsExactly(2_000L);
        assertThat(page.next()).isNull();
        assertThat(page.maxRounds()).isEqualTo(3);
        assertThat(page.limitReached()).isTrue();

        // A cursor of the client's own making cannot reach past the ceiling either.
        var crafted = mobileSheets.assetHistory(current.getId(), pump.getId(), 1_500L, Long.MAX_VALUE, null, null, null).getBody();
        assertThat(crafted.rounds()).isEmpty();
        assertThat(crafted.limitReached()).isTrue();
    }

    @Test
    void theCeilingIsNeverBelowTheCardAndARoundOnlyHistoryIsNotLimited() {
        assertThatThrownBy(() -> settings.saveAssetCardHistoryMaxRounds(2, 3))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> settings.saveAssetCardHistoryMaxRounds(101, 3))
                .isInstanceOf(IllegalArgumentException.class);
        // A row lowered by hand below the card's count reads as the card's count.
        jdbc.update("UPDATE app_settings SET value = '1' WHERE setting_key = 'asset_card.history_max_rounds'");
        assertThat(settings.getAssetCardHistoryMaxRounds()).isEqualTo(settings.getAssetCardRecentRounds());

        settings.saveAssetCardHistoryMaxRounds(10, 3);
        var all = mobileSheets.assetHistory(current.getId(), pump.getId(), null, null, null, null, null).getBody();
        assertThat(all.rounds()).hasSize(4);
        assertThat(all.limitReached()).isNull();
    }

    @Test
    void historyIsRefusedForAnAssetTheRoundDoesNotName() {
        AssetEntry stranger = asset("S-CARD-" + UUID.randomUUID().toString().substring(0, 6),
                pump.getClassId(), location("LOC-S-" + UUID.randomUUID().toString().substring(0, 6), List.of()),
                null, null);
        assertThatThrownBy(() -> mobileSheets.assetHistory(current.getId(), stranger.getId(), null, null, null, null, null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void theRecentRoundsQueryReadsOneBoundedIndexScanPerAsset() {
        // A test table of a dozen rows is cheaper to scan than to probe; switching the scan off asks
        // whether the index can serve the query at all, which is what a large table depends on.
        jdbc.execute("SET LOCAL enable_seqscan = off");
        String plan = String.join("\n", jdbc.queryForList("EXPLAIN " + recentRoundsSql(), String.class));
        assertThat(plan).contains("idx_entries_accepted_history");
    }

    // ------------------------------------------------------------------ form readings (2026-12-13)

    @Test
    @DisplayName("the card carries the accepted filings beside the rounds; a withdrawn sample is not one")
    void theCardCarriesTheRecentFilings() {
        var filing = filing("بازدید ارتعاش", 3_500L);
        sample(filing, pump, "temp", "دما", "35", 35.0, "WARNING", 3_500L, true);
        sample(filing, pump, "mode", "حالت", "AUTO", null, "OK", 3_500L, true);
        var withdrawn = filing("فرم باطل", 5_000L);
        sample(withdrawn, pump, "temp", "دما", "50", 50.0, "OK", 5_000L, false);

        AssetCardDto card = cards.cardsFor(List.of(pump.getId(), other.getId()), current.getId()).get(pump.getId());

        assertThat(card.recentRounds()).hasSize(3);
        assertThat(card.recentFilings()).singleElement().satisfies(recent -> {
            assertThat(recent.formSubmissionId()).isEqualTo(filing.getId());
            assertThat(recent.readAt()).isEqualTo(3_500L);
            assertThat(recent.formTitle()).isEqualTo("بازدید ارتعاش");
            assertThat(recent.maxSeverity()).isEqualTo("WARNING");
            assertThat(recent.breachedFields()).containsExactly("temp");
            assertThat(recent.values()).containsEntry("temp", "35").containsEntry("mode", "AUTO");
        });
        assertThat(cards.cardsFor(List.of(other.getId()), current.getId()).get(other.getId()).recentFilings()).isNull();
    }

    @Test
    @DisplayName("more history from both sources: one order, one ceiling, a cursor that may be a filing")
    void historyFromBothSourcesSharesOneOrderAndOneCeiling() {
        var mid = filing("فرم میانی", 2_500L);
        sample(mid, pump, "temp", "دما", "25", 25.0, "OK", 2_500L, true);
        var tie = filing("فرم هم‌زمان", 3_000L);
        sample(tie, pump, "temp", "دما", "30.5", 30.5, "DANGER", 3_000L, true);

        // Round-only history is unchanged: no filings field at all.
        var rounds = mobileSheets.assetHistory(current.getId(), pump.getId(), null, null, null, null, null).getBody();
        assertThat(rounds.rounds()).hasSize(4);
        assertThat(rounds.filings()).isNull();

        var first = mobileSheets.assetHistory(current.getId(), pump.getId(), null, null, null, "all", 3).getBody();
        assertThat(first.rounds()).extracting(AssetCardDto.RecentRound::acceptedAt).containsExactly(4_000L, 3_000L);
        // At one instant a round comes before a filing, so the page ends on the filing.
        assertThat(first.filings()).extracting(AssetCardDto.RecentFiling::formSubmissionId).containsExactly(tie.getId());
        assertThat(first.next()).isEqualTo(new AssetCardDto.Cursor(3_000L, null, tie.getId()));

        var second = mobileSheets.assetHistory(current.getId(), pump.getId(), first.next().beforeAt(),
                first.next().beforeSheetId(), first.next().beforeFilingId(), "all", 3).getBody();
        assertThat(second.filings()).extracting(AssetCardDto.RecentFiling::readAt).containsExactly(2_500L);
        assertThat(second.rounds()).extracting(AssetCardDto.RecentRound::acceptedAt).containsExactly(2_000L, 1_000L);
        assertThat(second.next()).isNull();

        var forms = mobileSheets.assetHistory(current.getId(), pump.getId(), null, null, null, "form", null).getBody();
        assertThat(forms.rounds()).isEmpty();
        assertThat(forms.filings()).extracting(AssetCardDto.RecentFiling::readAt).containsExactly(3_000L, 2_500L);

        // The ceiling counts occasions of both kinds from the newest.
        settings.saveAssetCardRecentRounds(2);
        settings.saveAssetCardHistoryMaxRounds(3, 2);
        var capped = mobileSheets.assetHistory(current.getId(), pump.getId(), null, null, null, "all", null).getBody();
        assertThat(capped.rounds()).hasSize(2);
        assertThat(capped.filings()).hasSize(1);
        assertThat(capped.limitReached()).isTrue();
    }

    @Test
    @DisplayName("the parameter report and the asset history read filings with their source, and rounds without")
    void theReportsReadFilingsBesideRoundsWithTheirSource() {
        var filing = filing("بازدید ارتعاش", 3_500L);
        sample(filing, pump, "TEMP", "دمای بدنه", "35", 35.0, "DANGER", 3_500L, true);
        var withdrawn = filing("فرم باطل", 3_700L);
        sample(withdrawn, pump, "temp", "دما", "99", 99.0, "OK", 3_700L, false);

        var all = parameterReport.buildValueHistoryPage(pump.getId(), null, null, null,
                com.hnp.backendofflinefirst.domain.ReadingSource.ALL, org.springframework.data.domain.PageRequest.of(0, 2));
        assertThat(all.getTotalElements()).isEqualTo(5);
        assertThat(all.getContent()).first().satisfies(row -> {
            assertThat(row.recordedAt()).isEqualTo(4_000L);
            assertThat(row.fromForm()).isFalse();
        });
        // Newest first across both: the round at 4 000, then the filing at 3 500, then older rounds.
        var page2 = parameterReport.buildValueHistoryPage(pump.getId(), null, null, null,
                com.hnp.backendofflinefirst.domain.ReadingSource.ALL, org.springframework.data.domain.PageRequest.of(1, 2));
        assertThat(page2.getContent()).noneMatch(row -> row.fromForm())
                .extracting(row -> row.recordedAt()).containsOnly(3_000L, 2_000L);
        assertThat(all.getContent()).filteredOn(row -> row.fromForm()).singleElement().satisfies(row -> {
            assertThat(row.formSubmissionId()).isEqualTo(filing.getId());
            assertThat(row.templateName()).isEqualTo("بازدید ارتعاش");
            assertThat(row.severity().name()).isEqualTo("DANGER");
            assertThat(row.displayValue()).isEqualTo("35");
        });

        var formsOnly = parameterReport.buildValueHistoryPage(pump.getId(), "temp", 3_000L, null,
                com.hnp.backendofflinefirst.domain.ReadingSource.FORM, org.springframework.data.domain.PageRequest.of(0, 20));
        assertThat(formsOnly.getContent()).extracting(row -> row.formSubmissionId()).containsExactly(filing.getId());
        assertThat(parameterReport.countSubmittedReadings(pump.getId(), null, null,
                com.hnp.backendofflinefirst.domain.ReadingSource.ROUND)).isEqualTo(4);
        assertThat(parameterReport.countSubmittedReadings(pump.getId(), null, null,
                com.hnp.backendofflinefirst.domain.ReadingSource.FORM)).isEqualTo(1);

        var chart = parameterReport.buildChartSeries(pump.getId(), "temp", null, null,
                com.hnp.backendofflinefirst.domain.ReadingSource.ALL);
        // No field definition on this class: the chart is refused as before, whatever the source.
        assertThat(chart).isEmpty();

        var timeline = historyView.timeline(pump.getId(), 50, com.hnp.backendofflinefirst.domain.ReadingSource.FORM);
        assertThat(timeline).singleElement().satisfies(event -> {
            assertThat(event.fromForm()).isTrue();
            assertThat(event.formSubmissionId()).isEqualTo(filing.getId());
            assertThat(event.logSheetTitle()).isEqualTo("بازدید ارتعاش");
            assertThat(event.changeType()).isEqualTo("DANGER");
        });
        assertThat(historyView.timeline(pump.getId(), 50, com.hnp.backendofflinefirst.domain.ReadingSource.ROUND))
                .noneMatch(event -> event.fromForm());
    }

    @Test
    void theRecentFilingsAndHistoryQueriesReadTheFormHistoryIndex() throws Exception {
        jdbc.execute("SET LOCAL enable_seqscan = off");
        String card = com.hnp.backendofflinefirst.repository.FormParameterReadingRepository.class
                .getMethod("findRecentFilingsForAssets", Long[].class, int.class)
                .getAnnotation(org.springframework.data.jpa.repository.Query.class).value()
                .replace(":assetIds", "ARRAY[" + pump.getId() + "," + other.getId() + "]")
                .replace(":perAsset", "3");
        assertThat(String.join("\n", jdbc.queryForList("EXPLAIN " + card, String.class)))
                .contains("idx_form_parameter_readings_asset_history");
        String occasions = com.hnp.backendofflinefirst.repository.FormParameterReadingRepository.OCCASIONS
                .replace("CAST(:rounds AS boolean)", "false").replace("CAST(:forms AS boolean)", "true")
                .replace(":assetId", String.valueOf(pump.getId()))
                .replace("CAST(:fromAt AS bigint)", "CAST(NULL AS bigint)")
                .replace("CAST(:toAt AS bigint)", "CAST(NULL AS bigint)")
                .replace("CAST(:fieldKey AS text)", "CAST(NULL AS text)");
        assertThat(String.join("\n", jdbc.queryForList("EXPLAIN " + occasions, String.class)))
                .contains("idx_form_parameter_readings_asset");
    }

    private com.hnp.backendofflinefirst.entity.FormSubmission filing(String title, long at) {
        var definition = new com.hnp.backendofflinefirst.entity.FormDefinition();
        definition.setCode("card-" + UUID.randomUUID());
        definition.setTitle(title);
        definition.setActive(true);
        definition.setCreatedAt(at);
        definition.setUpdatedAt(at);
        definition = formDefinitionRepository.saveAndFlush(definition);
        var submission = new com.hnp.backendofflinefirst.entity.FormSubmission();
        submission.setFormDefinitionId(definition.getId());
        submission.setStatus(com.hnp.backendofflinefirst.domain.FormSubmissionStatus.SUBMITTED);
        submission.setReporterUnitId(mine.getId());
        submission.setSubjectUnitId(mine.getId());
        submission.setSource(com.hnp.backendofflinefirst.domain.ActionSource.WEB);
        submission.setReportedByName("رضا");
        submission.setCreatedAt(at);
        submission.setUpdatedAt(at);
        submission.setSubmittedAt(at);
        return formSubmissionRepository.saveAndFlush(submission);
    }

    private void sample(com.hnp.backendofflinefirst.entity.FormSubmission filing, AssetEntry asset, String key,
                        String label, String text, Double number, String severity, long at, boolean active) {
        var sample = new com.hnp.backendofflinefirst.entity.FormParameterReading();
        sample.setFormSubmissionId(filing.getId());
        sample.setAssetId(asset.getId());
        sample.setAssetName(asset.getAssetName());
        sample.setFieldDefinitionId(1L);
        sample.setFieldKey(key);
        sample.setFieldLabel(label);
        sample.setDataType(number == null ? "select" : "number");
        sample.setValueText(text);
        sample.setNumericValue(number);
        sample.setSeverity(severity);
        sample.setReadAt(at);
        sample.setOperationalUnitId(mine.getId());
        sample.setActive(active);
        formReadingRepository.saveAndFlush(sample);
    }

    // ------------------------------------------------------------------ the panel

    @Test
    void theRegisterShowsAnOpenAlarm() throws Exception {
        alarm(pump, 101L, "temp", "دما", "DANGER", "OPEN", mine.getId(), "95", "x");
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/asset-entries").param("q", pump.getAssetCode()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-alarm-level=\"DANGER\"")))
                // No GET:/alarms: the badge is a plain badge, never a link the viewer cannot follow.
                .andExpect(content().string(not(containsString("/alarms?assetId=" + pump.getId()))));
    }

    @Test
    @DisplayName("«وضعیت جاری»: open alarms, live needs and a condition, counted; a quiet asset is quiet")
    void theStatusMarksCountWhatIsLiveOnEachAsset() throws Exception {
        alarm(pump, 101L, "temp", "دما", "DANGER", "OPEN", mine.getId(), "95", "x");
        alarm(pump, 102L, "bar", "فشار", "WARNING", "OPEN", theirs.getId(), "9", "x");
        alarm(other, 103L, "temp", "دما", "WARNING", "CLOSED", mine.getId(), "70", "x");
        Long alarmId = jdbc.queryForObject("SELECT max(id) FROM alarms WHERE asset_id = ?", Long.class, pump.getId());
        jdbc.update("""
                INSERT INTO asset_maintenance_needs (asset_id, need_type_code, need_type_label, priority, state,
                    operational_unit_id, alarm_id, raised_at, created_at, updated_at)
                VALUES (?, 'LUB', 'روانکاری', 'HIGH', 'OPEN', ?, ?, 1, 1, 1)
                """, pump.getId(), mine.getId(), alarmId);
        jdbc.update("""
                INSERT INTO asset_maintenance_needs (asset_id, need_type_code, need_type_label, priority, state,
                    operational_unit_id, alarm_id, raised_at, created_at, updated_at, closed_at, close_note, close_reason)
                VALUES (?, 'OLD', 'قدیمی', 'LOW', 'DONE', ?, ?, 1, 1, 1, 2, 'انجام شد', 'DONE')
                """, pump.getId(), mine.getId(), alarmId);

        var marks = cards.marksFor(List.of(pump.getId(), other.getId()));

        assertThat(marks.get(pump.getId()).alarmLevel()).isEqualTo("DANGER");
        assertThat(marks.get(pump.getId()).alarmCount())
                .as("another unit's alarm is counted: the card already shows it, restricted")
                .isEqualTo(2);
        assertThat(marks.get(pump.getId()).needCount()).as("a closed need is not live").isEqualTo(1);
        assertThat(marks.get(other.getId()).quiet()).as("a closed alarm is not live").isTrue();

        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String html = mvc.perform(get("/asset-entries").param("q", "CARD-"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("وضعیت جاری").contains("data-mark=\"need\"").contains("data-asset-marks=\"quiet\"")
                // No GET:/maintenance-needs: a plain badge, never a link the viewer cannot follow.
                .doesNotContain("/maintenance-needs?assetId=");
    }

    @Test
    void theRegisterFilterKeepsOnlyAssetsWithALiveAlarmInAUnitScope() throws Exception {
        assertLiveAlarmFilter();
    }

    @Test
    @WithAppUser(authorities = {"GET:/asset-entries", "GET:/alarms", "CAP:SCOPE_PLANT_WIDE"})
    void theRegisterFilterKeepsOnlyAssetsWithALiveAlarmPlantWide() throws Exception {
        String html = assertLiveAlarmFilter();
        // With GET:/alarms the badge itself is the link to this asset's alarms.
        assertThat(html).contains("/alarms?assetId=" + pump.getId());
    }

    @Test
    @DisplayName("«تنظیمات اختصاصی» keeps the assets with their own rule, band or parameters, and the badge opens the rule page")
    @WithAppUser(authorities = {"GET:/asset-entries", "GET:/alarm-rules", "CAP:SCOPE_PLANT_WIDE"})
    void theRegisterFiltersAssetsWithSettingsOfTheirOwn() throws Exception {
        jdbc.update("""
                INSERT INTO alarm_rules (scope, asset_id, name, trigger_severity, consecutive_readings,
                    clear_after_readings, priority, expected_action, active, created_at, updated_at)
                VALUES ('ASSET_FIELDS', ?, ?, 'WARNING', 1, 1, 'HIGH', 'بررسی', true, 1, 1)
                """, pump.getId(), "own-" + pump.getAssetCode());
        jdbc.update("UPDATE asset_entries SET field_source = 'RANGES_ONLY', field_overrides = '{}' WHERE id = ?",
                other.getId());
        String shared = pump.getAssetCode().substring("P-".length());
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        String rule = page(mvc, shared, "rule");
        assertThat(rule).contains(pump.getAssetCode()).doesNotContain(other.getAssetCode())
                .contains("/alarm-rules/assets/" + pump.getId())
                .contains("value=\"rule\" selected=\"selected\"");
        assertThat(page(mvc, shared, "ranges")).contains(other.getAssetCode()).doesNotContain(pump.getAssetCode());
        assertThat(page(mvc, shared, "fields")).doesNotContain(other.getAssetCode()).doesNotContain(pump.getAssetCode());
        assertThat(page(mvc, shared, "any")).contains(other.getAssetCode()).contains(pump.getAssetCode());
        // An unknown value is the whole register, never an error.
        assertThat(page(mvc, shared, "nonsense")).contains(other.getAssetCode()).contains(pump.getAssetCode());
    }

    @Test
    @DisplayName("the register's extra filters are drawn once, not a second time under the bar")
    void theRegisterFiltersAreDrawnOnce() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String html = mvc.perform(get("/asset-entries")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html.split("name=\"classId\" class=\"form-select form-select-sm\"", -1)).hasSize(2);
        assertThat(html.split("name=\"alarm\"", -1)).hasSize(2);
        assertThat(html.split("name=\"own\"", -1)).hasSize(2);
    }

    @Test
    void theOwnFilterNarrowsTheSameUnitScope() throws Exception {
        jdbc.update("UPDATE asset_entries SET field_source = 'RANGES_ONLY', field_overrides = '{}' WHERE id = ?",
                other.getId());
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String shared = pump.getAssetCode().substring("P-".length());
        assertThat(page(mvc, shared, "ranges")).contains(other.getAssetCode()).doesNotContain(pump.getAssetCode());
    }

    private static String page(MockMvc mvc, String q, String own) throws Exception {
        return mvc.perform(get("/asset-entries").param("q", q).param("own", own))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    /** A live alarm on {@code pump}, a closed one on {@code other}: only the pump is listed. */
    private String assertLiveAlarmFilter() throws Exception {
        alarm(pump, 101L, "temp", "دما", "WARNING", "ACKNOWLEDGED", mine.getId(), "95", "x");
        alarm(other, 101L, "temp", "دما", "DANGER", "CLOSED", mine.getId(), "95", "x");
        String shared = pump.getAssetCode().substring("P-".length());
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        String all = mvc.perform(get("/asset-entries").param("q", shared))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(all).contains(pump.getAssetCode()).contains(other.getAssetCode());

        String live = mvc.perform(get("/asset-entries").param("q", shared).param("alarm", "live"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(live).contains(pump.getAssetCode()).doesNotContain(other.getAssetCode())
                .contains("value=\"live\" selected=\"selected\"");

        // An unknown value is the whole register, never an error.
        mvc.perform(get("/asset-entries").param("q", shared).param("alarm", "nonsense"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(other.getAssetCode())));
        return live;
    }

    // ------------------------------------------------------------------ fixture

    private String recentRoundsSql() {
        try {
            return com.hnp.backendofflinefirst.repository.LogSheetEntryRepository.class
                    .getMethod("findRecentAcceptedRounds", Long[].class, long.class, long.class, long.class, int.class)
                    .getAnnotation(org.springframework.data.jpa.repository.Query.class).value()
                    .replace(":assetIds", "ARRAY[" + pump.getId() + "," + other.getId() + "]")
                    .replace(":beforeAt", String.valueOf(Long.MAX_VALUE))
                    .replace(":beforeSheetId", String.valueOf(Long.MAX_VALUE))
                    .replace(":excludeSheetId", "-1")
                    .replace(":perAsset", "3");
        } catch (NoSuchMethodException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void alarm(AssetEntry asset, long fieldDefinitionId, String key, String label, String severity,
                       String state, Long unitId, String lastValue, String action) {
        boolean closed = "CLOSED".equals(state);
        jdbc.update("""
                INSERT INTO alarms(alarm_rule_id, asset_id, field_definition_id, field_key, field_label,
                    asset_name, operational_unit_id, state, severity, priority, trigger_severity,
                    consecutive_readings, clear_after_readings, expected_action, occurrence_count,
                    condition_met_at, first_reading_at, last_reading_at, last_value, created_at, updated_at,
                    close_reason, closed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'MEDIUM', ?, 1, 1, ?, 1, 5000, 5000, 5000, ?, 5000, 5000, ?, ?)
                """, ruleId, asset.getId(), fieldDefinitionId, key, label, asset.getAssetName(), unitId, state, severity,
                severity, action, lastValue, closed ? "RETURNED_TO_NORMAL" : null, closed ? 6000L : null);
    }

    private LogSheet sheet(long completedAt, LogSheetStatus status, Map<String, Object> values,
                           String maxSeverity, List<String> breached) {
        LogSheet sheet = new LogSheet();
        sheet.setTemplateName("کارت تجهیز");
        sheet.setOperationalUnitId(mine.getId());
        sheet.setStatus(status);
        sheet.setOrigin(GenerationMode.MANUAL);
        sheet.setCompletedAt(status == LogSheetStatus.IN_PROGRESS ? null : completedAt);
        sheet.setCreatedAt(completedAt);
        sheet.setUpdatedAt(completedAt);
        sheet = logSheetRepository.saveAndFlush(sheet);
        for (AssetEntry asset : List.of(pump, other)) {
            LogSheetEntry entry = new LogSheetEntry();
            entry.setLogSheetId(sheet.getId());
            entry.setAssetId(asset.getId());
            entry.setAssetName(asset.getAssetName());
            entry.setClassId(asset.getClassId());
            entry.setFormData(asset == pump ? new LinkedHashMap<>(values) : new LinkedHashMap<>());
            entry.setCreatedAt(completedAt);
            entry.setUpdatedAt(completedAt);
            entry = entryRepository.saveAndFlush(entry);
            if (asset == pump && maxSeverity != null) {
                jdbc.update("UPDATE log_sheet_entries SET max_severity = ?, breached_fields = CAST(? AS jsonb) WHERE id = ?",
                        maxSeverity, breached == null ? null : "[\"" + String.join("\",\"", breached) + "\"]",
                        entry.getId());
            }
        }
        return sheet;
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

    private AssetEntry asset(String code, Long classId, Long locationId, String criticality, String status) {
        SubFunction sf = new SubFunction();
        sf.setCode("SF-" + code);
        sf.setName(code);
        sf.setTag("TAG-" + code);
        sf.setCreatedAt(1L);
        sf.setUpdatedAt(1L);
        hierarchyService.applySubFunctionParent(sf, AssetHierarchyService.SCOPE_LOCATION, locationId);
        AssetEntry asset = new AssetEntry();
        asset.setAssetCode(code);
        asset.setAssetName(code);
        asset.setClassId(classId);
        asset.setSubFunctionId(hierarchyService.saveSubFunction(sf).getId());
        asset.setActive(true);
        asset.setCriticality(criticality);
        asset.setStatus(status);
        asset.setCreatedAt(1L);
        asset.setUpdatedAt(1L);
        return assetEntryRepository.saveAndFlush(asset);
    }
}
