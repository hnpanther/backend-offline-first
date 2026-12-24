package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.excuse.domain.ExcuseText;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseSource;
import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.AssetSelectionMode;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.RecurrenceUnit;
import com.hnp.backendofflinefirst.dto.LogSheetDto;
import com.hnp.backendofflinefirst.dto.LogSheetSubmitResult;
import com.hnp.backendofflinefirst.dto.ManagementReportRows.ComplianceRow;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.excuse.dto.ExcuseDtos;
import com.hnp.backendofflinefirst.excuse.service.ExcuseDelivery;
import com.hnp.backendofflinefirst.excuse.service.ExcuseEvents;
import com.hnp.backendofflinefirst.excuse.service.RoundExcuses;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.service.LogSheetAssignmentService;
import com.hnp.backendofflinefirst.service.LogSheetBundleService;
import com.hnp.backendofflinefirst.service.LogSheetGenerationService;
import com.hnp.backendofflinefirst.service.ManagementReportService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.RoundScenario;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * «عذر موجه» (V79): nobody could go out, the operator could not, or the round stopped half way.
 * What was read stays; whether it was excusable is the supervisor's word, beside the raw rate.
 */
@Transactional
class RoundExcuseIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long HOUR = 3_600_000L;

    @Autowired WebApplicationContext context;
    @Autowired ExcuseDelivery delivery;
    @Autowired RoundExcuses excuses;
    @Autowired ExcuseEvents events;
    @Autowired LogSheetAssignmentService assignments;
    @Autowired LogSheetBundleService bundles;
    @Autowired ManagementReportService reports;
    @Autowired LogSheetGenerationService generation;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;

    RoundScenario plant;
    long now;

    @BeforeEach
    void setUp() {
        plant = new RoundScenario(context, 3);
        now = System.currentTimeMillis();
    }

    // ------------------------------------------------------------------ «نتوانستم انجام دهم»

    @Test
    void theOperatorAsksOnceAndTheRoundStaysOpenUntilTheSupervisorDecides() {
        LogSheet sheet = plant.round(plant.ali);

        assertThat(ask(plant.ali, sheet, "k1", "WEATHER", "باد شدید").outcome()).isEqualTo("RECORDED");
        assertThat(ask(plant.ali, sheet, "k1", "WEATHER", "باد شدید").outcome()).as("the answer was lost, sent again").isEqualTo("DUPLICATE");
        assertThat(standing(sheet)).isEqualTo("NOT_DONE/REQUESTED");
        assertThat(status(sheet)).isEqualTo("IN_PROGRESS");

        // A better explanation replaces the first; the first stays in the history.
        assertThat(ask(plant.ali, sheet, "k2", "ACCESS_BLOCKED", null).outcome()).isEqualTo("RECORDED");
        assertThat(states(sheet)).containsExactly("WITHDRAWN", "REQUESTED");
        assertThat(ask(plant.ali, sheet, "k1", "WEATHER", "باد شدید").outcome()).as("the older one arrives late").isEqualTo("DUPLICATE");
        assertThat(states(sheet)).containsExactly("WITHDRAWN", "REQUESTED");

        decide(plant.supervisor, sheet, true, null);
        assertThat(standing(sheet)).isEqualTo("NOT_DONE/APPROVED");
        assertThat(ask(plant.ali, sheet, "k3", "WEATHER", null).outcome()).as("already excused").isEqualTo("DUPLICATE");

        var shown = plant.as(plant.ali, "OPERATOR", () -> bundles.buildFullBundle(fresh(sheet))).getExcuse();
        assertThat(shown.state()).isEqualTo("APPROVED");
        assertThat(shown.reasonLabel()).isEqualTo("مسدود بودن مسیر یا محل");
        assertThat(history(sheet)).containsExactly("EXCUSE_REQUEST", "EXCUSE_REQUEST", "EXCUSE_APPROVE");
    }

    @Test
    void theSameDeliveryWaitingBehindItselfIsStoredOnce() {
        LogSheet sheet = plant.round(plant.ali);
        var text = ExcuseText.typed("WEATHER", null);
        var speaker = new RoundExcuses.Speaker(plant.ali.getId(), ExcuseSource.MOBILE, now, "twice");

        // Both passed the look-up of the delivery key before either was stored.
        assertThat(excuses.notDone(sheet.getId(), text, speaker)).isTrue();
        assertThat(excuses.notDone(sheet.getId(), text, speaker)).isFalse();

        assertThat(states(sheet)).containsExactly("REQUESTED");
    }

    @Test
    void aRefusedRequestIsAnsweredAndNeverStored() {
        LogSheet alis = plant.round(plant.ali);
        LogSheet done = plant.round(plant.ali);
        plant.submit(plant.ali, plant.submission(done, now - 1000, null, plant.reading(0, Map.of("temp", 20), now - 2000)));
        refresh();

        assertThat(ask(plant.reza, alis, "r1", "WEATHER", null)).satisfies(r -> {
            assertThat(r.outcome()).isEqualTo("REFUSED");
            assertThat(r.error()).isEqualTo("This log sheet is no longer assigned to you.");
        });
        assertThat(ask(plant.ali, done, "r2", "WEATHER", null).outcome()).isEqualTo("REFUSED");
        assertThat(ask(plant.ali, alis, " ", "WEATHER", null).outcome()).isEqualTo("ERROR");
        assertThat(states(alis)).isEmpty();
        assertThat(states(done)).isEmpty();

        // Another person's key does not answer for this round.
        ask(plant.ali, alis, "shared", "WEATHER", null);
        assertThat(ask(plant.reza, alis, "shared", "WEATHER", null).outcome()).isEqualTo("ERROR");
    }

    @Test
    void aReasonAnOlderServerDoesNotKnowIsKeptAsOther() {
        LogSheet sheet = plant.round(plant.ali);
        ask(plant.ali, sheet, "x1", "FLOOD", "آب بالا آمد");
        assertThat(jdbc.queryForMap("SELECT reason_code, comment FROM log_sheet_excuses WHERE log_sheet_id = ?", sheet.getId()))
                .containsEntry("reason_code", "OTHER").containsEntry("comment", "FLOOD؛ آب بالا آمد");
    }

    @Test
    void aRejectedExcuseIsFinalForTheOperatorAndCanStillBeChangedByTheSupervisor() {
        LogSheet sheet = plant.round(plant.ali);
        ask(plant.ali, sheet, "j1", "WEATHER", null);

        assertThatThrownBy(() -> decide(plant.supervisor, sheet, false, " ")).hasMessage("Write why the excuse is rejected.");
        decide(plant.supervisor, sheet, false, "هوا صاف بود");
        assertThat(ask(plant.ali, sheet, "j2", "WEATHER", "بود").error())
                .isEqualTo("The supervisor has already rejected the excuse of this log sheet.");
        assertThatThrownBy(() -> decide(plant.supervisor, sheet, false, "باز هم")).hasMessage("This excuse was already decided this way.");

        decide(plant.supervisor, sheet, true, null);
        assertThat(standing(sheet)).isEqualTo("NOT_DONE/APPROVED");
        Long id = current(sheet);
        plant.as(plant.supervisor, "SUPERVISOR", () -> excuses.withdraw(id, "اشتباه", plant.supervisor.getId()));
        assertThat(standing(sheet)).isNull();
        assertThatThrownBy(() -> plant.as(plant.supervisor, "SUPERVISOR", () -> excuses.decide(id, true, null, plant.supervisor.getId())))
                .hasMessage("This excuse was taken back. Open the log sheet again.");
    }

    @Test
    void onlyTheUnitsOwnSupervisorDecides() {
        LogSheet sheet = plant.round(plant.ali);
        ask(plant.ali, sheet, "o1", "WEATHER", null);
        User stranger = plant.user("ناظر دیگر", "SUPERVISOR", plant.unit(null), true);

        assertThatThrownBy(() -> decide(stranger, sheet, true, null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> plant.as(plant.ali, "OPERATOR", () -> excuses.decide(current(sheet), true, null, plant.ali.getId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(standing(sheet)).isEqualTo("NOT_DONE/REQUESTED");
    }

    @Test
    void whateverMovesTheRoundOnEndsItsExcuse() {
        LogSheet finished = asked("m1");
        plant.submit(plant.ali, plant.submission(finished, now - 500, null, plant.reading(0, Map.of("temp", 20), now - 1000)));
        assertThat(status(finished)).isEqualTo("SUBMITTED");
        assertThat(standing(finished)).isNull();

        LogSheet extended = asked("m2");
        plant.as(plant.supervisor, "SUPERVISOR", () -> assignments.extend(extended.getId(), plant.supervisor.getId(), now + 5 * HOUR, ActionSource.WEB));
        assertThat(standing(extended)).isNull();

        LogSheet cancelled = asked("m3");
        plant.as(plant.supervisor, "SUPERVISOR", () -> assignments.cancel(cancelled.getId(), plant.supervisor.getId(), ActionSource.WEB, "لازم نیست"));
        assertThat(standing(cancelled)).isNull();
        assertThat(ask(plant.ali, cancelled, "m4", "WEATHER", null).outcome()).isEqualTo("REFUSED");
    }

    // ------------------------------------------------------------------ «پایان ناتمام با دلیل»

    @Test
    void aRoundFinishedInPartKeepsItsReadingsWhateverTheVerdict() {
        LogSheet sheet = plant.round(plant.ali);
        plant.ask(sheet, RoundScenario.question("safe", "محل ایمن بود؟", "text", true));
        entityManager.flush();
        jdbc.update("UPDATE log_sheets SET require_round_answers = TRUE WHERE id = ?", sheet.getId());
        refresh();

        LogSheetDto dto = plant.submission(sheet, now - 1000, Map.of(), plant.reading(0, Map.of("temp", 41), now - 5000));
        assertThat(plant.submit(plant.ali, dto).getOutcome()).as("a normal end answers its questions").isEqualTo("VALIDATION_ERROR");
        dto.setExcuse(new ExcuseDtos.Reason("WEATHER", "طوفان وسط کار"));
        assertThat(plant.submit(plant.ali, dto).getError()).isNull();

        assertThat(status(sheet)).isEqualTo("SUBMITTED");
        assertThat(standing(sheet)).isEqualTo("UNFINISHED/REQUESTED");
        assertThat(jdbc.queryForMap("SELECT assets_total, assets_read FROM log_sheet_excuses WHERE log_sheet_id = ?", sheet.getId()))
                .containsEntry("assets_total", 3).containsEntry("assets_read", 1);

        LogSheetSubmitResult again = plant.submit(plant.ali, dto);
        assertThat(again.getError()).as("the same submission once more changes nothing").isNull();
        assertThat(states(sheet)).containsExactly("REQUESTED");

        decide(plant.supervisor, sheet, false, "می‌شد ادامه داد");
        assertThat(status(sheet)).isEqualTo("SUBMITTED");
        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 41);
        assertThat(rate()).satisfies(r -> {
            assertThat(r.complianceRate()).as("the raw rate only knows it was on time").isEqualTo(100d);
            assertThat(r.adjustedRate()).isZero();
        });

        decide(plant.supervisor, sheet, true, null);
        assertThat(rate().hasAdjustedRate()).as("nothing else was owed").isFalse();
    }

    @Test
    void aReasonThatComesAfterTheDeadlineIsStillHeard() {
        LogSheet sheet = expired(plant.unit, plant.ali, now - HOUR);
        LogSheetDto dto = plant.submission(sheet, now - 30 * 60_000L, null, plant.reading(0, Map.of("temp", 41), now - 2 * HOUR));
        dto.setExcuse(new ExcuseDtos.Reason("WEATHER", null));

        LogSheetSubmitResult result = plant.submit(plant.ali, dto);

        assertThat(result.getError()).isNotNull();
        assertThat(result.getKept()).as("the readings wait for review").isTrue();
        assertThat(status(sheet)).isEqualTo("EXPIRED");
        assertThat(standing(sheet)).isEqualTo("NOT_DONE/REQUESTED");
        plant.submit(plant.ali, dto);
        assertThat(states(sheet)).as("the refused submission is retried").contains("REQUESTED").filteredOn("REQUESTED"::equals).hasSize(1);
    }

    // ------------------------------------------------------------------ an event for whole units

    @Test
    void aStormExcusesTheUnitsExpiredRoundsNowAndLater() {
        OperationalUnit child = plant.unit(plant.unit);
        OperationalUnit other = plant.unit(null);
        LogSheet mine = expired(plant.unit, null, now - 2 * HOUR);
        LogSheet childs = expired(child, null, now - 2 * HOUR);
        LogSheet others = expired(other, null, now - 2 * HOUR);
        LogSheet before = expired(plant.unit, null, now - 9 * HOUR);
        LogSheet open = plant.round(plant.unit, null, now - 1);
        LogSheet asked = expired(plant.unit, plant.ali, now - 2 * HOUR);
        ask(plant.ali, asked, "s1", "WEATHER", null);
        LogSheet rejected = expired(plant.unit, plant.ali, now - 2 * HOUR);
        ask(plant.ali, rejected, "s2", "OTHER", "حوصله نبود");
        decide(plant.supervisor, rejected, false, "عذر نیست");

        assertThat(storm(now - 3 * HOUR, now + HOUR, false)).isEqualTo(3);

        for (LogSheet covered : List.of(mine, childs, asked)) {
            assertThat(standing(covered)).isEqualTo("NOT_DONE/APPROVED");
            assertThat(status(covered)).isEqualTo("EXPIRED");
        }
        assertThat(standing(others)).isNull();
        assertThat(standing(before)).isNull();
        assertThat(standing(open)).as("not over yet").isNull();
        assertThat(standing(rejected)).as("a verdict stands").isEqualTo("NOT_DONE/REJECTED");
        assertThat(rate()).satisfies(r -> {
            assertThat(r.expired()).isEqualTo(4);
            assertThat(r.excused()).isEqualTo(2);
            assertThat(r.complianceRate()).isZero();
        });

        jdbc.update("UPDATE log_sheets SET status = 'EXPIRED' WHERE id = ?", open.getId());
        assertThat(events.apply(event(), now)).as("the scheduler's pass").isEqualTo(1);
        assertThat(standing(open)).isEqualTo("NOT_DONE/APPROVED");
        assertThat(events.apply(event(), now)).isZero();
    }

    @Test
    void changingTheEndMovesTheExcusesAndAPersonsWordIsNotOverridden() {
        LogSheet early = expired(plant.unit, null, now - 5 * HOUR);
        LogSheet late = expired(plant.unit, null, now - 2 * HOUR);
        LogSheet taken = expired(plant.unit, null, now - 5 * HOUR);
        storm(now - 6 * HOUR, now, false);
        plant.as(plant.supervisor, "SUPERVISOR", () -> excuses.withdraw(current(taken), null, plant.supervisor.getId()));

        assertThat(changeEnd(now - 4 * HOUR)).isZero();
        assertThat(standing(early)).isEqualTo("NOT_DONE/APPROVED");
        assertThat(standing(late)).isNull();

        assertThat(changeEnd(now - HOUR)).as("it lasted longer after all").isEqualTo(1);
        assertThat(standing(late)).isEqualTo("NOT_DONE/APPROVED");
        assertThat(standing(taken)).as("the supervisor said no to this one").isNull();

        plant.as(plant.supervisor, "SUPERVISOR", () -> events.cancel(event(), "روز اشتباه", plant.supervisor.getId()));
        assertThat(standing(early)).isNull();
        assertThat(standing(late)).isNull();
        assertThat(events.apply(event(), now)).isZero();
        assertThatThrownBy(() -> changeEnd(now + HOUR)).hasMessage("This event was cancelled.");
    }

    @Test
    void anEventIsOnlyForUnitsItsAuthorSupervises() {
        OperationalUnit other = plant.unit(null);
        assertThatThrownBy(() -> plant.as(plant.supervisor, "SUPERVISOR", () -> events.record(new ExcuseEvents.NewEvent(
                "طوفان", "WEATHER", null, now - HOUR, now, false, Set.of(plant.unit.getId(), other.getId())), plant.supervisor.getId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> storm(now, now - HOUR, false)).hasMessage("The end of the event must be after its start.");
        assertThatThrownBy(() -> storm(now - HOUR, now + 200L * 24 * HOUR, false)).hasMessage("An event may last at most 92 days.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM log_sheet_excuse_events", Long.class)).isZero();
    }

    @Test
    void aSuspendedOccurrenceIsCountedAndNeverRaisedLater() {
        LogSheetTemplate hourly = hourlyTemplate(now);
        storm(now - HOUR, now + HOUR + HOUR / 2, true);

        generation.runScheduled(hourly, now, 0);
        generation.runScheduled(template(hourly), now + HOUR, 0);
        assertThat(raised(hourly)).isZero();
        assertThat(jdbc.queryForList("SELECT occurrence_at FROM log_sheet_excuse_skipped_runs WHERE template_id = ? ORDER BY 1", Long.class, hourly.getId()))
                .containsExactly(now, now + HOUR);

        generation.runScheduled(template(hourly), now + 2 * HOUR, 0);
        assertThat(raised(hourly)).as("only the one after the storm; what was held back is not made up for").isEqualTo(1);

        LogSheetTemplate second = hourlyTemplate(now);
        plant.as(plant.supervisor, "SUPERVISOR", () -> events.cancel(event(), "تمام شد", plant.supervisor.getId()));
        generation.runScheduled(second, now, 0);
        assertThat(raised(second)).isEqualTo(1);
    }

    private LogSheetTemplate hourlyTemplate(long nextRunAt) {
        LogSheetTemplate template = new LogSheetTemplate();
        template.setName("بازدید هر ساعت " + System.nanoTime());
        template.setOperationalUnitId(plant.unit.getId());
        template.setAssetSelectionMode(AssetSelectionMode.NONE);
        template.setGenerationMode(GenerationMode.SCHEDULED);
        template.setRecurrenceUnit(RecurrenceUnit.HOUR);
        template.setRecurrenceEvery(1);
        template.setScheduleActive(true);
        template.setNextRunAt(nextRunAt);
        template.setActive(true);
        template.setCreatedAt(now);
        template.setUpdatedAt(now);
        return context.getBean(LogSheetTemplateRepository.class).saveAndFlush(template);
    }

    private LogSheetTemplate template(LogSheetTemplate template) {
        refresh();
        return context.getBean(LogSheetTemplateRepository.class).findById(template.getId()).orElseThrow();
    }

    private long raised(LogSheetTemplate template) {
        entityManager.flush();
        return jdbc.queryForObject("SELECT count(*) FROM log_sheets WHERE template_id = ?", Long.class, template.getId());
    }

    // ------------------------------------------------------------------ steps

    private ExcuseDtos.Result ask(User who, LogSheet sheet, String key, String reason, String comment) {
        return plant.as(who, "OPERATOR", () -> delivery.deliver(List.of(
                new ExcuseDtos.Request(sheet.getId(), reason, comment, now - 1000, key)), who.getId()).getFirst());
    }

    private LogSheet asked(String key) {
        LogSheet sheet = plant.round(plant.ali);
        assertThat(ask(plant.ali, sheet, key, "WEATHER", null).outcome()).isEqualTo("RECORDED");
        return sheet;
    }

    private void decide(User who, LogSheet sheet, boolean approve, String comment) {
        plant.as(who, "SUPERVISOR", () -> excuses.decide(current(sheet), approve, comment, who.getId()));
    }

    private int storm(long from, long to, boolean suspend) {
        return plant.as(plant.supervisor, "SUPERVISOR", () -> events.record(new ExcuseEvents.NewEvent(
                "طوفان", "WEATHER", "باد ۱۲۰ کیلومتر", from, to, suspend, Set.of(plant.unit.getId())), plant.supervisor.getId()));
    }

    private int changeEnd(long to) {
        return plant.as(plant.supervisor, "SUPERVISOR", () -> events.changeEnd(event(), to, plant.supervisor.getId()));
    }

    private LogSheet expired(OperationalUnit unit, User assignee, long dueAt) {
        LogSheet sheet = plant.round(unit, assignee, dueAt);
        sheet.setStatus(LogSheetStatus.EXPIRED);
        entityManager.flush();
        return sheet;
    }

    private Long event() {
        return jdbc.queryForObject("SELECT max(id) FROM log_sheet_excuse_events", Long.class);
    }

    private Long current(LogSheet sheet) {
        return jdbc.queryForObject("SELECT id FROM log_sheet_excuses WHERE log_sheet_id = ? AND state <> 'WITHDRAWN'", Long.class, sheet.getId());
    }

    private List<String> states(LogSheet sheet) {
        return jdbc.queryForList("SELECT state FROM log_sheet_excuses WHERE log_sheet_id = ? ORDER BY id", String.class, sheet.getId());
    }

    /** «kind/state» on the round itself, and the same in the excuse behind it. */
    private String standing(LogSheet sheet) {
        entityManager.flush();
        String onRound = jdbc.queryForObject("SELECT excuse_kind || '/' || excuse_state FROM log_sheets WHERE id = ?", String.class, sheet.getId());
        List<String> behind = jdbc.queryForList("SELECT kind || '/' || state FROM log_sheet_excuses WHERE log_sheet_id = ? AND state <> 'WITHDRAWN'", String.class, sheet.getId());
        assertThat(behind).isEqualTo(onRound == null ? List.of() : List.of(onRound));
        return onRound;
    }

    private String status(LogSheet sheet) {
        entityManager.flush();
        return jdbc.queryForObject("SELECT status FROM log_sheets WHERE id = ?", String.class, sheet.getId());
    }

    private List<String> history(LogSheet sheet) {
        return jdbc.queryForList("SELECT action FROM log_sheet_action_log WHERE log_sheet_id = ? AND action LIKE 'EXCUSE%' ORDER BY id", String.class, sheet.getId());
    }

    private ComplianceRow rate() {
        entityManager.flush();
        return plant.as(plant.supervisor, "SUPERVISOR", () -> reports.complianceByUnit(0L, null)).stream()
                .filter(row -> plant.unit.getId().equals(row.groupId())).findFirst().orElseThrow();
    }

    private LogSheet fresh(LogSheet sheet) {
        refresh();
        return plant.sheet(sheet);
    }

    private void refresh() {
        entityManager.flush();
        entityManager.clear();
    }
}
