package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** «واحدهای عملیاتی» names the people on the page and searches for the rest (issue R-69). */
@Transactional
@WithUserDetails("admin")
class OperationalUnitsPagePeopleIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManagerFactory entityManagerFactory;

    MockMvc mvc;
    long unit;
    long main;
    long supervisor;
    long retired;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        unit = jdbc.queryForObject("INSERT INTO operational_units (code, name, created_at, updated_at) "
                + "VALUES ('PEOPLE-U', 'واحد آزمون', 1, 1) RETURNING id", Long.class);
        main = person("people-main", "سرپرست اصلی آزمون", true);
        supervisor = person("people-sup", "سرپرست آزمون", true);
        retired = person("people-old", "بازنشستهٔ آزمون", false);
        jdbc.update("INSERT INTO unit_supervisors (unit_id, user_id, is_primary) VALUES (?, ?, true), (?, ?, false)",
                unit, main, unit, supervisor);
        jdbc.update("INSERT INTO unit_operators (unit_id, user_id) VALUES (?, ?)", unit, retired);
    }

    @Test
    void thePageDoesNotGrowWithTheDirectory() throws Exception {
        Page few = open();
        jdbc.update("INSERT INTO users (username, personnel_code, password_hash, full_name, active, created_at, updated_at) "
                + "SELECT 'crowd-' || i, 'crowd-' || i, 'x', 'نفر ' || i, true, 1, 1 FROM generate_series(1, 5000) i");
        Page many = open();
        LoggerFactory.getLogger(getClass()).info("UNITS PAGE few: {} | 5000 more users: {}", few, many);

        assertThat(many.html).doesNotContain("crowd-");
        assertThat(many.entities).isEqualTo(few.entities);
        assertThat(many.html.length()).isCloseTo(few.html.length(), org.assertj.core.data.Percentage.withPercentage(5));
        // Chosen people keep their names whether or not a search would find them.
        assertThat(many.html).contains("سرپرست اصلی آزمون", "سرپرست آزمون", "بازنشستهٔ آزمون");

        mvc.perform(get("/operational-units/options/users").param("q", "crowd-"))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(30)));
        mvc.perform(get("/operational-units/options/users").param("q", "crowd-").param("limit", "100000"))
                .andExpect(jsonPath("$", hasSize(100)));
        mvc.perform(get("/operational-units/options/users").param("q", "PEOPLE-OLD"))
                .andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[*].active", everyItem(is(false))))
                .andExpect(jsonPath("$[0].id").value(String.valueOf(retired)))
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist());
        // The keyboard's letters and digits do not decide, and a wildcard is an ordinary character.
        mvc.perform(get("/operational-units/options/users").param("q", "نفر ۴۹۹۹")).andExpect(jsonPath("$", hasSize(1)));
        jdbc.update("UPDATE users SET full_name = 'علي كريمي' WHERE username = 'crowd-7'");
        mvc.perform(get("/operational-units/options/users").param("q", "علی کریمی")).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/operational-units/options/users").param("q", "%_%")).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/operational-units/options/users")).andExpect(jsonPath("$", hasSize(30)));
    }

    @Test
    void savingWhatTheFormShowedChangesNobody() throws Exception {
        mvc.perform(post("/operational-units/" + unit).with(csrf())
                        .param("code", "PEOPLE-U").param("name", "واحد آزمون").param("primarySupervisorsShown", "true")
                        .param("primarySupervisorIds", String.valueOf(main))
                        .param("supervisorIds", String.valueOf(supervisor))
                        .param("operatorIds", String.valueOf(retired)))
                .andExpect(status().is3xxRedirection());
        context.getBean(jakarta.persistence.EntityManager.class).flush();
        assertThat(jdbc.queryForList("SELECT user_id FROM unit_supervisors WHERE unit_id = ? ORDER BY is_primary DESC", Long.class, unit))
                .containsExactly(main, supervisor);
        assertThat(jdbc.queryForList("SELECT user_id FROM unit_operators WHERE unit_id = ?", Long.class, unit))
                .containsExactly(retired);
    }

    @Test
    @WithMockUser(authorities = "GET:/log-sheets")
    void theDirectoryIsForWhoeverMaySeeThePage() throws Exception {
        mvc.perform(get("/operational-units/options/users")).andExpect(status().is3xxRedirection());
    }

    private record Page(String html, long queries, long entities, long millis) {
        @Override
        public String toString() {
            return html.length() / 1024 + " KB, " + queries + " queries, " + entities + " entities, " + millis + " ms";
        }
    }

    private Page open() throws Exception {
        var statistics = entityManagerFactory.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        context.getBean(jakarta.persistence.EntityManager.class).clear();
        long queries = statistics.getPrepareStatementCount();
        long entities = statistics.getEntityLoadCount();
        long started = System.nanoTime();
        String html = mvc.perform(get("/operational-units").param("editId", String.valueOf(unit)).param("q", "PEOPLE-U"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return new Page(html, statistics.getPrepareStatementCount() - queries,
                statistics.getEntityLoadCount() - entities, (System.nanoTime() - started) / 1_000_000);
    }

    private long person(String username, String name, boolean active) {
        return jdbc.queryForObject("INSERT INTO users (username, personnel_code, password_hash, full_name, active, created_at, updated_at) "
                + "VALUES (?, ?, 'x', ?, ?, 1, 1) RETURNING id", Long.class, username, username, name, active);
    }
}
