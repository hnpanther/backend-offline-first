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
        entityManager.clear();
        var params = IntegrationLogSheetQuery.Params.builder().from(Instant.ofEpochMilli(from).toString())
                .to("2100-01-01").unitId(String.valueOf(unit));
        more.accept(params);
        IntegrationPage<IntegrationLogSheetSummary> page = integration.search(IntegrationLogSheetQuery.parse(params.build(),
                ZoneId.of("Asia/Tehran"), IntegrationLogSheetQuery.PageLimits.DEFAULTS), scope);
        return page.items();
    }

    private static List<Long> ids(List<IntegrationLogSheetSummary> rows) {
        return rows.stream().map(IntegrationLogSheetSummary::id).toList();
    }
}
