package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.SilentTabletView;
import com.hnp.backendofflinefirst.domain.TabletIdentity;
import com.hnp.backendofflinefirst.repository.SilentTabletQuery;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.SilentTabletService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import jakarta.persistence.EntityManager;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * V80 — tablets out of touch with work waiting on them. Every test searches for its own stamp, so
 * tablets other tests left in the shared database never matter.
 */
@Transactional
class SilentTabletIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long HOUR = 3_600_000L;

    @Autowired WebApplicationContext context;
    @Autowired SilentTabletService silentTablets;
    @Autowired AppSettingsService appSettings;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired EntityManager entityManager;

    MockMvc mockMvc;
    String stamp;
    long now;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        stamp = "st" + UUID.randomUUID().toString().substring(0, 8);
        now = System.currentTimeMillis();
    }

    // ------------------------------------------------------------------ rows

    private long user(String name) {
        return jdbc.queryForObject("INSERT INTO users (username, personnel_code, password_hash, full_name, active, created_at, updated_at) "
                + "VALUES (?, ?, 'x', ?, TRUE, 1, 1) RETURNING id", Long.class, stamp + "-" + name, stamp + "-" + name, "کاربر " + name + " " + stamp);
    }

    /** As a sign-in does: the user's live session is ended first (ux_api_sessions_one_active). */
    private long session(long userId, Long deviceId, long seenHoursAgo) {
        jdbc.update("UPDATE api_sessions SET revoked_at = 1, revoke_reason = 'SUPERSEDED' WHERE user_id = ? AND revoked_at IS NULL", userId);
        return jdbc.queryForObject("INSERT INTO api_sessions (jti, user_id, issued_at, expires_at, last_seen_at, device_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?) RETURNING id", Long.class, UUID.randomUUID().toString(), userId,
                now - 500 * HOUR, now + HOUR, now - seenHoursAgo * HOUR, deviceId);
    }

    private long device(String status, long seenHoursAgo) {
        return jdbc.queryForObject("INSERT INTO devices (public_key, key_fingerprint, label, status, requested_at, "
                        + "request_expires_at, last_seen_at, approved_at, approved_by, revoked_at, revoked_by, revoke_reason) "
                        + "SELECT 'k', ?, ?, s, 1, 2, ?, CASE WHEN s = 'APPROVED' THEN 1 END, CASE WHEN s = 'APPROVED' THEN u END, "
                        + "CASE WHEN s = 'REVOKED' THEN 1 END, CASE WHEN s = 'REVOKED' THEN u END, "
                        + "CASE WHEN s = 'REVOKED' THEN 'ADMIN' END FROM (SELECT CAST(? AS text) AS s, CAST(? AS bigint) AS u) v RETURNING id",
                Long.class, UUID.randomUUID().toString(), "تبلت " + stamp, now - seenHoursAgo * HOUR, status, admin());
    }

    private void round(long userId, String status) {
        jdbc.update("INSERT INTO log_sheets (template_name, status, assignee_user_id, created_at, updated_at) "
                + "VALUES (?, ?, ?, 1, 1)", "راند " + stamp, status, userId);
    }

    private void backlog(long sessionId, Integer count, String inventory) {
        jdbc.update("UPDATE api_sessions SET undelivered_count = ?, wipe_inventory = ?, backlog_reported_at = ? WHERE id = ?",
                count, inventory, now - 40 * HOUR, sessionId);
    }

    private long register(long deviceId, String lifecycle) {
        long admin = admin();
        long unit = jdbc.queryForObject("INSERT INTO operational_units (code, name, created_at, updated_at) VALUES (?, ?, 1, 1) RETURNING id",
                Long.class, "U-" + stamp, "U-" + stamp);
        long item = jdbc.queryForObject("INSERT INTO mobile_inventory_items (tag, device_class, lifecycle, operational_unit_id, created_at, "
                + "updated_at, created_by_user_id) VALUES (?, 'TABLET', ?, ?, 1, 1, ?) RETURNING id",
                Long.class, "T-" + stamp, lifecycle, unit, admin);
        jdbc.update("INSERT INTO mobile_inventory_enrolments (inventory_id, device_id, linked_at, linked_by_user_id) VALUES (?, ?, 1, ?)",
                item, deviceId, admin);
        return item;
    }

    private long admin() {
        return jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", Long.class);
    }

    private List<SilentTabletQuery.Row> rows(SilentTabletView view) {
        return silentTablets.list(view, stamp, now, PageRequest.of(0, 50)).getContent();
    }

    private String page(String url) throws Exception {
        return mockMvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    // ------------------------------------------------------------------ who is silent

    @Test
    @DisplayName("silent needs both: out of touch longer than the setting, and work waiting")
    void silentNeedsTimeAndWork() {
        long quiet = user("quiet");
        session(quiet, null, 25);
        long busy = user("busy");
        long busySession = session(busy, null, 25);
        round(busy, "ASSIGNED");
        round(busy, "IN_PROGRESS");
        round(busy, "SUBMITTED");
        long recent = user("recent");
        session(recent, null, 23);
        round(recent, "ASSIGNED");

        assertThat(rows(SilentTabletView.SILENT)).singleElement().satisfies(row -> {
            assertThat(row.identity()).isEqualTo(TabletIdentity.SESSION);
            assertThat(row.id()).isEqualTo(busySession);
            assertThat(row.openRounds()).as("a submitted round is not waiting").isEqualTo(2);
            assertThat(row.userName()).contains("busy");
        });
        assertThat(rows(SilentTabletView.ALL)).hasSize(3);

        appSettings.saveSilentTabletHours(22);
        assertThat(rows(SilentTabletView.SILENT)).hasSize(2);
        appSettings.saveSilentTabletHours(26);
        assertThat(rows(SilentTabletView.SILENT)).isEmpty();
    }

    @Test
    @DisplayName("what the tablet last said it held counts, in the new report and in the old one")
    void undeliveredWorkIsEnough() {
        backlog(session(user("new"), null, 30), 2, "2 / 0 / 1 / 0 / 4 / 0");
        backlog(session(user("old"), null, 31), 5, null);
        backlog(session(user("empty"), null, 32), 0, "0 / 0 / 0 / 0 / 0 / 0");

        assertThat(rows(SilentTabletView.SILENT)).extracting(SilentTabletQuery.Row::undelivered)
                .as("oldest contact first").containsExactly(5L, 7L);
    }

    @Test
    @DisplayName("a user is on the tablet they last signed in on; an earlier session is no tablet")
    void onlyTheNewestSessionIsATablet() {
        long person = user("moved");
        session(person, null, 300);
        long current = session(person, null, 1);
        round(person, "ASSIGNED");
        assertThat(rows(SilentTabletView.ALL)).extracting(SilentTabletQuery.Row::id).containsExactly(current);
        assertThat(rows(SilentTabletView.SILENT)).isEmpty();
    }

    @Test
    @DisplayName("an enrolled tablet is one row whoever used it, with the rounds of whoever is on it now")
    void anEnrolledTabletIsOneRow() {
        long device = device("APPROVED", 60);
        long first = user("first");
        session(first, device, 200);
        round(first, "ASSIGNED");
        long second = user("second");
        backlog(session(second, device, 50), 1, null);
        round(second, "ASSIGNED");
        long left = user("left");
        session(left, device, 90);
        session(left, null, 1);
        round(left, "ASSIGNED");

        assertThat(rows(SilentTabletView.SILENT)).singleElement().satisfies(row -> {
            assertThat(row.identity()).isEqualTo(TabletIdentity.DEVICE);
            assertThat(row.id()).isEqualTo(device);
            assertThat(row.openRounds()).as("the person who moved to another tablet is not on this one").isEqualTo(2);
            assertThat(row.undelivered()).isEqualTo(1);
            assertThat(row.userName()).contains("second");
            assertThat(row.lastContactAt()).as("the newer of the device's and the session's").isEqualTo(now - 50 * HOUR);
        });
    }

    @Test
    void aRevokedOrUnapprovedDeviceIsNotListed() {
        for (String state : List.of("REVOKED", "PENDING")) {
            long device = device(state, 90);
            long person = user(state);
            session(person, device, 90);
            round(person, "ASSIGNED");
        }
        assertThat(rows(SilentTabletView.ALL)).isEmpty();
    }

    // ------------------------------------------------------------------ not operational

    @Test
    @DisplayName("a tablet marked not operational stops warning until it is operational again")
    void settingATabletAside() {
        long device = device("APPROVED", 90);
        long person = user("p");
        session(person, device, 90);
        round(person, "ASSIGNED");
        long before = silentTablets.countSilent(now);

        silentTablets.setOperational(TabletIdentity.DEVICE, device, false, "  خراب  ", admin(), now);
        silentTablets.setOperational(TabletIdentity.DEVICE, device, false, "بار دوم", admin(), now);

        assertThat(silentTablets.countSilent(now)).isEqualTo(before - 1);
        assertThat(rows(SilentTabletView.SILENT)).isEmpty();
        assertThat(rows(SilentTabletView.SET_ASIDE)).singleElement().satisfies(row -> {
            assertThat(row.note()).as("a second press changes nothing").isEqualTo("خراب");
            assertThat(row.excludedBy()).isNotBlank();
            assertThat(row.usedSinceSetAside()).isFalse();
        });

        jdbc.update("UPDATE devices SET last_seen_at = ? WHERE id = ?", now + HOUR, device);
        assertThat(rows(SilentTabletView.SET_ASIDE)).singleElement()
                .matches(SilentTabletQuery.Row::usedSinceSetAside, "says it was used after being set aside");
        jdbc.update("UPDATE devices SET last_seen_at = ? WHERE id = ?", now - 90 * HOUR, device);

        silentTablets.setOperational(TabletIdentity.DEVICE, device, true, null, admin(), now);
        silentTablets.setOperational(TabletIdentity.DEVICE, device, true, null, admin(), now);
        assertThat(rows(SilentTabletView.SILENT)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tablet_watch_exclusions WHERE device_id = ? AND ended_at IS NOT NULL",
                Long.class, device)).as("the mark is ended, never deleted").isEqualTo(1);

        silentTablets.setOperational(TabletIdentity.DEVICE, device, false, null, admin(), now);
        assertThat(rows(SilentTabletView.SET_ASIDE)).as("it can be set aside again").hasSize(1);
    }

    @Test
    @DisplayName("without enrolment the mark belongs to that sign-in, and the next one is watched again")
    void aNewSignInIsANewTablet() {
        long person = user("p");
        long old = session(person, null, 90);
        round(person, "ASSIGNED");
        silentTablets.setOperational(TabletIdentity.SESSION, old, false, null, admin(), now);
        assertThat(rows(SilentTabletView.SILENT)).isEmpty();

        long next = session(person, null, 80);
        assertThat(rows(SilentTabletView.SILENT)).extracting(SilentTabletQuery.Row::id).containsExactly(next);
        assertThatThrownBy(() -> silentTablets.setOperational(TabletIdentity.SESSION, old, true, null, admin(), now))
                .as("a page opened before the new sign-in").hasMessage("This tablet is no longer in the list.");
    }

    @Test
    void aTabletTheRegisterSaysIsNotInServiceIsNotOperational() {
        long device = device("APPROVED", 90);
        long person = user("p");
        session(person, device, 90);
        round(person, "ASSIGNED");
        long item = register(device, "IN_SERVICE");
        assertThat(rows(SilentTabletView.SILENT)).singleElement().satisfies(r -> assertThat(r.tag()).isEqualTo("T-" + stamp));

        jdbc.update("UPDATE mobile_inventory_items SET lifecycle = 'REPAIR' WHERE id = ?", item);
        assertThat(rows(SilentTabletView.SILENT)).isEmpty();
        assertThat(rows(SilentTabletView.SET_ASIDE)).singleElement().matches(SilentTabletQuery.Row::setAsideByRegister);
    }

    @Test
    void aTabletThatIsNotInTheListCannotBeMarked() {
        long revoked = device("REVOKED", 1);
        long enrolledSession = session(user("p"), device("APPROVED", 1), 1);
        for (var wrong : List.of(new Object[]{TabletIdentity.DEVICE, revoked}, new Object[]{TabletIdentity.DEVICE, -1L},
                new Object[]{TabletIdentity.SESSION, enrolledSession}, new Object[]{TabletIdentity.SESSION, -1L})) {
            assertThatThrownBy(() -> silentTablets.setOperational((TabletIdentity) wrong[0], (long) wrong[1], false, null, admin(), now))
                    .hasMessage("This tablet is no longer in the list.");
        }
        long device = device("APPROVED", 1);
        assertThatThrownBy(() -> silentTablets.setOperational(TabletIdentity.DEVICE, device, false, "x".repeat(256), admin(), now))
                .hasMessage("The tablet note is too long.");
    }

    @Test
    void whoeverSetATabletAsideOrBroughtItBackCannotBeDeleted() {
        long device = device("APPROVED", 90);
        long one = user("one");
        long two = user("two");
        assertThat(users.isReferencedAnywhere(one)).isFalse();
        silentTablets.setOperational(TabletIdentity.DEVICE, device, false, null, one, now);
        entityManager.flush();
        assertThat(users.isReferencedAnywhere(one)).isTrue();
        silentTablets.setOperational(TabletIdentity.DEVICE, device, true, null, two, now);
        entityManager.flush();
        assertThat(users.isReferencedAnywhere(two)).isTrue();
    }

    // ------------------------------------------------------------------ page

    @Test
    @WithAppUser(authorities = {"GET:/silent-tablets", "POST:/silent-tablets/operational"})
    void thePageListsMarksAndExports() throws Exception {
        long device = device("APPROVED", 49);
        long person = user("p");
        backlog(session(person, device, 49), 3, "1 / 0 / 2 / 0 / 0 / 0");
        round(person, "ASSIGNED");

        String html = page("/silent-tablets?q=" + stamp);
        assertThat(html).contains("data-tablet=\"DEVICE-" + device + "\"", "2 روز و 1 ساعت پیش", "1 راند، 2 فرم",
                "setAside-DEVICE-" + device, "/silent-tablets/export?q=" + stamp);
        assertThat(page("/silent-tablets?q=" + stamp + "%25")).as("a percent sign is a character")
                .contains("هیچ تبلت عملیاتی بی‌خبر نیست");
        assertThat(page("/silent-tablets?view=nonsense&q=" + stamp)).contains("data-tablet=\"DEVICE-" + device);

        mockMvc.perform(post("/silent-tablets/operational").with(csrf()).param("identity", "DEVICE")
                .param("id", "" + device).param("operational", "false").param("note", "<b>خراب</b>"))
                .andExpect(status().is3xxRedirection());
        String aside = page("/silent-tablets?view=SET_ASIDE&q=" + stamp);
        assertThat(aside).contains("&lt;b&gt;خراب", "غیرعملیاتی").doesNotContain("<b>خراب", "setAside-DEVICE-" + device);

        byte[] xlsx = mockMvc.perform(get("/silent-tablets/export?view=SET_ASIDE&q=" + stamp)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            var sheet = book.getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("شناسه");
            assertThat(sheet.getRow(1).getCell(0).getNumericCellValue()).isEqualTo(device);
            assertThat(sheet.getLastRowNum()).isEqualTo(1);
        }
    }

    @Test
    @WithAppUser(authorities = "GET:/silent-tablets")
    void aReaderSeesNoButtonAndCannotMark() throws Exception {
        long device = device("APPROVED", 49);
        long person = user("p");
        session(person, device, 49);
        round(person, "ASSIGNED");
        assertThat(page("/silent-tablets?q=" + stamp)).contains("DEVICE-" + device).doesNotContain("setAside-DEVICE");
        mockMvc.perform(post("/silent-tablets/operational").with(csrf()).param("identity", "DEVICE")
                .param("id", "" + device).param("operational", "false")).andExpect(result ->
                assertThat(result.getResponse().getStatus()).isNotEqualTo(200));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tablet_watch_exclusions WHERE device_id = ?", Long.class, device)).isZero();
    }

    @Test
    @WithAppUser(authorities = {"GET:/", "GET:/api-sessions", "GET:/devices"})
    void withoutThePermissionNothingShows() throws Exception {
        assertThat(mockMvc.perform(get("/silent-tablets")).andReturn().getResponse().getStatus()).isNotEqualTo(200);
        assertThat(mockMvc.perform(get("/silent-tablets/export")).andReturn().getResponse().getStatus()).isNotEqualTo(200);
        assertThat(page("/")).doesNotContain("/silent-tablets");
    }

    @Test
    @WithAppUser(authorities = {"GET:/", "GET:/silent-tablets"})
    void theDashboardCountsWhatThePageLists() throws Exception {
        long person = user("p");
        session(person, null, 49);
        round(person, "ASSIGNED");
        assertThat(page("/")).containsPattern("(?s)data-work-tile=\"silent-tablets\".*?dashboard-metric-value\">"
                + silentTablets.countSilent(now) + "<");
    }

    @Test
    void onlyTheAdministratorRoleHoldsThePermissions() {
        assertThat(jdbc.queryForList("""
                SELECT DISTINCT r.code FROM roles r JOIN role_permissions rp ON rp.role_id = r.id
                  JOIN permissions p ON p.id = rp.permission_id
                 WHERE p.code IN ('GET:/silent-tablets', 'POST:/silent-tablets/operational')""", String.class))
                .containsExactly("ADMIN");
    }

    // ------------------------------------------------------------------ setting

    @Test
    @WithAppUser(authorities = {"GET:/settings", "POST:/settings"})
    void theHoursAreBoundedAndAStalePageKeepsThem() throws Exception {
        assertThat(appSettings.getSilentTabletHours()).isEqualTo(24);
        assertThat(page("/settings")).containsPattern("name=\"silentTabletHours\"[^>]*value=\"24\"[^>]*min=\"1\"[^>]*max=\"720\"");
        for (int wrong : new int[]{0, 721}) {
            assertThatThrownBy(() -> appSettings.saveSilentTabletHours(wrong)).isInstanceOf(IllegalArgumentException.class);
        }
        appSettings.saveSilentTabletHours(48);
        appSettings.saveSilentTabletHours(null);
        assertThat(appSettings.getSilentTabletHours()).isEqualTo(48);
    }
}
