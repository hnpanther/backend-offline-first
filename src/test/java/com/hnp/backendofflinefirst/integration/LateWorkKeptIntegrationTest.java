package com.hnp.backendofflinefirst.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockIssue;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockReport;
import com.hnp.backendofflinefirst.deviceclock.domain.ClockReportFilter;
import com.hnp.backendofflinefirst.deviceclock.service.DeviceClockReports;
import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.AssignmentType;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.LogSheetActionType;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.ApiSession;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetActionLog;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.UnitOperator;
import com.hnp.backendofflinefirst.entity.UnitSupervisor;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.entity.UserRole;
import com.hnp.backendofflinefirst.repository.ApiSessionRepository;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.LocationRepository;
import com.hnp.backendofflinefirst.repository.LogSheetActionLogRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.repository.LogSheetVoidSubmissionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.RoleRepository;
import com.hnp.backendofflinefirst.repository.SubFunctionRepository;
import com.hnp.backendofflinefirst.repository.UnitOperatorRepository;
import com.hnp.backendofflinefirst.repository.UnitSupervisorRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.repository.UserRoleRepository;
import com.hnp.backendofflinefirst.security.JwtService;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.LogSheetAssignmentService;
import com.hnp.backendofflinefirst.service.LogSheetGenerationService;
import com.hnp.backendofflinefirst.service.LogSheetService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.TestPrincipals;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Issues B-01, B-02, B-03 and B-04 (§1) against a real database, through the real endpoints — and
 * the backlog report the tablet sends (V25).
 *
 * <p>The rule under test: <b>work that reaches the server after its deadline is refused and
 * kept, never refused and dropped</b>; a replay is answered with what was actually recorded; and
 * only somebody with a claim on a sheet can leave anything on it. Plus the lifecycle that has to
 * keep working around it: a supervisor extending the deadline makes the kept work deliverable
 * again, and a round handed to somebody else still keeps the first operator's work.
 */
