package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.UnitOperator;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UnitOperatorRepository;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import com.hnp.backendofflinefirst.ui.ListExportSupport;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The «خروجی اکسل» of the administrative lists (roadmap §67, built 2026-12-13).
 *
 * <p>What each file must get right, and what these tests pin:
 * <ul>
 *   <li>it holds exactly the page's rows — the page's own query with its filters and scope, never
 *       wider (status requests and NFC fault reports are scoped by unit);</li>
 *   <li>the id is the first column and a numeric cell;</li>
 *   <li>a secret is never a cell, masked or not — webhook keys and signing secrets, delivery
 *       payloads, device public keys and code hashes, integration key ids and hashes;</li>
 *   <li>the export ceiling cuts the file with a first-row note, and a cell longer than Excel
 *       accepts is cut with a marker instead of failing the whole file.</li>
 * </ul>
 */
@Transactional
@WithAppUser(authorities = {"GET:/asset-status-requests", "GET:/nfc-fault-reports"})
class ListExportIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long VIEWER_ID = 1L;

    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired UnitOperatorRepository unitOperatorRepository;
    @Autowired AssetEntryRepository assetEntryRepository;

    MockMvc mvc;
    String suffix;
    OperationalUnit mine;
    OperationalUnit theirs;
    AssetEntry pump;
    AssetEntry foreign;

    @BeforeEach
    void seed() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        mine = unit("OU-EX-A-" + suffix);
        theirs = unit("OU-EX-B-" + suffix);
        UnitOperator link = new UnitOperator();
        link.setUnitId(mine.getId());
        link.setUserId(VIEWER_ID);
        unitOperatorRepository.saveAndFlush(link);
        pump = asset("P-EX-" + suffix, "پمپ خوراک", location("LOC-EX-A-" + suffix, List.of(mine.getId())));
        foreign = asset("P-EXX-" + suffix, "پمپ واحد دیگر", location("LOC-EX-B-" + suffix, List.of(theirs.getId())));
    }

    // ── Scope: the file is the page, never wider ───────────────────────────────────────────

    @Test
    void theStatusRequestFileHoldsOnlyTheReadersUnits() throws Exception {
        long mineId = statusRequest(pump, "STANDBY");
        long theirsId = statusRequest(foreign, "OUT_OF_SERVICE");

        List<List<Object>> rows = sheet(file("/asset-status-requests/export", "q", suffix), 0);
        assertThat(rows.getFirst()).startsWith("شناسه", "کد دارایی", "نام دارایی");
        assertThat(ids(rows)).containsExactly(mineId);
        assertThat(rows.get(1).get(4)).isEqualTo("STANDBY");
        assertThat(rows.get(1).get(12)).isEqualTo("ثبت شده");

        // The page shows the same request, and an id column for it.
        String html = page("/asset-status-requests?q=" + suffix);
        assertThat(html).contains("#" + mineId).doesNotContain("#" + theirsId)
                .contains("/asset-status-requests/export?q=" + suffix);
    }

    @Test
    @WithAppUser(authorities = {"GET:/asset-status-requests", "CAP:SCOPE_PLANT_WIDE"})
    void aPlantWideReaderGetsEveryUnitsRequests() throws Exception {
        long mineId = statusRequest(pump, "STANDBY");
        long theirsId = statusRequest(foreign, "OUT_OF_SERVICE");
        assertThat(ids(sheet(file("/asset-status-requests/export", "q", suffix), 0)))
                .containsExactlyInAnyOrder(mineId, theirsId);
    }

    @Test
    void theNfcFaultFileHoldsOnlyTheReadersUnits() throws Exception {
        long sheetMine = logSheet(mine.getId());
        long sheetTheirs = logSheet(theirs.getId());
        long mineReport = nfcReport(sheetMine, pump, mine.getId());
        long theirsReport = nfcReport(sheetTheirs, foreign, theirs.getId());

        List<List<Object>> rows = sheet(file("/nfc-fault-reports/export"), 0);
        assertThat(rows.getFirst()).startsWith("شناسه", "شمارهٔ لاگ‌شیت");
        assertThat(ids(rows)).contains(mineReport).doesNotContain(theirsReport);
        List<Object> mineRow = rows.stream().filter(r -> r.getFirst().equals((double) mineReport)).findFirst().orElseThrow();
        assertThat(mineRow.get(1)).isEqualTo((double) sheetMine);
        assertThat(mineRow.get(3)).isEqualTo(pump.getAssetCode());
        assertThat(mineRow.get(9)).isEqualTo("باز");
    }

    // ── Secrets ────────────────────────────────────────────────────────────────────────────

    @Test
    @WithAppUser(authorities = {"GET:/alarm-webhooks", "GET:/devices", "GET:/integration-keys", "GET:/api-sessions"})
    void noSecretIsEverACell() throws Exception {
        long endpoint = jdbc.queryForObject("""
                INSERT INTO alarm_webhook_endpoints (name, url, api_key, signing_secret, active, include_contact_details,
                    event_types, rule_scope, created_at, updated_at)
                VALUES (?, 'https://cmms.example/hook', 'SECRET-APIKEY', 'SECRET-SIGNING', true, true, NULL, 'ALL', 1, 1)
                RETURNING id""", Long.class, "receiver-" + suffix);
        jdbc.update("""
                INSERT INTO alarm_webhook_deliveries (event_id, event_type, payload, state, attempts, next_attempt_at,
                    created_at, endpoint_id, endpoint_name)
                VALUES (?, 'ALARM_RAISED', '{"phone":"SECRET-PAYLOAD"}', 'DELIVERED', 1, 1, 2, ?, ?)""",
                "ev-" + suffix, endpoint, "receiver-" + suffix);
        jdbc.update("""
                INSERT INTO devices (public_key, key_fingerprint, label, status, requested_at, request_expires_at,
                    approved_at, approved_by)
                VALUES ('SECRET-PUBKEY', 'SECRET-FINGERPRINT', ?, 'APPROVED', 1, 2, 3, 1)""",
                "tablet-" + suffix);
        long now = System.currentTimeMillis();
        // A live request with a code issued: the code's hash is on the row and must not reach the file.
        jdbc.update("""
                INSERT INTO devices (public_key, key_fingerprint, label, status, requested_at, request_expires_at,
                    code_hash, code_issued_at, code_expires_at, code_issued_by)
                VALUES ('SECRET-PUBKEY-2', 'SECRET-FINGERPRINT-2', ?, 'PENDING', ?, ?, 'SECRET-CODEHASH', ?, ?, 1)""",
                "pending-" + suffix, now, now + 3_600_000L, now, now + 600_000L);
        long key = jdbc.queryForObject("""
                INSERT INTO api_keys (client_name, key_id, secret_hash, prefix, active, created_at)
                VALUES (?, 'SECRET-KEYID', 'SECRET-HASH', 'pfx_' || ?, true, 1) RETURNING id""",
                Long.class, "erp-" + suffix, suffix);
        jdbc.update("""
                INSERT INTO api_key_usage (api_key_id, key_id, client_name, method, path, status_code, outcome, requested_at)
                VALUES (?, 'SECRET-KEYID', ?, 'GET', '/integration/v1/log-sheets', 200, 'OK', 5)""", key, "erp-" + suffix);

        for (String path : List.of("/alarm-webhooks/export", "/devices/export?filter=all",
                "/integration-keys/export", "/api-sessions/export?activeOnly=false")) {
            byte[] xlsx = mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            for (int s = 0; s < sheetCount(xlsx); s++) {
                for (List<Object> row : sheet(xlsx, s)) {
                    for (Object cell : row) {
                        assertThat(String.valueOf(cell)).as(path).doesNotContain("SECRET-");
                    }
                }
            }
        }
        List<List<Object>> receivers = sheet(file("/alarm-webhooks/export"), 0);
        List<Object> receiver = receivers.stream().filter(r -> ("receiver-" + suffix).equals(r.get(1))).findFirst().orElseThrow();
        assertThat(receiver.getFirst()).isEqualTo((double) endpoint);
        assertThat(receiver.get(5)).isEqualTo("تنظیم شده");
        List<List<Object>> keys = sheet(file("/integration-keys/export", "q", suffix), 0);
        assertThat(keys).hasSize(2);
        assertThat(keys.get(1).get(2)).isEqualTo("pfx_" + suffix);
    }

    // ── The ceiling and the cell limit ─────────────────────────────────────────────────────

    @Test
    @WithAppUser(authorities = {"GET:/log-sheet-categories"})
    void theCeilingCutsTheFileWithANote() throws Exception {
        for (int i = 0; i < 3; i++) {
            jdbc.update("INSERT INTO log_sheet_categories (code, name, active, created_at, updated_at) VALUES (?, ?, true, 1, 1)",
                    "CAT-" + suffix + "-" + i, "دسته " + i);
        }
        jdbc.update("""
                INSERT INTO app_settings (setting_key, value, updated_at) VALUES (?, '2', 1)
                ON CONFLICT (setting_key) DO UPDATE SET value = '2'""", AppSettingsService.KEY_EXCEL_EXPORT_MAX_ROWS);

        List<List<Object>> rows = sheet(file("/log-sheet-categories/export", "q", suffix), 0);
        assertThat(String.valueOf(rows.getFirst().getFirst())).contains("2");
        assertThat(rows.get(1)).startsWith("شناسه", "کد", "نام");
        assertThat(rows).hasSize(4); // note, header, two rows
        // Newest first, as the page.
        assertThat(rows.get(2).get(1)).isEqualTo("CAT-" + suffix + "-2");
    }

    @Test
    @WithAppUser(authorities = {"GET:/audit-logs"})
    void theAuditFileFollowsTheSearchAndCutsAnOverlongCell() throws Exception {
        String huge = "x".repeat(40_000);
        long small = audit("Thing" + suffix, "[{\"field\":\"name\",\"oldValue\":\"الف\",\"newValue\":\"ب\"}]", 10);
        long big = audit("Thing" + suffix, "[{\"field\":\"notes\",\"oldValue\":\"\",\"newValue\":\"" + huge + "\"}]", 20);
        audit("Other" + UUID.randomUUID(), null, 30);

        List<List<Object>> rows = sheet(file("/audit-logs/export", "q", "thing" + suffix.toLowerCase()), 0);
        assertThat(rows.getFirst()).containsExactly("شناسه", "زمان", "کاربر", "عملیات", "موجودیت", "شناسهٔ موجودیت",
                "منبع", "شناسهٔ درخواست", "تغییرات");
        assertThat(ids(rows)).containsExactly(big, small);
        String cut = String.valueOf(rows.get(1).get(8));
        assertThat(cut).hasSize(ListExportSupport.MAX_CELL_CHARS).endsWith("[بریده شد]");
        assertThat(rows.get(2).get(8)).isEqualTo("name: الف → ب");
        assertThat(page("/audit-logs?q=thing" + suffix.toLowerCase())).contains("شناسهٔ موجودیت")
                .contains("/audit-logs/export?q=");
    }

    // ── Every new file answers, and only with the page's authority ─────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {
            "GET:/audit-logs", "GET:/nfc-fault-reports", "GET:/asset-status-requests", "GET:/alarm-rules",
            "GET:/alarm-webhooks", "GET:/devices", "GET:/tablets", "GET:/web-sessions", "GET:/api-sessions",
            "GET:/device-data-purges", "GET:/silent-tablets", "GET:/clock-reports", "GET:/login-attempts", "GET:/integration-keys", "GET:/lookup-lists", "GET:/log-sheet-categories",
            "GET:/forms", "GET:/batch-import", "POST:/settings"})
    void everyListFileOpensWithItsIdFirst() throws Exception {
        Map<String, String> firstHeader = Map.ofEntries(
                Map.entry("/audit-logs/export", "شناسه"),
                Map.entry("/nfc-fault-reports/export", "شناسه"),
                Map.entry("/asset-status-requests/export", "شناسه"),
                Map.entry("/alarm-rules/export", "شناسه"),
                Map.entry("/alarm-rules/assets/" + pump.getId() + "/export", "شناسهٔ پارامتر"),
                Map.entry("/alarm-webhooks/export", "شناسه"),
                Map.entry("/devices/export", "شمارهٔ درخواست"),
                Map.entry("/tablets/export", "شناسه"),
                Map.entry("/web-sessions/export", "شناسه"),
                Map.entry("/api-sessions/export", "شناسه"),
                Map.entry("/device-data-purges/export", "شناسه"),
                Map.entry("/silent-tablets/export", "شناسه"),
                Map.entry("/clock-reports/export", "شناسه"),
                Map.entry("/login-attempts/export", "نام کاربری"),
                Map.entry("/integration-keys/export", "شناسه"),
                Map.entry("/lookup-lists/export", "شناسه"),
                Map.entry("/log-sheet-categories/export", "شناسه"),
                Map.entry("/forms/export", "شناسه"),
                Map.entry("/print-formats/export?ownerType=CUSTOM_SHEET", "شناسه"),
                Map.entry("/batch-import/export", "شناسه"));
        for (Map.Entry<String, String> e : firstHeader.entrySet()) {
            byte[] xlsx = mvc.perform(get(e.getKey())).andExpect(status().isOk()).andReturn().getResponse()
                    .getContentAsByteArray();
            // The audit log of a shared test database can pass the ceiling over a full run; the
            // file then opens with the cut note (covered below) and the header follows it.
            List<List<Object>> rows = sheet(xlsx, 0);
            List<Object> header = String.valueOf(rows.getFirst().getFirst()).startsWith("توجه:") ? rows.get(1) : rows.getFirst();
            assertThat(header.getFirst()).as(e.getKey()).isEqualTo(e.getValue());
        }
    }

    @Test
    @WithAppUser(authorities = {"GET:/forms"})
    void aFileNeedsItsPagesAuthority() throws Exception {
        int refused = mvc.perform(get("/audit-logs/export")).andReturn().getResponse().getStatus();
        assertThat(refused).isNotEqualTo(200);
        mvc.perform(get("/forms/export")).andExpect(status().isOk());
    }

    /** A unit-scoped reader of the rules page: the other unit's asset is a 404, never a file. */
    @Test
    @WithAppUser(authorities = {"GET:/alarm-rules"})
    void anAssetOutsideTheReadersUnitsHasNoRulesFile() throws Exception {
        mvc.perform(get("/alarm-rules/assets/" + foreign.getId() + "/export")).andExpect(status().isNotFound());
        mvc.perform(get("/alarm-rules/assets/" + pump.getId() + "/export")).andExpect(status().isOk());
    }

    // ── helpers ────────────────────────────────────────────────────────────────────────────

    private byte[] file(String path, String... params) throws Exception {
        var request = get(path);
        for (int i = 0; i + 1 < params.length; i += 2) {
            request = request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    private String page(String path) throws Exception {
        return mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static int sheetCount(byte[] xlsx) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            return workbook.getNumberOfSheets();
        }
    }

    /** Every row of one sheet; a numeric cell is a {@link Double}, anything else its text. */
    private static List<List<Object>> sheet(byte[] xlsx, int index) throws Exception {
        List<List<Object>> rows = new ArrayList<>();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = workbook.getSheetAt(index);
            for (Row row : sheet) {
                List<Object> cells = new ArrayList<>();
                for (int i = 0; i < row.getLastCellNum(); i++) {
                    Cell cell = row.getCell(i);
                    if (cell == null) {
                        cells.add("");
                    } else if (cell.getCellType() == CellType.NUMERIC) {
                        cells.add(cell.getNumericCellValue());
                    } else {
                        cells.add(cell.getStringCellValue());
                    }
                }
                rows.add(cells);
            }
        }
        return rows;
    }

    /** The first column of every data row, as ids — numeric cells, as the files write them. */
    private static List<Long> ids(List<List<Object>> rows) {
        return rows.stream().skip(1).map(r -> {
            assertThat(r.getFirst()).isInstanceOf(Double.class);
            return ((Double) r.getFirst()).longValue();
        }).toList();
    }

    private long statusRequest(AssetEntry asset, String requested) {
        return jdbc.queryForObject("""
                INSERT INTO asset_status_change_requests (asset_id, requested_status, previous_status, status, source,
                    reason, requested_at, created_at, updated_at)
                VALUES (?, ?, 'IN_SERVICE', 'PENDING', 'MANUAL', 'آزمون', 5, 5, 5) RETURNING id""",
                Long.class, asset.getId(), requested);
    }

    private long logSheet(Long unitId) {
        return jdbc.queryForObject("""
                INSERT INTO log_sheets (template_name, operational_unit_id, status, created_at, updated_at)
                VALUES (?, ?, 'SUBMITTED', 1, 1) RETURNING id""", Long.class, "دور " + suffix, unitId);
    }

    private long nfcReport(long sheetId, AssetEntry asset, Long unitId) {
        return jdbc.queryForObject("""
                INSERT INTO nfc_fault_reports (log_sheet_id, asset_id, operational_unit_id, reported_by_name, source,
                    reason, status, created_at)
                VALUES (?, ?, ?, 'اپراتور', 'MOBILE', 'تگ خراب', 'OPEN', 7) RETURNING id""",
                Long.class, sheetId, asset.getId(), unitId);
    }

    private long audit(String entityType, String changesJson, long at) {
        return jdbc.queryForObject("""
                INSERT INTO audit_log (entity_type, entity_id, action, actor_username, source, changes, recorded_at)
                VALUES (?, '42', 'UPDATE', 'tester', 'WEB', CAST(? AS jsonb), ?) RETURNING id""",
                Long.class, entityType, changesJson, at);
    }

    private OperationalUnit unit(String code) {
        OperationalUnit unit = new OperationalUnit();
        unit.setCode(code);
        unit.setName(code);
        unit.setCreatedAt(1L);
        unit.setUpdatedAt(1L);
        return unitRepository.save(unit);
    }

    private Long location(String code, List<Long> unitIds) {
        Location location = new Location();
        location.setCode(code);
        location.setName(code);
        location.setCreatedAt(1L);
        location.setUpdatedAt(1L);
        return hierarchyService.saveLocation(location, unitIds).getId();
    }

    private AssetEntry asset(String code, String name, Long locationId) {
        SubFunction sf = new SubFunction();
        sf.setCode("SF-" + code);
        sf.setName(code);
        sf.setTag("TAG-" + code);
        sf.setCreatedAt(1L);
        sf.setUpdatedAt(1L);
        hierarchyService.applySubFunctionParent(sf, AssetHierarchyService.SCOPE_LOCATION, locationId);
        AssetEntry asset = new AssetEntry();
        asset.setAssetCode(code);
        asset.setAssetName(name);
        asset.setSubFunctionId(hierarchyService.saveSubFunction(sf).getId());
        asset.setActive(true);
        asset.setCreatedAt(1L);
        asset.setUpdatedAt(1L);
        return assetEntryRepository.saveAndFlush(asset);
    }
}
