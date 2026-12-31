package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Roadmap §79, on the pages themselves. The need's own page is {@code NeedTimelineTest}. */
@Transactional
@WithUserDetails("admin")
class HistoriesNewestFirstIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;

    MockMvc mvc;
    long unit;
    long classId;
    long asset;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        unit = id("INSERT INTO operational_units (code, name, created_at, updated_at) VALUES ('NF', 'NF', 1, 1) RETURNING id");
        long location = id("INSERT INTO locations (code, name, created_at, updated_at) VALUES ('NF', 'NF', 1, 1) RETURNING id");
        long place = id("INSERT INTO sub_functions (code, tag, name, location_id, created_at, updated_at) VALUES ('NF', 'NF', 'NF', ?, 1, 1) RETURNING id", location);
        classId = id("INSERT INTO asset_classes (name, created_at, updated_at) VALUES ('NF', 1, 1) RETURNING id");
        asset = id("INSERT INTO asset_entries (asset_code, asset_name, class_id, sub_function_id, created_at, updated_at) "
                + "VALUES ('NF', 'NF', ?, ?, 1, 1) RETURNING id", classId, place);
    }

    @Test
    @DisplayName("an alarm's history and its webhook deliveries; two events of one moment turn too")
    void alarm() throws Exception {
        long field = id("INSERT INTO field_definitions (class_id, field_key, label, data_type, required, deleted, synced, sort_order, created_at, updated_at) "
                + "VALUES (?, 't', 'T', 'number', false, false, true, 1, 1, 1) RETURNING id", classId);
        long rule = id("INSERT INTO alarm_rules (trigger_severity, expected_action, created_at, updated_at, scope, name) "
                + "VALUES ('DANGER', 'x', 1, 1, 'FIELDS', 'NF') RETURNING id");
        long alarm = id("INSERT INTO alarms (alarm_rule_id, asset_id, field_definition_id, field_key, state, severity, priority, "
                + "trigger_severity, consecutive_readings, clear_after_readings, occurrence_count, condition_met_at, first_reading_at, "
                + "last_reading_at, operational_unit_id, created_at, updated_at) "
                + "VALUES (?, ?, ?, 't', 'OPEN', 'DANGER', 'HIGH', 'DANGER', 1, 1, 1, 1, 1, 1, ?, 1, 1) RETURNING id",
                rule, asset, field, unit);
        for (String event : new String[]{"RAISED:1000", "OCCURRED:5000", "RETURNED_TO_NORMAL:5000"}) {
            jdbc.update("INSERT INTO alarm_events (alarm_id, event_type, occurred_at) VALUES (?, ?, ?)",
                    alarm, event.split(":")[0], Long.parseLong(event.split(":")[1]));
        }
        String page = page("/alarms/" + alarm);
        assertThat(page).containsSubsequence(
                com.hnp.backendofflinefirst.domain.AlarmEventType.RETURNED_TO_NORMAL.labelFa(),
                com.hnp.backendofflinefirst.domain.AlarmEventType.OCCURRED.labelFa(),
                com.hnp.backendofflinefirst.domain.AlarmEventType.RAISED.labelFa());
    }

    @Test
    @DisplayName("a round's actions, and the previous values with «نسخه ۱» still the oldest")
    void round() throws Exception {
        long sheet = id("INSERT INTO log_sheets (template_name, operational_unit_id, status, origin, created_at, updated_at) "
                + "VALUES ('NF', ?, 'SUBMITTED', 'MANUAL', 1, 1) RETURNING id", unit);
        long entry = id("INSERT INTO log_sheet_entries (log_sheet_id, asset_id, asset_name, class_id, form_data, created_at, updated_at) "
                + "VALUES (?, ?, 'NF', ?, '{\"t\": 30}'::jsonb, 1, 1) RETURNING id", sheet, asset, classId);
        for (int i = 1; i <= 3; i++) {
            jdbc.update("INSERT INTO log_sheet_entry_revisions (log_sheet_entry_id, log_sheet_id, form_data, superseded_at) "
                    + "VALUES (?, ?, ('{\"t\": \"value-' || ? || '\"}')::jsonb, ?)", entry, sheet, i, i);
        }
        for (String action : new String[]{"GENERATE", "CLAIM", "SUBMIT"}) {
            jdbc.update("INSERT INTO log_sheet_action_log (log_sheet_id, action, source, action_at, recorded_at) VALUES (?, ?, 'WEB', 1, 1)",
                    sheet, action);
        }
        String page = page("/log-sheets/" + sheet);
        assertThat(page).containsSubsequence("نسخه 3", "value-3", "نسخه 2", "value-2", "نسخه 1", "value-1");
        String history = page.substring(page.indexOf("id=\"history\""));
        var labels = context.getBean(com.hnp.backendofflinefirst.util.LogSheetViewHelper.class);
        assertThat(history).containsSubsequence(
                labels.actionLabel(com.hnp.backendofflinefirst.domain.LogSheetActionType.SUBMIT),
                labels.actionLabel(com.hnp.backendofflinefirst.domain.LogSheetActionType.CLAIM),
                labels.actionLabel(com.hnp.backendofflinefirst.domain.LogSheetActionType.GENERATE));
    }

    @Test
    @DisplayName("§82: the class filter is searchable, sorted, and keeps the class through the page's links and its file")
    void classFilter() throws Exception {
        long child = id("INSERT INTO asset_classes (name, parent_id, created_at, updated_at) VALUES ('NF child', ?, 1, 1) RETURNING id", classId);
        String page = page("/asset-entries?classId=" + classId);
        assertThat(page).contains("data-choice-search")
                .containsPattern("<option value=\"" + classId + "\"\\s+selected=\"selected\">NF</option>")
                .containsPattern("<option value=\"" + child + "\">NF › NF child</option>")
                .containsPattern("asset-entries/export\\?[^\"]*classId=" + classId);
        assertThat(page("/asset-entries/" + asset + "/edit-form")).contains("data-choice-search")
                .containsPattern("<option value=\"" + classId + "\"\\s+selected=\"selected\">NF</option>");
        assertThat(page("/log-sheet-templates")).contains("data-choice-search", "NF › NF child");
    }

    private String page(String url) throws Exception {
        return mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private long id(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }
}
