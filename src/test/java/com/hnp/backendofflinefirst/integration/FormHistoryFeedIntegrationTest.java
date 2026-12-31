package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.HistoryResyncException;
import com.hnp.backendofflinefirst.dto.FormDraftRequest;
import com.hnp.backendofflinefirst.dto.FormHistoryPage;
import com.hnp.backendofflinefirst.dto.FormSubmitResult;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormHistoryService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.Query;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What the author's feed says about a filing that is gone, and about a restored database (R-66, R-67). */
@Transactional
@WithAppUser(roles = "ADMIN", authorities = {"CAP:SCOPE_PLANT_WIDE", "CAP:SUPERVISE_ANY_UNIT", "GET:/api/form-submissions"})
class FormHistoryFeedIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long AUTHOR = 1L;

    @Autowired WebApplicationContext context;
    @Autowired FormSubmissionService service;
    @Autowired FormHistoryService history;
    @Autowired FormSubmissionRepository submissions;
    @Autowired OperationalUnitRepository units;
    @Autowired FormDefinitionService definitions;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;

    private Long unitId;
    private Long formId;
    private long start;
    private String generation;

    @BeforeEach
    void prepare() {
        String code = "feed-" + UUID.randomUUID();
        OperationalUnit unit = new OperationalUnit();
        unit.setCode(code);
        unit.setName("Feed unit");
        unit.setCreatedAt(1L);
        unit.setUpdatedAt(1L);
        unitId = units.saveAndFlush(unit).getId();
        formId = definitions.create(code, "Feed form", null, List.of(unitId), true).getId();
        start = submissions.historyHead(AUTHOR);
        generation = submissions.historyGeneration();
    }

    @Test
    void aDiscardedDraftIsNamedOnceWithItsServerIdAndTabletKey() {
        var kept = draft("kept");
        var gone = draft("gone");
        var mirrored = page(start, null, 50);
        assertThat(mirrored.items()).extracting("id").containsExactly(kept.getSubmissionId(), gone.getSubmissionId());
        assertThat(mirrored.removed()).isEmpty();

        discard(gone);

        var after = page(mirrored.next(), null, 50);
        assertThat(after.items()).isEmpty();
        assertThat(after.removed()).containsExactly(new FormHistoryPage.Filing(gone.getSubmissionId(), "gone"));
        assertThat(page(after.next(), null, 50).removed()).isEmpty();
        // Asked again from the same position, a lost answer is repeated.
        assertThat(page(mirrored.next(), null, 50)).isEqualTo(after);
    }

    @Test
    void removalsKeepTheirPlaceBetweenOtherChangesAcrossPages() {
        var a = draft("a");
        var b = draft("b");
        discard(a);
        var c = draft("c");
        discard(b);

        var first = page(start, null, 2);
        var second = page(first.next(), first.through(), 2);
        assertThat(first.removed()).extracting("localId").containsExactly("a");
        assertThat(first.items()).extracting("id").containsExactly(c.getSubmissionId());
        assertThat(first.hasMore()).isTrue();
        assertThat(second.removed()).extracting("localId").containsExactly("b");
        assertThat(second.hasMore()).isFalse();
        assertThat(second.next()).isEqualTo(submissions.historyHead(AUTHOR));
    }

    @Test
    void onlyTheAuthorIsTold() {
        discard(draft("mine"));
        assertThat(history.historyPage(999_999L, 0, null, 0, 50, "").removed()).isEmpty();
    }

    @Test
    void theSameTabletKeyMayBeFiledAgainAndKeepsAnotherServerId() {
        var first = draft("again");
        discard(first);
        var second = draft("again");
        var page = page(start, null, 50);
        assertThat(page.removed()).containsExactly(new FormHistoryPage.Filing(first.getSubmissionId(), "again"));
        assertThat(page.items()).extracting("id").containsExactly(second.getSubmissionId());
    }

    @Test
    void aPositionPastTheHeadOrOfAnotherDatabaseAsksForAResync() {
        draft("x");
        long head = submissions.historyHead(AUTHOR);
        assertThatThrownBy(() -> history.historyPage(AUTHOR, head + 30, null, 0, 50, generation))
                .isInstanceOf(HistoryResyncException.class);
        // The head has caught up since the restore: the number alone looks valid.
        for (String saved : new String[] {"", "another-database"}) {
            assertThatThrownBy(() -> history.historyPage(AUTHOR, head, null, 0, 50, saved))
                    .isInstanceOf(HistoryResyncException.class);
        }
        // From the start nothing is assumed, and the answer names the current database.
        assertThat(history.historyPage(AUTHOR, 0, null, 1, 50, "another-database").generation()).isEqualTo(generation);
        // A build that sends no generation keeps the refusal it always had.
        assertThatIllegalArgumentException().isThrownBy(() -> history.historyPage(AUTHOR, head + 30, null, 0, 50, null));
        assertThat(history.historyPage(AUTHOR, head, null, 0, 50, null).items()).isEmpty();
    }

    @Test
    void theGenerationIsStableAndAnOperatorCanChangeIt() {
        assertThat(submissions.historyGeneration()).isEqualTo(generation).hasSize(32);
        jdbc.update("""
                INSERT INTO app_settings (setting_key, value, updated_at)
                VALUES ('sync.form_history_generation', 'restored', 1)""");
        assertThat(submissions.historyGeneration()).isNotEqualTo(generation);
    }

    /** The documented restore (docs/backup.md §7), done with the real tools on a second database. */
    @Test
    void aRestoredDumpIsAnotherDatabaseEvenWithTheSamePositions() throws Exception {
        run("createdb", "-U", POSTGRES.getUsername(), "feed_restore");
        run("sh", "-c", "pg_dump -U %1$s -Fc %2$s > /tmp/feed.dump && pg_restore -U %1$s -d feed_restore /tmp/feed.dump"
                .formatted(POSTGRES.getUsername(), POSTGRES.getDatabaseName()));
        String sql = FormSubmissionRepository.class.getMethod("historyGeneration").getAnnotation(Query.class).value();
        var restored = new JdbcTemplate(new DriverManagerDataSource(
                POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/feed_restore"),
                POSTGRES.getUsername(), POSTGRES.getPassword()));
        assertThat(jdbc.queryForObject(sql, String.class)).isEqualTo(generation);
        assertThat(restored.queryForObject(sql, String.class)).hasSize(32).isNotEqualTo(generation);
        run("dropdb", "--force", "-U", POSTGRES.getUsername(), "feed_restore");
    }

    private static void run(String... command) throws Exception {
        var result = POSTGRES.execInContainer(command);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }

    @Test
    void theTabletIsAnsweredWithTheTokenItActsOn() throws Exception {
        var mine = draft("held");
        discard(draft("dropped"));
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/form-submissions/changes").param("after", "999999999").param("generation", generation))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("HISTORY_RESYNC"))
                .andExpect(jsonPath("$.message").isNotEmpty());

        mvc.perform(get("/api/form-submissions/held").accept(MediaType.APPLICATION_JSON)
                        .param("ids", mine.getSubmissionId() + ",999999999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(mine.getSubmissionId()))
                .andExpect(jsonPath("$[0].localId").value("held"));
        assertThat(history.held(999_999L, List.of(mine.getSubmissionId()))).isEmpty();
        assertThatIllegalArgumentException().isThrownBy(() -> history.held(AUTHOR,
                java.util.stream.LongStream.range(0, 101).boxed().toList()));
    }

    private FormHistoryPage page(long after, Long through, int size) {
        return history.historyPage(AUTHOR, after, through, 0, size, generation);
    }

    private FormSubmitResult draft(String localId) {
        FormDraftRequest request = new FormDraftRequest();
        request.setFormDefinitionId(formId);
        request.setReporterUnitId(unitId);
        request.setSubjectUnitId(unitId);
        request.setLocalId(localId);
        request.setClientActionId(UUID.randomUUID().toString());
        request.setExpectedUpdatedAt(0L);
        request.setFormData(Map.of());
        FormSubmitResult saved = service.upsertDraft(AUTHOR, request, ActionSource.WEB);
        assertThat(saved.getOutcome()).as(saved.getMessage()).isEqualTo("OK");
        // The position is written by a trigger; each request reads it in a session of its own.
        entityManager.flush();
        entityManager.clear();
        return saved;
    }

    private void discard(FormSubmitResult draft) {
        assertThat(service.discardDraft(AUTHOR, draft.getSubmissionId(), null, draft.getUpdatedAt(), null, null)
                .getOutcome()).isEqualTo("OK");
    }
}
