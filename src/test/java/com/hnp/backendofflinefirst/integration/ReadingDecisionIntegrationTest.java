package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.AlarmState;
import com.hnp.backendofflinefirst.domain.AssetStatusRequestStatus;
import com.hnp.backendofflinefirst.domain.LogSheetActionType;
import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.ReadingDecisionKind;
import com.hnp.backendofflinefirst.dto.LogSheetBundleDto;
import com.hnp.backendofflinefirst.dto.LogSheetEntryDto;
import com.hnp.backendofflinefirst.entity.AssetStatusChangeRequest;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetEntryRevision;
import com.hnp.backendofflinefirst.entity.LogSheetReadingDecision;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import com.hnp.backendofflinefirst.repository.AssetStatusChangeRequestRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetActionLogRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRevisionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetReadingDecisionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.service.AssetStatusRequestService;
import com.hnp.backendofflinefirst.service.AttachmentService;
import com.hnp.backendofflinefirst.service.IntegrationLogSheetService;
import com.hnp.backendofflinefirst.service.LogSheetAssignmentService;
import com.hnp.backendofflinefirst.service.LogSheetBundleService;
import com.hnp.backendofflinefirst.service.LogSheetVoidAcceptanceService;
import com.hnp.backendofflinefirst.service.ReadingDecisionService;
import com.hnp.backendofflinefirst.service.ReadingDecisionService.Choice;
import com.hnp.backendofflinefirst.service.alarm.AlarmEvaluationService;
import com.hnp.backendofflinefirst.service.alarm.AlarmRuleService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.RoundScenario;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * «بررسی ثبت‌ها» (V87): a supervisor rejects, chooses, puts back or corrects the reading of one asset.
 *
 * <p>The scenario throughout: Ali took the round and went offline, the round was given to Reza who finished
 * it, and Ali's readings then arrived too late and were kept.
 */
