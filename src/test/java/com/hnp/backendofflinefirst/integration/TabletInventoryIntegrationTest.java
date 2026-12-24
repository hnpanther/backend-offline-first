package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.DeviceStatus;
import com.hnp.backendofflinefirst.domain.TabletChannel;
import com.hnp.backendofflinefirst.domain.TabletInventoryEventType;
import com.hnp.backendofflinefirst.domain.TabletLifecycle;
import com.hnp.backendofflinefirst.dto.TabletInventoryForm;
import com.hnp.backendofflinefirst.entity.Device;
import com.hnp.backendofflinefirst.entity.MobileInventoryItem;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.UnitSupervisor;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.entity.UserAuthType;
import com.hnp.backendofflinefirst.repository.DeviceRepository;
import com.hnp.backendofflinefirst.repository.MobileInventoryItemRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UnitSupervisorRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.OperationalUnitService;
import com.hnp.backendofflinefirst.service.TabletInventoryService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The physical tablet register: what the list shows, what a save refuses, and the optional
 * link to an enrolled device. Enrolment approval and wipe stay on {@code /devices}.
 */
@WithAppUser(roles = "ADMIN", authorities = {
        "GET:/tablets", "POST:/tablets", "POST:/tablets/{id}", "POST:/tablets/{id}/link",
        "GET:/devices"
})
class TabletInventoryIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long ACTOR = 1L;

    @Autowired WebApplicationContext context;
    @Autowired TabletInventoryService tablets;
    @Autowired OperationalUnitService operationalUnitService;
    @Autowired AppSettingsService appSettings;
    @Autowired MobileInventoryItemRepository items;
    @Autowired DeviceRepository devices;
    @Autowired OperationalUnitRepository units;
    @Autowired UnitSupervisorRepository supervisors;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        appSettings.saveDeviceEnrollmentEnabled(false);
        ensureActor();
    }

    @AfterEach
    void cleanUp() {
        appSettings.saveDeviceEnrollmentEnabled(false);
        jdbc.update("""
                DELETE FROM mobile_inventory_events
                 WHERE inventory_id IN (SELECT id FROM mobile_inventory_items WHERE tag LIKE 'T-TEST-%')
                """);
        jdbc.update("""
                DELETE FROM mobile_inventory_enrolments
                 WHERE inventory_id IN (SELECT id FROM mobile_inventory_items WHERE tag LIKE 'T-TEST-%')
                """);
        jdbc.update("DELETE FROM mobile_inventory_items WHERE tag LIKE 'T-TEST-%'");
        jdbc.update("""
                DELETE FROM unit_supervisors
                 WHERE unit_id IN (SELECT id FROM operational_units WHERE code LIKE 'INV-TEST-%')
                """);
        jdbc.update("DELETE FROM operational_units WHERE code LIKE 'INV-TEST-%'");
        jdbc.update("DELETE FROM devices WHERE label LIKE 'inv-test-%'");
        jdbc.update("DELETE FROM users WHERE username LIKE 'inv-test-%'");
    }

    @Test
    void adminAlreadyAbleToOpenDevicesReceivesTheTabletPermissions() {
        Integer granted = jdbc.queryForObject("""
                SELECT COUNT(*) FROM role_permissions rp
                  JOIN roles r ON r.id = rp.role_id AND r.code = 'ADMIN'
                  JOIN permissions p ON p.id = rp.permission_id
                 WHERE p.code IN (
                     'GET:/tablets', 'POST:/tablets', 'POST:/tablets/{id}', 'POST:/tablets/{id}/link')
                """, Integer.class);
        assertThat(granted).isEqualTo(4);
    }

    @Test
    @WithAppUser(authorities = {})
    void aCallerWithoutThePermissionIsSentHome() throws Exception {
        mockMvc.perform(get("/tablets"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/my-inbox"));
    }

    @Test
    void theListAndDetailShowTheTabletThatWasRegistered() throws Exception {
        OperationalUnit unit = unit("انبار");
        User person = person("نگهبان انبار");
        String tag = tag();

        MvcResult created = mockMvc.perform(post("/tablets").with(csrf())
                        .param("tag", tag)
                        .param("displayName", "تبلت انبار")
                        .param("deviceClass", "TABLET")
                        .param("manufacturer", "سامسونگ")
                        .param("model", "Galaxy Tab A9")
                        .param("serialNumber", "SN-" + tag)
                        .param("hasSim", "true")
                        .param("simSerial", "۱۲۳۴۵۶۷۸۹۰ ۱۲۳۴۵۶۷۸")
                        .param("imei1", "۱۲۳۴۵۶۷۸۹۰۱۲۳۴۵")
                        .param("imei2", "١٢٣٤٥٦٧٨٩٠١٢٣٤٦")
                        .param("channel", "APK")
                        .param("installedVersion", "1.4.2")
                        .param("lifecycle", "IN_SERVICE")
                        .param("operationalUnitId", unit.getId().toString())
                        .param("custodianUserId", person.getId().toString()))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        String detailUrl = created.getResponse().getRedirectedUrl();
        assertThat(detailUrl).startsWith("/tablets/");
        assertThat(created.getFlashMap().get("successMessage")).isEqualTo("تبلت ثبت شد.");

        MobileInventoryItem stored = items.findById(idOf(detailUrl)).orElseThrow();
        assertThat(stored.getSimSerial()).isEqualTo("123456789012345678");
        assertThat(stored.getImei1()).isEqualTo("123456789012345");
        assertThat(stored.getImei2()).isEqualTo("123456789012346");
        assertThat(stored.getInstallationChannel()).isEqualTo(TabletChannel.APK);
        assertThat(stored.getInstalledVersion()).isEqualTo("1.4.2");
        assertThat(stored.getLifecycle()).isEqualTo(TabletLifecycle.IN_SERVICE);

        String list = page(get("/tablets").param("q", tag));
        assertThat(list).contains(tag, "سامسونگ", "Galaxy Tab A9", "SN-" + tag,
                "123456789012345678", "123456789012345", "123456789012346", "1.4.2",
                "انبار", "نگهبان انبار", "در خدمت", "APK", "ثبت دستگاه خاموش");

        String detail = page(get(detailUrl).flashAttrs(created.getFlashMap()));
        assertThat(detail).contains("تبلت ثبت شد.", "کد اموال بعد از ثبت تغییر نمی‌کند.", "ثبت شد");

        String unitOptions = mockMvc.perform(get("/tablets/options/units").param("q", "انبار"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(unitOptions).contains("انبار");
        assertThat(users.isReferencedAnywhere(person.getId())).isTrue();
    }

    @Test
    void aSaveRefusesWhatTheTabletCannotBe() throws Exception {
        OperationalUnit unit = unit("تعمیرگاه");
        String mixed = "T-TEST-Ab" + Long.toString(System.nanoTime() % 10000);
        MobileInventoryItem first = create(spec(mixed, "SPARE"));
        // The next item's second IMEI is reused as another item's first IMEI. That is the same handset.
        MobileInventoryItem withSim = create(simSpec(tag(), "123456789012345678",
                "111111111111111", "222222222222222"));

        MvcResult apk = mockMvc.perform(post("/tablets").with(csrf())
                        .param("tag", tag())
                        .param("deviceClass", "TABLET")
                        .param("lifecycle", "SPARE")
                        .param("channel", "APK"))
                .andExpect(redirectedUrl("/tablets"))
                .andReturn();
        assertThat(apk.getFlashMap().get("errorMessage"))
                .isEqualTo("وقتی نحوهٔ استفاده APK است، نسخهٔ فعلی الزامی است.");

        MvcResult noUnit = mockMvc.perform(post("/tablets").with(csrf())
                        .param("tag", tag())
                        .param("deviceClass", "PHONE")
                        .param("lifecycle", "IN_SERVICE"))
                .andExpect(redirectedUrl("/tablets"))
                .andReturn();
        assertThat(noUnit.getFlashMap().get("errorMessage"))
                .isEqualTo("تبلتی که در خدمت است باید به یک واحد عملیاتی تحویل شده باشد.");

        MvcResult duplicate = mockMvc.perform(post("/tablets").with(csrf())
                        .param("tag", first.getTag().toLowerCase())
                        .param("deviceClass", "TABLET")
                        .param("lifecycle", "SPARE"))
                .andExpect(redirectedUrl("/tablets"))
                .andReturn();
        assertThat(duplicate.getFlashMap().get("errorMessage").toString()).startsWith("کد اموال تکراری است:");

        assertThatThrownBy(() -> create(simSpec(tag(), "123456789012345679",
                "222222222222222", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("Duplicate IMEI:");

        TabletInventoryForm renamed = spec(first.getTag(), "SPARE");
        renamed.setTag(tag());
        renamed.setExpectedVersion(0L);
        assertThatThrownBy(() -> update(first.getId(), renamed))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A tablet's inventory tag cannot be changed.");
        assertThat(items.findById(first.getId()).orElseThrow().getTag()).isEqualTo(first.getTag());

        TabletInventoryForm stale = spec(first.getTag(), "REPAIR");
        stale.setExpectedVersion(4L);
        stale.setOperationalUnitId(unit.getId());
        assertThatThrownBy(() -> update(first.getId(), stale))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("This tablet was changed by someone else. Reload and try again.");
        assertThat(items.findById(first.getId()).orElseThrow().getLifecycle()).isEqualTo(TabletLifecycle.SPARE);

        assertThat(ErrorTranslator.toFa("IMEI must be 15 digits.")).isEqualTo("IMEI باید ۱۵ رقم باشد.");
        assertThat(ErrorTranslator.dataIntegrityViolation(
                new DataIntegrityViolationException("ux_mobile_inventory_items_imei1")))
                .isEqualTo("این IMEI قبلاً ثبت شده است.");
        assertThat(withSim.getImei2()).isEqualTo("222222222222222");
    }

    @Test
    void editingDropsAVersionOrASimTheChoiceNoLongerAsksFor() {
        MobileInventoryItem item = create(simSpec(tag(), "123456789012345678",
                "333333333333333", "444444444444444"));
        assertThat(item.getInstalledVersion()).isEqualTo("1.4.2");

        TabletInventoryForm asPwa = spec(item.getTag(), "SPARE");
        asPwa.setChannel("PWA");
        asPwa.setInstalledVersion("9.9.9");
        asPwa.setHasSim(false);
        asPwa.setSimSerial("123456789012345678");
        asPwa.setImei1("333333333333333");
        asPwa.setExpectedVersion(0L);
        update(item.getId(), asPwa);

        MobileInventoryItem stored = items.findById(item.getId()).orElseThrow();
        assertThat(stored.getInstallationChannel()).isEqualTo(TabletChannel.PWA);
        assertThat(stored.getInstalledVersion()).isNull();
        assertThat(stored.isHasSim()).isFalse();
        assertThat(stored.getSimSerial()).isNull();
        assertThat(stored.getImei1()).isNull();
        assertThat(stored.getImei2()).isNull();
        assertThat(stored.getRowVersion()).isEqualTo(1);
    }

    @Test
    void aTransferKeepsTheUnitNameFromThatMoment() {
        OperationalUnit from = unit("واحد مبدأ");
        OperationalUnit to = unit("واحد مقصد");
        TabletInventoryForm form = spec(tag(), "IN_SERVICE");
        form.setOperationalUnitId(from.getId());
        MobileInventoryItem item = create(form);

        TabletInventoryForm moved = spec(item.getTag(), "IN_SERVICE");
        moved.setOperationalUnitId(to.getId());
        moved.setExpectedVersion(0L);
        update(item.getId(), moved);

        from.setName("نام عوض‌شده");
        units.save(from);

        var transfer = tablets.timeline(item.getId()).stream()
                .filter(event -> event.getEventType() == TabletInventoryEventType.TRANSFERRED)
                .findFirst()
                .orElseThrow();
        assertThat(transfer.getUnitBeforeName()).isEqualTo("واحد مبدأ");
        assertThat(transfer.getUnitAfterName()).isEqualTo("واحد مقصد");
    }

    @Test
    void linkingFollowsTheEnrolmentSwitchAndNeverRevokesTheDevice() throws Exception {
        MobileInventoryItem item = create(spec(tag(), "SPARE"));
        String approvedLabel = "inv-test-" + UUID.randomUUID().toString().substring(0, 8);
        Device approved = device(DeviceStatus.APPROVED, approvedLabel);
        Device pending = device(DeviceStatus.PENDING, "inv-test-" + UUID.randomUUID().toString().substring(0, 8));

        assertThatThrownBy(() -> link(item.getId(), approved.getId(), 0L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Device enrolment is off");

        MvcResult refused = mockMvc.perform(post("/tablets/{id}/link", item.getId()).with(csrf())
                        .param("deviceId", approved.getId().toString())
                        .param("expectedVersion", "0"))
                .andExpect(redirectedUrl("/tablets/" + item.getId()))
                .andReturn();
        assertThat(refused.getFlashMap().get("errorMessage").toString()).contains("ثبت دستگاه خاموش است");
        assertThat(tablets.activeLink(item.getId())).isNull();

        appSettings.saveDeviceEnrollmentEnabled(true);
        String options = mockMvc.perform(get("/tablets/{id}/options/devices", item.getId())
                        .param("q", approvedLabel))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(options).contains(approved.getLabel()).doesNotContain(pending.getLabel());

        link(item.getId(), approved.getId(), 0L);
        MobileInventoryItem linked = items.findById(item.getId()).orElseThrow();
        assertThat(tablets.activeLink(item.getId()).getDeviceId()).isEqualTo(approved.getId());
        assertThat(devices.findById(approved.getId()).orElseThrow().getStatus()).isEqualTo(DeviceStatus.APPROVED);
        assertThat(linked.getRowVersion()).isEqualTo(1);

        link(item.getId(), approved.getId(), 999L);
        assertThat(items.findById(item.getId()).orElseThrow().getRowVersion()).isEqualTo(1);

        MobileInventoryItem other = create(spec(tag(), "SPARE"));
        assertThatThrownBy(() -> link(other.getId(), approved.getId(), 0L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("That enrolled device is already linked to another tablet.");
        assertThatThrownBy(() -> link(item.getId(), pending.getId(), 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only an approved device can be linked.");

        String devicesPage = page(get("/devices").param("size", "250"));
        assertThat(devicesPage).contains("اموال", item.getTag(), "/tablets/" + item.getId());

        appSettings.saveDeviceEnrollmentEnabled(false);
        String stillThere = page(get("/tablets/" + item.getId()));
        assertThat(stillThere).contains("ثبت دستگاه خاموش است", String.valueOf(approved.getId()));

        appSettings.saveDeviceEnrollmentEnabled(true);
        link(item.getId(), null, 1L);
        assertThat(tablets.activeLink(item.getId())).isNull();
        assertThat(tablets.timeline(item.getId()).stream().map(event -> event.getEventType()))
                .contains(TabletInventoryEventType.LINKED, TabletInventoryEventType.UNLINKED);
        assertThat(devices.findById(approved.getId()).orElseThrow().getStatus()).isEqualTo(DeviceStatus.APPROVED);

        link(other.getId(), approved.getId(), 0L);
        assertThat(tablets.activeLink(other.getId()).getDeviceId()).isEqualTo(approved.getId());
    }

    @Test
    @WithAppUser(authorities = {"GET:/tablets", "POST:/tablets", "POST:/tablets/{id}"})
    void aUnitScopedCustodianSeesOnlyTheTabletsOfUnitsTheyCanAccess() throws Exception {
        OperationalUnit own = unit("واحد خودی");
        OperationalUnit other = unit("واحد بیگانه");
        supervisors.save(link(ACTOR, own.getId()));

        TabletInventoryForm mine = spec(tag(), "IN_SERVICE");
        mine.setOperationalUnitId(own.getId());
        MobileInventoryItem ownItem = create(mine);
        long foreignId = insertItem(tag(), other.getId(), "IN_SERVICE");
        long spareId = insertItem(tag(), null, "SPARE");
        String foreignTag = items.findById(foreignId).orElseThrow().getTag();
        String spareTag = items.findById(spareId).orElseThrow().getTag();

        String list = page(get("/tablets"));
        assertThat(list).contains(ownItem.getTag()).doesNotContain(foreignTag, spareTag);

        mockMvc.perform(get("/tablets/{id}", foreignId))
                .andExpect(redirectedUrl("/tablets"));

        TabletInventoryForm outward = spec(ownItem.getTag(), "IN_SERVICE");
        outward.setOperationalUnitId(other.getId());
        outward.setExpectedVersion(0L);
        assertThatThrownBy(() -> update(ownItem.getId(), outward))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("You cannot assign this tablet to that unit.");
    }

    @Test
    void aUnitThatStillHasATabletCannotBeDeleted() {
        OperationalUnit unit = unit("واحد دارای تبلت");
        TabletInventoryForm form = spec(tag(), "REPAIR");
        form.setOperationalUnitId(unit.getId());
        create(form);

        assertThatThrownBy(() -> operationalUnitService.delete(unit.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("This unit has tablets and cannot be deleted.");
        assertThat(ErrorTranslator.toFa("This unit has tablets and cannot be deleted."))
                .isEqualTo("این واحد تبلت تحویل‌شده دارد و قابل حذف نیست.");
        assertThat(units.existsById(unit.getId())).isTrue();
    }

    @Test
    void theDatabaseRefusesASimWithoutAnImei() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO mobile_inventory_items
                    (tag, device_class, has_sim, sim_serial, lifecycle, row_version,
                     created_at, updated_at, created_by_user_id)
                VALUES ('T-TEST-CHECK', 'TABLET', TRUE, '123456789012345678', 'SPARE', 0, 1, 1, 1)
                """)).isInstanceOf(DataAccessException.class);
    }

    private TabletInventoryForm spec(String tag, String lifecycle) {
        TabletInventoryForm form = new TabletInventoryForm();
        form.setTag(tag);
        form.setDeviceClass("TABLET");
        form.setLifecycle(lifecycle);
        form.setManufacturer("سامسونگ");
        form.setModel("Galaxy Tab A9");
        return form;
    }

    private TabletInventoryForm simSpec(String tag, String sim, String imei1, String imei2) {
        TabletInventoryForm form = spec(tag, "SPARE");
        form.setHasSim(true);
        form.setSimSerial(sim);
        form.setImei1(imei1);
        form.setImei2(imei2);
        form.setChannel("APK");
        form.setInstalledVersion("1.4.2");
        return form;
    }

    private OperationalUnit unit(String name) {
        long now = now();
        OperationalUnit unit = new OperationalUnit();
        unit.setCode("INV-TEST-" + UUID.randomUUID().toString().substring(0, 8));
        unit.setName(name);
        unit.setCreatedAt(now);
        unit.setUpdatedAt(now);
        return units.save(unit);
    }

    private User person(String fullName) {
        long now = now();
        User user = new User();
        user.setUsername("inv-test-" + UUID.randomUUID().toString().substring(0, 8));
        user.setPersonnelCode("PC-" + UUID.randomUUID());
        user.setFullName(fullName);
        user.setPasswordHash("x");
        user.setActive(true);
        user.setAuthType(UserAuthType.LOCAL);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        return users.save(user);
    }

    private Device device(DeviceStatus status, String label) {
        long now = now();
        Device device = new Device();
        device.setPublicKey("test-key");
        device.setKeyFingerprint(UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", "").substring(0, 32));
        device.setLabel(label);
        device.setStatus(status);
        device.setRequestedAt(now);
        device.setRequestExpiresAt(now + 60_000);
        if (status == DeviceStatus.APPROVED) {
            device.setApprovedAt(now);
        }
        return devices.save(device);
    }

    private long insertItem(String tag, Long unitId, String lifecycle) {
        return jdbc.queryForObject("""
                INSERT INTO mobile_inventory_items
                    (tag, device_class, has_sim, lifecycle, operational_unit_id, row_version,
                     created_at, updated_at, created_by_user_id)
                VALUES (?, 'TABLET', FALSE, ?, ?, 0, 1, 1, 1)
                RETURNING id
                """, Long.class, tag, lifecycle, unitId);
    }

    private static UnitSupervisor link(long userId, long unitId) {
        UnitSupervisor link = new UnitSupervisor();
        link.setUserId(userId);
        link.setUnitId(unitId);
        return link;
    }

    private void ensureActor() {
        if (users.findById(ACTOR).isPresent()) {
            return;
        }
        long now = now();
        User user = new User();
        user.setId(ACTOR);
        user.setUsername("inv-actor");
        user.setPersonnelCode("PC-" + UUID.randomUUID());
        user.setFullName("Test User");
        user.setPasswordHash("x");
        user.setActive(true);
        user.setAuthType(UserAuthType.LOCAL);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        users.saveAndFlush(user);
    }

    /**
     * A panel request clears the thread's security context when it finishes. The test user
     * still lives in the test holder, and a later direct service call has to see that same user.
     */
    private void restoreUser() {
        SecurityContextHolder.setContext(TestSecurityContextHolder.getContext());
    }

    private MobileInventoryItem create(TabletInventoryForm form) {
        restoreUser();
        return tablets.create(form, ACTOR, now());
    }

    private void update(long id, TabletInventoryForm form) {
        restoreUser();
        tablets.update(id, form, ACTOR, now());
    }

    private void link(long id, Long deviceId, long expectedVersion) {
        restoreUser();
        tablets.link(id, deviceId, expectedVersion, ACTOR, now());
    }

    private String page(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        try {
            return mockMvc.perform(request).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        } finally {
            restoreUser();
        }
    }

    private static String tag() {
        return "T-TEST-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static long idOf(String url) {
        return Long.parseLong(url.substring(url.lastIndexOf('/') + 1));
    }

    private static long now() {
        return System.currentTimeMillis();
    }
}