@Transactional
@SuppressWarnings("unchecked")
class LateWorkKeptIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserRepository userRepository;
    @Autowired RoleRepository roleRepository;
    @Autowired UserRoleRepository userRoleRepository;
    @Autowired UnitOperatorRepository unitOperatorRepository;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired OperationalUnitRepository operationalUnitRepository;
    @Autowired LocationRepository locationRepository;
    @Autowired SubFunctionRepository subFunctionRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired FieldDefinitionRepository fieldDefinitionRepository;
    @Autowired LogSheetTemplateRepository templateRepository;
    @Autowired LogSheetRepository logSheetRepository;
    @Autowired LogSheetEntryRepository logSheetEntryRepository;
    @Autowired LogSheetActionLogRepository actionLogRepository;
    @Autowired LogSheetVoidSubmissionRepository voidRepository;
    @Autowired ApiSessionRepository apiSessionRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired LogSheetGenerationService generationService;
    @Autowired LogSheetAssignmentService assignmentService;
    @Autowired JwtService jwtService;
    @Autowired UnitSupervisorRepository unitSupervisorRepository;
    @Autowired com.hnp.backendofflinefirst.repository.AttachmentRepository attachmentRepository;

    @Autowired DeviceClockReports clockReports;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // =====================================================================================
    // B-01 — a round finished after its deadline is refused AND kept
    // =====================================================================================

    @Test
    void aRoundFinishedAfterItsDeadlineIsRefusedAndKept() throws Exception {
        Fixture f = seed();
        pastDeadline(f);

        JsonNode r = submit(f, f.token(), "late-1", System.currentTimeMillis(),
                entry(f.asset1(), Map.of("temp", 71)));

        assertThat(r.get("outcome").asText()).isEqualTo("EXPIRED");
        assertThat(r.get("kept").asBoolean()).isTrue();
        assertThat(r.get("error").asText()).isEqualTo("مهلت تکمیل این لاگ‌شیت به پایان رسیده است.");

        LogSheet sheet = logSheetRepository.findById(f.sheetId()).orElseThrow();
        assertThat(sheet.getStatus()).isEqualTo(LogSheetStatus.EXPIRED);
        // Not applied to the round…
        assertThat(entryFor(f, f.asset1()).getFormData()).isNullOrEmpty();
        // …but kept, with the reading, for the supervisor.
        List<LogSheetVoidSubmission> voids = voidRepository.findByLogSheetId(f.sheetId());
        assertThat(voids).hasSize(1);
        assertThat(voids.get(0).isLateProgress()).isFalse();
        assertThat(voids.get(0).getReason()).isEqualTo(LogSheetService.DEADLINE_PASSED);
        assertThat(voids.get(0).getSubmittedByUserId()).isEqualTo(f.operatorId());
        assertThat(voids.get(0).getPayload()).singleElement()
                .satisfies(p -> assertThat((Map<String, Object>) (Map<?, ?>) p.get("formData")).containsEntry("temp", 71));
        // The history says both things: the round expired, and a completion was set aside.
        assertThat(actions(f)).contains(LogSheetActionType.EXPIRE, LogSheetActionType.SUPERSEDE);
    }

    @Test
    void aLateRoundOnAnAlreadyExpiredSheetIsKeptToo() throws Exception {
        Fixture f = seed();
        LogSheet sheet = logSheetRepository.findById(f.sheetId()).orElseThrow();
        long due = System.currentTimeMillis() - 3_600_000L;
        sheet.setDueAt(due);
        sheet.setStatus(LogSheetStatus.EXPIRED);
        logSheetRepository.saveAndFlush(sheet);

        JsonNode r = submit(f, f.token(), "late-2", due + 60_000L, entry(f.asset1(), Map.of("temp", 9)));

        assertThat(r.get("outcome").asText()).isEqualTo("EXPIRED");
        assertThat(r.get("kept").asBoolean()).isTrue();
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).hasSize(1);
    }

    @Test
    void aRoundFinishedInTimeIsStillAcceptedAfterTheSchedulerExpiredIt() throws Exception {
        // The rule the late-work change must not disturb: device completion time decides.
        Fixture f = seed();
        LogSheet sheet = logSheetRepository.findById(f.sheetId()).orElseThrow();
        long due = System.currentTimeMillis() - 3_600_000L;
        sheet.setDueAt(due);
        sheet.setStatus(LogSheetStatus.EXPIRED);
        logSheetRepository.saveAndFlush(sheet);

        JsonNode r = submit(f, f.token(), "ontime-1", due - 60_000L, entry(f.asset1(), Map.of("temp", 5)));

        assertThat(r.get("outcome").asText()).isEqualTo("SUBMITTED");
        assertThat(r.get("kept").isNull() || r.get("kept").isMissingNode()).isTrue();
        assertThat(entryFor(f, f.asset1()).getFormData()).containsEntry("temp", 5);
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).isEmpty();
    }

    @Test
    void extendingTheDeadlineLetsTheKeptRoundThroughOnItsNextSend() throws Exception {
        // What a supervisor does with a kept late round: extend. The tablet re-queues the
        // completion with a NEW key on the extension, and it is then accepted as it was walked.
        Fixture f = seed();
        pastDeadline(f);
        long walkedAt = System.currentTimeMillis();
        assertThat(submit(f, f.token(), "late-3", walkedAt, entry(f.asset1(), Map.of("temp", 33)))
                .get("outcome").asText()).isEqualTo("EXPIRED");

        assignmentService.extend(f.sheetId(), supervisorOf(f), System.currentTimeMillis() + 3_600_000L,
                ActionSource.WEB);
        JsonNode r = submit(f, f.token(), "late-3-after-extend", walkedAt,
                entry(f.asset1(), Map.of("temp", 33)));

        assertThat(r.get("outcome").asText()).isEqualTo("SUBMITTED");
        assertThat(logSheetRepository.findById(f.sheetId()).orElseThrow().getStatus())
                .isEqualTo(LogSheetStatus.SUBMITTED);
        assertThat(entryFor(f, f.asset1()).getFormData()).containsEntry("temp", 33);
        // The kept row stays — it is the record that the round first arrived late.
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).hasSize(1);
    }

    // =====================================================================================
    // B-03 — a replay is answered with what it was recorded as
    // =====================================================================================

    @Test
    void aReplayOfAKeptLateRoundIsNotToldItWasDelivered() throws Exception {
        Fixture f = seed();
        pastDeadline(f);
        long walkedAt = System.currentTimeMillis();

        String entries = entry(f.asset1(), Map.of("temp", 1));
        JsonNode first = submit(f, f.token(), "replay-late", walkedAt, entries);
        // The response was lost on a weak link; the tablet sends the same item again.
        JsonNode second = submit(f, f.token(), "replay-late", walkedAt, entries);

        assertThat(first.get("outcome").asText()).isEqualTo("EXPIRED");
        assertThat(second.get("outcome").asText()).isEqualTo("EXPIRED");
        assertThat(second.get("kept").asBoolean()).isTrue();
        // Kept once, not twice; one SUPERSEDE row carrying the key.
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).hasSize(1);
        assertThat(actionRows(f).stream().filter(a -> a.getAction() == LogSheetActionType.SUPERSEDE))
                .hasSize(1);
    }

    @Test
    void aReplayOfASupersededRoundIsAnsweredSupersededAndKeptOnce() throws Exception {
        Fixture f = seed();
        LogSheet sheet = logSheetRepository.findById(f.sheetId()).orElseThrow();
        sheet.setStatus(LogSheetStatus.SUBMITTED);
        sheet.setCompletedByUserId(adminId());
        logSheetRepository.saveAndFlush(sheet);

        String entries = entry(f.asset1(), Map.of("temp", 2));
        JsonNode first = submit(f, f.token(), "replay-sup", System.currentTimeMillis(),
                entries);
        JsonNode second = submit(f, f.token(), "replay-sup", System.currentTimeMillis(),
                entries);

        assertThat(first.get("outcome").asText()).isEqualTo("SUPERSEDED");
        // Before V25 this was DUPLICATE, and the tablet marked a refused round delivered.
        assertThat(second.get("outcome").asText()).isEqualTo("SUPERSEDED");
        assertThat(second.get("kept").asBoolean()).isTrue();
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).hasSize(1);
    }

    @Test
    void aReplayOfADeliveredRoundIsStillDuplicate() throws Exception {
        Fixture f = seed();
        long walkedAt = System.currentTimeMillis();

        String entries = entry(f.asset1(), Map.of("temp", 3));
        assertThat(submit(f, f.token(), "replay-ok", walkedAt, entries)
                .get("outcome").asText()).isEqualTo("SUBMITTED");
        JsonNode again = submit(f, f.token(), "replay-ok", walkedAt, entries);

        assertThat(again.get("outcome").asText()).isEqualTo("DUPLICATE");
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).isEmpty();
        assertThat(actionRows(f).stream().filter(a -> a.getAction() == LogSheetActionType.COMPLETE))
                .hasSize(1);
    }

    // =====================================================================================
    // B-04 §1 — nothing is kept for somebody with no claim on the sheet
    // =====================================================================================

    @Test
    void anOperatorWithNoClaimOnTheSheetLeavesNothingOnIt() throws Exception {
        Fixture f = seed();
        Fixture other = seed();   // a different unit, a different operator
        pastDeadline(f);
        long voidsBefore = voidRepository.count();
        int actionsBefore = actionRows(f).size();

        JsonNode r = submit(f, other.token(), "stranger-1", System.currentTimeMillis(),
                entry(f.asset1(), Map.of("temp", 666)));

        assertThat(r.get("outcome").asText()).isEqualTo("ERROR");
        // Indistinguishable from a sheet that does not exist: no oracle for ids or states.
        assertThat(r.get("error").asText()).isEqualTo("لاگ‌شیت روی سرور یافت نشد.");
        assertThat(voidRepository.count()).isEqualTo(voidsBefore);
        assertThat(actionRows(f)).hasSize(actionsBefore);
    }

    @Test
    void anOperatorWhoHeldTheSheetAndWasMovedAwayStillHasTheirWorkKept() throws Exception {
        // The case voids exist for: assigned, walked it offline, reassigned AND moved to another
        // unit before reconnecting. Their completion must still be kept, not turned away.
        Fixture f = seed();
        LogSheet sheet = logSheetRepository.findById(f.sheetId()).orElseThrow();
        // The history of the assignment the operator was given.
        LogSheetActionLog assign = new LogSheetActionLog();
        assign.setLogSheetId(f.sheetId());
        assign.setAction(LogSheetActionType.ASSIGN);
        assign.setSource(ActionSource.WEB);
        assign.setActorUserId(adminId());
        assign.setToUserId(f.operatorId());
        assign.setActionAt(System.currentTimeMillis() - 7_200_000L);
        assign.setRecordedAt(System.currentTimeMillis() - 7_200_000L);
        actionLogRepository.saveAndFlush(assign);
        // Handed to somebody else, and the first operator removed from the unit.
        Fixture second = seed();
        sheet.setAssigneeUserId(second.operatorId());
        logSheetRepository.saveAndFlush(sheet);
        unitOperatorRepository.findAll().stream()
                .filter(u -> u.getUserId().equals(f.operatorId()))
                .forEach(unitOperatorRepository::delete);
        unitOperatorRepository.flush();

        JsonNode r = submit(f, f.token(), "moved-1", System.currentTimeMillis(),
                entry(f.asset1(), Map.of("temp", 12)));

        assertThat(r.get("outcome").asText()).isEqualTo("SUPERSEDED");
        assertThat(r.get("kept").asBoolean()).isTrue();
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).hasSize(1);
    }

    // =====================================================================================
    // B-04 §2–§3 — what one person can leave on a sheet they do hold is bounded (V26)
    // =====================================================================================

    @Test
    void theSameRefusedContentUnderANewKeyIsKeptOnce() throws Exception {
        // A tablet that re-queued the completion with a fresh key — after an extension it then
        // missed, say — sends exactly what it sent before. One row, freshly stamped.
        Fixture f = seed();
        pastDeadline(f);
        long walkedAt = System.currentTimeMillis();
        String readings = entry(f.asset1(), Map.of("temp", 7));

        JsonNode first = submit(f, f.token(), "same-a", walkedAt, readings);
        long firstSyncedAt = voidRepository.findByLogSheetId(f.sheetId()).get(0).getSyncedAt();
        JsonNode second = submit(f, f.token(), "same-b", walkedAt, readings);

        assertThat(first.get("kept").asBoolean()).isTrue();
        assertThat(second.get("outcome").asText()).isEqualTo("EXPIRED");
        assertThat(second.get("kept").asBoolean()).isTrue();
        List<LogSheetVoidSubmission> kept = voidRepository.findByLogSheetId(f.sheetId());
        assertThat(kept).hasSize(1);
        assertThat(kept.get(0).getPayloadHash()).hasSize(64);
        assertThat(kept.get(0).getSyncedAt()).isGreaterThanOrEqualTo(firstSyncedAt);
    }

    @Test
    void differentContentIsKeptAsItsOwnRow() throws Exception {
        Fixture f = seed();
        pastDeadline(f);
        long walkedAt = System.currentTimeMillis();

        submit(f, f.token(), "diff-a", walkedAt, entry(f.asset1(), Map.of("temp", 7)));
        submit(f, f.token(), "diff-b", walkedAt, entry(f.asset1(), Map.of("temp", 8)));

        assertThat(voidRepository.findByLogSheetId(f.sheetId())).hasSize(2);
    }

    @Test
    void pastAHandfulOfDifferentRefusalsTheNextIsAnsweredButNotKept() throws Exception {
        Fixture f = seed();
        pastDeadline(f);
        long walkedAt = System.currentTimeMillis();
        int cap = LogSheetService.MAX_KEPT_SUBMISSIONS_PER_PERSON;
        List<String> sent = new ArrayList<>();
        for (int i = 0; i < cap; i++) {
            sent.add(entry(f.asset1(), Map.of("temp", i)));
            JsonNode r = submit(f, f.token(), "many-" + i, walkedAt, sent.get(i));
            assertThat(r.get("kept").asBoolean()).isTrue();
        }

        JsonNode over = submit(f, f.token(), "many-over", walkedAt, entry(f.asset1(), Map.of("temp", 999)));

        // Still told the truth about the round — and told, in so many words, that it was NOT
        // kept, so the tablet keeps counting it as undelivered and never purges its own copy.
        assertThat(over.get("outcome").asText()).isEqualTo("EXPIRED");
        assertThat(over.get("kept").isBoolean()).isTrue();
        assertThat(over.get("kept").asBoolean()).isFalse();
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).hasSize(cap);
        // Content already kept, re-sent under a new key, is still answered kept: the cap counts
        // rows, and this adds none.
        JsonNode resend = submit(f, f.token(), "many-0-again", walkedAt, sent.get(0));
        assertThat(resend.get("kept").asBoolean()).isTrue();
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).hasSize(cap);
    }

    @Test
    void theCapIsPerPersonSoAColleaguesWorkIsStillKept() throws Exception {
        Fixture f = seed();
        pastDeadline(f);
        long walkedAt = System.currentTimeMillis();
        for (int i = 0; i < LogSheetService.MAX_KEPT_SUBMISSIONS_PER_PERSON; i++) {
            submit(f, f.token(), "mine-" + i, walkedAt, entry(f.asset1(), Map.of("temp", i)));
        }
        String colleague = loginToken(
                createOperator(f.unitId(), "late-col-" + System.nanoTime(), "op12345").getUsername(), "op12345");

        JsonNode theirs = submit(f, colleague, "theirs-1", walkedAt, entry(f.asset1(), Map.of("temp", 50)));

        assertThat(theirs.get("kept").asBoolean()).isTrue();
    }

    @Test
    void aRefusedRoundNamingEquipmentItDoesNotHaveIsNotKept() throws Exception {
        Fixture f = seed();
        Fixture other = seed();
        LogSheet sheet = logSheetRepository.findById(f.sheetId()).orElseThrow();
        sheet.setStatus(LogSheetStatus.SUBMITTED);
        sheet.setCompletedByUserId(adminId());
        logSheetRepository.saveAndFlush(sheet);

        JsonNode r = submit(f, f.token(), "foreign-1", System.currentTimeMillis(),
                entry(other.asset1(), Map.of("temp", 1)));

        assertThat(r.get("outcome").asText()).isEqualTo("ERROR");
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).isEmpty();
        assertThat(actions(f)).doesNotContain(LogSheetActionType.SUPERSEDE);
    }

    // =====================================================================================
    // B-02 — readings of an unfinished round that arrive after the deadline are kept
    // =====================================================================================

    @Test
    void lateProgressIsKeptAsOneRowAndMergedByAssetButNeverApplied() throws Exception {
        Fixture f = seed();
        pastDeadline(f);

        JsonNode a = progress(f, f.token(), entry(f.asset1(), Map.of("temp", 40)));
        assertThat(a.get("outcome").asText()).isEqualTo("EXPIRED");
        assertThat(a.get("kept").asBoolean()).isTrue();
        assertThat(a.get("savedAt").asLong()).isPositive();

        // Re-sends carry only what changed: a second asset, then a correction of the first.
        progress(f, f.token(), entry(f.asset2(), Map.of("temp", 50)));
        progress(f, f.token(), entry(f.asset1(), Map.of("temp", 41)));

        List<LogSheetVoidSubmission> rows = voidRepository.findByLogSheetId(f.sheetId());
        assertThat(rows).hasSize(1);
        LogSheetVoidSubmission row = rows.get(0);
        assertThat(row.isLateProgress()).isTrue();
        assertThat(row.getReason()).isEqualTo(LogSheetService.LATE_PROGRESS_REASON);
        assertThat(row.getPayload()).hasSize(2);
        assertThat(row.getPayload()).anySatisfy(p -> {
            assertThat(String.valueOf(p.get("assetId"))).isEqualTo(String.valueOf(f.asset1()));
            assertThat((Map<String, Object>) (Map<?, ?>) p.get("formData")).containsEntry("temp", 41);
        });
        assertThat(row.getPayload()).anySatisfy(p ->
                assertThat((Map<String, Object>) (Map<?, ?>) p.get("formData")).containsEntry("temp", 50));
        // Not applied: the round's state at expiry is what reports read.
        assertThat(entryFor(f, f.asset1()).getFormData()).isNullOrEmpty();
        // One history row when the readings first arrived, not one per re-send.
        assertThat(actionRows(f).stream().filter(x -> x.getAction() == LogSheetActionType.SUPERSEDE))
                .hasSize(1);
    }

    @Test
    void theReviewPageShowsALateProgressRowForWhatItIs() throws Exception {
        Fixture f = seed();
        pastDeadline(f);
        progress(f, f.token(), entry(f.asset1(), Map.of("temp", 40)));
        Long voidId = voidRepository.findByLogSheetId(f.sheetId()).get(0).getId();

        String html = mockMvc.perform(get("/log-sheets/{id}/void-submissions/{voidId}", f.sheetId(), voidId)
                        .with(user(TestPrincipals.of(
                                userRepository.findByUsername("admin").orElseThrow(),
                                Set.of("ADMIN"),
                                List.of("GET:/log-sheets/{id}")))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("پس از مهلت رسید — راند ناتمام");
        assertThat(html).contains("آخرین خوانش در دستگاه");
        assertThat(html).doesNotContain(">تکمیل در دستگاه<");
    }

    @Test
    void lateProgressFromATabletWhoseClockRunsFastIsNotKeptInTheFuture() throws Exception {
        Fixture f = seed();
        pastDeadline(f);
        long day = 24 * 60 * 60 * 1000L;

        progress(f, f.token(), """
                {"assetId":%d,"classId":null,"formData":{"temp":40},"updatedAt":%d}
                """.formatted(f.asset1(), System.currentTimeMillis() + 30 * day));

        // Accepting this work makes that time the round's completion time.
        assertThat(voidRepository.findByLogSheetId(f.sheetId()).get(0).getCompletedAt())
                .isLessThan(System.currentTimeMillis() + day);
    }

    @Test
    void lateProgressFromSomebodyElseIsNotKept() throws Exception {
        Fixture f = seed();
        Fixture other = seed();
        pastDeadline(f);
        long before = voidRepository.count();

        JsonNode r = progress(f, other.token(), entry(f.asset1(), Map.of("temp", 1)));

        assertThat(r.get("outcome").asText()).isEqualTo("SUPERSEDED");
        assertThat(r.get("kept").isNull() || r.get("kept").isMissingNode()).isTrue();
        assertThat(voidRepository.count()).isEqualTo(before);
    }

    @Test
    void lateProgressNamingAnAssetTheRoundDoesNotHaveIsRefusedNotKept() throws Exception {
        Fixture f = seed();
        pastDeadline(f);

        JsonNode r = progress(f, f.token(), entry(999_999L, Map.of("temp", 1)));

        assertThat(r.get("outcome").asText()).isEqualTo("ERROR");
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).isEmpty();
    }

    @Test
    void afterAnExtensionTheSameReadingsArriveAsOrdinaryProgress() throws Exception {
        Fixture f = seed();
        pastDeadline(f);
        progress(f, f.token(), entry(f.asset1(), Map.of("temp", 44)));

        assignmentService.extend(f.sheetId(), supervisorOf(f), System.currentTimeMillis() + 3_600_000L,
                ActionSource.WEB);
        JsonNode r = progress(f, f.token(), entry(f.asset1(), Map.of("temp", 44)));

        assertThat(r.get("outcome").asText()).isEqualTo("SAVED");
        assertThat(entryFor(f, f.asset1()).getFormData()).containsEntry("temp", 44);
    }

    @Test
    void lateProgressStillOpenRoundAfterReassignmentGoesToTheNewHolderNotTheOld() throws Exception {
        // Handed to somebody else after the deadline passed and then extended: the new holder's
        // progress is applied; the first operator's late readings stay in their kept row.
        Fixture f = seed();
        pastDeadline(f);
        progress(f, f.token(), entry(f.asset1(), Map.of("temp", 70)));

        User second = createOperator(f.unitId(), "late-op2-" + System.nanoTime(), "op12345");
        Long supervisor = supervisorOf(f);
        assignmentService.extend(f.sheetId(), supervisor, System.currentTimeMillis() + 3_600_000L,
                ActionSource.WEB);
        assignmentService.reassign(f.sheetId(), second.getId(), supervisor, ActionSource.WEB);
        String secondToken = loginToken(second.getUsername(), "op12345");

        assertThat(progress(f, f.token(), entry(f.asset1(), Map.of("temp", 71))).get("outcome").asText())
                .isEqualTo("SUPERSEDED");
        assertThat(progress(f, secondToken, entry(f.asset2(), Map.of("temp", 72))).get("outcome").asText())
                .isEqualTo("SAVED");

        assertThat(entryFor(f, f.asset2()).getFormData()).containsEntry("temp", 72);
        LogSheetVoidSubmission kept = voidRepository.findByLogSheetId(f.sheetId()).stream()
                .filter(LogSheetVoidSubmission::isLateProgress).findFirst().orElseThrow();
        assertThat(kept.getSubmittedByUserId()).isEqualTo(f.operatorId());
        assertThat(kept.getPayload()).singleElement()
                .satisfies(p -> assertThat((Map<String, Object>) (Map<?, ?>) p.get("formData")).containsEntry("temp", 70));
    }

    // =====================================================================================
    // The tablet's backlog report (V25)
    // =====================================================================================

    @Test
    void aTabletReportsItsUndeliveredRoundsOnItsOwnSessionRow() throws Exception {
        Fixture f = seed();
        long oldest = System.currentTimeMillis() - 86_400_000L;

        mockMvc.perform(post("/api/sync/backlog")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.token())
                        .content("{\"undeliveredCount\":3,\"oldestUndeliveredAt\":" + oldest + "}"))
                .andExpect(status().isNoContent());

        ApiSession session = sessionOf(f.token());
        assertThat(session.getUndeliveredCount()).isEqualTo(3);
        assertThat(session.getUndeliveredOldestAt()).isEqualTo(oldest);
        assertThat(session.getBacklogReportedAt()).isPositive();

        mockMvc.perform(post("/api/sync/backlog")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.token())
                        .content("""
                                {"undeliveredCount":0,"inventory":{"rounds":0,"archives":1,"forms":2,"nfc":0,"files":3,"editors":1}}
                                """))
                .andExpect(status().isNoContent());
        assertThat(sessionOf(f.token()).getWipeInventory()).isEqualTo("0 / 1 / 2 / 0 / 3 / 1");

        // Zero clears the oldest stamp, whatever the body says.
        mockMvc.perform(post("/api/sync/backlog")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.token())
                        .content("{\"undeliveredCount\":0,\"oldestUndeliveredAt\":" + oldest + "}"))
                .andExpect(status().isNoContent());
        ApiSession cleared = sessionOf(f.token());
        assertThat(cleared.getWipeInventory()).isNull();
        assertThat(cleared.getUndeliveredCount()).isZero();
        assertThat(cleared.getUndeliveredOldestAt()).isNull();
    }

    @Test
    void aNonsenseBacklogReportIsRefusedAndWritesNothing() throws Exception {
        Fixture f = seed();

        for (String body : List.of("{\"undeliveredCount\":-1}", "{}", "{\"undeliveredCount\":100001}")) {
            mockMvc.perform(post("/api/sync/backlog")
                            .contentType(MediaType.APPLICATION_JSON)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.token())
                            .content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(sessionOf(f.token()).getUndeliveredCount()).isNull();
    }

    /** V52: the tablet's build travels with its report, so the panel shows who is on an old one. */
    @Test
    void theReportedAppBuildIsKeptOnTheSessionAndAMalformedOneIsRefused() throws Exception {
        Fixture f = seed();

        mockMvc.perform(post("/api/sync/backlog")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.token())
                        .content("{\"undeliveredCount\":0,\"appVersion\":\"1.0.4+20261207.0412\"}"))
                .andExpect(status().isNoContent());
        assertThat(sessionOf(f.token()).getAppVersion()).isEqualTo("1.0.4+20261207.0412");

        // An older build sends no version; the last one known stays.
        mockMvc.perform(post("/api/sync/backlog")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.token())
                        .content("{\"undeliveredCount\":0}"))
                .andExpect(status().isNoContent());
        assertThat(sessionOf(f.token()).getAppVersion()).isEqualTo("1.0.4+20261207.0412");

        mockMvc.perform(post("/api/sync/backlog")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.token())
                        .content("{\"undeliveredCount\":0,\"appVersion\":\"<script>\"}"))
                .andExpect(status().isBadRequest());
        assertThat(sessionOf(f.token()).getAppVersion()).isEqualTo("1.0.4+20261207.0412");
    }

    @Test
    void theBacklogEndpointNeedsASignedInTablet() throws Exception {
        mockMvc.perform(post("/api/sync/backlog")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"undeliveredCount\":1}"))
                .andExpect(status().isUnauthorized());
    }

    // =====================================================================================
    // B-17 — the tablet's clock at completion (V28)
    // =====================================================================================

    @Test
    void aCompletionTimeInTheServersFutureIsStoredAsTheReceiptTimeAndTheClaimIsKept() throws Exception {
        // A tablet whose clock runs two days fast finishes inside the deadline. Before V28 its
        // completion time - two days ahead - was past the due time, and on-time work was voided.
        Fixture f = seed();
        long claim = System.currentTimeMillis() + 2 * 86_400_000L;
        long before = System.currentTimeMillis();

        JsonNode r = submitWithClock(f, "clock-1", claim, -172_800_000L, entry(f.asset1(), Map.of("temp", 21)));

        assertThat(r.get("outcome").asText()).isEqualTo("SUBMITTED");
        LogSheet stored = logSheetRepository.findById(f.sheetId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(LogSheetStatus.SUBMITTED);
        assertThat(stored.getCompletedAt()).isBetween(before, System.currentTimeMillis());
        assertThat(stored.getSubmittedAt()).as("submittedAt is held to the same rule").isLessThan(claim);
        assertThat(stored.getCompletedAtReported()).isEqualTo(claim);
        assertThat(stored.getClientClockOffsetMs()).isEqualTo(-172_800_000L);
        LogSheetActionLog complete = actionRows(f).stream()
                .filter(a -> a.getAction() == LogSheetActionType.COMPLETE).findFirst().orElseThrow();
        assertThat(complete.getActionAt()).isEqualTo(stored.getCompletedAt());
    }

    @Test
    void aCompletionAMinuteAheadIsDriftAndIsKeptAsReported() throws Exception {
        Fixture f = seed();
        long claim = System.currentTimeMillis() + 60_000L;

        submitWithClock(f, "clock-2", claim, 1_500L, entry(f.asset1(), Map.of("temp", 22)));

        LogSheet stored = logSheetRepository.findById(f.sheetId()).orElseThrow();
        assertThat(stored.getCompletedAt()).isEqualTo(claim);
        assertThat(stored.getCompletedAtReported()).isNull();
        assertThat(stored.getClientClockOffsetMs()).isEqualTo(1_500L);
    }

    @Test
    void anOldCompletionIsLegitimateLateWorkAndIsNeverMoved() throws Exception {
        Fixture f = seed();
        long walkedAt = System.currentTimeMillis() - 1_800_000L;

        submit(f, f.token(), "clock-3", walkedAt, entry(f.asset1(), Map.of("temp", 23)));

        LogSheet stored = logSheetRepository.findById(f.sheetId()).orElseThrow();
        assertThat(stored.getCompletedAt()).isEqualTo(walkedAt);
        assertThat(stored.getCompletedAtReported()).isNull();
        assertThat(stored.getClientClockOffsetMs()).as("an app that sends no offset leaves it null").isNull();
    }

    @Test
    void aFutureClaimOnARoundAlreadyPastItsDeadlineIsKeptAsAVoidWithTheClaimBesideIt() throws Exception {
        Fixture f = seed();
        pastDeadline(f);
        long claim = System.currentTimeMillis() + 86_400_000L;

        JsonNode r = submitWithClock(f, "clock-4", claim, -86_400_000L, entry(f.asset1(), Map.of("temp", 24)));

        assertThat(r.get("outcome").asText()).isEqualTo("EXPIRED");
        LogSheetVoidSubmission kept = voidRepository.findByLogSheetId(f.sheetId()).get(0);
        assertThat(kept.getCompletedAt()).isLessThan(claim);
        assertThat(kept.getCompletedAtReported()).isEqualTo(claim);
        assertThat(kept.getClientClockOffsetMs()).isEqualTo(-86_400_000L);

        String html = mockMvc.perform(get("/log-sheets/{id}/void-submissions/{voidId}", f.sheetId(), kept.getId())
                        .with(user(TestPrincipals.of(userRepository.findByUsername("admin").orElseThrow(),
                                Set.of("ADMIN"), List.of("GET:/log-sheets/{id}")))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("تبلت زمانی در آینده گزارش کرد");
        assertThat(html).contains("جلو بود");
    }

    @Test
    void reopeningTakesTheClockNoteWithTheCompletionItDescribed() throws Exception {
        Fixture f = seed();
        submitWithClock(f, "clock-5", System.currentTimeMillis() + 86_400_000L, -86_400_000L,
                entry(f.asset1(), Map.of("temp", 25)));
        assertThat(logSheetRepository.findById(f.sheetId()).orElseThrow().getCompletedAtReported()).isNotNull();

        assignmentService.reopenSubmittedWithExtend(f.sheetId(), supervisorOf(f),
                System.currentTimeMillis() + 3_600_000L, ActionSource.WEB, "clock test");
        LogSheet reopened = logSheetRepository.findById(f.sheetId()).orElseThrow();
        assertThat(reopened.getCompletedAtReported()).isNull();
        assertThat(reopened.getClientClockOffsetMs()).isNull();

        // Completed again by an app that sends no offset, on a sane clock: nothing left behind.
        submit(f, f.token(), "clock-5-again", System.currentTimeMillis(), entry(f.asset1(), Map.of("temp", 26)));
        LogSheet again = logSheetRepository.findById(f.sheetId()).orElseThrow();
        assertThat(again.getStatus()).isEqualTo(LogSheetStatus.SUBMITTED);
        assertThat(again.getCompletedAtReported()).isNull();
        assertThat(again.getClientClockOffsetMs()).isNull();
    }

    // V81 — «اختلاف ساعت تبلت‌ها»

    @Test
    void aRoundFinishedWhileTheTabletWasBehindItsLastContactIsListedAndItsPageSaysTheTimeIsNotCertain() throws Exception {
        Fixture f = seed();
        long lastContact = System.currentTimeMillis() - 7_200_000L;
        String answers = entry(f.asset1(), Map.of("temp", 31));
        assertThat(submitBehind(f, f.token(), "behind-1", lastContact, 90_000_000L, answers)
                .get("outcome").asText()).as("the clock never decides whether work is accepted").isEqualTo("SUBMITTED");
        // The answer was lost and the tablet sends the same round again.
        assertThat(submitBehind(f, f.token(), "behind-1", lastContact, 90_000_000L, answers)
                .get("outcome").asText()).isEqualTo("DUPLICATE");

        ApiSession session = sessionOf(f.token());
        assertThat(clockReports.list(allOf(f), PageRequest.of(0, 10)).getContent()).singleElement().satisfies(r -> {
            assertThat(r.issue()).isEqualTo(ClockIssue.BEHIND_SERVER);
            assertThat(r.storedAt()).isEqualTo(lastContact);
            assertThat(r.behindMs()).isEqualTo(90_000_000L);
            assertThat(r.keptForReview()).isFalse();
            assertThat(r.deviceLabel()).isEqualTo(session.getDeviceLabel());
            assertThat(r.unitName()).isNotBlank();
        });
        assertThat(adminPage("/log-sheets/" + f.sheetId(), "GET:/log-sheets/{id}"))
                .contains("data-clock-note=\"uncertain\"").contains("زمان تکمیل قطعی نیست");

        // Reopened and finished again on a sane clock: the note was about the first completion only.
        assignmentService.reopenSubmittedWithExtend(f.sheetId(), supervisorOf(f),
                System.currentTimeMillis() + 3_600_000L, ActionSource.WEB, "clock");
        submit(f, f.token(), "behind-1-again", System.currentTimeMillis(), entry(f.asset1(), Map.of("temp", 32)));
        assertThat(adminPage("/log-sheets/" + f.sheetId(), "GET:/log-sheets/{id}"))
                .doesNotContain("data-clock-note=\"uncertain\"");
        assertThat(clockReports.list(allOf(f), PageRequest.of(0, 10)).getTotalElements()).isEqualTo(1);
    }

    @Test
    void aRefusedRoundIsListedToo() throws Exception {
        Fixture f = seed();
        pastDeadline(f);
        long lastContact = System.currentTimeMillis();
        JsonNode r = submitBehind(f, f.token(), "behind-2", lastContact, 400_000L, entry(f.asset1(), Map.of("temp", 33)));

        assertThat(r.get("kept").asBoolean()).isTrue();
        assertThat(clockReports.list(allOf(f), PageRequest.of(0, 10)).getContent()).singleElement()
                .satisfies(row -> assertThat(row.keptForReview()).isTrue());
        Long voidId = voidRepository.findByLogSheetId(f.sheetId()).getFirst().getId();
        assertThat(adminPage("/log-sheets/" + f.sheetId() + "/void-submissions/" + voidId, "GET:/log-sheets/{id}"))
                .contains("data-clock-note=\"uncertain\"");
    }

    @Test
    void aFewMinutesOfDriftAreNotListedAndEveryIssueIsNamed() throws Exception {
        Fixture drift = seed();
        submitBehind(drift, drift.token(), "behind-3", System.currentTimeMillis(), 299_999L, entry(drift.asset1(), Map.of("temp", 1)));
        assertThat(clockReports.list(allOf(drift), PageRequest.of(0, 10)).getContent()).isEmpty();

        Fixture ahead = seed();
        submitWithClock(ahead, "ahead", System.currentTimeMillis() + 86_400_000L, 0L, entry(ahead.asset1(), Map.of("temp", 1)));
        Fixture corrected = seed();
        submitWithClock(corrected, "corrected", System.currentTimeMillis(), 7_200_000L, entry(corrected.asset1(), Map.of("temp", 1)));

        assertThat(clockReports.list(allOf(ahead), PageRequest.of(0, 10)).getContent())
                .extracting(ClockReport::issue).containsExactly(ClockIssue.FUTURE_REPLACED);
        assertThat(clockReports.list(allOf(corrected), PageRequest.of(0, 10)).getContent())
                .extracting(ClockReport::issue).containsExactly(ClockIssue.CORRECTED);

        String page = adminPage("/clock-reports?q=" + corrected.sheetId(), "GET:/clock-reports");
        assertThat(page).contains("data-clock-report=").contains("۲ ساعت عقب").contains("ساعت اشتباه؛ برنامه اصلاح کرد</span>");
        assertThat(adminPage("/clock-reports?q=" + corrected.sheetId() + "&issue=BEHIND_SERVER", "GET:/clock-reports"))
                .doesNotContain("data-clock-report=");
        assertThat(adminPage("/clock-reports?subject=FORM&unitId=" + corrected.unitId(), "GET:/clock-reports"))
                .doesNotContain("data-clock-report=");
        assertThat(adminPage("/clock-reports?toAt=1000&q=" + corrected.sheetId(), "GET:/clock-reports"))
                .doesNotContain("data-clock-report=");
    }

    @Test
    void aNonsenseClockFromATabletStillLeavesAPageThatOpens() throws Exception {
        Fixture f = seed();
        submitWithClock(f, "nonsense", Long.MAX_VALUE, Long.MIN_VALUE, entry(f.asset1(), Map.of("temp", 1)));

        assertThat(adminPage("/clock-reports?q=" + f.sheetId(), "GET:/clock-reports")).contains("data-clock-report=");
    }

    /** V81's backfill, run again over what V28 recorded. */
    @Test
    void theUpgradeListsWhatWasAlreadyKnown() throws Exception {
        Fixture f = seed();
        submitWithClock(f, "old-1", System.currentTimeMillis(), -900_000L, entry(f.asset1(), Map.of("temp", 1)));
        Fixture refused = seed();
        pastDeadline(refused);
        submitWithClock(refused, "old-2", System.currentTimeMillis() + 86_400_000L, 0L, entry(refused.asset1(), Map.of("temp", 1)));
        entityManager.flush();
        jdbc.update("DELETE FROM device_clock_reports");

        String migration = new org.springframework.core.io.ClassPathResource("db/migration/V81__device_clock_reports.sql")
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        jdbc.execute(migration.substring(migration.indexOf("INSERT INTO device_clock_reports"), migration.indexOf("INSERT INTO permissions")));

        assertThat(clockReports.list(allOf(f), PageRequest.of(0, 10)).getContent()).singleElement()
                .satisfies(r -> assertThat(r.issue()).isEqualTo(ClockIssue.CORRECTED));
        assertThat(clockReports.list(allOf(refused), PageRequest.of(0, 10)).getContent()).singleElement().satisfies(r -> {
            assertThat(r.issue()).isEqualTo(ClockIssue.FUTURE_REPLACED);
            assertThat(r.keptForReview()).isTrue();
            assertThat(r.deviceLabel()).isNull();
        });
    }

    private static ClockReportFilter allOf(Fixture f) {
        return new ClockReportFilter(null, null, null, f.unitId(), null, null);
    }

    private String adminPage(String url, String authority) throws Exception {
        entityManager.flush();
        entityManager.clear();
        return mockMvc.perform(get(url).with(user(TestPrincipals.of(userRepository.findByUsername("admin").orElseThrow(),
                        Set.of("ADMIN"), List.of(authority)))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private JsonNode submitBehind(Fixture f, String token, String key, long completedAt, long behindMs, String entriesJson)
            throws Exception {
        String body = """
                {"logSheets":[{"serverId":%d,"localId":"local-1","clientActionId":"%s","completedAt":%d,
                  "submittedAt":%d,"clientClockBehindMs":%d,"operatorName":"Op","entries":[%s]}]}
                """.formatted(f.sheetId(), key + "-" + f.sheetId(), completedAt, completedAt, behindMs, entriesJson);
        return objectMapper.readTree(mockMvc.perform(post("/api/log-sheets/batch").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get(0);
    }

    @Test
    void theRoundsPageSaysWhatTheTabletsClockDid() throws Exception {
        Fixture f = seed();
        submitWithClock(f, "clock-6", System.currentTimeMillis() + 3 * 86_400_000L, -600_000L,
                entry(f.asset1(), Map.of("temp", 27)));

        String html = mockMvc.perform(get("/log-sheets/{id}", f.sheetId())
                        .with(user(TestPrincipals.of(userRepository.findByUsername("admin").orElseThrow(),
                                Set.of("ADMIN"), List.of("GET:/log-sheets/{id}")))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("data-clock-note=\"reported\"").contains("(۳ روز جلوتر)");
        assertThat(html).contains("data-clock-note=\"offset\"").contains("۱۰ دقیقه جلو");
    }

    // =====================================================================================
    // Helpers
    // =====================================================================================

    record Fixture(Long sheetId, Long asset1, Long asset2, Long unitId, Long operatorId, String token) {}

    // =====================================================================================
    // Sent again after the database was restored (issue S-61)
    // =====================================================================================

    @Test
    void aCompletionTheServerStillHoldsIsNotKeptAsAConflictWhenItIsSentAgain() throws Exception {
        Fixture f = seed();
        long at = System.currentTimeMillis();
        assertThat(submit(f, f.token(), "again", at, entry(f.asset1(), Map.of("temp", 50))).get("outcome").asText())
                .isEqualTo("SUBMITTED");

        // The tablet has since taken over a supervisor's correction: the same round, other values.
        JsonNode again = resubmit(f, "again", at, entry(f.asset1(), Map.of("temp", 55)));

        assertThat(again.get("outcome").asText()).isEqualTo("DUPLICATE");
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).isEmpty();
        assertThat(entryFor(f, f.asset1()).getFormData()).containsEntry("temp", 50);
    }

    @Test
    void aCompletionTheRestoredServerLostIsAcceptedUnderTheSameKey() throws Exception {
        Fixture f = seed();
        JsonNode again = resubmit(f, "lost", System.currentTimeMillis(), entry(f.asset1(), Map.of("temp", 50)));
        assertThat(again.get("outcome").asText()).isEqualTo("SUBMITTED");
        assertThat(entryFor(f, f.asset1()).getFormData()).containsEntry("temp", 50);
    }

    @Test
    void anotherPersonsKeyIsRefusedHoweverItIsSent() throws Exception {
        Fixture f = seed();
        Fixture other = seed();
        long at = System.currentTimeMillis();
        submit(f, f.token(), "theirs", at, entry(f.asset1(), Map.of("temp", 50)));
        JsonNode r = resubmit(new Fixture(f.sheetId(), f.asset1(), f.asset2(), f.unitId(), f.operatorId(), other.token()),
                "theirs", at, entry(f.asset1(), Map.of("temp", 9)));
        assertThat(r.get("outcome").asText()).isEqualTo("ERROR");
    }

    @Test
    void lateReadingsTheRoundAlreadyHasAreAnsweredAsHeldAndKeptNowhere() throws Exception {
        Fixture f = seed();
        progress(f, f.token(), entry(f.asset1(), Map.of("temp", 40)));
        pastDeadline(f);

        JsonNode same = progress(f, f.token(), entry(f.asset1(), Map.of("temp", 40)));
        assertThat(same.get("outcome").asText()).isEqualTo("EXPIRED");
        assertThat(same.get("kept").asBoolean()).isTrue();
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).isEmpty();

        progress(f, f.token(), entry(f.asset1(), Map.of("temp", 41)));
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).hasSize(1);
        // Back to the round's own value: it still replaces what was kept a moment ago.
        progress(f, f.token(), entry(f.asset1(), Map.of("temp", 40)));
        assertThat((Map<String, Object>) voidRepository.findByLogSheetId(f.sheetId()).get(0).getPayload().get(0)
                .get("formData")).containsEntry("temp", 40);
    }

    private JsonNode resubmit(Fixture f, String key, long completedAt, String entriesJson) throws Exception {
        String body = """
                {"logSheets":[{"serverId":%d,"localId":"local-1","clientActionId":"%s","redelivery":true,
                  "completedAt":%d,"submittedAt":%d,"operatorName":"Op","entries":[%s]}]}
                """.formatted(f.sheetId(), key + "-" + f.sheetId(), completedAt, completedAt, entriesJson);
        return objectMapper.readTree(mockMvc.perform(post("/api/log-sheets/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.token()).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get(0);
    }

    // =====================================================================================
    // Late work with a photograph: expired → kept → extended → delivered, and what the tablet
    // then reads back. The photo is the part the earlier tests never carried.
    // =====================================================================================

    @Test
    void aLateRoundsPhotoSurvivesTheRefusalAndIsOnTheRoundAfterTheExtension() throws Exception {
        Fixture f = seed();
        pastDeadline(f);
        long walkedAt = System.currentTimeMillis();
        String photoId = UUID.randomUUID().toString();
        byte[] bytes = png(96);

        // The operator still holds the expired round, so the photo is the round's own file.
        upload(f, f.token(), photoId, f.asset1(), bytes).andExpect(status().isOk());
        JsonNode refused = submit(f, f.token(), "late-photo", walkedAt,
                entry(f.asset1(), Map.of("temp", 51, "photo", List.of(photoId))));
        assertThat(refused.get("outcome").asText()).isEqualTo("EXPIRED");
        assertThat(refused.get("kept").asBoolean()).isTrue();

        // Refused but kept: the kept row names the photo and the file is still there.
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).singleElement()
                .satisfies(v -> assertThat(objectMapper.writeValueAsString(v.getPayload())).contains(photoId));
        assertThat(attachmentRepository.findById(photoId)).get()
                .satisfies(a -> assertThat(a.isLive()).as("the holder's own file stays the round's").isTrue());
        // Not applied: the round still holds nothing for the asset.
        assertThat(entryFor(f, f.asset1()).getFormData()).doesNotContainKey("photo");

        assignmentService.extend(f.sheetId(), supervisorOf(f), System.currentTimeMillis() + 3_600_000L,
                ActionSource.WEB);
        // The tablet re-sends the same upload (idempotent) and the same completion under a new key.
        upload(f, f.token(), photoId, f.asset1(), bytes).andExpect(status().isOk());
        JsonNode delivered = submit(f, f.token(), "late-photo-after-extend", walkedAt,
                entry(f.asset1(), Map.of("temp", 51, "photo", List.of(photoId))));
        assertThat(delivered.get("outcome").asText()).isEqualTo("SUBMITTED");

        assertThat(entryFor(f, f.asset1()).getFormData())
                .containsEntry("temp", 51)
                .containsEntry("photo", Map.of("type", "attachment", "ids", List.of(photoId)));
        assertThat(attachmentRepository.findAll().stream().filter(a -> a.getId().equals(photoId)))
                .as("one file, never a second copy").hasSize(1);
        assertBundleCarries(f, photoId, 51);
        assertThat(download(f, photoId)).isEqualTo(bytes);
    }

    @Test
    void lateProgressWithAPhotoIsAppliedWithItsPhotoAfterTheExtension() throws Exception {
        Fixture f = seed();
        pastDeadline(f);
        String photoId = UUID.randomUUID().toString();
        byte[] bytes = png(80);
        upload(f, f.token(), photoId, f.asset1(), bytes).andExpect(status().isOk());

        JsonNode kept = progress(f, f.token(), entry(f.asset1(), Map.of("temp", 61, "photo", List.of(photoId))));
        assertThat(kept.get("outcome").asText()).isEqualTo("EXPIRED");
        assertThat(kept.get("kept").asBoolean()).isTrue();
        assertThat(entryFor(f, f.asset1()).getFormData()).doesNotContainKey("temp");

        assignmentService.extend(f.sheetId(), supervisorOf(f), System.currentTimeMillis() + 3_600_000L,
                ActionSource.WEB);
        JsonNode saved = progress(f, f.token(), entry(f.asset1(), Map.of("temp", 61, "photo", List.of(photoId))));

        assertThat(saved.get("outcome").asText()).isEqualTo("SAVED");
        assertThat(entryFor(f, f.asset1()).getFormData())
                .containsEntry("temp", 61)
                .containsEntry("photo", Map.of("type", "attachment", "ids", List.of(photoId)));
        assertThat(entryFor(f, f.asset2()).getFormData())
                .as("the asset the push did not name is left alone").doesNotContainKey("temp");
        assertBundleCarries(f, photoId, 61);
        assertThat(download(f, photoId)).isEqualTo(bytes);
    }

    @Test
    void aRoundHandedToSomebodyElseAfterExpiryNeverShowsTheFirstOperatorsLatePhotoOrReadings() throws Exception {
        // The counterweight: «never wrongly replaced». The first operator's late work is kept for
        // review, but the round's new holder starts from what the round holds — their bundle must
        // not carry the departed operator's photo, and their own reading is not overwritten.
        Fixture f = seed();
        pastDeadline(f);
        long walkedAt = System.currentTimeMillis();
        String photoId = UUID.randomUUID().toString();
        upload(f, f.token(), photoId, f.asset1(), png(70)).andExpect(status().isOk());
        submit(f, f.token(), "late-handover", walkedAt,
                entry(f.asset1(), Map.of("temp", 71, "photo", List.of(photoId))));

        Long supervisor = supervisorOf(f);
        assignmentService.extend(f.sheetId(), supervisor, System.currentTimeMillis() + 3_600_000L, ActionSource.WEB);
        User second = createOperator(f.unitId(), "late-op2-" + System.nanoTime(), "op12345");
        assignmentService.reassign(f.sheetId(), second.getId(), supervisor, ActionSource.WEB);
        String secondToken = loginToken(second.getUsername(), "op12345");

        JsonNode saved = progress(f, secondToken, entry(f.asset1(), Map.of("temp", 72)));
        assertThat(saved.get("outcome").asText()).isEqualTo("SAVED");
        // The first operator's re-send is now refused for them — it must not replace the new value.
        JsonNode stale = progress(f, f.token(), entry(f.asset1(), Map.of("temp", 71, "photo", List.of(photoId))));
        assertThat(stale.get("outcome").asText()).isNotEqualTo("SAVED");

        assertThat(entryFor(f, f.asset1()).getFormData())
                .containsEntry("temp", 72)
                .doesNotContainKey("photo");
        JsonNode bundle = bundle(f, secondToken);
        assertThat(bundle.get("attachments").toString()).doesNotContain(photoId);

        // The web fill page reads a field's files back after every upload and adopts any the
        // reading does not name. A supervisor adding a photo there must not pull the departed
        // operator's kept photo into the new holder's reading with it.
        String added = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .multipart("/log-sheets/{id}/attachments", f.sheetId())
                        .file(new org.springframework.mock.web.MockMultipartFile("file", "s.png", "image/png", png(66)))
                        .param("assetId", String.valueOf(f.asset1()))
                        .param("fieldKey", "photo")
                        .with(user(TestPrincipals.of(userRepository.findByUsername("admin").orElseThrow(),
                                Set.of("ADMIN"), List.of("POST:/log-sheets/{id}/complete",
                                        "CAP:LOGSHEET_COMPLETE_WEB_ANY"))))
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String addedId = objectMapper.readTree(added).get("id").asText();
        assertThat(entryFor(f, f.asset1()).getFormData())
                .containsEntry("temp", 72)
                .containsEntry("photo", Map.of("type", "attachment", "ids", List.of(addedId)));

        // Delivered by the new holder: the integration record lists their file and not the kept one.
        JsonNode done = submit(f, secondToken, "b-done", System.currentTimeMillis(), entry(f.asset1(),
                Map.of("temp", 72, "photo", Map.of("type", "attachment", "ids", List.of(addedId)))));
        assertThat(done.get("outcome").asText()).isEqualTo("SUBMITTED");
        String record = objectMapper.writeValueAsString(
                integrationLogSheetService.findDetail(f.sheetId()).orElseThrow());
        assertThat(record).contains(addedId).doesNotContain(photoId);
        // Still kept for the supervisor: the void names it and the file exists.
        assertThat(attachmentRepository.findById(photoId)).isPresent();
        assertThat(objectMapper.writeValueAsString(voidRepository.findByLogSheetId(f.sheetId())))
                .contains(photoId);
    }

    private org.springframework.test.web.servlet.ResultActions upload(Fixture f, String token, String id,
                                                                    Long assetId, byte[] bytes) throws Exception {
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .multipart("/api/attachments")
                .file(new org.springframework.mock.web.MockMultipartFile("file", "p.png", "image/png", bytes))
                .param("id", id)
                .param("logSheetId", String.valueOf(f.sheetId()))
                .param("assetId", String.valueOf(assetId))
                .param("fieldKey", "photo")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    @Autowired com.hnp.backendofflinefirst.service.IntegrationLogSheetService integrationLogSheetService;

    private JsonNode bundle(Fixture f, String token) throws Exception {
        MvcResult r = mockMvc.perform(get("/api/log-sheets/{id}/bundle", f.sheetId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(r.getResponse().getContentAsString());
    }

    /** What the tablet reads back after the extension: the value, and the photo as a live file. */
    private void assertBundleCarries(Fixture f, String photoId, int temp) throws Exception {
        JsonNode bundle = bundle(f, f.token());
        JsonNode asset = null;
        for (JsonNode e : bundle.get("entries")) {
            if (e.get("assetId").asLong() == f.asset1()) asset = e;
        }
        assertThat(asset).isNotNull();
        assertThat(asset.at("/formData/temp").asInt()).isEqualTo(temp);
        assertThat(asset.at("/formData/photo/ids/0").asText()).isEqualTo(photoId);
        assertThat(bundle.get("attachments").toString()).contains(photoId);
    }

    private byte[] download(Fixture f, String id) throws Exception {
        return mockMvc.perform(get("/api/attachments/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    /** A byte array that the magic-byte sniffer reads as a PNG of the requested length. */
    private static byte[] png(int length) {
        byte[] out = new byte[length];
        byte[] magic = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(magic, 0, out, 0, magic.length);
        for (int i = magic.length; i < length; i++) out[i] = (byte) (i * 31);
        return out;
    }

    private void pastDeadline(Fixture f) {
        LogSheet sheet = logSheetRepository.findById(f.sheetId()).orElseThrow();
        sheet.setDueAt(System.currentTimeMillis() - 600_000L);
        logSheetRepository.saveAndFlush(sheet);
    }

    /**
     * A real supervisor of the round's unit — extend and reassign are supervisor actions, and
     * reassign has no plant-wide bypass, so the lifecycle is driven exactly as the panel drives it.
     */
    private Long supervisorOf(Fixture f) {
        User sup = createOperator(f.unitId(), "late-sup-" + System.nanoTime(), "sup12345");
        userRoleRepository.findAll().stream()
                .filter(r -> r.getUserId().equals(sup.getId()))
                .forEach(userRoleRepository::delete);
        UserRole role = new UserRole();
        role.setUserId(sup.getId());
        role.setRoleId(roleRepository.findByCode("SUPERVISOR").orElseThrow().getId());
        userRoleRepository.saveAndFlush(role);
        UnitSupervisor link = new UnitSupervisor();
        link.setUnitId(f.unitId());
        link.setUserId(sup.getId());
        unitSupervisorRepository.saveAndFlush(link);
        return sup.getId();
    }

    private Long adminId() {
        return userRepository.findByUsername("admin").orElseThrow().getId();
    }

    private ApiSession sessionOf(String token) {
        String jti = jwtService.verify(token).orElseThrow().jti();
        return apiSessionRepository.findByJti(jti).orElseThrow();
    }

    private List<LogSheetActionLog> actionRows(Fixture f) {
        return actionLogRepository.findByLogSheetIdOrderByActionAtAsc(f.sheetId());
    }

    private List<LogSheetActionType> actions(Fixture f) {
        return actionRows(f).stream().map(LogSheetActionLog::getAction).toList();
    }

    @Test
    void evidenceOnlyCannotFinalizeAnOpenRoundAndRepeatedDeliveryKeepsOneCopy() throws Exception {
        Fixture f = seed();
        var originalStatus = logSheetRepository.findById(f.sheetId()).orElseThrow().getStatus();
        String body = """
                {"logSheets":[{"serverId":%d,"localId":"offline","clientActionId":"evidence-%d",
                  "evidenceOnly":true,"entries":[%s]}]}
                """.formatted(f.sheetId(), f.sheetId(), entry(f.asset1(), Map.of("temp", 77)));
        for (int attempt = 0; attempt < 2; attempt++) {
            var response = mockMvc.perform(post("/api/log-sheets/batch")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.token()).content(body))
                    .andExpect(status().isOk()).andReturn().getResponse();
            JsonNode result = objectMapper.readTree(response.getContentAsString()).get(0);
            assertThat(result.get("outcome").asText()).isEqualTo("SUPERSEDED");
            assertThat(result.get("kept").asBoolean()).isTrue();
        }
        assertThat(voidRepository.findByLogSheetId(f.sheetId())).hasSize(1);
        assertThat(logSheetRepository.findById(f.sheetId()).orElseThrow().getStatus()).isEqualTo(originalStatus);
    }

    private JsonNode submit(Fixture f, String token, String key, long completedAt, String entriesJson)
            throws Exception {
        String body = """
                {"logSheets":[{"serverId":%d,"localId":"local-1","clientActionId":"%s",
                  "completedAt":%d,"submittedAt":%d,"operatorName":"Op","entries":[%s]}]}
                """.formatted(f.sheetId(), key + "-" + f.sheetId(), completedAt, completedAt, entriesJson);
        MvcResult result = mockMvc.perform(post("/api/log-sheets/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get(0);
    }

    private JsonNode submitWithClock(Fixture f, String key, long completedAt, long clockOffsetMs, String entriesJson)
            throws Exception {
        String body = """
                {"logSheets":[{"serverId":%d,"localId":"local-1","clientActionId":"%s",
                  "completedAt":%d,"submittedAt":%d,"clientClockOffsetMs":%d,"operatorName":"Op","entries":[%s]}]}
                """.formatted(f.sheetId(), key + "-" + f.sheetId(), completedAt, completedAt, clockOffsetMs, entriesJson);
        MvcResult result = mockMvc.perform(post("/api/log-sheets/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + f.token())
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get(0);
    }

    private JsonNode progress(Fixture f, String token, String entriesJson) throws Exception {
        String body = """
                {"logSheets":[{"serverId":%d,"localId":"local-1","operatorName":"Op","entries":[%s]}]}
                """.formatted(f.sheetId(), entriesJson);
        MvcResult result = mockMvc.perform(post("/api/log-sheets/progress")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get(0);
    }

    private String entry(Long assetId, Map<String, Object> formData) throws Exception {
        return """
                {"assetId":%d,"classId":null,"formData":%s,"updatedAt":%d}
                """.formatted(assetId, objectMapper.writeValueAsString(formData), System.currentTimeMillis());
    }

    private LogSheetEntry entryFor(Fixture f, Long assetId) {
        return logSheetEntryRepository.findByLogSheetId(f.sheetId()).stream()
                .filter(e -> assetId.equals(e.getAssetId()))
                .findFirst()
                .orElseThrow();
    }

    private String loginToken(String username, String password) throws Exception {
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username,
                                "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(login.getResponse().getContentAsString())
                .get("accessToken").asText();
    }

    private User createOperator(Long unitId, String username, String rawPassword) {
        long now = System.currentTimeMillis();
        User user = new User();
        user.setUsername(username);
        user.setPersonnelCode("PC-" + UUID.randomUUID());
        user.setFullName("Late Work Operator");
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setActive(true);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        user = userRepository.saveAndFlush(user);

        UserRole userRole = new UserRole();
        userRole.setUserId(user.getId());
        userRole.setRoleId(roleRepository.findByCode("OPERATOR").orElseThrow().getId());
        userRoleRepository.saveAndFlush(userRole);

        UnitOperator link = new UnitOperator();
        link.setUnitId(unitId);
        link.setUserId(user.getId());
        unitOperatorRepository.saveAndFlush(link);
        return user;
    }

    /** A generated sheet ASSIGNED to a fresh operator of a fresh unit, two assets, due in an hour. */
    private Fixture seed() throws Exception {
        long now = System.currentTimeMillis();
        long nano = System.nanoTime();

        OperationalUnit unit = new OperationalUnit();
        unit.setCode("LATE-U-" + nano);
        unit.setName("Late Unit");
        unit.setCreatedAt(now);
        unit.setUpdatedAt(now);
        unit = operationalUnitRepository.saveAndFlush(unit);

        Location location = new Location();
        location.setCode("LATE-L-" + nano);
        location.setName("Late Hall");
        location.setCreatedAt(now);
        location.setUpdatedAt(now);
        location = locationRepository.saveAndFlush(location);

        AssetClass assetClass = new AssetClass();
        assetClass.setName("Late Pump " + nano);
        assetClass.setCreatedAt(now);
        assetClass.setUpdatedAt(now);
        assetClass = assetClassRepository.saveAndFlush(assetClass);
        FieldDefinition def = new FieldDefinition();
        def.setClassId(assetClass.getId());
        def.setKey("temp");
        def.setLabel("Temperature");
        def.setDataType("number");
        def.setRequired(false);
        def.setOrder(1);
        def.setCreatedAt(now);
        def.setUpdatedAt(now);
        fieldDefinitionRepository.saveAndFlush(def);
        FieldDefinition photo = new FieldDefinition();
        photo.setClassId(assetClass.getId());
        photo.setKey("photo");
        photo.setLabel("Photo");
        photo.setDataType("image");
        photo.setRequired(false);
        photo.setOrder(2);
        photo.setCreatedAt(now);
        photo.setUpdatedAt(now);
        fieldDefinitionRepository.saveAndFlush(photo);

        for (int i = 1; i <= 2; i++) {
            SubFunction subFunction = new SubFunction();
            subFunction.setCode("LATE-SF-" + i + "-" + nano);
            subFunction.setName("Late Sub " + i);
            subFunction.setTag("NFC-LATE-" + i + "-" + nano);
            subFunction.setCreatedAt(now);
            subFunction.setUpdatedAt(now);
            hierarchyService.applySubFunctionParent(
                    subFunction, AssetHierarchyService.SCOPE_LOCATION, location.getId());
            subFunction = hierarchyService.saveSubFunction(subFunction);

            AssetEntry asset = new AssetEntry();
            asset.setAssetCode("LATE-A" + i + "-" + nano);
            asset.setAssetName("Pump " + i);
            asset.setClassId(assetClass.getId());
            asset.setSubFunctionId(subFunction.getId());
            asset.setCreatedAt(now);
            asset.setUpdatedAt(now);
            assetEntryRepository.saveAndFlush(asset);
        }

        LogSheetTemplate template = new LogSheetTemplate();
        template.setName("Late Template " + nano);
        template.setScopeType(AssetHierarchyService.SCOPE_LOCATION);
        template.setScopeId(location.getId());
        template.setClassId(assetClass.getId());
        template.setOperationalUnitId(unit.getId());
        template.setGenerationMode(GenerationMode.MANUAL);
        template.setScheduleActive(false);
        template.setActive(true);
        template.setCreatedAt(now);
        template.setUpdatedAt(now);
        template = templateRepository.saveAndFlush(template);

        LogSheet sheet = generationService.generateFromTemplate(template, GenerationMode.MANUAL, null, now);

        User operator = createOperator(unit.getId(), "late-op-" + nano, "op12345");
        sheet.setAssigneeUserId(operator.getId());
        sheet.setAssignmentType(AssignmentType.SUPERVISOR_ASSIGNED);
        sheet.setAssignedAt(now);
        sheet.setDueAt(now + 3_600_000L);
        sheet.setStatus(LogSheetStatus.ASSIGNED);
        logSheetRepository.saveAndFlush(sheet);

        List<LogSheetEntry> entries = logSheetEntryRepository.findByLogSheetId(sheet.getId());
        assertThat(entries).hasSize(2);
        return new Fixture(sheet.getId(), entries.get(0).getAssetId(), entries.get(1).getAssetId(),
                unit.getId(), operator.getId(), loginToken(operator.getUsername(), "op12345"));
    }
}
