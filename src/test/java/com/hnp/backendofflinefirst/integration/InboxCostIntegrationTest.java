package com.hnp.backendofflinefirst.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What one pull of the tablet's inbox costs, and what it leaves out when the tablet already holds a
 * round (issue R-68). The tablet half is the PWA's {@code pullInbox.test.ts}.
 */
@Transactional
@WithUserDetails("admin")
class InboxCostIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final int ASSETS = 47;

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired UserRepository users;

    final ObjectMapper json = new ObjectMapper();
    MockMvc mvc;
    long admin;
    final List<Long> sheets = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = users.findByUsername("admin").orElseThrow().getId();
        jdbc.update("UPDATE log_sheets SET assignee_user_id = NULL WHERE assignee_user_id = ?", admin);
    }

    @Test
    void aRoundTheTabletHoldsIsNotSentAgain() throws Exception {
        rounds(5);
        Pull first = pull("");
        assertThat(first.assigned).hasSize(5).allSatisfy(b -> {
            assertThat(b.path("version").asText()).isNotBlank();
            assertThat(b.path("entries")).hasSize(ASSETS);
        });

        Pull second = pull(first.held());
        assertThat(second.assigned).hasSize(5).allSatisfy(b -> assertThat(b.path("sheet").isNull()).isTrue());
        assertThat(second.ids()).isEqualTo(first.ids());
        assertThat(second.bytes).isLessThan(first.bytes / 50);
    }

    @Test
    void anythingThatChangesInARoundSendsThatRoundAndNoOther() throws Exception {
        rounds(3);
        Pull first = pull("");
        long changed = sheets.get(1);

        // A reading, then something that leaves the round's own row alone: the name of one of its assets.
        jdbc.update("UPDATE log_sheet_entries SET form_data = '{\"f1\": 3}' WHERE log_sheet_id = ?", changed);
        assertThat(pull(first.held()).sent()).containsExactly(changed);

        Pull again = pull("");
        jdbc.update("UPDATE asset_entries SET asset_name = 'renamed' WHERE id = "
                + "(SELECT min(asset_id) FROM log_sheet_entries WHERE log_sheet_id = ?)", changed);
        assertThat(pull(again.held()).sent()).containsExactly(changed);
    }

    @Test
    void aRoundGivenToSomebodyElseIsGoneWhateverTheTabletHolds() throws Exception {
        rounds(2);
        Pull first = pull("");
        jdbc.update("UPDATE log_sheets SET assignee_user_id = NULL WHERE id = ?", sheets.getFirst());
        assertThat(pull(first.held()).ids()).containsExactly(sheets.getLast());
    }

    @Test
    void anUnreadableOrForeignListIsAnsweredInFull() throws Exception {
        rounds(1);
        for (String held : List.of("x", ":", "1:", "abc:def,,", sheets.getFirst() + ":wrong", "9".repeat(40) + ":a")) {
            assertThat(pull(held).sent()).containsExactlyElementsOf(sheets);
        }
        // An app that does not keep rounds never meets the short form, nor the version.
        assertThat(pull(null).assigned.getFirst().has("version")).isFalse();
    }

    /** Issue S-61: a tablet compares it with the last one it saw. */
    @Test
    void theInboxAndARoundSentAloneSayWhichLifeOfTheDatabaseTheyComeFrom() throws Exception {
        rounds(1);
        String life = jdbc.queryForObject("SELECT database_life()", String.class);
        JsonNode inbox = json.readTree(mvc.perform(get("/api/log-sheets/inbox")).andReturn().getResponse().getContentAsByteArray());
        assertThat(inbox.path("databaseLife").asText()).isEqualTo(life);
        assertThat(inbox.path("assigned").get(0).has("databaseLife")).as("once is enough").isFalse();
        JsonNode alone = json.readTree(mvc.perform(get("/api/log-sheets/{id}/bundle", sheets.getFirst()))
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(alone.path("databaseLife").asText()).isEqualTo(life);
    }

    /** Issue R-81: the inbox keeps the rule claim and the single bundle had. */
    @Test
    void aRoundThisAppCannotShowIsNamedAndNotSent() throws Exception {
        rounds(2);
        long conditional = sheets.getFirst();
        jdbc.update("""
                UPDATE log_sheets SET field_definitions_snapshot = jsonb_set(field_definitions_snapshot, '{1,validation}',
                    '{"dependsOn": {"v": 1, "effect": "SHOW", "match": "ALL", "when": [{"field": "f1", "op": "gt", "value": 1}]}}'::jsonb) WHERE id = ?
                """, conditional);

        List<JsonNode> old = inboxOf("layout-v1", "");
        JsonNode named = old.stream().filter(b -> b.path("sheet").path("id").asLong() == conditional).findFirst().orElseThrow();
        assertThat(named.path("upgradeRequired").asBoolean()).isTrue();
        assertThat(named.path("sheet").path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(named.path("sheet").path("assigneeUserId").asLong()).isEqualTo(admin);
        assertThat(named.path("sheet").path("entrySchema").path("version").asInt()).as("an older app stops here").isZero();
        assertThat(named.path("sheet").path("fieldDefinitionsSnapshot").isNull()).isTrue();
        assertThat(named.path("entries")).isEmpty();
        assertThat(old.stream().filter(b -> b != named).findFirst().orElseThrow().path("entries")).hasSize(ASSETS);
        mvc.perform(get("/api/log-sheets/{id}/bundle", conditional).header("X-Client-Features", "layout-v1"))
                .andExpect(status().isConflict());

        assertThat(inboxOf("layout-v1,conditional-v1", "")).allSatisfy(b -> {
            assertThat(b.has("upgradeRequired")).isFalse();
            assertThat(b.path("entries")).hasSize(ASSETS);
        });
    }

    /** The same for an app that reads another version of the issued parameters; one that names none gets no round at all. */
    @Test
    void aRoundWhoseParametersThisAppCannotReadIsNamedToo() throws Exception {
        rounds(1);
        jdbc.update("UPDATE log_sheets SET entry_schema = '{\"version\": 1, \"filtered\": true, \"definitions\": [], \"byAsset\": {}}'::jsonb WHERE id = ?",
                sheets.getFirst());
        String all = "layout-v1,conditional-v1";
        assertThat(inboxOf(all, "", "0")).singleElement().satisfies(b -> {
            assertThat(b.path("upgradeRequired").asBoolean()).isTrue();
            assertThat(b.path("sheet").path("entrySchema").path("version").asInt()).isZero();
        });
        assertThat(inboxOf(all, "", "1")).singleElement().satisfies(b -> assertThat(b.path("entries")).hasSize(ASSETS));
        assertThat(inboxOf(all, "", null)).isEmpty();
    }

    private List<JsonNode> inboxOf(String features, String held) throws Exception {
        return inboxOf(features, held, "1");
    }

    private List<JsonNode> inboxOf(String features, String held, String schema) throws Exception {
        List<JsonNode> assigned = new ArrayList<>();
        var request = get("/api/log-sheets/inbox").header("X-Client-Features", features).header("X-Held-Bundles", held);
        if (schema != null) request.header("X-Entry-Schema", schema);
        json.readTree(mvc.perform(request)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).path("assigned").forEach(assigned::add);
        return assigned;
    }

    @Test
    void costByNumberOfRounds() throws Exception {
        long perRound = 0;
        for (int size : new int[]{1, 5, 20}) {
            rounds(size - sheets.size());
            pull("");
            Pull full = pull("");
            Pull held = pull(full.held());
            LoggerFactory.getLogger(getClass()).info("INBOX {} rounds x {} assets: full {} queries {} KB {} ms; held {} queries {} KB {} ms",
                    size, ASSETS, full.queries, full.bytes / 1024, full.millis, held.queries, held.bytes / 1024, held.millis);
            perRound = full.queries / size;
        }
        assertThat(perRound).as("queries per round do not grow with its assets").isLessThanOrEqualTo(22);
    }

    private record Pull(List<JsonNode> assigned, long bytes, long queries, long millis) {
        List<Long> ids() {
            return assigned.stream().map(b -> b.path("unchangedId").asLong(b.path("sheet").path("id").asLong())).toList();
        }

        List<Long> sent() {
            return assigned.stream().filter(b -> !b.path("sheet").isNull()).map(b -> b.path("sheet").path("id").asLong()).toList();
        }

        String held() {
            return String.join(",", assigned.stream()
                    .map(b -> b.path("sheet").path("id").asLong() + ":" + b.path("version").asText()).toList());
        }
    }

    private Pull pull(String held) throws Exception {
        var statistics = entityManagerFactory.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        entityManagerFactory.getCache().evictAll();
        context.getBean(jakarta.persistence.EntityManager.class).clear();
        long queries = statistics.getPrepareStatementCount();
        long started = System.nanoTime();
        var request = get("/api/log-sheets/inbox").header("X-Client-Features", "layout-v1,conditional-v1");
        if (held != null) request.header("X-Held-Bundles", held);
        byte[] body = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        long millis = (System.nanoTime() - started) / 1_000_000;
        List<JsonNode> assigned = new ArrayList<>();
        json.readTree(body).path("assigned").forEach(assigned::add);
        return new Pull(assigned, body.length, statistics.getPrepareStatementCount() - queries, millis);
    }

    /** Rounds of their own classes, places and assets, as an operator with several areas has them. */
    private void rounds(int count) {
        long now = System.currentTimeMillis();
        for (int i = 0; i < count; i++) {
            String key = "ic-" + System.nanoTime();
            long unit = id("INSERT INTO operational_units (code, name, created_at, updated_at) VALUES (?, ?, 1, 1) RETURNING id", key, key);
            long location = id("INSERT INTO locations (code, name, created_at, updated_at) VALUES (?, ?, 1, 1) RETURNING id", key, key);
            long clazz = id("INSERT INTO asset_classes (name, created_at, updated_at) VALUES (?, 1, 1) RETURNING id", key);
            StringBuilder fields = new StringBuilder("[");
            for (int f = 1; f <= 10; f++) {
                fields.append(f > 1 ? "," : "").append("{\"key\":\"f").append(f).append("\",\"label\":\"پارامتر ").append(f)
                        .append("\",\"dataType\":\"number\",\"classId\":").append(clazz).append(",\"order\":").append(f).append("}");
            }
            long sheet = id("INSERT INTO log_sheets (template_name, scope_summary, operational_unit_id, status, origin, assignee_user_id, "
                            + "assignment_type, assigned_at, due_at, field_definitions_snapshot, created_at, updated_at) "
                            + "VALUES (?, 'x', ?, 'IN_PROGRESS', 'MANUAL', ?, 'SELF_CLAIMED', 1, ?, ?::jsonb, ?, 1) RETURNING id",
                    key, unit, admin, now + 3_600_000, fields.append("]").toString(), now + sheets.size());
            jdbc.update("""
                    WITH places AS (
                        INSERT INTO sub_functions (code, tag, name, location_id, created_at, updated_at)
                        SELECT ? || i, ? || i, 'جایگاه ' || i, ?, 1, 1 FROM generate_series(1, ?) i RETURNING id, code),
                    assets AS (
                        INSERT INTO asset_entries (asset_code, asset_name, class_id, sub_function_id, created_at, updated_at)
                        SELECT code, 'تجهیز ' || code, ?, id, 1, 1 FROM places RETURNING id, asset_name)
                    INSERT INTO log_sheet_entries (log_sheet_id, asset_id, asset_name, class_id, form_data, created_at, updated_at)
                    SELECT ?, id, asset_name, ?, '{}'::jsonb, 1, 1 FROM assets
                    """, key, key, location, ASSETS, clazz, sheet, clazz);
            sheets.add(sheet);
        }
    }

    private long id(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }
}
