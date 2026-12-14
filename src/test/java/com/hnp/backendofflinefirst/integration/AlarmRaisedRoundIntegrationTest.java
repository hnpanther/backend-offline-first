package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.UnitSupervisor;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UnitSupervisorRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.service.AlarmRaisedRounds;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.CustomLogSheetService;
import com.hnp.backendofflinefirst.service.CustomLogSheetService.UnitSuggestion;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import com.hnp.backendofflinefirst.util.DateUtils;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * «صدور لاگ‌شیت برای این تجهیز» (V70): an alarm opens the custom-sheet dialog on its own asset and
 * the right unit, the round it makes remembers the alarm, and each page names the other — an
 * ordinary round names no alarm at all.
 */
@Transactional
@WithAppUser(roles = "ADMIN", authorities = {
        "GET:/log-sheets", "GET:/log-sheets/{id}", "POST:/log-sheets/custom", "GET:/alarms",
        Capabilities.SCOPE_PLANT_WIDE, Capabilities.SUPERVISE_ANY_UNIT
})
class AlarmRaisedRoundIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired CustomLogSheetService customLogSheetService;
    @Autowired AlarmRaisedRounds alarmRaisedRounds;
    @Autowired LogSheetRepository logSheetRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired UserRepository userRepository;
    @Autowired UnitSupervisorRepository unitSupervisorRepository;
    @Autowired EntityManager entityManager;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;

    String stamp;
    OperationalUnit unitA;
    OperationalUnit unitB;
    OperationalUnit unitC;
    AssetEntry pump;
    AssetEntry fan;

    @BeforeEach
    void seed() {
        stamp = Long.toString(System.nanoTime(), 36).toUpperCase();
        unitA = unit("OU-AR-A-" + stamp);
        unitB = unit("OU-AR-B-" + stamp);
        unitC = unit("OU-AR-C-" + stamp);
        AssetClass pumps = new AssetClass();
        pumps.setName("AR pumps " + stamp);
        pumps.setCreatedAt(1L);
        pumps.setUpdatedAt(1L);
        pumps = assetClassRepository.save(pumps);
        // Both assets sit under a location of unit A only.
        Long locationA = location("LOC-AR-A-" + stamp, List.of(unitA.getId()));
        pump = asset("ARP" + stamp, "پمپ تغذیه", pumps.getId(), locationA);
        fan = asset("ARF" + stamp, "فن خنک‌کن", pumps.getId(), locationA);
        entityManager.flush();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ which unit the dialog opens on

    @Test
    void anUnrestrictedSupervisorOpensOnTheAlarmsUnitWhenItHoldsTheAsset() {
        Long alarmId = alarm(unitA);
        UnitSuggestion s = customLogSheetService.suggestUnitForAsset(pump.getId(), unitA.getId(), 1L);
        assertThat(s.unitId()).isEqualTo(unitA.getId());
        assertThat(s.assetInScope()).isTrue();
        assertThat(alarmId).isNotNull();
    }

    @Test
    void aSupervisorOfSeveralUnitsGetsTheUnitThatHoldsTheAssetWhenTheAlarmsUnitDoesNot() {
        User sup = supervisor(unitB, unitA);
        authenticateScoped(sup);
        // The alarm names unit B, whose scope does not hold the pump; unit A does.
        UnitSuggestion s = customLogSheetService.suggestUnitForAsset(pump.getId(), unitB.getId(), sup.getId());
        assertThat(s.unitId()).isEqualTo(unitA.getId());
        assertThat(s.assetInScope()).isTrue();
    }

    @Test
    void aSupervisorOfOneUnitAlwaysGetsThatUnitAndIsToldWhenTheAssetIsOutsideIt() {
        User sup = supervisor(unitB);
        authenticateScoped(sup);
        UnitSuggestion s = customLogSheetService.suggestUnitForAsset(pump.getId(), unitA.getId(), sup.getId());
        assertThat(s.unitId()).isEqualTo(unitB.getId());
        assertThat(s.assetInScope()).isFalse();
    }

    @Test
    void whenNoUnitHoldsTheAssetTheAlarmsOwnUnitIsKeptIfTheSupervisorHasIt() {
        User sup = supervisor(unitB, unitC);
        authenticateScoped(sup);
        UnitSuggestion s = customLogSheetService.suggestUnitForAsset(pump.getId(), unitC.getId(), sup.getId());
        assertThat(s.unitId()).isEqualTo(unitC.getId());
        assertThat(s.assetInScope()).isFalse();
    }

    @Test
    void aSupervisorWithNoUnitGetsNoSuggestion() {
        User nobody = supervisor();
        authenticateScoped(nobody);
        UnitSuggestion s = customLogSheetService.suggestUnitForAsset(pump.getId(), unitA.getId(), nobody.getId());
        assertThat(s.unitId()).isNull();
        assertThat(s.assetInScope()).isFalse();
    }

    // ------------------------------------------------------------------ the pages, end to end

    @Test
    void theAlarmOpensTheDialogOnItsAssetAndTheRoundNamesTheAlarm() throws Exception {
        Long alarmId = alarm(unitA);
        MockMvc mvc = mvc();

        // The alarm page offers the button and has no round yet.
        mvc.perform(get("/alarms/" + alarmId))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("صدور لاگ‌شیت برای این تجهیز")))
                .andExpect(content().string(containsString("/log-sheets?fromAlarm=" + alarmId)))
                .andExpect(content().string(containsString("از این آلارم هنوز لاگ‌شیتی ساخته نشده است.")));

        // The list opens the dialog on the alarm's unit, with its asset chosen and the alarm attached.
        mvc.perform(get("/log-sheets").param("fromAlarm", String.valueOf(alarmId)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-open-on-load=\"true\"")))
                .andExpect(content().string(containsString("name=\"sourceAlarmId\" value=\"" + alarmId + "\"")))
                .andExpect(content().string(containsString("data-prefill-asset-id=\"" + pump.getId() + "\"")))
                .andExpect(content().string(containsString("value=\"" + unitA.getId() + "\" selected")))
                .andExpect(content().string(containsString("بازدید پس از آلارم #" + alarmId)));

        // The supervisor adds the fan and saves.
        mvc.perform(post("/log-sheets/custom").with(csrf())
                        .param("name", "بازدید پس از آلارم #" + alarmId)
                        .param("unitId", String.valueOf(unitA.getId()))
                        .param("assetIds", String.valueOf(pump.getId()), String.valueOf(fan.getId()))
                        .param("scanMode", "NFC")
                        .param("dueAt", futureInput())
                        .param("sourceAlarmId", String.valueOf(alarmId)))
                .andExpect(status().is3xxRedirection());
        // Read straight from the repository: a MockMvc request clears this thread's security
        // context on its way out, so a scope-checked read here would run as nobody.
        LogSheet raised = rounds(alarmId).getFirst();
        assertThat(raised.getSourceAlarmId()).isEqualTo(alarmId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM log_sheet_entries WHERE log_sheet_id = ?",
                Integer.class, raised.getId())).isEqualTo(2);

        // Each page names the other.
        mvc.perform(get("/alarms/" + alarmId))
                .andExpect(content().string(containsString("data-alarm-round=\"" + raised.getId() + "\"")));
        mvc.perform(get("/log-sheets/" + raised.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-source-alarm")))
                // The way back is a button with the alarm's address, not only a line of text.
                .andExpect(content().string(containsString("data-source-alarm-link")))
                .andExpect(content().string(containsString("href=\"/alarms/" + alarmId + "\"")))
                .andExpect(content().string(containsString("رفتن به آلارم #" + alarmId)));

        // An ordinary custom round says nothing about alarms.
        mvc.perform(post("/log-sheets/custom").with(csrf())
                        .param("name", "دور عادی " + stamp)
                        .param("unitId", String.valueOf(unitA.getId()))
                        .param("assetIds", String.valueOf(pump.getId()))
                        .param("scanMode", "NFC")
                        .param("dueAt", futureInput()))
                .andExpect(status().is3xxRedirection());
        LogSheet ordinary = logSheetRepository.findAll().stream()
                .filter(s -> ("دور عادی " + stamp).equals(s.getTemplateName()))
                .findFirst().orElseThrow();
        assertThat(ordinary.getSourceAlarmId()).isNull();
        mvc.perform(get("/log-sheets/" + ordinary.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("data-source-alarm"))))
                .andExpect(content().string(not(containsString("ساخته‌شده از آلارم"))));
        // And it is not listed on the alarm.
        assertThat(rounds(alarmId)).extracting(LogSheet::getId).containsExactly(raised.getId());
    }

    private List<LogSheet> rounds(Long alarmId) {
        return logSheetRepository.findBySourceAlarmIdOrderByIdDesc(alarmId,
                org.springframework.data.domain.PageRequest.of(0, 10));
    }

    @Test
    void theListWithoutAnAlarmDoesNotOpenTheDialog() throws Exception {
        mvc().perform(get("/log-sheets"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("data-open-on-load"))))
                .andExpect(content().string(not(containsString("name=\"sourceAlarmId\""))));
    }

    @Test
    void anAlarmOutsideTheSupervisorsUnitsCannotBeAttached() throws Exception {
        Long alarmId = alarm(unitB);
        User sup = supervisor(unitA);
        Set<String> authorities = Set.of("GET:/log-sheets", "POST:/log-sheets/custom", "GET:/alarms");
        MockMvc mvc = mvc();
        var principal = new AppUserDetails(sup, Set.of("SUPERVISOR"), authorities);
        var auth = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .user(principal);

        // The list says so instead of opening a dialog on an alarm the supervisor cannot see.
        mvc.perform(get("/log-sheets").param("fromAlarm", String.valueOf(alarmId)).with(auth))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("data-open-on-load"))))
                .andExpect(content().string(containsString("آلارم پیدا نشد یا در محدوده واحدهای شما نیست.")));

        // A crafted post naming it is refused and nothing is created.
        long before = logSheetRepository.count();
        mvc.perform(post("/log-sheets/custom").with(csrf()).with(auth)
                .param("name", "x " + stamp)
                .param("unitId", String.valueOf(unitA.getId()))
                .param("assetIds", String.valueOf(pump.getId()))
                .param("scanMode", "NFC")
                .param("dueAt", futureInput())
                .param("sourceAlarmId", String.valueOf(alarmId)));
        assertThat(logSheetRepository.count()).isEqualTo(before);
    }

    @Test
    void theAlarmListsOnlyTheRoundsTheViewerMayOpen() {
        Long alarmId = alarm(unitA);
        LogSheet forA = customLogSheetService.createCustom(unitA.getId(), "A " + stamp, future(),
                List.of(pump.getId()), false, null, null, alarmId, 1L, System.currentTimeMillis());
        assertThat(alarmRaisedRounds.visibleFor(alarmId)).extracting(LogSheet::getId).containsExactly(forA.getId());

        // A supervisor of unit B sees the alarm's list without unit A's round.
        User supB = supervisor(unitB);
        authenticateScoped(supB);
        assertThat(alarmRaisedRounds.visibleFor(alarmId)).isEmpty();
    }

    @Test
    void deletingTheAlarmKeepsTheRoundAndForgetsTheLink() {
        Long alarmId = alarm(unitA);
        LogSheet sheet = customLogSheetService.createCustom(unitA.getId(), "D " + stamp, future(),
                List.of(pump.getId()), false, null, null, alarmId, 1L, System.currentTimeMillis());
        entityManager.flush();
        jdbc.update("DELETE FROM alarm_events WHERE alarm_id = ?", alarmId);
        jdbc.update("DELETE FROM alarms WHERE id = ?", alarmId);
        assertThat(jdbc.queryForObject("SELECT source_alarm_id FROM log_sheets WHERE id = ?", Long.class, sheet.getId()))
                .isNull();
    }

    // ------------------------------------------------------------------ fixture

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private Long alarm(OperationalUnit unit) {
        Long ruleId = jdbc.queryForObject("""
                INSERT INTO alarm_rules (scope, name, trigger_severity, consecutive_readings, clear_after_readings,
                    priority, expected_action, active, created_at, updated_at)
                VALUES ('FIELDS', ?, 'WARNING', 1, 1, 'HIGH', 'بررسی', true, 1, 1) RETURNING id
                """, Long.class, "ar-rule-" + UUID.randomUUID());
        return jdbc.queryForObject("""
                INSERT INTO alarms(alarm_rule_id, asset_id, field_definition_id, field_key, field_label,
                    asset_name, operational_unit_id, state, severity, priority, trigger_severity,
                    consecutive_readings, clear_after_readings, expected_action, occurrence_count,
                    condition_met_at, first_reading_at, last_reading_at, last_value, created_at, updated_at)
                VALUES (?, ?, 77, 'vib', 'ارتعاش', 'پمپ تغذیه', ?, 'OPEN', 'DANGER', 'HIGH', 'DANGER', 1, 1, 'بازدید فوری', 1,
                        5000, 5000, 5000, '9', 5000, 5000) RETURNING id
                """, Long.class, ruleId, pump.getId(), unit.getId());
    }

    private User supervisor(OperationalUnit... units) {
        User user = new User();
        user.setUsername("ar-sup-" + UUID.randomUUID());
        user.setPersonnelCode("PC-" + UUID.randomUUID());
        user.setPasswordHash("x");
        user.setActive(true);
        user = userRepository.save(user);
        for (OperationalUnit unit : units) {
            UnitSupervisor link = new UnitSupervisor();
            link.setUserId(user.getId());
            link.setUnitId(unit.getId());
            unitSupervisorRepository.save(link);
        }
        entityManager.flush();
        return user;
    }

    private void authenticateScoped(User user) {
        Set<String> authorities = Set.of("GET:/log-sheets", "POST:/log-sheets/custom", "GET:/alarms");
        AppUserDetails principal = new AppUserDetails(user, Set.of("SUPERVISOR"), authorities);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null,
                authorities.stream().map(SimpleGrantedAuthority::new).collect(Collectors.toList())));
    }

    private static long future() {
        return System.currentTimeMillis() + 7_200_000L;
    }

    private static String futureInput() {
        // The hidden ISO value the web form posts: minutes, plant time (see AssetScanModeIntegrationTest).
        return Instant.ofEpochMilli(future()).atZone(DateUtils.TEHRAN).toLocalDateTime()
                .truncatedTo(ChronoUnit.MINUTES).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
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

    private AssetEntry asset(String code, String name, Long classId, Long locationId) {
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
        asset.setClassId(classId);
        asset.setSubFunctionId(hierarchyService.saveSubFunction(sf).getId());
        asset.setActive(true);
        asset.setCreatedAt(1L);
        asset.setUpdatedAt(1L);
        return assetEntryRepository.saveAndFlush(asset);
    }
}