@Transactional
class ReadingDecisionIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired ReadingDecisionService readings;
    @Autowired LogSheetAssignmentService assignments;
    @Autowired LogSheetVoidAcceptanceService acceptance;
    @Autowired LogSheetReadingDecisionRepository decisions;
    @Autowired LogSheetEntryRevisionRepository revisions;
    @Autowired LogSheetActionLogRepository actions;
    @Autowired LogSheetRepository rounds;
    @Autowired LogSheetBundleService bundles;
    @Autowired IntegrationLogSheetService integration;
    @Autowired AttachmentService attachments;
    @Autowired AlarmEvaluationService evaluation;
    @Autowired AlarmRuleService alarmRules;
    @Autowired AlarmRepository alarms;
    @Autowired AssetStatusChangeRequestRepository statusRequests;
    @Autowired AssetStatusRequestService requestService;
    @Autowired FieldDefinitionRepository fields;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    RoundScenario plant;
    MockMvc mockMvc;
    long now;

    @BeforeEach
    void setUp() {
        plant = new RoundScenario(context, 3);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        now = System.currentTimeMillis();
    }

    // ------------------------------------------------------------------ the four decisions

    @Test
    void alisReadingOfOneAssetReplacesRezasAndRezasIsKeptUnderRezasName() {
        LogSheet sheet = rezaFinishedAliRefused();

        take(sheet, 0, "علی محل را درست خوانده بود");

        LogSheetEntry entry = plant.entry(sheet, 0);
        assertThat(entry.getFormData()).containsEntry("temp", 85).doesNotContainKey("note");
        assertThat(entry.getFilledByUserId()).isEqualTo(plant.ali.getId());
        assertThat(entry.getUpdatedAt()).isEqualTo(now - 2_000_000L);
        assertThat(entry.getMaxSeverity()).as("judged on the value that stands").isEqualTo("DANGER");
        // The round itself is still Reza's work, and nothing else of it moved.
        assertThat(plant.sheet(sheet).getCompletedByUserId()).isEqualTo(plant.reza.getId());
        assertThat(plant.sheet(sheet).getStatus()).isEqualTo(LogSheetStatus.SUBMITTED);
        assertThat(plant.entry(sheet, 1).getFormData()).containsEntry("temp", 32);

        assertThat(revisionsOf(entry)).singleElement().satisfies(revision -> {
            assertThat(revision.getFormData()).containsEntry("temp", 31).containsEntry("note", "رضا");
            assertThat(revision.getRecordedByUserId()).isEqualTo(plant.reza.getId());
            assertThat(revision.getSupersededByUserId()).isEqualTo(plant.supervisor.getId());
        });
        assertThat(decisionsOf(entry)).singleElement().satisfies(decision -> {
            assertThat(decision.getKind()).isEqualTo(ReadingDecisionKind.TAKE);
            assertThat(decision.getRemovedRevisionId()).isEqualTo(revisionsOf(entry).getFirst().getId());
            assertThat(decision.getSourceSubmissionId()).isEqualTo(plant.kept(sheet).getFirst().getId());
            assertThat(decision.getDecidedByUserId()).isEqualTo(plant.supervisor.getId());
            assertThat(decision.getReason()).isEqualTo("علی محل را درست خوانده بود");
        });
        // Only this asset was taken: Ali's submission stays open for the others, and Reza's round is
        // not copied beside it as though it had been refused.
        assertThat(plant.kept(sheet)).singleElement().satisfies(kept -> assertThat(kept.getAcceptedAt()).isNull());
        assertThat(actions.findAll()).anySatisfy(line -> {
            assertThat(line.getLogSheetId()).isEqualTo(sheet.getId());
            assertThat(line.getAction()).isEqualTo(LogSheetActionType.READING_DECISION);
            assertThat(line.getComment()).contains("پمپ 1").contains("رضا").contains("علی").contains("علی محل را درست");
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM alarm_evaluation_requests WHERE log_sheet_id = ? AND reason = 'REPLACED'",
                Integer.class, sheet.getId())).isOne();
    }

    @Test
    void anotherAssetOfTheSameSubmissionAndTheWholeOfItMayStillFollow() {
        LogSheet sheet = rezaFinishedAliRefused();
        take(sheet, 0, "اول");
        take(sheet, 1, "دوم");
        assertThat(plant.entry(sheet, 1).getFormData()).containsEntry("temp", 42);

        restore(sheet, 0, 0, "پشیمان شدم");
        LogSheetVoidSubmission alis = plant.kept(sheet).getFirst();
        supervising(() -> acceptance.accept(sheet.getId(), alis.getId(), new LogSheetVoidAcceptanceService.Decision(
                Set.of(plant.assets.getFirst().getId()), false, "همه", plant.sheet(sheet).getUpdatedAt()), plant.supervisor.getId()));

        assertThat(plant.sheet(sheet).getCompletedByUserId()).as("everything that still differed was taken")
                .isEqualTo(plant.ali.getId());
        assertThat(plant.kept(sheet).getFirst().getAcceptedAt()).isNotNull();
    }

    @Test
    void aRejectedReadingIsNoReadingAnywhereAndComesBackExactlyAsItWas() {
        LogSheet sheet = rezaFinishedAliRefused();
        LogSheetEntry before = copy(plant.entry(sheet, 0));

        reject(sheet, 0, "تجهیز اشتباه خوانده شده");

        LogSheetEntry empty = plant.entry(sheet, 0);
        assertThat(empty.getFormData()).isEmpty();
        assertThat(empty.getMaxSeverity()).as("what every report counts by").isNull();
        assertThat(empty.getFilledByUserId()).isNull();
        assertThat(empty.getUpdatedAt()).isNull();
        assertThat(revisionsOf(empty)).singleElement()
                .satisfies(revision -> assertThat(revision.getFormData()).isEqualTo(before.getFormData()));

        // The integration record and the tablet say it was rejected, not that nobody read it.
        var record = integrationOf(sheet);
        assertThat(record.get(0).readingRejectedAt()).isNotNull();
        assertThat(record.get(0).maxSeverity()).isNull();
        assertThat(record.get(1).readingRejectedAt()).isNull();
        assertThat(bundled(sheet, 0).getRejection()).satisfies(rejection -> {
            assertThat(rejection.byName()).isEqualTo("سارا");
            assertThat(rejection.reason()).isEqualTo("تجهیز اشتباه خوانده شده");
        });

        restore(sheet, 0, 0, "درست بود");

        LogSheetEntry back = plant.entry(sheet, 0);
        assertThat(back.getFormData()).isEqualTo(before.getFormData());
        assertThat(back.getFilledByUserId()).isEqualTo(before.getFilledByUserId());
        assertThat(back.getCreatedAt()).isEqualTo(before.getCreatedAt());
        assertThat(back.getUpdatedAt()).isEqualTo(before.getUpdatedAt());
        assertThat(back.getEntrySource()).isEqualTo(before.getEntrySource());
        assertThat(back.getMaxSeverity()).isEqualTo("OK");
        assertThat(bundled(sheet, 0).getRejection()).isNull();
        assertThat(integrationOf(sheet).get(0).readingRejectedAt()).isNull();
    }

    @Test
    void aTakenReadingMayBeRejectedAndAnyEarlierOneChosenAgainAnyNumberOfTimes() {
        LogSheet sheet = rezaFinishedAliRefused();
        take(sheet, 0, "یک");
        reject(sheet, 0, "دو");
        restore(sheet, 0, 0, "سه");
        assertThat(plant.entry(sheet, 0).getFilledByUserId()).isEqualTo(plant.reza.getId());
        take(sheet, 0, "چهار");
        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 85);
        assertThat(decisionsOf(plant.entry(sheet, 0))).extracting(LogSheetReadingDecision::getKind).containsExactly(
                ReadingDecisionKind.TAKE, ReadingDecisionKind.RESTORE, ReadingDecisionKind.REJECT, ReadingDecisionKind.TAKE);
    }

    @Test
    void aCorrectionStandsUnderTheSupervisorsNameAndChangesOnlyWhatTheyChanged() {
        LogSheet sheet = rezaFinishedAliRefused();

        correct(sheet, 0, Map.of("temp", "36.5", "note", "رضا"), "درجه دوباره خوانده شد");

        LogSheetEntry entry = plant.entry(sheet, 0);
        assertThat(entry.getFormData()).containsEntry("note", "رضا");
        assertThat(entry.getFormData().get("temp").toString()).isEqualTo("36.5");
        assertThat(entry.getFilledByUserId()).isEqualTo(plant.supervisor.getId());
        assertThat(entry.getEntrySource()).isEqualTo(LogSheetEntrySource.WEB);
        assertThat(entry.getCreatedAt()).as("the equipment was read when it was").isEqualTo(now - 500_000L);
        assertThat(revisionsOf(entry)).singleElement()
                .satisfies(revision -> assertThat(revision.getRecordedByUserId()).isEqualTo(plant.reza.getId()));

        // They may undo their own correction.
        restore(sheet, 0, 0, "اشتباه من بود");
        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 31);
    }

    @Test
    void aRejectedAssetMayBeGivenAValue() {
        LogSheet sheet = rezaFinishedAliRefused();
        reject(sheet, 0, "اشتباه");
        correct(sheet, 0, Map.of("temp", "50"), "خودم خواندم");
        assertThat(plant.entry(sheet, 0).getFilledByUserId()).isEqualTo(plant.supervisor.getId());
        assertThat(plant.entry(sheet, 0).getMaxSeverity()).isEqualTo("OK");
        assertThat(bundled(sheet, 0).getRejection()).isNull();
    }

    // ------------------------------------------------------------------ the next operator's tablet

    @Test
    void theNextOperatorsTabletReceivesWhatTheSupervisorDecided() {
        LogSheet sheet = rezaFinishedAliRefused();
        take(sheet, 0, "علی درست خوانده بود");
        reject(sheet, 1, "دوباره بخوانید");
        reopenFor(sheet, plant.user("مینا", "OPERATOR", plant.unit, false));

        assertThat(bundled(sheet, 0).getFormData()).containsEntry("temp", 85);
        assertThat(bundled(sheet, 0).getFilledByName()).isEqualTo("علی");
        assertThat(bundled(sheet, 1).getFormData()).isEmpty();
        assertThat(bundled(sheet, 1).getRejection().reason()).isEqualTo("دوباره بخوانید");
        assertThat(bundled(sheet, 2).getFormData()).containsEntry("temp", 33);
    }

    @Test
    void aTabletThatStillHoldsTheOldReadingCannotPutItBackByAccident() {
        LogSheet sheet = rezaFinishedAliRefused();
        take(sheet, 0, "علی درست خوانده بود");
        reject(sheet, 1, "دوباره بخوانید");
        reopenFor(sheet, plant.reza);

        // Reza's tablet kept his own copy as unsent work and sends all of it again with one new reading.
        assertThat(plant.submit(plant.reza, plant.submission(sheet, now + 5_000L, null,
                plant.reading(0, Map.of("temp", 31, "note", "رضا"), now - 500_000L),
                plant.reading(1, Map.of("temp", 32), now - 400_000L),
                plant.reading(2, Map.of("temp", 39), now + 4_000L))).getOutcome()).isEqualTo("SUBMITTED");

        assertThat(plant.entry(sheet, 0).getFormData()).as("the decision stands").containsEntry("temp", 85);
        assertThat(plant.entry(sheet, 0).getFilledByUserId()).isEqualTo(plant.ali.getId());
        assertThat(plant.entry(sheet, 1).getFormData()).isEmpty();
        assertThat(plant.entry(sheet, 2).getFormData()).containsEntry("temp", 39);
    }

    @Test
    void aNewReadingAfterTheDecisionStandsEvenWhenItSaysTheSame() {
        LogSheet sheet = rezaFinishedAliRefused();
        reject(sheet, 1, "دوباره بخوانید");
        reopenFor(sheet, plant.reza);

        plant.submit(plant.reza, plant.submission(sheet, now + 5_000L, null,
                plant.reading(1, Map.of("temp", 32), now + 4_000L)));

        assertThat(plant.entry(sheet, 1).getFormData()).containsEntry("temp", 32);
        assertThat(plant.entry(sheet, 1).getFilledByUserId()).isEqualTo(plant.reza.getId());
        assertThat(bundled(sheet, 1).getRejection()).as("a reading stands again").isNull();
    }

    // ------------------------------------------------------------------ what follows a reading

    @Test
    void anAlarmLosesTheReadingThatWasRejectedAndIsRaisedByTheOneThatWasChosen() {
        rule(1);
        LogSheet sheet = rezaFinishedAliRefused();
        evaluation.evaluateSheet(sheet.getId());
        assertThat(alarms.findLiveForAssets(List.of(plant.assets.getFirst().getId()))).isEmpty();

        take(sheet, 0, "علی");
        evaluation.evaluateSheet(sheet.getId(), "REPLACED");
        var raised = alarms.findLiveForAssets(List.of(plant.assets.getFirst().getId()));
        assertThat(raised).hasSize(1);

        reject(sheet, 0, "اشتباه بود");
        evaluation.evaluateSheet(sheet.getId(), "REPLACED");
        em.flush();
        assertThat(alarms.findById(raised.getFirst().getId()).orElseThrow().getState()).isEqualTo(AlarmState.CLOSED);
    }

    @Test
    void rejectingTheNormalReadingBetweenTwoBreachesRaisesTheAlarmTheyMake() {
        rule(2);
        finished(plant.reza, now - 30_000_000L, 90);
        LogSheet between = finished(plant.reza, now - 20_000_000L, 40);
        LogSheet last = finished(plant.reza, now - 10_000_000L, 91);
        evaluation.evaluateSheet(last.getId());
        assertThat(alarms.findLiveForAssets(List.of(plant.assets.getFirst().getId()))).isEmpty();

        reject(between, 0, "پمپ دیگری خوانده شده بود");
        evaluation.evaluateSheet(between.getId(), "REPLACED");

        assertThat(alarms.findLiveForAssets(List.of(plant.assets.getFirst().getId()))).hasSize(1);
    }

    @Test
    void aStatusRequestIsAskedForWhatStandsNowAndTheOldOneSaysItsReadingChanged() throws Exception {
        plant.field("status", "وضعیت", "select", 3, Map.of("options", List.of("در حال کار", "خاموش")));
        LogSheet sheet = plant.round(plant.reza);
        plant.submit(plant.reza, plant.submission(sheet, now, null,
                plant.reading(0, Map.of("temp", 30, "status", "خاموش"), now - 1_000L),
                plant.reading(1, Map.of("temp", 30), now - 1_000L)));
        assertThat(requestsOf(sheet)).extracting(AssetStatusChangeRequest::getRequestedStatus).containsExactly("خاموش");

        correct(sheet, 0, Map.of("temp", "30", "status", "در حال کار"), "روشن بود");
        assertThat(requestsOf(sheet)).extracting(AssetStatusChangeRequest::getRequestedStatus)
                .containsExactly("خاموش", "در حال کار");
        em.flush();
        String page = mockMvc.perform(get("/asset-status-requests").with(authentication(plant.signIn(plant.supervisor, "SUPERVISOR"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page.split("data-reading-replaced", -1)).as("only the request whose reading changed").hasSize(2);

        correct(sheet, 0, Map.of("temp", "31", "status", "در حال کار"), "دما");
        assertThat(requestsOf(sheet)).as("the same question is not asked twice").hasSize(2);
    }

    /** Issue R-73: the request outlives its reading, and nobody may approve what nobody reports any more. */
    @Test
    void aRequestWhoseReadingWasRejectedIsNotApprovedUntilTheReadingComesBack() throws Exception {
        LogSheet sheet = reportedOff();
        Long request = requestsOf(sheet).getFirst().getId();
        assertThat(statusPage()).as("the page as it was opened").contains(approveForm(request));

        reject(sheet, 0, "تجهیز دیگری بود");
        supervising(() -> refused(() -> requestService.decide(request, AssetStatusRequestStatus.APPROVED, null), "رد یا عوض شده"));
        mockMvc.perform(post("/asset-status-requests/{id}/decide", request).param("target", "APPROVED")
                        .with(authentication(plant.signIn(plant.supervisor, "SUPERVISOR"))).with(csrf()))
                .andExpect(flash().attribute("errorMessage", containsString("رد یا عوض شده")));
        assertThat(pumpStatus()).isEqualTo("در حال کار");
        assertThat(statusPage()).doesNotContain(approveForm(request)).contains("data-reading-replaced");

        restore(sheet, 0, 0, "درست بود");
        assertThat(statusPage()).contains(approveForm(request));
        supervising(() -> requestService.decide(request, AssetStatusRequestStatus.APPROVED, null));
        assertThat(pumpStatus()).isEqualTo("خاموش");
    }

    @Test
    void aRequestWhoseReadingWasCorrectedMayStillBeRejectedAndAskedByHand() {
        LogSheet sheet = reportedOff();
        Long request = requestsOf(sheet).getFirst().getId();
        correct(sheet, 0, Map.of("temp", "30", "status", "در حال کار"), "روشن بود");
        assertThat(requestsOf(sheet)).as("the pump is in that state already: no new request").hasSize(1);

        supervising(() -> refused(() -> requestService.decide(request, AssetStatusRequestStatus.APPROVED, null), "رد یا عوض شده"));
        supervising(() -> requestService.decide(request, AssetStatusRequestStatus.REJECTED, null));
        supervising(() -> refused(() -> requestService.decide(request, AssetStatusRequestStatus.APPROVED, null), "رد یا عوض شده"));

        Long pump = plant.assets.getFirst().getId();
        supervising(() -> requestService.raiseManual(pump, "خاموش", "برای تعمیر"));
        Long byHand = statusRequests.findFirstByAssetIdOrderByIdDesc(pump).orElseThrow().getId();
        supervising(() -> requestService.decide(byHand, AssetStatusRequestStatus.APPROVED, null));
        assertThat(pumpStatus()).isEqualTo("خاموش");
    }

    @Test
    void anApprovalGivenBeforeTheReadingChangedMayStillBeUndone() {
        LogSheet sheet = reportedOff();
        Long request = requestsOf(sheet).getFirst().getId();
        supervising(() -> requestService.decide(request, AssetStatusRequestStatus.APPROVED, null));
        reject(sheet, 0, "تجهیز دیگری بود");

        supervising(() -> requestService.decide(request, AssetStatusRequestStatus.PENDING, null));
        assertThat(pumpStatus()).isEqualTo("در حال کار");
        supervising(() -> refused(() -> requestService.decide(request, AssetStatusRequestStatus.APPROVED, null), "رد یا عوض شده"));
    }

    @Test
    void takingAnotherReadingDecidesTheRequestByWhatThatOneSays() {
        statusField();
        LogSheet sheet = plant.round(plant.reza);
        plant.submit(plant.reza, plant.submission(sheet, now, null, reads("خاموش")));
        plant.submit(plant.ali, plant.submission(sheet, now, null, reads("در حال کار")));
        Long request = requestsOf(sheet).getFirst().getId();

        take(sheet, 0, "علی درست خوانده بود");

        supervising(() -> refused(() -> requestService.decide(request, AssetStatusRequestStatus.APPROVED, null), "رد یا عوض شده"));
        assertThat(pumpStatus()).isEqualTo("در حال کار");
    }

    private void statusField() {
        plant.field("status", "وضعیت", "select", 3, Map.of("options", List.of("در حال کار", "خاموش")));
        jdbc.update("UPDATE asset_entries SET status = 'در حال کار' WHERE id = ?", plant.assets.getFirst().getId());
        em.clear();
    }

    /** A finished round that found the first pump off, while the panel says it runs. */
    private LogSheet reportedOff() {
        statusField();
        LogSheet sheet = plant.round(plant.reza);
        plant.submit(plant.reza, plant.submission(sheet, now, null, reads("خاموش"),
                plant.reading(1, Map.of("temp", 30), now - 1_000L)));
        assertThat(requestsOf(sheet)).hasSize(1);
        return sheet;
    }

    private LogSheetEntryDto reads(String status) {
        return plant.reading(0, Map.of("temp", 30, "status", status), now - 1_000L);
    }

    private String pumpStatus() {
        em.flush();
        return jdbc.queryForObject("SELECT status FROM asset_entries WHERE id = ?", String.class, plant.assets.getFirst().getId());
    }

    private String statusPage() throws Exception {
        em.flush();
        return mockMvc.perform(get("/asset-status-requests").with(authentication(plant.signIn(plant.supervisor, "SUPERVISOR"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString().replaceAll("\\s+", " ");
    }

    private static String approveForm(Long request) {
        return "data-confirm-tone=\"success\" action=\"/asset-status-requests/" + request + "/decide\"";
    }

    @Test
    void aRejectedPhotographMakesRoomForANewOneAndComesBackWithItsReading() {
        plant.field("photo", "عکس", "image", 3, null);
        LogSheet sheet = plant.round(plant.reza);
        String old = java.util.UUID.randomUUID().toString();
        plant.submit(plant.reza, plant.submission(sheet, now, null,
                plant.reading(0, Map.of("temp", 30, "photo", Map.of("type", "attachment", "ids", List.of(old))), now - 1_000L),
                plant.reading(1, Map.of("temp", 30), now - 1_000L)));
        file(old, sheet, plant.assets.getFirst().getId());

        reject(sheet, 0, "عکس تجهیز دیگری است");
        em.flush();
        assertThat(attachments.liveRoundFiles(plant.sheet(sheet), attachments.findForLogSheet(sheet.getId()),
                List.of(plant.entry(sheet, 0), plant.entry(sheet, 1)))).as("not the next operator's").isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE id = ? AND reclaimed_at IS NULL", Integer.class, old))
                .isOne();

        restore(sheet, 0, 0, "درست بود");
        assertThat(attachments.liveRoundFiles(plant.sheet(sheet), attachments.findForLogSheet(sheet.getId()),
                List.of(plant.entry(sheet, 0), plant.entry(sheet, 1)))).extracting(a -> a.getId()).containsExactly(old);
    }

    // ------------------------------------------------------------------ refusals

    @Test
    void onlyAFinishedRoundWaitingForApprovalMayBeDecided() {
        LogSheet sheet = rezaFinishedAliRefused();
        supervising(() -> assignments.approve(sheet.getId(), plant.supervisor.getId(), ActionSource.WEB, null));
        refused(() -> reject(sheet, 0, "دلیل"), "تأیید آن را پس بگیرید");

        LogSheet held = plant.round(plant.ali);
        refused(() -> reject(held, 0, "دلیل"), "فقط در لاگ شیت تکمیل‌شده");

        LogSheet voided = rezaFinishedAliRefused();
        supervising(() -> assignments.voidSubmitted(voided.getId(), plant.supervisor.getId(), ActionSource.WEB, "باطل"));
        refused(() -> reject(voided, 0, "دلیل"), "ابطال آن را لغو کنید");
    }

    @Test
    void whatCannotBeDecidedIsRefusedInWords() {
        LogSheet sheet = rezaFinishedAliRefused();
        refused(() -> reject(sheet, 0, "  "), "دلیل را بنویسید");
        refused(() -> supervising(() -> readings.decide(sheet.getId(), plant.entry(sheet, 0).getId(),
                new Choice(ReadingDecisionKind.REJECT, null, null, "دلیل", plant.sheet(sheet).getUpdatedAt() - 1),
                plant.supervisor.getId())), "این لاگ شیت بعد از باز شدن");
        refused(() -> correct(sheet, 0, Map.of("temp", "31", "note", "رضا"), "دلیل"), "هیچ مقداری عوض نشده");
        refused(() -> correct(sheet, 0, Map.of(), "دلیل"), "دست‌کم یک مقدار");
        refused(() -> correct(sheet, 0, Map.of("temp", "داغ"), "دلیل"), "باید عدد باشد");
        LogSheetEntry other = plant.entry(sheet, 1);
        reject(sheet, 1, "برای تاریخچه");
        refused(() -> supervising(() -> readings.decide(sheet.getId(), plant.entry(sheet, 0).getId(),
                new Choice(ReadingDecisionKind.RESTORE, revisionsOf(other).getFirst().getId(), null, "دلیل",
                        plant.sheet(sheet).getUpdatedAt()), plant.supervisor.getId())), "این ثبت پیشین برای این تجهیز پیدا نشد");
        refused(() -> reject(sheet, 1, "دوباره"), "ثبت معتبری ندارد");
        reject(sheet, 2, "دلیل");
        refused(() -> reject(sheet, 0, "دلیل"), "خود لاگ شیت را ابطال کنید");
        refused(() -> take(sheet, 2, "دلیل"), "مقدار دیگری ندارد");
        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 31);
    }

    @Test
    void anOperatorAndTheSupervisorOfAnotherUnitMayNotDecide() throws Exception {
        LogSheet sheet = rezaFinishedAliRefused();
        LogSheetEntry entry = plant.entry(sheet, 0);
        User stranger = plant.user("غریبه", "SUPERVISOR", plant.unit(null), true);
        assertThatThrownBy(() -> plant.as(stranger, "SUPERVISOR", () -> readings.decide(sheet.getId(), entry.getId(),
                choice(sheet, ReadingDecisionKind.REJECT, null, null, "دلیل"), stranger.getId())))
                .isInstanceOf(AccessDeniedException.class);
        for (var caller : List.of(plant.signIn(plant.reza, "OPERATOR"), plant.signIn(stranger, "SUPERVISOR"))) {
            mockMvc.perform(post(pageOf(sheet, 0) + "/reject").with(csrf()).with(authentication(caller))
                    .param("reason", "x").param("seenUpdatedAt", plant.sheet(sheet).getUpdatedAt().toString()));
            String page = mockMvc.perform(get(pageOf(sheet, 0)).with(authentication(caller)))
                    .andReturn().getResponse().getContentAsString();
            assertThat(page).doesNotContain("data-standing-reading");
        }
        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 31);
        mockMvc.perform(get("/log-sheets/" + sheet.getId()).with(authentication(plant.signIn(plant.reza, "OPERATOR"))))
                .andExpect(content().string(not(containsString("data-review-readings"))));
    }

    // ------------------------------------------------------------------ a permission for each action (V88)

    private static final String PAGE = "GET:/log-sheets/{id}/entries/{entryId}/readings";
    private static final String TAKE = "POST:/log-sheets/{id}/entries/{entryId}/readings/take";
    private static final String RESTORE = "POST:/log-sheets/{id}/entries/{entryId}/readings/restore";
    private static final String REJECT = "POST:/log-sheets/{id}/entries/{entryId}/readings/reject";
    private static final String CORRECT = "POST:/log-sheets/{id}/entries/{entryId}/readings/correct";

    @Test
    void theAdministratorAloneMayWriteAValueAndTheOtherActionsWentToWhoeverHadThem() {
        assertThat(rolesWith(CORRECT)).containsExactly("ADMIN");
        List<String> before = rolesWith("POST:/log-sheets/{id}/void-submissions/{voidId}/accept");
        assertThat(before).contains("SUPERVISOR");
        for (String code : List.of(PAGE, TAKE, RESTORE, REJECT)) {
            assertThat(rolesWith(code)).as(code).containsExactlyInAnyOrderElementsOf(before);
        }
        assertThat(rolesWith("POST:/log-sheets/{id}/entries/{entryId}/readings")).isEmpty();
    }

    @Test
    void eachActionIsRefusedWithoutItsOwnPermissionAndItsButtonIsNotDrawn() throws Exception {
        LogSheet sheet = rezaFinishedAliRefused();
        restore(rejectedFirst(sheet), 1, 0, "برگشت");
        Map<String, String> endingOf = Map.of(TAKE, "/take", RESTORE, "/restore", REJECT, "/reject", CORRECT, "/correct");
        grant("SUPERVISOR", CORRECT);
        for (String missing : endingOf.keySet()) {
            revoke("SUPERVISOR", missing);
            var caller = authentication(plant.signIn(plant.supervisor, "SUPERVISOR"));
            // Asset 0 has Ali's kept reading to take; asset 1 has an earlier one to put back.
            int asset = missing.equals(RESTORE) ? 1 : 0;
            String page = mockMvc.perform(get(pageOf(sheet, asset)).with(caller)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            for (var action : endingOf.entrySet()) {
                boolean offeredHere = !action.getKey().equals(asset == 1 ? TAKE : RESTORE);
                if (offeredHere) {
                    assertThat(page.contains(pageOf(sheet, asset) + action.getValue() + "\""))
                            .as("%s without %s", action.getKey(), missing).isEqualTo(!action.getKey().equals(missing));
                }
            }
            Map<String, Object> standing = Map.copyOf(plant.entry(sheet, asset).getFormData());
            int decided = revisionsOf(plant.entry(sheet, asset)).size();
            mockMvc.perform(post(pageOf(sheet, asset) + endingOf.get(missing)).with(csrf()).with(caller)
                            .param("sourceId", "1").param("reason", "دلیل")
                            .param("fd_" + plant.entry(sheet, asset).getId() + "_temp", "40")
                            .param("seenUpdatedAt", plant.sheet(sheet).getUpdatedAt().toString()))
                    .andExpect(flash().attribute("successMessage", nullValue()));
            assertThat(plant.entry(sheet, asset).getFormData()).as("without %s", missing).isEqualTo(standing);
            assertThat(revisionsOf(plant.entry(sheet, asset))).hasSize(decided);
            grant("SUPERVISOR", missing);
        }
    }

    @Test
    void withoutThePagePermissionTheRoundOffersNoWayInAndWithItAloneThePageIsReadOnly() throws Exception {
        LogSheet sheet = rezaFinishedAliRefused();
        for (String code : List.of(TAKE, RESTORE, REJECT)) {
            revoke("SUPERVISOR", code);
        }
        var reader = authentication(plant.signIn(plant.supervisor, "SUPERVISOR"));
        assertThat(mockMvc.perform(get(pageOf(sheet, 0)).with(reader)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString())
                .contains("data-standing-reading", "data-reading-candidate")
                .doesNotContain("data-bs-target=\"#decideModal\"", "data-correct-form");

        revoke("SUPERVISOR", PAGE);
        var nobody = authentication(plant.signIn(plant.supervisor, "SUPERVISOR"));
        assertThat(mockMvc.perform(get(pageOf(sheet, 0)).with(nobody)).andReturn().getResponse().getContentAsString())
                .doesNotContain("data-standing-reading");
        mockMvc.perform(get("/log-sheets/" + sheet.getId()).with(nobody))
                .andExpect(content().string(not(containsString("data-review-readings"))));
    }

    /** Asset 1's reading set aside, so that it has one to put back. */
    private LogSheet rejectedFirst(LogSheet sheet) {
        reject(sheet, 1, "نادرست");
        return sheet;
    }

    private List<String> rolesWith(String permission) {
        return jdbc.queryForList("""
                SELECT r.code FROM role_permissions rp JOIN roles r ON r.id = rp.role_id
                  JOIN permissions p ON p.id = rp.permission_id WHERE p.code = ?""", String.class, permission);
    }

    /** As a site does on the roles page. */
    private void grant(String role, String permission) {
        jdbc.update("""
                INSERT INTO role_permissions (role_id, permission_id)
                SELECT r.id, p.id FROM roles r CROSS JOIN permissions p WHERE r.code = ? AND p.code = ?
                ON CONFLICT DO NOTHING""", role, permission);
    }

    private void revoke(String role, String permission) {
        jdbc.update("""
                DELETE FROM role_permissions rp USING roles r, permissions p
                 WHERE rp.role_id = r.id AND rp.permission_id = p.id AND r.code = ? AND p.code = ?""", role, permission);
    }

    // ------------------------------------------------------------------ the pages

    @Test
    void thePageOffersEveryOtherReadingAndTheRoundSaysAfterwardsWhatHappened() throws Exception {
        LogSheet sheet = rezaFinishedAliRefused();
        grant("SUPERVISOR", CORRECT);
        var supervisor = authentication(plant.signIn(plant.supervisor, "SUPERVISOR"));

        mockMvc.perform(get("/log-sheets/" + sheet.getId()).with(supervisor))
                .andExpect(content().string(containsString(pageOf(sheet, 0))))
                .andExpect(content().string(not(containsString("data-readings-set-aside"))))
                .andExpect(content().string(not(containsString("data-approve-decisions"))));
        String page = mockMvc.perform(get(pageOf(sheet, 0)).with(supervisor)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(page).contains(pageOf(sheet, 0) + "/take\"", pageOf(sheet, 0) + "/reject\"", "اصلاح مقدار", "علی", "85")
                .doesNotContain("خطای نامشخص");
        assertThat(page.split("data-reading-candidate", -1)).hasSize(2);

        mockMvc.perform(post(pageOf(sheet, 0) + "/take").with(csrf()).with(supervisor)
                        .param("sourceId", plant.kept(sheet).getFirst().getId().toString()).param("reason", "علی درست خوانده")
                        .param("seenUpdatedAt", plant.sheet(sheet).getUpdatedAt().toString()))
                .andExpect(flash().attributeExists("successMessage"));
        mockMvc.perform(post(pageOf(sheet, 1) + "/reject").with(csrf()).with(supervisor)
                        .param("reason", "اشتباه").param("seenUpdatedAt", plant.sheet(sheet).getUpdatedAt().toString()))
                .andExpect(flash().attributeExists("successMessage"));
        String entry = plant.entry(sheet, 2).getId().toString();
        mockMvc.perform(post(pageOf(sheet, 2) + "/correct").with(csrf()).with(supervisor)
                        .param("fd_" + entry + "_temp", "44").param("reason", "خواندم")
                        .param("seenUpdatedAt", plant.sheet(sheet).getUpdatedAt().toString()))
                .andExpect(flash().attributeExists("successMessage"));
        em.flush();

        String round = mockMvc.perform(get("/log-sheets/" + sheet.getId()).with(supervisor)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(round).contains("data-readings-set-aside", "data-approve-decisions", "data-partly-taken",
                "با ثبت علی", "data-reading-mark=\"rejected\"", "data-reading-mark=\"corrected\"",
                "با مقدار اصلاح‌شدهٔ سرپرست جایگزین شد", "علی درست خوانده", "بررسی ثبت یک تجهیز",
                "ثبت 2 تجهیز به تصمیم سرپرست عوض شده و 1 تجهیز رد شده است");
        // What the round holds beside its assets is closed, and its heading says how much there is.
        assertThat(round).contains("ثبت‌هایی که سرپرست کنار گذاشته است", ">1 ارسال</span>", ">3 ثبت</span>");
        // Every section starts closed; only the alarms stand open, and only while they are being worked out.
        assertThat(round.replace("data-related-pending=\"true\" open=\"open\"", ""))
                .doesNotContain("<details open", "\" open=\"open\"");
        assertThat(round.split("log-detail-fold", -1)).as("voids, readings set aside, NFC faults, alarms").hasSize(5);
        // Ali's reading now stands; Reza's is the one on offer, once.
        String again = mockMvc.perform(get(pageOf(sheet, 0)).with(supervisor)).andReturn().getResponse().getContentAsString();
        assertThat(again).contains("/restore\"").doesNotContain("/take\"");
        assertThat(mockMvc.perform(get(pageOf(sheet, 1)).with(supervisor)).andReturn().getResponse().getContentAsString())
                .contains("این تجهیز ثبت معتبری ندارد", "data-rejection", "ثبت مقدار").doesNotContain("/reject\"");

        // One press approves all of it, and the page of an asset then says why nothing can be changed.
        supervising(() -> assignments.approve(sheet.getId(), plant.supervisor.getId(), ActionSource.WEB, null));
        em.flush();
        assertThat(plant.sheet(sheet).getStatus()).isEqualTo(LogSheetStatus.APPROVED);
        assertThat(mockMvc.perform(get(pageOf(sheet, 0)).with(supervisor)).andReturn().getResponse().getContentAsString())
                .contains("data-readings-refusal").doesNotContain("decideModal");
    }

    @Test
    void theMarksGoOnceAnOperatorRecordsTheAssetAgain() throws Exception {
        LogSheet sheet = rezaFinishedAliRefused();
        correct(sheet, 0, Map.of("temp", "36"), "اصلاح");
        reopenFor(sheet, plant.reza);
        long later = System.currentTimeMillis() + 60_000L;
        jdbc.update("UPDATE log_sheet_reading_decisions SET decided_at = decided_at - 1000");
        plant.submit(plant.reza, plant.submission(sheet, later, null, plant.reading(0, Map.of("temp", 37), later)));
        em.flush();
        em.clear();

        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 37);
        mockMvc.perform(get("/log-sheets/" + sheet.getId()).with(authentication(plant.signIn(plant.supervisor, "SUPERVISOR"))))
                .andExpect(content().string(not(containsString("data-reading-mark"))))
                .andExpect(content().string(containsString("data-readings-set-aside")));
    }

    // ------------------------------------------------------------------ steps

    /** Ali walked two pumps and lost the round to Reza, who read all three and finished it later. */
    private LogSheet rezaFinishedAliRefused() {
        LogSheet sheet = plant.round(plant.ali);
        supervising(() -> {
            assignments.release(sheet.getId(), plant.ali.getId(), ActionSource.WEB);
            assignments.claim(sheet.getId(), plant.reza.getId(), ActionSource.WEB);
        });
        assertThat(plant.submit(plant.reza, plant.submission(sheet, now, null,
                plant.reading(0, Map.of("temp", 31, "note", "رضا"), now - 500_000L),
                plant.reading(1, Map.of("temp", 32), now - 400_000L),
                plant.reading(2, Map.of("temp", 33), now - 300_000L))).getOutcome()).isEqualTo("SUBMITTED");
        assertThat(plant.submit(plant.ali, plant.submission(sheet, now - 1_800_000L, null,
                plant.reading(0, Map.of("temp", 85), now - 2_000_000L),
                plant.reading(1, Map.of("temp", 42), now - 1_900_000L),
                plant.reading(2, null, 0))).getOutcome()).isEqualTo("SUPERSEDED");
        return sheet;
    }

    /** A round of two pumps finished at that moment, the first with this temperature. */
    private LogSheet finished(User operator, long at, int temperature) {
        LogSheet sheet = plant.round(plant.unit, operator, at + 3_600_000L);
        plant.submit(operator, plant.submission(sheet, at, null,
                plant.reading(0, Map.of("temp", temperature), at), plant.reading(1, Map.of("temp", 20), at)));
        jdbc.update("UPDATE log_sheets SET status = 'SUBMITTED', completed_at = ?, submitted_at = ? WHERE id = ?", at, at, sheet.getId());
        jdbc.update("UPDATE log_sheet_entries SET form_data = jsonb_build_object('temp', ?::int), max_severity = ?, "
                        + "breached_fields = CASE WHEN ?::int > 80 THEN '[\"temp\"]'::jsonb END, filled_by_user_id = ?, updated_at = ? "
                        + "WHERE log_sheet_id = ? AND asset_id = ?",
                temperature, temperature > 80 ? "DANGER" : "OK", temperature, operator.getId(), at,
                sheet.getId(), plant.assets.getFirst().getId());
        em.flush();
        em.clear();
        return plant.sheet(sheet);
    }

    private void reopenFor(LogSheet sheet, User operator) {
        supervising(() -> {
            assignments.reopenSubmittedWithExtend(sheet.getId(), plant.supervisor.getId(),
                    System.currentTimeMillis() + 7_200_000L, ActionSource.WEB, "ادامه");
            assignments.release(sheet.getId(), plant.supervisor.getId(), ActionSource.WEB);
            assignments.assign(sheet.getId(), operator.getId(), plant.supervisor.getId(), ActionSource.WEB);
        });
        em.flush();
        em.clear();
    }

    private void rule(int consecutive) {
        Long temperature = fields.findByClassIdAndKeyIgnoreCase(plant.pumps.getId(), "temp").orElseThrow().getId();
        plant.as(plant.supervisor, "ADMIN", () -> alarmRules.create(new AlarmRuleService.RuleForm(null, "FIELDS",
                List.of(temperature), "DANGER", consecutive, 1, null, "HIGH", "بررسی", true), plant.supervisor.getId()));
    }

    private void reject(LogSheet sheet, int asset, String reason) {
        decide(sheet, asset, ReadingDecisionKind.REJECT, null, null, reason);
    }

    private void take(LogSheet sheet, int asset, String reason) {
        decide(sheet, asset, ReadingDecisionKind.TAKE, plant.kept(sheet).getFirst().getId(), null, reason);
    }

    /** Puts back the asset's earlier reading of that number, the oldest being 0. */
    private void restore(LogSheet sheet, int asset, int revision, String reason) {
        decide(sheet, asset, ReadingDecisionKind.RESTORE, revisionsOf(plant.entry(sheet, asset)).get(revision).getId(), null, reason);
    }

    private void correct(LogSheet sheet, int asset, Map<String, Object> values, String reason) {
        decide(sheet, asset, ReadingDecisionKind.CORRECT, null, values, reason);
    }

    private void decide(LogSheet sheet, int asset, ReadingDecisionKind kind, Long source, Map<String, Object> values, String reason) {
        supervising(() -> readings.decide(sheet.getId(), plant.entry(sheet, asset).getId(),
                choice(sheet, kind, source, values, reason), plant.supervisor.getId()));
    }

    private Choice choice(LogSheet sheet, ReadingDecisionKind kind, Long source, Map<String, Object> values, String reason) {
        return new Choice(kind, source, values, reason, plant.sheet(sheet).getUpdatedAt());
    }

    private void supervising(Runnable work) {
        plant.as(plant.supervisor, "SUPERVISOR", work);
    }

    private static void refused(Runnable work, String persian) {
        assertThatThrownBy(work::run).satisfies(e -> assertThat(ErrorTranslator.toFa(e.getMessage())).contains(persian));
    }

    private String pageOf(LogSheet sheet, int asset) {
        return "/log-sheets/" + sheet.getId() + "/entries/" + plant.entry(sheet, asset).getId() + "/readings";
    }

    private List<LogSheetEntryRevision> revisionsOf(LogSheetEntry entry) {
        return revisions.findByLogSheetEntryIdOrderByIdAsc(entry.getId());
    }

    private List<LogSheetReadingDecision> decisionsOf(LogSheetEntry entry) {
        return decisions.findByLogSheetEntryIdOrderByIdDesc(entry.getId());
    }

    private List<AssetStatusChangeRequest> requestsOf(LogSheet sheet) {
        return statusRequests.findAll().stream().filter(r -> sheet.getId().equals(r.getLogSheetId()))
                .sorted(java.util.Comparator.comparing(AssetStatusChangeRequest::getId)).toList();
    }

    private List<com.hnp.backendofflinefirst.dto.integration.IntegrationLogSheetDetail.AssetRecord> integrationOf(LogSheet sheet) {
        return integration.findDetail(sheet.getId()).orElseThrow().assets().stream()
                .sorted(java.util.Comparator.comparing(a -> a.asset().id())).toList();
    }

    private LogSheetEntryDto bundled(LogSheet sheet, int asset) {
        LogSheetBundleDto bundle = bundles.buildFullBundle(plant.sheet(sheet));
        return bundle.getEntries().stream().filter(e -> plant.assets.get(asset).getId().equals(e.getAssetId()))
                .findFirst().orElseThrow();
    }

    private static LogSheetEntry copy(LogSheetEntry live) {
        LogSheetEntry copy = new LogSheetEntry();
        org.springframework.beans.BeanUtils.copyProperties(live, copy);
        copy.setFormData(new java.util.LinkedHashMap<>(live.getFormData()));
        return copy;
    }

    private void file(String id, LogSheet sheet, Long assetId) {
        em.flush();
        jdbc.update("""
                INSERT INTO attachments (id, log_sheet_id, asset_id, field_key, kind, mime_type, size_bytes, sha256, storage_key, uploaded_at)
                VALUES (?, ?, ?, 'photo', 'IMAGE', 'image/webp', 10, repeat('a', 64), ?, ?)""",
                id, sheet.getId(), assetId, "2026/12/31/" + id, now);
    }
}
