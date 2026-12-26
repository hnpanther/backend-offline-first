package com.hnp.backendofflinefirst.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.domain.DeviceDataPurgeKind;
import com.hnp.backendofflinefirst.entity.DeviceDataPurge;
import com.hnp.backendofflinefirst.repository.DeviceDataPurgeRepository;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * V77 — a tablet reports the undelivered work it removed under the age ceiling, and the panel lists
 * it. Not {@code @Transactional}: the tablet signs in through the real login. Rows are removed after.
 */
class DeviceDataPurgeIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired DeviceDataPurgeRepository purgeRepository;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired com.hnp.backendofflinefirst.service.AuditLogPurgeService auditLogPurgeService;
    @Autowired ObjectMapper objectMapper;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void removeReports() {
        purgeRepository.deleteAll();
    }

    private String signIn() throws Exception {
        String body = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "admin", "password", "admin123", "deviceLabel", "تبلت پمپ‌خانه"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("accessToken").asText();
    }

    private static Map<String, Object> item(String kind, String title) {
        Map<String, Object> item = new HashMap<>();
        item.put("clientId", UUID.randomUUID().toString());
        item.put("kind", kind);
        item.put("title", title);
        item.put("lastActivityAt", 1_700_000_000_000L);
        item.put("purgedAt", 1_702_600_000_000L);
        return item;
    }

    private ResultActions report(String token, Object items) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("items", items);
        body.put("appVersion", "1.2.0+20261222.0900");
        return mockMvc.perform(post("/api/sync/purges").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .content(objectMapper.writeValueAsString(body)));
    }

    @Test
    void theReportIsStoredWithTheReporterAndDeviceOfTheTokenAndNeverTwice() throws Exception {
        String token = signIn();
        Long adminId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = 'admin'", Long.class);
        Map<String, Object> round = item("ROUND", "بازدید روزانه");
        round.put("logSheetId", 987_654_321L);
        round.put("fileCount", 3);
        round.put("ownerUserId", adminId);
        // What a body claims about the reporter is not read.
        round.put("reportedByUserId", 1);
        round.put("deviceLabel", "جعلی");
        Map<String, Object> form = item("FORM", "پرمیت");
        form.put("ownerUserId", 999_999_999L);

        report(token, List.of(round, form)).andExpect(status().isNoContent());
        // The answer was lost: the same rows again, with one more.
        report(token, List.of(round, form, item("NFC_FAULT", null))).andExpect(status().isNoContent());

        List<DeviceDataPurge> rows = purgeRepository.findAll();
        assertThat(rows).hasSize(3);
        DeviceDataPurge stored = rows.stream().filter(r -> r.getClientId().equals(round.get("clientId"))).findFirst().orElseThrow();
        assertThat(stored.getTitle()).isEqualTo("بازدید روزانه");
        assertThat(stored.getLogSheetId()).as("a round the server does not have is still recorded").isEqualTo(987_654_321L);
        assertThat(stored.getFileCount()).isEqualTo(3);
        assertThat(stored.getOwnerUsername()).isEqualTo("admin");
        assertThat(stored.getReportedByUserId()).isEqualTo(adminId);
        assertThat(stored.getDeviceLabel()).isEqualTo("تبلت پمپ‌خانه");
        assertThat(stored.getAppVersion()).isEqualTo("1.2.0+20261222.0900");
        assertThat(stored.getReceivedAt()).isPositive();
        assertThat(rows.stream().filter(r -> r.getClientId().equals(form.get("clientId"))).findFirst().orElseThrow()
                .getOwnerUsername()).as("an owner nobody knows has no name").isNull();
    }

    /** Issue R-55: both requests saw the row as new, and the loser answered 500 on the unique index. */
    @Test
    void theSameReportSentTwiceAtOnceIsStoredOnceAndBothAreAccepted() throws Exception {
        String token = signIn();
        for (int round = 0; round < 5; round++) {
            purgeRepository.deleteAll();
            List<Map<String, Object>> items = new ArrayList<>();
            for (int i = 0; i < 40; i++) items.add(item("ROUND", "بازدید " + i));
            List<Map<String, Object>> reversed = new ArrayList<>(items).reversed();
            var start = new java.util.concurrent.CyclicBarrier(2);
            try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                var first = pool.submit(() -> { start.await(); return report(token, items).andReturn().getResponse().getStatus(); });
                var second = pool.submit(() -> { start.await(); return report(token, reversed).andReturn().getResponse().getStatus(); });
                assertThat(List.of(first.get(20, java.util.concurrent.TimeUnit.SECONDS), second.get(20, java.util.concurrent.TimeUnit.SECONDS)))
                        .containsOnly(204);
            }
            assertThat(purgeRepository.count()).isEqualTo(40);
        }
    }

    /** Issue R-54. */
    @Test
    void pastTheDailyCeilingATabletIsToldToWaitAndARepeatIsStillAccepted() throws Exception {
        String token = signIn();
        Map<String, Object> known = item("ROUND", "پیش از سقف");
        report(token, List.of(known)).andExpect(status().isNoContent());
        jdbcTemplate.update("""
                INSERT INTO device_data_purges (client_id, kind, purged_at, received_at, reported_by_user_id)
                SELECT 'filler-' || n, 'ROUND', 1, (SELECT max(received_at) FROM device_data_purges),
                       (SELECT id FROM users WHERE username = 'admin')
                  FROM generate_series(2, ?) n""", com.hnp.backendofflinefirst.service.DeviceDataPurgeService.MAX_DAILY_ITEMS);

        report(token, List.of(item("ROUND", "تازه"))).andExpect(status().isTooManyRequests())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("DATA_PURGE_LIMITED"));
        // A lost answer: the tablet may drop what the server already has.
        report(token, List.of(known)).andExpect(status().isNoContent());
        // A day later there is room again.
        jdbcTemplate.update("UPDATE device_data_purges SET received_at = received_at - 86400001");
        report(token, List.of(item("ROUND", "تازه"))).andExpect(status().isNoContent());
    }

    @Test
    void theAuditPurgeRemovesReportsPastTheAuditRetentionAndKeepsTheRest() {
        store(DeviceDataPurgeKind.ROUND, "قدیمی");
        store(DeviceDataPurgeKind.ROUND, "تازه");
        long cutoff = System.currentTimeMillis() - 1_000_000;
        jdbcTemplate.update("UPDATE device_data_purges SET received_at = ? WHERE title = 'قدیمی'", cutoff - 1);
        jdbcTemplate.update("UPDATE device_data_purges SET received_at = ? WHERE title = 'تازه'", cutoff);

        assertThat(auditLogPurgeService.deleteDeviceReportsBefore(cutoff, 100)).isEqualTo(1);
        assertThat(purgeRepository.findAll()).extracting(DeviceDataPurge::getTitle).containsExactly("تازه");
    }

    @Test
    void aMalformedReportIsRefusedWholeAndWritesNothing() throws Exception {
        String token = signIn();
        List<Object> bad = new ArrayList<>();
        bad.add(null);
        bad.add(List.of());
        bad.add(java.util.Collections.nCopies(101, item("ROUND", "x")));
        for (Map.Entry<String, Object> wrong : Map.<String, Object>of(
                "clientId", "a b", "kind", "SECRET", "purgedAt", 0, "fileCount", -1, "lastActivityAt", -5).entrySet()) {
            Map<String, Object> broken = item("ROUND", "x");
            broken.put(wrong.getKey(), wrong.getValue());
            bad.add(List.of(item("ROUND", "سالم"), broken));
        }
        for (Object items : bad) {
            report(token, items).andExpect(status().isBadRequest());
        }
        assertThat(purgeRepository.count()).isZero();
    }

    @Test
    void aLongTitleIsShortenedSoTheReportIsNotStuckOnTheTablet() throws Exception {
        report(signIn(), List.of(item("EDITOR", "ا".repeat(400)))).andExpect(status().isNoContent());
        assertThat(purgeRepository.findAll().getFirst().getTitle()).hasSize(255).endsWith("…");
    }

    @Test
    void theReportNeedsASignedInTablet() throws Exception {
        mockMvc.perform(post("/api/sync/purges").contentType(MediaType.APPLICATION_JSON).content("{\"items\":[]}"))
                .andExpect(status().isUnauthorized());
    }

    /** V77 derives both grants, so a duplicated role keeps working. */
    @Test
    void everyRoleThatReportsABacklogMayReportAPurgeAndEverySessionReaderMayReadTheList() {
        String missing = """
                SELECT count(*) FROM role_permissions rp JOIN permissions s ON s.id = rp.permission_id AND s.code = ?
                 WHERE NOT EXISTS (SELECT 1 FROM role_permissions x JOIN permissions t ON t.id = x.permission_id
                                    WHERE x.role_id = rp.role_id AND t.code = ?)""";
        assertThat(jdbcTemplate.queryForObject(missing, Long.class, "POST:/api/sync/backlog", "POST:/api/sync/purges")).isZero();
        assertThat(jdbcTemplate.queryForObject(missing, Long.class, "GET:/api-sessions", "GET:/device-data-purges")).isZero();
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM role_permissions rp JOIN permissions p ON p.id = rp.permission_id
                 WHERE p.code IN ('POST:/api/sync/purges', 'GET:/device-data-purges')""", Long.class)).isPositive();
    }

    @Test
    @WithAppUser(authorities = "GET:/device-data-purges")
    void thePanelListsFiltersAndExportsWhatWasRemoved() throws Exception {
        // Written straight to the table: this test runs as a panel user, whose context would also
        // answer for the tablet's token.
        store(DeviceDataPurgeKind.ROUND, "بازدید <b>کمپرسور</b>");
        store(DeviceDataPurgeKind.FORM, "پرمیت ۱۰۰٪");

        String all = page("/device-data-purges");
        assertThat(all).contains("پرمیت ۱۰۰٪", "تبلت پمپ‌خانه", "&lt;b&gt;کمپرسور&lt;/b&gt;", "سقف اکنون <strong>خاموش</strong>")
                .doesNotContain("<b>کمپرسور</b>");
        assertThat(page("/device-data-purges?kind=FORM")).contains("پرمیت ۱۰۰٪").doesNotContain("کمپرسور");
        assertThat(page("/device-data-purges?q=کمپرسور")).contains("کمپرسور").doesNotContain("پرمیت ۱۰۰٪");
        assertThat(page("/device-data-purges?q=ADMIN&kind=nonsense")).contains("کمپرسور", "پرمیت ۱۰۰٪");
        assertThat(page("/device-data-purges?q=نیست")).contains("هیچ تبلتی پاک‌سازی گزارش نکرده است");

        byte[] xlsx = mockMvc.perform(get("/device-data-purges/export?kind=FORM")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            var sheet = book.getSheetAt(0);
            assertThat(sheet.getLastRowNum()).isEqualTo(1);
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("شناسه");
            assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo("فرم");
            assertThat(sheet.getRow(1).getCell(2).getStringCellValue()).isEqualTo("پرمیت ۱۰۰٪");
        }
    }

    @Test
    @WithAppUser(authorities = "GET:/api-sessions")
    void theListNeedsItsOwnAuthority() throws Exception {
        assertThat(mockMvc.perform(get("/device-data-purges")).andReturn().getResponse().getStatus()).isNotEqualTo(200);
        assertThat(mockMvc.perform(get("/device-data-purges/export")).andReturn().getResponse().getStatus()).isNotEqualTo(200);
    }

    private void store(DeviceDataPurgeKind kind, String title) {
        DeviceDataPurge row = new DeviceDataPurge();
        row.setClientId(UUID.randomUUID().toString());
        row.setKind(kind);
        row.setTitle(title);
        row.setPurgedAt(1_702_600_000_000L);
        row.setReceivedAt(1_702_700_000_000L);
        row.setReportedByUserId(jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = 'admin'", Long.class));
        row.setReportedByUsername("admin");
        row.setDeviceLabel("تبلت پمپ‌خانه");
        purgeRepository.save(row);
    }

    private String page(String url) throws Exception {
        return mockMvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }
}
