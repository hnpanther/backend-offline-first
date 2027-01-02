package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.IntegrationKeyScope;
import com.hnp.backendofflinefirst.domain.IntegrationLogSheetQuery;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.dto.integration.IntegrationLogSheetSummary;
import com.hnp.backendofflinefirst.dto.integration.IntegrationPage;
import com.hnp.backendofflinefirst.service.IntegrationLogSheetService;
import com.hnp.backendofflinefirst.service.LogSheetAssignmentService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The windows an incremental copy of the rounds reads (V91, issue R-80): what happens to a round after the
 * consumer's cursor has passed its completion.
 */
@Transactional
class IntegrationChangeWindowIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long HOUR = 3_600_000L;

    @Autowired IntegrationLogSheetService integration;
    @Autowired LogSheetAssignmentService assignments;
    @Autowired EntityManager entityManager;
    @Autowired JdbcTemplate jdbc;

    private long unit;
    private long admin;
    /** Where the consumer's cursor stands: everything of the seeded rounds is older. */
    private long cursor;

    @BeforeEach
    void setUp() {
        String key = "cw-" + UUID.randomUUID().toString().substring(0, 12);
        unit = jdbc.queryForObject("INSERT INTO operational_units (code, name, created_at, updated_at) "
                + "VALUES (?, ?, 1, 1) RETURNING id", Long.class, key, key);
        admin = jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", Long.class);
        jdbc.update("INSERT INTO unit_supervisors (unit_id, user_id) VALUES (?, ?)", unit, admin);
        cursor = System.currentTimeMillis() - HOUR;
    }

    @Test
    void anApprovalGivenAfterTheCursorPassedIsInTheChangesAndNotInTheCompletions() {
        long round = finished("SUBMITTED");
        assertThat(ids(window("COMPLETED", cursor))).isEmpty();
        assertThat(ids(window("UPDATED", cursor))).isEmpty();

        act(() -> assignments.approve(round, admin, ActionSource.WEB, null));

        assertThat(ids(window("COMPLETED", cursor))).isEmpty();
        assertThat(window("UPDATED", cursor)).singleElement().satisfies(r -> {
            assertThat(r.id()).isEqualTo(round);
            assertThat(r.status()).isEqualTo("APPROVED");
            assertThat(Instant.parse(r.changedAt()).toEpochMilli()).isGreaterThanOrEqualTo(cursor);
        });
        assertThat(ids(window("APPROVED", cursor))).containsExactly(round);

        act(() -> assignments.unapprove(round, admin, ActionSource.WEB, null));
        assertThat(window("UPDATED", cursor)).singleElement()
                .satisfies(r -> assertThat(r.status()).isEqualTo("SUBMITTED"));
        assertThat(window("APPROVED", cursor)).isEmpty();
    }

    @Test
    void aVoidedRoundIsAChangeWithoutNamingTheStatus() {
        long round = finished("SUBMITTED");
        act(() -> assignments.voidSubmitted(round, admin, ActionSource.WEB, "اشتباه ثبت شده"));
        assertThat(window("UPDATED", cursor)).singleElement().satisfies(r -> assertThat(r.status()).isEqualTo("VOIDED"));
        assertThat(ids(window(b -> b.window("UPDATED").statuses("SUBMITTED,APPROVED"), cursor, IntegrationKeyScope.UNRESTRICTED)))
                .as("a caller that names statuses gets those").isEmpty();
    }

    @Test
    void aReopenedRoundSaysOnlyThatItNoLongerStands() {
        long round = finished("SUBMITTED");
        reading(round, "DANGER");
        act(() -> assignments.reopenSubmittedWithExtend(round, admin, System.currentTimeMillis() + HOUR, ActionSource.WEB));

        IntegrationLogSheetSummary row = window("UPDATED", cursor).getFirst();
        assertThat(row.id()).isEqualTo(round);
        assertThat(row.status()).isEqualTo(IntegrationLogSheetQuery.REOPENED);
        assertThat(row.unit()).isNotNull();
        assertThat(row.changedAt()).isNotNull();
        assertThat(row.assignedTo()).isNull();
        assertThat(row.dueAt()).isNull();
        assertThat(row.assetCount()).isZero();
        assertThat(integration.findDetail(round)).isEmpty();
        assertThat(window("COMPLETED", 0)).isEmpty();

        // What happens to it while it is walked is nobody's business outside.
        jdbc.update("UPDATE log_sheets SET updated_at = updated_at + 5000 WHERE id = ?", round);
        assertThat(window("UPDATED", cursor).getFirst().changedAt()).isEqualTo(row.changedAt());
        // And its present severity neither hides the withdrawal nor shows through it.
        assertThat(ids(window(b -> b.window("UPDATED").severity("WARNING"), cursor, IntegrationKeyScope.UNRESTRICTED)))
                .containsExactly(round);

        jdbc.update("UPDATE log_sheets SET status = 'SUBMITTED', completed_at = ?, updated_at = ? WHERE id = ?",
                System.currentTimeMillis(), System.currentTimeMillis() + 10, round);
        assertThat(window("UPDATED", cursor)).singleElement().satisfies(r -> assertThat(r.status()).isEqualTo("SUBMITTED"));
    }

    @Test
    void anExtendedExpiredRoundIsReopenedToo() {
        long round = finished("EXPIRED");
        act(() -> assignments.extend(round, admin, System.currentTimeMillis() + HOUR, ActionSource.WEB));
        assertThat(window("UPDATED", cursor)).singleElement().satisfies(r -> assertThat(r.status()).isEqualTo("REOPENED"));
    }

    @Test
    void aRoundNeverFinishedIsInNoWindow() {
        long round = finished("IN_PROGRESS");
        act(() -> assignments.extend(round, admin, System.currentTimeMillis() + HOUR, ActionSource.WEB));
        for (String window : List.of("COMPLETED", "APPROVED", "UPDATED")) {
            assertThat(window(window, 0)).as(window).isEmpty();
        }
    }

    @Test
    void aKeyLearnsOfAReopeningOnlyWhenItCouldReadTheFinishedRound() {
        long round = finished("EXPIRED");
        act(() -> assignments.extend(round, admin, System.currentTimeMillis() + HOUR, ActionSource.WEB));
        assertThat(window(b -> b.window("UPDATED"), cursor, scope(LogSheetStatus.SUBMITTED, LogSheetStatus.APPROVED))).isEmpty();
        assertThat(ids(window(b -> b.window("UPDATED"), cursor, scope(LogSheetStatus.EXPIRED)))).containsExactly(round);
    }

    @Test
    void aFileThatArrivesAfterTheCompletionIsAChangeAndDoesNotMoveTheRoundItself() {
        long round = finished("SUBMITTED");
        long open = finished("IN_PROGRESS");
        long before = updatedAt(round);
        for (long sheet : List.of(round, open)) {
            jdbc.update("INSERT INTO attachments (id, log_sheet_id, field_key, kind, mime_type, size_bytes, storage_key, uploaded_at, created_by_user_id) "
                    + "VALUES (?, ?, 'photo', 'IMAGE', 'image/jpeg', 1, ?, ?, ?)", UUID.randomUUID().toString(), sheet,
                    "cw/" + UUID.randomUUID(), System.currentTimeMillis(), admin);
        }
        assertThat(ids(window("UPDATED", cursor))).containsExactly(round);
        // A supervisor's page compares updated_at to refuse a stale decision.
        assertThat(updatedAt(round)).isEqualTo(before);
    }

    @Test
    void pagesOfTheChangesNeitherRepeatNorSkipRoundsOfOneInstant() {
        long at = System.currentTimeMillis();
        for (int i = 0; i < 7; i++) {
            jdbc.update("UPDATE log_sheets SET updated_at = ? WHERE id = ?", at, finished("SUBMITTED"));
        }
        List<Long> paged = new java.util.ArrayList<>();
        for (int page = 0; page < 4; page++) {
            int number = page;
            paged.addAll(ids(window(b -> b.window("UPDATED").page(number).size(2), cursor, IntegrationKeyScope.UNRESTRICTED)));
        }
        assertThat(paged).hasSize(7).doesNotHaveDuplicates().isSorted();
    }

    /** Issue R-86: the round that changes leaves the window, and a page number then skips the one behind it. */
    @Test
    void theNextCursorDoesNotSkipARoundWhenAnotherOneChangesBetweenTwoPages() {
        List<Long> rounds = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            rounds.add(finished("SUBMITTED"));
            jdbc.update("UPDATE log_sheets SET updated_at = ? WHERE id = ?", cursor + 1_000 * (i + 1), rounds.get(i));
        }
        String until = Instant.ofEpochMilli(cursor + 10_000).toString();
        var first = page(b -> b.window("UPDATED").to(until).size(2));
        assertThat(ids(first.items())).containsExactly(rounds.get(0), rounds.get(1));
        act(() -> assignments.approve(rounds.get(0), admin, ActionSource.WEB, null));

        assertThat(ids(page(b -> b.window("UPDATED").to(until).size(2).page(1)).items()))
                .as("what a page number does").containsExactly(rounds.get(3));
        var second = page(b -> b.window("UPDATED").to(until).size(2).after(first.next()));
        assertThat(ids(second.items())).containsExactly(rounds.get(2), rounds.get(3));
        assertThat(second.hasNext()).isFalse();
        assertThat(second.next()).isNull();
        assertThat(ids(page(b -> b.window("UPDATED").from(until)).items())).as("the next pull has the change").containsExactly(rounds.get(0));
    }

    @Test
    void theCursorWalksRoundsOfOneInstantInEveryWindow() {
        long at = cursor + 5_000;
        for (int i = 0; i < 5; i++) {
            jdbc.update("UPDATE log_sheets SET status = 'APPROVED', completed_at = ?, approved_at = ?, updated_at = ? WHERE id = ?",
                    at, at, at, finished("SUBMITTED"));
        }
        for (String window : List.of("COMPLETED", "APPROVED", "UPDATED")) {
            List<Long> walked = new java.util.ArrayList<>();
            String[] after = {null};
            do {
                var page = page(b -> b.window(window).size(2).after(after[0]));
                walked.addAll(ids(page.items()));
                after[0] = page.next();
            } while (after[0] != null);
            assertThat(walked).as(window).hasSize(5).doesNotHaveDuplicates().isSorted();
        }
    }

    @Test
    void aCursorOfAnotherRequestIsRefused() {
        for (int i = 0; i < 2; i++) jdbc.update("UPDATE log_sheets SET updated_at = ? WHERE id = ?", cursor + 1, finished("SUBMITTED"));
        String next = page(b -> b.window("UPDATED").size(1)).next();
        List<Consumer<IntegrationLogSheetQuery.Params.ParamsBuilder>> wrong = List.of(
                b -> b.window("COMPLETED").after(next), b -> b.window("UPDATED").after("bm90IG91cnM"), b -> b.window("UPDATED").after("؟"),
                b -> b.window("UPDATED").after(next).from(Instant.ofEpochMilli(cursor + 60_000).toString()),
                b -> b.window("UPDATED").after(next).page(1));
        for (var params : wrong) {
            assertThatThrownBy(() -> page(params)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'after'");
        }
        assertThat(page(b -> b.window("UPDATED").size(1).page(0).after(next)).items()).hasSize(1);
    }

    /** Issues R-90 and R-91: the list counts what the detail shows, without reading every reading of the page. */
    @Test
    void theListCountsTheFilesTheDetailShows() {
        long plain = finished("SUBMITTED");
        long refused = finished("SUBMITTED");
        reading(plain, "OK");
        reading(plain, "OK");
        String named = file(refused);
        String dropped = file(refused);
        file(plain);
        jdbc.update("UPDATE log_sheets SET sheet_form_data = jsonb_build_object('photo', jsonb_build_object('type', 'attachment', 'ids', jsonb_build_array(?::text))) WHERE id = ?",
                named, refused);
        jdbc.update("INSERT INTO log_sheet_void_submissions (log_sheet_id, submitted_by_user_id, reason, completed_at, sheet_form_data) "
                + "VALUES (?, ?, 'late', 1, jsonb_build_object('photo', jsonb_build_object('type', 'attachment', 'ids', jsonb_build_array(?::text))))",
                refused, admin, dropped);

        List<IntegrationLogSheetSummary> rows = window("COMPLETED", 0);
        assertThat(rows).extracting(IntegrationLogSheetSummary::id, IntegrationLogSheetSummary::assetCount, IntegrationLogSheetSummary::attachmentCount)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple(plain, 2, 1), org.assertj.core.groups.Tuple.tuple(refused, 0, 1));
        for (var row : rows) {
            assertThat(integration.findDetail(row.id()).orElseThrow().summary().attachmentCount()).isEqualTo(row.attachmentCount());
        }
        var statistics = entityManager.getEntityManagerFactory().unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        jdbc.update("DELETE FROM log_sheet_void_submissions WHERE log_sheet_id = ?", refused);
        window("COMPLETED", 0);
        assertThat(statistics.getEntityStatistics("com.hnp.backendofflinefirst.entity.LogSheetEntry").getLoadCount()).isZero();
        assertThat(statistics.getEntityStatistics("com.hnp.backendofflinefirst.entity.Attachment").getLoadCount()).isZero();
    }

    private String file(long round) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attachments (id, log_sheet_id, field_key, kind, mime_type, size_bytes, storage_key, uploaded_at, created_by_user_id) "
                + "VALUES (?, ?, 'photo', 'IMAGE', 'image/jpeg', 1, ?, 1, ?)", id, round, "cw/" + id, admin);
        return id;
    }

    private long finished(String status) {
        long at = cursor - HOUR;
        return jdbc.queryForObject("""
                INSERT INTO log_sheets (template_name, scope_summary, operational_unit_id, status, origin, due_at,
                                        completed_at, submitted_at, expired_at, created_at, updated_at)
                VALUES ('r', 'x', ?, ?, 'MANUAL', ?, ?, ?, ?, 1, ?) RETURNING id
                """, Long.class, unit, status, at + 10 * HOUR, "SUBMITTED".equals(status) ? at : null,
                "SUBMITTED".equals(status) ? at : null, "EXPIRED".equals(status) ? at : null, at);
    }

    private void reading(long round, String severity) {
        String key = "cw-" + UUID.randomUUID().toString().substring(0, 12);
        long location = jdbc.queryForObject("INSERT INTO locations (code, name, created_at, updated_at) VALUES (?, ?, 1, 1) RETURNING id", Long.class, key, key);
        long clazz = jdbc.queryForObject("INSERT INTO asset_classes (name, created_at, updated_at) VALUES (?, 1, 1) RETURNING id", Long.class, key);
        long place = jdbc.queryForObject("INSERT INTO sub_functions (code, tag, name, location_id, created_at, updated_at) VALUES (?, ?, ?, ?, 1, 1) RETURNING id", Long.class, key, key, key, location);
        long asset = jdbc.queryForObject("INSERT INTO asset_entries (asset_code, asset_name, class_id, sub_function_id, created_at, updated_at) VALUES (?, ?, ?, ?, 1, 1) RETURNING id", Long.class, key, key, clazz, place);
        jdbc.update("INSERT INTO log_sheet_entries (log_sheet_id, asset_id, asset_name, class_id, form_data, max_severity, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, '{}'::jsonb, ?, 1, 1)", round, asset, key, clazz, severity);
    }

    private long updatedAt(long round) {
        return jdbc.queryForObject("SELECT updated_at FROM log_sheets WHERE id = ?", Long.class, round);
    }

    private void act(Runnable action) {
        action.run();
        entityManager.flush();
        entityManager.clear();
    }

    private static IntegrationKeyScope scope(LogSheetStatus... statuses) {
        return new IntegrationKeyScope(null, Set.of(statuses));
    }

    private List<IntegrationLogSheetSummary> window(String window, long from) {
        return window(b -> b.window(window), from, IntegrationKeyScope.UNRESTRICTED);
    }

    private List<IntegrationLogSheetSummary> window(Consumer<IntegrationLogSheetQuery.Params.ParamsBuilder> more, long from,
                                                    IntegrationKeyScope scope) {
        return page(more, from, scope).items();
    }

    private IntegrationPage<IntegrationLogSheetSummary> page(Consumer<IntegrationLogSheetQuery.Params.ParamsBuilder> more) {
        return page(more, cursor, IntegrationKeyScope.UNRESTRICTED);
    }

    private IntegrationPage<IntegrationLogSheetSummary> page(Consumer<IntegrationLogSheetQuery.Params.ParamsBuilder> more, long from,
                                                             IntegrationKeyScope scope) {
        entityManager.clear();
        var params = IntegrationLogSheetQuery.Params.builder().from(Instant.ofEpochMilli(from).toString())
                .to("2100-01-01").unitId(String.valueOf(unit));
        more.accept(params);
        return integration.search(IntegrationLogSheetQuery.parse(params.build(),
                ZoneId.of("Asia/Tehran"), IntegrationLogSheetQuery.PageLimits.DEFAULTS), scope);
    }

    private static List<Long> ids(List<IntegrationLogSheetSummary> rows) {
        return rows.stream().map(IntegrationLogSheetSummary::id).toList();
    }
}
