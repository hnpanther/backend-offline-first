package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.AssetSearchTerm;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Issue R-32 — every page that searches for an asset finds it however the name was typed. The asset
 * here is stored the way an Excel file from another system stores it: Arabic yeh and keheh, a half
 * space and Persian digits.
 */
@Transactional
@WithAppUser(roles = "ADMIN", authorities = {"GET:/asset-entries", "GET:/nfc-fault-reports", "GET:/asset-status-requests",
        "POST:/asset-status-requests", "GET:/asset-conditions", "GET:/alarms", "GET:/reports"})
class PersianAssetSearchIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired AssetEntryRepository assets;
    @Autowired EntityManager entityManager;

    MockMvc mockMvc;
    String mark;
    String code;
    long assetId;

    @BeforeEach
    void seed() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mark = UUID.randomUUID().toString().substring(0, 6);
        code = "PRS-" + mark;
        long location = jdbc.queryForObject("INSERT INTO locations (code, name, created_at, updated_at) VALUES (?, ?, 1, 1) RETURNING id",
                Long.class, "L-" + mark, "L-" + mark);
        long position = jdbc.queryForObject("INSERT INTO sub_functions (code, tag, location_id, created_at, updated_at) VALUES (?, ?, ?, 1, 1) RETURNING id",
                Long.class, "S-" + mark, "S-" + mark, location);
        assetId = jdbc.queryForObject("INSERT INTO asset_entries (asset_code, asset_name_fa, sub_function_id, created_at, updated_at) "
                + "VALUES (?, ?, ?, 1, 1) RETURNING id", Long.class, code, "يدکي نيم‌سوز كوره ۱۲ " + mark, position);
    }

    private String typed() {
        return "یدکی نیمسوز کوره 12 " + mark;
    }

    private void expectFound(String url) throws Exception {
        for (String q : new String[]{typed(), "یدکی نیم‌سوز کوره ۱۲ " + mark, "يدكي نيمسوز  كوره ١٢ " + mark}) {
            String html = mockMvc.perform(get(url).param("q", q)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            // A row or an option carries the code; the search box only repeats what was typed.
            assertThat(html).as("%s for «%s»", url, q).contains(code);
        }
        assertThat(mockMvc.perform(get(url).param("q", "یدکی%" + mark)).andReturn().getResponse().getContentAsString())
                .as("%s: a percent sign is a character", url).doesNotContain(code);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/asset-entries", "/reports/options/assets", "/alarms/options/assets", "/asset-status-requests/options/assets"})
    void theRegisterAndThePickersFindIt(String url) throws Exception {
        expectFound(url);
    }

    @Test
    void theStatusRequestsFindIt() throws Exception {
        jdbc.update("INSERT INTO asset_status_change_requests (asset_id, status, source, requested_at) VALUES (?, 'PENDING', 'MANUAL', 1)", assetId);
        expectFound("/asset-status-requests");
    }

    @Test
    void theNfcFaultReportsFindIt() throws Exception {
        long sheet = jdbc.queryForObject("INSERT INTO log_sheets (template_name, created_at, updated_at) VALUES ('t', 1, 1) RETURNING id", Long.class);
        jdbc.update("INSERT INTO nfc_fault_reports (log_sheet_id, asset_id, source, created_at) VALUES (?, ?, 'MOBILE', 1)", sheet, assetId);
        expectFound("/nfc-fault-reports");
    }

    @Test
    void theConditionsFindIt() throws Exception {
        jdbc.update("INSERT INTO asset_conditions (asset_id, suggested_state, suggested_at, effective_state, updated_at) "
                + "VALUES (?, 'DANGER', 1, 'DANGER', 1)", assetId);
        expectFound("/asset-conditions");
    }

    @Test
    @DisplayName("the scoped statements and the ones over the read-only mapping compare the same text")
    void theRepositoryQueriesFindIt() {
        String q = AssetSearchTerm.of(typed());
        var page = PageRequest.of(0, 10);
        assertThat(assets.search(q, page)).extracting("id").containsExactly(assetId);
        assertThat(assets.search(AssetSearchTerm.of("یدکی_" + mark), page)).isEmpty();
        assertThat(assets.search(AssetSearchTerm.of(code.toLowerCase()), page)).extracting("id").containsExactly(assetId);
    }

    @Test
    @DisplayName("a renamed asset is found by its new name at once, and no longer by the old one")
    void theTextFollowsTheRow() {
        jdbc.update("UPDATE asset_entries SET asset_name_fa = 'کمپرسور' WHERE id = ?", assetId);
        assertThat(assets.search(AssetSearchTerm.of(typed()), PageRequest.of(0, 10))).isEmpty();
        assertThat(jdbc.queryForObject("SELECT search_text FROM asset_entries WHERE id = ?", String.class, assetId))
                .isEqualTo(jdbc.queryForObject("SELECT asset_search_norm(asset_code || '  ' || asset_name_fa || ' ') FROM asset_entries WHERE id = ?",
                        String.class, assetId));
    }

    @Test
    void nothingTypedListsEverything() throws Exception {
        assertThat(mockMvc.perform(get("/asset-entries").param("q", "   ")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).contains(code);
        assertThat(AssetSearchTerm.containing(null)).isEqualTo("%%");
    }
}
