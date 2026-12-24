package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.LogSheetActionType;
import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.LogSheetActionLogRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRevisionRepository;
import com.hnp.backendofflinefirst.service.LogSheetAssignmentService;
import com.hnp.backendofflinefirst.service.LogSheetVoidAcceptanceService;
import com.hnp.backendofflinefirst.service.LogSheetVoidAcceptanceService.Decision;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.RoundScenario;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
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
 * «پذیرش به‌عنوان ثبت اصلی» (V79): a supervisor makes a refused submission the round's main one.
 * What it replaces is kept, whole and per asset; accepting that copy puts the round back.
 */
@Transactional
class AcceptKeptSubmissionIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired LogSheetVoidAcceptanceService acceptance;
    @Autowired LogSheetAssignmentService assignments;
    @Autowired LogSheetEntryRevisionRepository revisions;
    @Autowired LogSheetActionLogRepository actions;
    @Autowired JdbcTemplate jdbc;

    RoundScenario plant;
    MockMvc mockMvc;
    long now;

    @BeforeEach
    void setUp() {
        plant = new RoundScenario(context, 3);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        now = System.currentTimeMillis();
    }

    @Test
    void theOlderSubmissionBecomesTheMainOneAndNothingOfTheOtherIsLost() {
        LogSheet sheet = rezaFinishedAliRefused();
        LogSheetVoidSubmission alis = plant.kept(sheet).getFirst();

        accept(sheet, alis, 0, 1);

        LogSheet stored = plant.sheet(sheet);
        assertThat(stored.getStatus()).isEqualTo(LogSheetStatus.SUBMITTED);
        assertThat(stored.getCompletedByUserId()).isEqualTo(plant.ali.getId());
        // Ali's tablet finished half an hour before Reza's. That does not matter; only the decision does.
        assertThat(stored.getCompletedAt()).isEqualTo(now - 1_800_000L);
        assertThat(stored.getOperatorName()).isEqualTo("علی");

        LogSheetEntry first = plant.entry(sheet, 0);
        assertThat(first.getFormData()).containsEntry("temp", 85).doesNotContainKey("note");
        assertThat(first.getFilledByUserId()).isEqualTo(plant.ali.getId());
        assertThat(first.getUpdatedAt()).isEqualTo(now - 2_000_000L);
        assertThat(first.getEntrySource()).isEqualTo(LogSheetEntrySource.PWA_NFC);
        assertThat(first.getMaxSeverity()).as("judged again on the accepted value").isEqualTo("DANGER");
        // Pump 3: only Reza read it. An empty asset in a submission never removes a reading.
        assertThat(plant.entry(sheet, 2).getFormData()).containsEntry("temp", 33);
        assertThat(plant.entry(sheet, 2).getFilledByUserId()).isEqualTo(plant.reza.getId());

        // Reza's values are previous values under Reza's name, superseded by the supervisor.
        var previous = revisions.findAll().stream().filter(r -> sheet.getId().equals(r.getLogSheetId())).toList();
        assertThat(previous).hasSize(2).allSatisfy(r -> {
            assertThat(r.getRecordedByUserId()).isEqualTo(plant.reza.getId());
            assertThat(r.getSupersededByUserId()).isEqualTo(plant.supervisor.getId());
        });
        assertThat(previous).anySatisfy(r -> assertThat(r.getFormData()).containsEntry("temp", 31).containsEntry("note", "رضا"));

        // And Reza's submission stands whole beside the refused one.
        List<LogSheetVoidSubmission> kept = plant.kept(sheet);
        assertThat(kept).hasSize(2);
        assertThat(kept.get(0).getAcceptedByUserId()).isEqualTo(plant.supervisor.getId());
        assertThat(kept.get(0).getAcceptReason()).isEqualTo("علی محل را درست خوانده بود");
        assertThat(kept.get(1).isDisplaced()).isTrue();
        assertThat(kept.get(1).getSubmittedByUserId()).isEqualTo(plant.reza.getId());
        assertThat(kept.get(1).getPayload()).hasSize(3);

        var line = actions.findAll().stream().filter(a -> sheet.getId().equals(a.getLogSheetId())
                && a.getAction() == LogSheetActionType.ACCEPT_SUBMISSION).toList();
        assertThat(line).singleElement().satisfies(a -> {
            assertThat(a.getActorUserId()).isEqualTo(plant.supervisor.getId());
            assertThat(a.getFromUserId()).isEqualTo(plant.reza.getId());
            assertThat(a.getToUserId()).isEqualTo(plant.ali.getId());
            assertThat(a.getComment()).contains("علی محل را درست خوانده بود");
        });
        // The per-asset history the reports read follows the new completion time.
        assertThat(jdbc.queryForList("SELECT DISTINCT accepted_at FROM log_sheet_entries WHERE log_sheet_id = ?",
                Long.class, sheet.getId())).containsExactly(now - 1_800_000L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM alarm_evaluation_requests WHERE log_sheet_id = ? AND reason = 'REPLACED'",
                Integer.class, sheet.getId())).isOne();
    }

    @Test
    void acceptingTheDisplacedCopyPutsTheRoundBackExactly() {
        LogSheet sheet = rezaFinishedAliRefused();
        LogSheet before = snapshot(plant.sheet(sheet));
        Map<Long, Map<String, Object>> readings = readings(sheet);

        accept(sheet, plant.kept(sheet).getFirst(), 0, 1);
        LogSheetVoidSubmission rezas = plant.kept(sheet).get(1);
        accept(sheet, rezas, 0, 1);

        LogSheet after = plant.sheet(sheet);
        assertThat(after.getCompletedByUserId()).isEqualTo(before.getCompletedByUserId());
        assertThat(after.getCompletedAt()).isEqualTo(before.getCompletedAt());
        assertThat(after.getSubmittedAt()).isEqualTo(before.getSubmittedAt());
        assertThat(after.getOperatorName()).isEqualTo(before.getOperatorName());
        assertThat(readings(sheet)).isEqualTo(readings);
        assertThat(plant.entry(sheet, 0).getFilledByUserId()).isEqualTo(plant.reza.getId());
        assertThat(plant.entry(sheet, 0).getMaxSeverity()).isEqualTo("OK");
        // Ali's submission can be brought back too: it is now the displaced copy.
        assertThat(plant.kept(sheet)).hasSize(3);
    }

    @Test
    void aSupervisorMayTakeOneAssetAndTheRoundStaysTheWorkOfWhoeverFinishedIt() {
        LogSheet sheet = rezaFinishedAliRefused();

        accept(sheet, plant.kept(sheet).getFirst(), 1);

        assertThat(plant.sheet(sheet).getCompletedByUserId()).isEqualTo(plant.reza.getId());
        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 31);
        assertThat(plant.entry(sheet, 1).getFormData()).containsEntry("temp", 42);
        assertThat(plant.entry(sheet, 1).getFilledByUserId()).isEqualTo(plant.ali.getId());
    }

    @Test
    void aRoundFinishedAfterItsDeadlineIsCompletedByAcceptingWhatWasRefused() {
        LogSheet sheet = plant.round(plant.unit, plant.ali, now - 600_000L);
        assertThat(plant.submit(plant.ali, plant.submission(sheet, now, null,
                plant.reading(0, Map.of("temp", 40), now - 300_000L))).getOutcome()).isEqualTo("EXPIRED");
        assertThat(plant.sheet(sheet).getStatus()).isEqualTo(LogSheetStatus.EXPIRED);

        accept(sheet, plant.kept(sheet).getFirst(), 0);

        LogSheet stored = plant.sheet(sheet);
        assertThat(stored.getStatus()).isEqualTo(LogSheetStatus.SUBMITTED);
        assertThat(stored.getExpiredAt()).isNull();
        assertThat(stored.getCompletedAt()).as("late stays late in the compliance report").isGreaterThan(stored.getDueAt());
        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 40);
        assertThat(plant.kept(sheet)).as("nothing stood before, so nothing is displaced").hasSize(1);
    }

    @Test
    void aCancelledRoundCanStillTakeTheWorkThatWasDone() {
        LogSheet sheet = plant.round(plant.ali);
        assignments(() -> assignments.cancel(sheet.getId(), plant.supervisor.getId(), ActionSource.WEB, "اشتباه"));
        assertThat(plant.submit(plant.ali, plant.submission(sheet, now, null,
                plant.reading(0, Map.of("temp", 40), now))).getOutcome()).isEqualTo("CANCELLED");

        accept(sheet, plant.kept(sheet).getFirst(), 0);

        assertThat(plant.sheet(sheet).getStatus()).isEqualTo(LogSheetStatus.SUBMITTED);
        assertThat(plant.sheet(sheet).getCancelledAt()).isNull();
    }

    @Test
    void theRoundsOwnAnswersMoveAsOneUnitAndStandUnderTheirAuthor() {
        LogSheet sheet = plant.round(plant.ali);
        plant.ask(sheet, RoundScenario.question("clear", "محوطه پاک بود؟", "text", false),
                RoundScenario.question("remark", "توضیح", "text", false));
        handOver(sheet);
        plant.submit(plant.reza, plant.submission(sheet, now, Map.of("clear", "بله", "remark", "عادی")));
        plant.submit(plant.ali, plant.submission(sheet, now - 1_000L, Map.of("clear", "خیر")));

        as(() -> acceptance.accept(sheet.getId(), plant.kept(sheet).getFirst().getId(),
                new Decision(Set.of(), true, "دلیل", plant.sheet(sheet).getUpdatedAt()), plant.supervisor.getId()));

        LogSheet stored = plant.sheet(sheet);
        assertThat(stored.getSheetFormData()).isEqualTo(Map.of("clear", "خیر"));
        assertThat(stored.getSheetFormFilledByUserId()).isEqualTo(plant.ali.getId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM log_sheet_revisions WHERE log_sheet_id = ?",
                Integer.class, sheet.getId())).isOne();
    }

    // ------------------------------------------------------------------ refusals

    @Test
    void anApprovedRoundAndARoundInSomebodysHandsAreRefused() {
        LogSheet approved = rezaFinishedAliRefused();
        LogSheetVoidSubmission kept = plant.kept(approved).getFirst();
        assignments(() -> assignments.approve(approved.getId(), plant.supervisor.getId(), ActionSource.WEB, null));
        assertThatThrownBy(() -> accept(approved, kept, 0)).isInstanceOf(IllegalStateException.class)
                .satisfies(e -> assertThat(ErrorTranslator.toFa(e.getMessage())).contains("تأیید آن را پس بگیرید"));

        LogSheet held = plant.round(plant.ali);
        handOver(held);
        plant.submit(plant.ali, plant.submission(held, now, null, plant.reading(0, Map.of("temp", 40), now)));
        assertThatThrownBy(() -> accept(held, plant.kept(held).getFirst(), 0)).isInstanceOf(IllegalStateException.class)
                .satisfies(e -> assertThat(ErrorTranslator.toFa(e.getMessage())).contains("در دست تکمیل"));

        assignments(() -> assignments.release(held.getId(), plant.supervisor.getId(), ActionSource.WEB));
        accept(held, plant.kept(held).getFirst(), 0);
        assertThat(plant.sheet(held).getCompletedByUserId()).isEqualTo(plant.ali.getId());
    }

    @Test
    void aReasonIsRequiredTheSameSubmissionIsAcceptedOnceAndAStalePageIsRefused() {
        LogSheet sheet = rezaFinishedAliRefused();
        LogSheetVoidSubmission alis = plant.kept(sheet).getFirst();
        Long seen = plant.sheet(sheet).getUpdatedAt();
        Set<Long> first = Set.of(plant.assets.getFirst().getId());

        assertThatThrownBy(() -> as(() -> acceptance.accept(sheet.getId(), alis.getId(),
                new Decision(first, false, "  ", seen), plant.supervisor.getId())))
                .hasMessage("A reason is required to accept a submission.");
        assertThatThrownBy(() -> as(() -> acceptance.accept(sheet.getId(), alis.getId(),
                new Decision(first, false, "دلیل", seen - 1), plant.supervisor.getId())))
                .hasMessageContaining("changed after the page was opened");
        assertThatThrownBy(() -> as(() -> acceptance.accept(sheet.getId(), alis.getId(),
                new Decision(Set.of(), false, "دلیل", seen), plant.supervisor.getId())))
                .hasMessageContaining("Choose at least one");

        accept(sheet, alis, 0, 1);
        assertThatThrownBy(() -> accept(sheet, alis, 0)).hasMessage("This submission was already accepted.");
    }

    @Test
    void aSubmissionOfAnotherRoundAndASupervisorOfAnotherUnitAreRefused() {
        LogSheet sheet = rezaFinishedAliRefused();
        LogSheet other = rezaFinishedAliRefused();
        LogSheetVoidSubmission others = plant.kept(other).getFirst();
        assertThatThrownBy(() -> accept(sheet, others, 0)).hasMessage("Void submission not found.");

        User stranger = plant.user("غریبه", "SUPERVISOR", plant.unit(null), true);
        LogSheetVoidSubmission alis = plant.kept(sheet).getFirst();
        assertThatThrownBy(() -> plant.as(stranger, "SUPERVISOR", () -> acceptance.accept(sheet.getId(), alis.getId(),
                decision(sheet, 0), stranger.getId()))).isInstanceOf(AccessDeniedException.class);
        assertThat(plant.sheet(sheet).getCompletedByUserId()).isEqualTo(plant.reza.getId());
    }

    @Test
    void aValueTheRoundCannotStoreIsNamedAndTheOthersMayStillBeTaken() {
        LogSheet sheet = plant.round(plant.ali);
        handOver(sheet);
        plant.submit(plant.reza, plant.submission(sheet, now, null, plant.reading(0, Map.of("temp", 31), now)));
        plant.submit(plant.ali, plant.submission(sheet, now, null,
                plant.reading(0, Map.of("temp", "خیلی داغ"), now), plant.reading(1, Map.of("temp", 42), now)));

        assertThatThrownBy(() -> accept(sheet, plant.kept(sheet).getFirst(), 0, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertThat(ErrorTranslator.toFa(e.getMessage())).contains("پمپ 1").contains("باید عدد باشد"));

        accept(sheet, plant.kept(sheet).getFirst(), 1);
        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 31);
        assertThat(plant.entry(sheet, 1).getFormData()).containsEntry("temp", 42);
    }

    @Test
    void theDisplacedCopyTakesNoSlotOfTheFiveAPersonMayLeave() {
        LogSheet sheet = rezaFinishedAliRefused();
        accept(sheet, plant.kept(sheet).getFirst(), 0, 1);

        for (int i = 0; i < 5; i++) {
            assertThat(plant.submit(plant.reza, plant.submission(sheet, now, null,
                    plant.reading(0, Map.of("temp", 60 + i), now))).getKept()).isTrue();
        }
        assertThat(plant.submit(plant.reza, plant.submission(sheet, now, null,
                plant.reading(0, Map.of("temp", 70), now))).getKept()).isFalse();
    }

    // ------------------------------------------------------------------ files

    @Test
    void thePhotographsGoWithTheReadingsThatNameThem() {
        LogSheet sheet = plant.round(plant.ali);
        plant.ask(sheet, RoundScenario.question("photo", "عکس محوطه", "image", false));
        handOver(sheet);
        String rezas = java.util.UUID.randomUUID().toString();
        String alis = java.util.UUID.randomUUID().toString();
        plant.submit(plant.reza, plant.submission(sheet, now, Map.of("photo", media(rezas))));
        plant.submit(plant.ali, plant.submission(sheet, now, Map.of("photo", media(alis))));
        file(rezas, sheet, null);
        file(alis, sheet, plant.kept(sheet).getFirst().getId());

        as(() -> acceptance.accept(sheet.getId(), plant.kept(sheet).getFirst().getId(),
                new Decision(Set.of(), true, "دلیل", plant.sheet(sheet).getUpdatedAt()), plant.supervisor.getId()));

        assertThat(owner(alis)).as("the accepted photo is the round's").isNull();
        assertThat(owner(rezas)).as("the replaced one goes with its copy").isEqualTo(plant.kept(sheet).get(1).getId());

        as(() -> acceptance.accept(sheet.getId(), plant.kept(sheet).get(1).getId(),
                new Decision(Set.of(), true, "برگشت", plant.sheet(sheet).getUpdatedAt()), plant.supervisor.getId()));
        assertThat(owner(rezas)).isNull();
        assertThat(owner(alis)).isNotNull();
    }

    // ------------------------------------------------------------------ the page

    @Test
    void thePageComparesOffersTheButtonToTheSupervisorOnlyAndSaysAfterwardsWhoDecided() throws Exception {
        LogSheet sheet = rezaFinishedAliRefused();
        LogSheetVoidSubmission alis = plant.kept(sheet).getFirst();
        String page = "/log-sheets/" + sheet.getId() + "/void-submissions/" + alis.getId();

        mockMvc.perform(get(page).with(authentication(plant.signIn(plant.supervisor, "SUPERVISOR"))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("پذیرش به‌عنوان ثبت اصلی")))
                .andExpect(content().string(containsString("مطمئنم، ثبت اصلی شود")))
                // Nothing is wrong with these values, so the page must not say so nor hold their ticks back.
                .andExpect(content().string(not(containsString("خطای نامشخص"))))
                .andExpect(content().string(not(containsString("disabled=\"disabled\""))))
                .andExpect(content().string(containsString("name=\"assets\" value=\"" + plant.assets.get(1).getId() + "\"")))
                .andExpect(content().string(not(containsString("name=\"assets\" value=\"" + plant.assets.get(2).getId() + "\""))));
        mockMvc.perform(get(page).with(authentication(plant.signIn(plant.reza, "OPERATOR"))))
                .andExpect(content().string(not(containsString("data-void-acceptance"))));
        mockMvc.perform(post(page + "/accept").with(csrf()).with(authentication(plant.signIn(plant.reza, "OPERATOR")))
                .param("reason", "x")).andExpect(result -> assertThat(plant.sheet(sheet).getCompletedByUserId())
                .isEqualTo(plant.reza.getId()));

        mockMvc.perform(post(page + "/accept").with(csrf()).with(authentication(plant.signIn(plant.supervisor, "SUPERVISOR")))
                        .param("assets", plant.assets.get(0).getId().toString(), plant.assets.get(1).getId().toString())
                        .param("reason", "علی محل را درست خوانده بود")
                        .param("seenUpdatedAt", plant.sheet(sheet).getUpdatedAt().toString()))
                .andExpect(flash().attributeExists("successMessage"));
        assertThat(plant.sheet(sheet).getCompletedByUserId()).isEqualTo(plant.ali.getId());

        mockMvc.perform(get(page).with(authentication(plant.signIn(plant.supervisor, "SUPERVISOR"))))
                .andExpect(content().string(not(containsString("data-void-acceptance"))))
                .andExpect(content().string(containsString("به‌عنوان ثبت اصلی پذیرفته شد")));
        mockMvc.perform(get("/log-sheets/" + sheet.getId()).with(authentication(plant.signIn(plant.supervisor, "SUPERVISOR"))))
                .andExpect(content().string(containsString("ثبت اصلی شد")))
                .andExpect(content().string(containsString("ثبت اصلی پیشین؛ سرپرست ثبت دیگری را به‌جای آن پذیرفت.")))
                .andExpect(content().string(containsString("پذیرش به‌عنوان ثبت اصلی")));
        // The displaced copy opens and offers the way back.
        mockMvc.perform(get("/log-sheets/" + sheet.getId() + "/void-submissions/" + plant.kept(sheet).get(1).getId())
                        .with(authentication(plant.signIn(plant.supervisor, "SUPERVISOR"))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-void-acceptance")));
    }

    // ------------------------------------------------------------------ steps

    /** Ali walked two pumps and lost the round to Reza, who read all three and finished it later. */
    private LogSheet rezaFinishedAliRefused() {
        LogSheet sheet = plant.round(plant.ali);
        handOver(sheet);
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

    private void handOver(LogSheet sheet) {
        assignments(() -> {
            assignments.release(sheet.getId(), plant.ali.getId(), ActionSource.WEB);
            assignments.claim(sheet.getId(), plant.reza.getId(), ActionSource.WEB);
        });
    }

    private void assignments(Runnable work) {
        plant.as(plant.supervisor, "SUPERVISOR", work);
    }

    private void accept(LogSheet sheet, LogSheetVoidSubmission submission, Integer... assetIndexes) {
        as(() -> acceptance.accept(sheet.getId(), submission.getId(), decision(sheet, assetIndexes), plant.supervisor.getId()));
    }

    private Decision decision(LogSheet sheet, Integer... assetIndexes) {
        return new Decision(Arrays.stream(assetIndexes).map(i -> plant.assets.get(i).getId()).collect(Collectors.toSet()),
                false, "علی محل را درست خوانده بود", plant.sheet(sheet).getUpdatedAt());
    }

    private void as(Runnable work) {
        plant.as(plant.supervisor, "SUPERVISOR", work);
    }

    private Map<Long, Map<String, Object>> readings(LogSheet sheet) {
        return plant.assets.stream().collect(Collectors.toMap(a -> a.getId(),
                a -> Map.copyOf(plant.entry(sheet, plant.assets.indexOf(a)).getFormData())));
    }

    private static LogSheet snapshot(LogSheet live) {
        LogSheet copy = new LogSheet();
        org.springframework.beans.BeanUtils.copyProperties(live, copy);
        return copy;
    }

    private static Map<String, Object> media(String id) {
        return Map.of("type", "attachment", "ids", List.of(id));
    }

    private void file(String id, LogSheet sheet, Long evidenceFor) {
        jdbc.update("""
                INSERT INTO attachments (id, log_sheet_id, field_key, kind, mime_type, size_bytes, sha256, storage_key,
                                         uploaded_at, void_submission_id)
                VALUES (?, ?, 'photo', 'IMAGE', 'image/webp', 10, repeat('a', 64), ?, ?, ?)""",
                id, sheet.getId(), "2026/12/24/" + id, now, evidenceFor);
    }

    private Long owner(String id) {
        context.getBean(jakarta.persistence.EntityManager.class).flush();
        return jdbc.queryForObject("SELECT void_submission_id FROM attachments WHERE id = ?", Long.class, id);
    }
}
