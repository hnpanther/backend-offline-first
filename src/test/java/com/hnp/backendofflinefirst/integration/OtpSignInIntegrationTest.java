package com.hnp.backendofflinefirst.integration;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.domain.ClientFeatures;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.entity.UserAuthType;
import com.hnp.backendofflinefirst.domain.SignInChannel;
import com.hnp.backendofflinefirst.domain.SignInScope;
import com.hnp.backendofflinefirst.otp.service.OtpSettingsService;
import com.hnp.backendofflinefirst.otp.service.OtpSignIn;
import com.hnp.backendofflinefirst.repository.RoleRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.ExcelImportService;
import com.hnp.backendofflinefirst.service.UserService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.TestPrincipals;
import com.hnp.backendofflinefirst.ui.ImportDisplay;
import com.sun.net.httpserver.HttpServer;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Signing in with a one-time code (V82), on the panel and the tablet, against a real HTTP receiver. */
class OtpSignInIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String PASSWORD = "otp-user-pass-1";
    private static final String CREDENTIAL = "receiver-credential-77";
    private static final HttpServer SERVER;
    private static final List<String> BODIES = new CopyOnWriteArrayList<>();
    private static final List<String> CREDENTIALS = new CopyOnWriteArrayList<>();
    private static volatile int answer = 200;

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        SERVER.createContext("/send", exchange -> {
            BODIES.add(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            CREDENTIALS.add(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.sendResponseHeaders(answer, -1);
            exchange.close();
        });
        SERVER.start();
    }

    @Autowired WebApplicationContext context;
    @Autowired OtpSettingsService settings;
    @Autowired OtpSignIn otpSignIn;
    @Autowired AppSettingsService appSettings;
    @Autowired UserService userService;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired ExcelImportService importer;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @LocalServerPort int port;

    private MockMvc mvc;
    private final List<Long> created = new ArrayList<>();
    private String suffix;

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        suffix = String.valueOf(System.nanoTime()).substring(4);
        answer = 200;
        BODIES.clear();
        CREDENTIALS.clear();
        switchCode(true);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("UPDATE otp_settings SET scope = 'NONE', url = null, header_name = null, header_value_enc = null, "
                + "message = null, updated_by_user_id = null");
        for (Long id : created) {
            jdbc.update("DELETE FROM api_sessions WHERE user_id = ?", id);
            jdbc.update("DELETE FROM user_roles WHERE user_id = ?", id);
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
    }

    private static RequestPostProcessor as(User user, String... authorities) {
        return user(TestPrincipals.of(user, Set.of(), List.of(authorities)));
    }

    private String url() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/send";
    }

    private void switchCode(boolean on) {
        askCodeAt(on ? SignInScope.BOTH : SignInScope.NONE);
    }

    private void askCodeAt(SignInScope scope) {
        settings.save(new OtpSettingsService.Form(scope, url(), "Authorization", CREDENTIAL,
                "{name}\r\nکد: {code} تا {minutes} دقیقه"), null, System.currentTimeMillis());
    }

    private User person(String role, boolean code) {
        String name = "otp-" + suffix + "-" + created.size();
        User user = userService.create(name, "کاربر آزمون", "PC-" + name, null, null,
                phone(), name + "@plant.ir", code, null, null, null, PASSWORD, UserAuthType.LOCAL, true,
                List.of(roles.findByCode(role).orElseThrow().getId()));
        created.add(user.getId());
        return user;
    }

    private String phone() {
        return "09" + String.format("%09d", Math.floorMod(System.nanoTime(), 1_000_000_000L));
    }

    private String lastCode() throws IOException {
        String text = json.readTree(BODIES.get(BODIES.size() - 1)).get("content").asText();
        return text.replaceAll("(?s).*کد: (\\d{6}).*", "$1");
    }

    private static String otherThan(String code) {
        return code.equals("000000") ? "000001" : "000000";
    }

    // ── the panel ──────────────────────────────────────────────────────────────

    private MockHttpSession typePassword(User user, String goesTo) throws Exception {
        MvcResult result = mvc.perform(post("/login").with(csrf())
                        .param("username", user.getUsername()).param("password", PASSWORD))
                .andExpect(redirectedUrl(goesTo)).andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private ResultActions typeCode(MockHttpSession browser, String code) throws Exception {
        return mvc.perform(post("/login/otp").session(browser).with(csrf()).param("otpCode", code));
    }

    @Test
    void thePanelOpensOnlyAfterTheCodeAndTheOldBrowserStaysUntilThen() throws Exception {
        User user = person("OPERATOR", false);
        MvcResult first = mvc.perform(post("/login").with(csrf())
                .param("username", user.getUsername()).param("password", PASSWORD)).andReturn();
        MockHttpSession oldBrowser = (MockHttpSession) first.getRequest().getSession(false);
        setCode(user, true);

        MockHttpSession browser = typePassword(user, "/login/otp");
        mvc.perform(get("/my-inbox").session(browser)).andExpect(status().is3xxRedirection());
        mvc.perform(get("/my-inbox").session(oldBrowser)).andExpect(status().isOk());
        mvc.perform(get("/login/otp").session(browser)).andExpect(status().isOk())
                .andExpect(content().string(containsString(user.getPhoneNumber().substring(0, 4) + "•••")))
                .andExpect(content().string(not(containsString(user.getPhoneNumber()))));

        typeCode(browser, otherThan(lastCode())).andExpect(redirectedUrl("/login/otp?error"));
        mvc.perform(get("/login/otp").session(browser)).andExpect(content().string(containsString("کد واردشده درست نیست")));
        mvc.perform(get("/my-inbox").session(browser)).andExpect(status().is3xxRedirection());

        typeCode(browser, lastCode()).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/my-inbox"));
        mvc.perform(get("/my-inbox").session(browser)).andExpect(status().isOk());
        mvc.perform(get("/my-inbox").session(oldBrowser)).andExpect(redirectedUrl("/login?expired"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id = ? AND otp_enabled", Long.class, user.getId())).isOne();
    }

    /** Over the running server: MockMvc keeps a session's id through any sign-in, so it cannot see this. */
    @Test
    void theSessionIdChangesWhenTheCodeIsAccepted() throws Exception {
        User user = person("OPERATOR", true);
        var cookies = new java.net.CookieManager();
        try (var http = java.net.http.HttpClient.newBuilder().cookieHandler(cookies)
                .followRedirects(java.net.http.HttpClient.Redirect.NORMAL).build()) {
            String login = browse(http, "/login", null);
            String codePage = browse(http, "/login", "username=" + user.getUsername() + "&password=" + PASSWORD + "&_csrf=" + csrfOf(login));
            assertThat(codePage).contains("کد ۶ رقمی").contains("•••");
            String before = cookies.getCookieStore().getCookies().toString();
            String home = browse(http, "/login/otp", "otpCode=" + lastCode() + "&_csrf=" + csrfOf(codePage));
            assertThat(home).contains("pageContent");
            assertThat(cookies.getCookieStore().getCookies().toString()).contains("JSESSIONID").isNotEqualTo(before);
        }
    }

    private String browse(java.net.http.HttpClient http, String path, String form) throws Exception {
        var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + path));
        if (form != null) {
            request.header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(form));
        }
        return http.send(request.build(), java.net.http.HttpResponse.BodyHandlers.ofString()).body();
    }

    private static String csrfOf(String page) {
        return java.net.URLEncoder.encode(page.replaceAll("(?s).*name=\"_csrf\"[^>]*value=\"([^\"]+)\".*", "$1"),
                java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void theMessageIsTheAgreedContract() throws Exception {
        User user = person("OPERATOR", true);
        typePassword(user, "/login/otp");

        JsonNode body = json.readTree(BODIES.get(0));
        List<String> keys = new ArrayList<>();
        body.fieldNames().forEachRemaining(keys::add);
        assertThat(keys).containsExactly("phone", "content", "email", "personnelCode", "type");
        assertThat(body.get("phone").asText()).isEqualTo(user.getPhoneNumber());
        assertThat(body.get("email").asText()).isEqualTo(user.getEmail());
        assertThat(body.get("personnelCode").asText()).isEqualTo(user.getPersonnelCode());
        assertThat(body.get("type").asText()).isEqualTo("otp");
        assertThat(body.get("content").asText()).matches("کاربر آزمون\nکد: \\d{6} تا 2 دقیقه");
        assertThat(CREDENTIALS).containsExactly(CREDENTIAL);

        jdbc.update("UPDATE users SET email = null WHERE id = ?", user.getId());
        typePassword(user, "/login/otp");
        assertThat(json.readTree(BODIES.get(1)).get("email").isNull()).as("present and null").isTrue();
    }

    @Test
    void aReceiverThatFailsKeepsThePersonOutAndSaysSo() throws Exception {
        User user = person("OPERATOR", true);
        answer = 500;
        MockHttpSession browser = typePassword(user, "/login?error");
        mvc.perform(get("/login").param("error", "").session(browser))
                .andExpect(content().string(containsString("ارسال کد ممکن نشد")));
        mvc.perform(get("/my-inbox").session(browser)).andExpect(status().is3xxRedirection());
        mvc.perform(get("/login/otp").session(browser)).andExpect(redirectedUrl("/login"));
    }

    @Test
    void switchedOffThePasswordIsEnoughAndTheTickStays() throws Exception {
        User user = person("OPERATOR", true);
        switchCode(false);
        typePassword(user, "/my-inbox");
        assertThat(BODIES).isEmpty();
        assertThat(users.findById(user.getId()).orElseThrow().isOtpEnabled()).isTrue();

        // An edit while it is off keeps the tick; a new one is refused.
        setCode(user, true);
        User other = person("OPERATOR", false);
        assertThatThrownBy(() -> setCode(other, true)).hasMessageContaining("switched off");
        switchCode(true);
        typePassword(user, "/login/otp");
    }

    @Test
    void anAccountClosedWhileItsCodeWasOnTheWayDoesNotSignIn() throws Exception {
        User user = person("OPERATOR", true);
        MockHttpSession browser = typePassword(user, "/login/otp");
        jdbc.update("UPDATE users SET active = false WHERE id = ?", user.getId());
        typeCode(browser, lastCode()).andExpect(redirectedUrl("/login?error"));
        mvc.perform(get("/my-inbox").session(browser)).andExpect(status().is3xxRedirection());
    }

    @Test
    void theCodePageAndItsPostsLeadNowhereWithoutAPassword() throws Exception {
        mvc.perform(get("/login/otp")).andExpect(redirectedUrl("/login"));
        mvc.perform(post("/login/otp").with(csrf()).param("otpCode", "123456")).andExpect(redirectedUrl("/login?error"));
        mvc.perform(post("/login/otp/resend").with(csrf())).andExpect(redirectedUrl("/login"));
    }

    // ── the tablet ─────────────────────────────────────────────────────────────

    private ResultActions tabletPassword(User user, String features) throws Exception {
        var request = post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", user.getUsername(), "password", PASSWORD)));
        return mvc.perform(features == null ? request : request.header(ClientFeatures.HEADER, features));
    }

    private ResultActions tabletCode(String challengeId, String code) throws Exception {
        return mvc.perform(post("/api/auth/otp").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("challengeId", challengeId, "otpCode", code, "deviceLabel", "T-1"))));
    }

    @Test
    void theTabletGetsItsSessionFromTheCode() throws Exception {
        User user = person("OPERATOR", true);
        JsonNode waiting = json.readTree(tabletPassword(user, "layout-v1,otp-v1").andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value("OTP_REQUIRED")).andExpect(jsonPath("$.accessToken").doesNotExist())
                .andReturn().getResponse().getContentAsString());
        String id = waiting.get("challengeId").asText();
        assertThat(waiting.get("sentTo").asText()).contains("•••");
        assertThat(waiting.get("validSeconds").asInt()).isBetween(100, 120);
        assertThat(sessionsOf(user)).isZero();

        tabletCode(id, otherThan(lastCode())).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("OTP_WRONG_CODE"));
        mvc.perform(post("/api/auth/otp/resend").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("challengeId", id))))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("OTP_TOO_SOON"));

        String token = json.readTree(tabletCode(id, lastCode()).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("accessToken").asText();
        mvc.perform(get("/api/bootstrap").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT device_label FROM api_sessions WHERE user_id = ?", String.class, user.getId())).isEqualTo("T-1");
        tabletCode(id, lastCode()).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("OTP_ENDED"));
    }

    /** Issue R-61: a sign-in left at the code step on a device revoked since sends no more messages. */
    @Test
    void aDeviceRevokedAfterThePasswordGetsNoOtherCode() throws Exception {
        User user = person("OPERATOR", true);
        Long deviceId = jdbc.queryForObject("INSERT INTO devices (public_key, key_fingerprint, status, requested_at, "
                + "request_expires_at, approved_at) VALUES ('k', ?, 'APPROVED', 1, 2, 1) RETURNING id", Long.class, suffix);
        try {
            String id = otpSignIn.start(user, SignInChannel.TABLET, deviceId).id();
            resend(id).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("OTP_TOO_SOON"));

            jdbc.update("UPDATE devices SET status = 'REVOKED', revoked_at = 2, revoke_reason = 'ADMIN' WHERE id = ?", deviceId);
            resend(id).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("OTP_ENDED"));
            assertThat(BODIES).hasSize(1);
        } finally {
            jdbc.update("DELETE FROM devices WHERE id = ?", deviceId);
        }
    }

    /** Enrolment switched on after the password step: this sign-in named no device. */
    @Test
    void aSignInWithoutADeviceGetsNoOtherCodeOnceDevicesAreRequired() throws Exception {
        User user = person("OPERATOR", true);
        String id = otpSignIn.start(user, SignInChannel.TABLET, null).id();
        appSettings.saveDeviceEnrollmentEnabled(true);
        try {
            resend(id).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("OTP_ENDED"));
        } finally {
            appSettings.saveDeviceEnrollmentEnabled(false);
        }
        resend(id).andExpect(jsonPath("$.code").value("OTP_TOO_SOON"));
    }

    private ResultActions resend(String challengeId) throws Exception {
        return mvc.perform(post("/api/auth/otp/resend").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("challengeId", challengeId))));
    }

    @Test
    void anOlderAppIsToldToUpdateAndNoMessageIsSent() throws Exception {
        User user = person("OPERATOR", true);
        tabletPassword(user, "layout-v1").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("به‌روزرسانی")));
        tabletPassword(user, null).andExpect(status().isConflict());
        assertThat(BODIES).isEmpty();
        assertThat(sessionsOf(user)).isZero();
    }

    @Test
    void aFailedMessageIsNotReadAsAServerThatIsDown() throws Exception {
        User user = person("OPERATOR", true);
        answer = 503;
        tabletPassword(user, "otp-v1").andExpect(status().isFailedDependency()).andExpect(jsonPath("$.code").value("OTP_NOT_SENT"));
    }

    @Test
    void aPersonWithoutTheCodeSignsInAsBefore() throws Exception {
        tabletPassword(person("OPERATOR", false), null).andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").isNotEmpty());
        assertThat(BODIES).isEmpty();
    }

    private long sessionsOf(User user) {
        return jdbc.queryForObject("SELECT count(*) FROM api_sessions WHERE user_id = ?", Long.class, user.getId());
    }

    // ── the settings ───────────────────────────────────────────────────────────

    @Test
    void theCodeIsSwitchedOnOnlyWithEverythingItNeedsAndCannotLoseItWhileOn() {
        long now = System.currentTimeMillis();
        String text = "{code}";
        for (OtpSettingsService.Form incomplete : List.of(
                new OtpSettingsService.Form(SignInScope.BOTH, "", "X-API-Key", "v", text),
                new OtpSettingsService.Form(SignInScope.BOTH, url(), "", "v", text),
                new OtpSettingsService.Form(SignInScope.BOTH, url(), "X-API-Key", "v", " "),
                new OtpSettingsService.Form(SignInScope.BOTH, url(), "X-API-Key", "v", "بدون کد"),
                new OtpSettingsService.Form(SignInScope.BOTH, "ftp://x/", "X-API-Key", "v", text),
                new OtpSettingsService.Form(SignInScope.BOTH, "http://169.254.169.254/", "X-API-Key", "v", text),
                new OtpSettingsService.Form(SignInScope.BOTH, url(), "Content-Type", "v", text),
                new OtpSettingsService.Form(SignInScope.BOTH, url(), "X-API-Key", "v\r\nX-Evil: 1", text))) {
            assertThatThrownBy(() -> settings.save(incomplete, null, now)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(settings.current().getUrl()).isEqualTo(url());

        // A blank value keeps the stored credential; dropping the header while off drops the value.
        settings.save(new OtpSettingsService.Form(SignInScope.BOTH, url(), "X-API-Key", "", text), null, now);
        assertThat(settings.current().getHeaderValueEnc()).startsWith("v1:");
        settings.save(new OtpSettingsService.Form(SignInScope.NONE, "", "", "", ""), null, now);
        assertThat(settings.current().getHeaderValueEnc()).isNull();
        assertThatThrownBy(() -> settings.save(new OtpSettingsService.Form(SignInScope.BOTH, url(), "X-API-Key", "", text), null, now))
                .hasMessageContaining("both header fields");
    }

    @Test
    void thePageNeverShowsTheCredentialAndTheTrialMessageOpensNothing() throws Exception {
        User admin = person("ADMIN", false);
        var asAdmin = as(admin,
                "GET:/otp-settings", "POST:/otp-settings", "POST:/otp-settings/test");
        mvc.perform(get("/otp-settings").with(asAdmin)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString(CREDENTIAL))))
                .andExpect(content().string(containsString("ذخیره شده")));

        mvc.perform(post("/otp-settings/test").with(asAdmin).with(csrf())).andExpect(redirectedUrl("/otp-settings"));
        assertThat(BODIES).singleElement().asString().contains("123456").contains(admin.getPersonnelCode());

        mvc.perform(post("/otp-settings").with(asAdmin).with(csrf()).param("scope", "BOTH").param("url", url())
                .param("headerName", "X-API-Key").param("headerSecret", "typed-now-99").param("message", "بدون نشانه"))
                .andExpect(redirectedUrl("/otp-settings"))
                .andExpect(result -> assertThat(result.getFlashMap().get("errorMessage").toString()).contains("{code}"))
                .andExpect(result -> assertThat(result.getFlashMap().toString()).doesNotContain("typed-now-99"));
        mvc.perform(get("/otp-settings").with(as(admin, "GET:/users")))
                .andExpect(status().is3xxRedirection());
    }

    // ── users ──────────────────────────────────────────────────────────────────

    private void setCode(User user, boolean code) {
        edit(user, user.getPhoneNumber(), user.getEmail(), code, "OPERATOR");
    }

    private void edit(User user, String phone, String email, boolean code, String role) {
        userService.update(user.getId(), user.getUsername(), user.getFullName(), user.getPersonnelCode(), null, null,
                phone, email, code, null, null, null, UserAuthType.LOCAL, true, List.of(roles.findByCode(role).orElseThrow().getId()));
    }

    @Test
    void theCodeNeedsSomewhereToGo() {
        User user = person("OPERATOR", true);
        edit(user, null, user.getEmail(), true, "OPERATOR");
        edit(user, user.getPhoneNumber(), "", true, "OPERATOR");
        assertThatThrownBy(() -> edit(user, "", " ", true, "OPERATOR")).hasMessageContaining("phone number or an e-mail");
        edit(user, null, null, false, "OPERATOR");
    }

    @Test
    void anAddressIsUniqueWhateverItsCaseAndMustLookLikeOne() {
        User one = person("OPERATOR", false);
        User two = person("OPERATOR", false);
        assertThatThrownBy(() -> edit(two, null, one.getEmail().toUpperCase(), false, "OPERATOR")).hasMessageContaining("Duplicate e-mail");
        for (String bad : List.of("ali", "ali@", "ali@plant", "a b@plant.ir", "علی@plant.ir")) {
            assertThatThrownBy(() -> edit(two, null, bad, false, "OPERATOR")).as(bad).hasMessageContaining("Invalid e-mail");
        }
    }

    @Test
    void oneActiveAdministratorAlwaysSignsInWithoutACode() {
        List<Long> others = jdbc.queryForList("SELECT u.id FROM users u JOIN user_roles ur ON ur.user_id = u.id "
                + "JOIN roles r ON r.id = ur.role_id WHERE r.code = 'ADMIN' AND u.active", Long.class);
        User plain = person("ADMIN", false);
        User coded = person("ADMIN", true);
        others.forEach(id -> jdbc.update("UPDATE users SET active = false WHERE id = ?", id));
        try {
            String refusal = "without a one-time code";
            assertThatThrownBy(() -> edit(plain, plain.getPhoneNumber(), plain.getEmail(), true, "ADMIN")).hasMessageContaining(refusal);
            assertThatThrownBy(() -> edit(plain, plain.getPhoneNumber(), plain.getEmail(), false, "OPERATOR")).hasMessageContaining(refusal);
            assertThatThrownBy(() -> userService.delete(plain.getId())).hasMessageContaining(refusal);
            assertThat(users.findById(plain.getId()).orElseThrow().isOtpEnabled()).isFalse();
            edit(coded, coded.getPhoneNumber(), coded.getEmail(), false, "ADMIN");
        } finally {
            others.forEach(id -> jdbc.update("UPDATE users SET active = true WHERE id = ?", id));
        }
    }

    @Test
    void theUserFileCarriesBothNewColumnsAndAnOlderFileStillLoads() throws Exception {
        String a = "imp-a-" + suffix;
        String b = "imp-b-" + suffix;
        String c = "imp-c-" + suffix;
        var result = importer.importUsers(workbook(
                row(a, phone(), a + "@plant.ir", "true"), row(b, phone(), null, null), row(c, null, null, "true")));
        for (String name : List.of(a, b)) {
            created.add(users.findByUsername(name).orElseThrow().getId());
        }
        assertThat(users.findByUsername(a).orElseThrow()).satisfies(u -> {
            assertThat(u.getEmail()).isEqualTo(a + "@plant.ir");
            assertThat(u.isOtpEnabled()).isTrue();
        });
        assertThat(users.findByUsername(b).orElseThrow().isOtpEnabled()).isFalse();
        assertThat(users.findByUsername(c)).isEmpty();
        assertThat(result.getErrors()).hasSize(1);
    }

    @Test
    void aTickInTheFileIsRefusedWhileTheCodeIsSwitchedOff() throws Exception {
        String ticked = "imp-off-" + suffix;
        String plain = "imp-plain-" + suffix;
        switchCode(false);
        var result = importer.importUsers(workbook(
                row(ticked, phone(), ticked + "@plant.ir", "true"), row(plain, phone(), null, "false")));
        created.add(users.findByUsername(plain).orElseThrow().getId());

        assertThat(users.findByUsername(ticked)).as("not loaded without the code either").isEmpty();
        assertThat(ImportDisplay.errors(result)).singleElement().asString()
                .startsWith("ردیف 2:").contains("در تنظیمات غیرفعال است");
    }

    @Test
    void everyWordOfTheCodeColumnIsReadOrRefusedNeverGuessed() throws Exception {
        List<String> on = List.of("TRUE", "1", "yes", "فعال", "بله");
        List<String> off = List.of("false", "0", "No", "غیرفعال", "خیر", " ");
        List<String> unknown = List.of("ture", "on", "دارد");
        List<String[]> rows = new ArrayList<>();
        for (List<String> words : List.of(on, off, unknown)) {
            words.forEach(word -> rows.add(row("imp-w" + rows.size() + "-" + suffix, phone(), null, word)));
        }
        var result = importer.importUsers(workbook(rows.toArray(String[][]::new)));

        for (int i = 0; i < on.size() + off.size(); i++) {
            User loaded = users.findByUsername(rows.get(i)[0]).orElseThrow();
            created.add(loaded.getId());
            assertThat(loaded.isOtpEnabled()).as(rows.get(i)[14]).isEqualTo(i < on.size());
        }
        assertThat(ImportDisplay.errors(result)).hasSize(unknown.size())
                .allSatisfy(error -> assertThat(error).contains("ستون otpEnabled باید true یا false باشد"));
    }

    @Test
    void theUsersPageSaysWhatTheCodeColumnNeeds() throws Exception {
        var admin = as(person("ADMIN", false), "GET:/users", "POST:/users", "POST:/users/import");
        String offNow = "این قابلیت الان در تنظیمات غیرفعال است.";
        mvc.perform(get("/users").with(admin)).andExpect(content().string(not(containsString(offNow))));
        switchCode(false);
        mvc.perform(get("/users").with(admin)).andExpect(content().string(containsString(offNow)));
    }

    private static String[] row(String name, String phone, String email, String code) {
        return new String[]{name, "PC-" + name, name, null, phone, null, null, "import-pass-1", "LOCAL", "true", "OPERATOR", null, null, email, code};
    }

    private static MockMultipartFile workbook(String[]... rows) throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet();
            sheet.createRow(0).createCell(0).setCellValue("username");
            for (int i = 0; i < rows.length; i++) {
                var line = sheet.createRow(i + 1);
                for (int k = 0; k < rows[i].length; k++) {
                    if (rows[i][k] != null) line.createCell(k).setCellValue(rows[i][k]);
                }
            }
            book.write(out);
            return new MockMultipartFile("file", "users.xlsx", null, out.toByteArray());
        }
    }

    // ── what is written down ───────────────────────────────────────────────────

    @Test
    void neitherACodeNorAPasswordNorTheCredentialIsWrittenAnywhere() throws Exception {
        List<Logger> watched = new ArrayList<>();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        Map<Logger, Level> levels = new java.util.LinkedHashMap<>();
        for (String name : List.of("com.hnp.backendofflinefirst", "com.hnp.backendofflinefirst.service",
                "com.hnp.backendofflinefirst.repository", "com.hnp.backendofflinefirst.web",
                "com.hnp.backendofflinefirst.business", "com.hnp.backendofflinefirst.audittrail")) {
            Logger logger = (Logger) LoggerFactory.getLogger(name);
            levels.put(logger, logger.getLevel());
            logger.setLevel(Level.TRACE);
            watched.add(logger);
        }
        for (String name : List.of("com.hnp.backendofflinefirst", "com.hnp.backendofflinefirst.business",
                "com.hnp.backendofflinefirst.audittrail")) {
            ((Logger) LoggerFactory.getLogger(name)).addAppender(appender);
        }
        try {
            User admin = person("ADMIN", false);
            User user = person("OPERATOR", true);
            var asAdmin = as(admin, "POST:/otp-settings",
                    "POST:/users/{id}/change-password", "POST:/users");
            mvc.perform(post("/otp-settings").with(asAdmin).with(csrf()).param("scope", "BOTH").param("url", url())
                    .param("headerName", "X-API-Key").param("headerSecret", "typed-now-99").param("message", "کد: {code}"));
            mvc.perform(post("/users/" + user.getId() + "/change-password").with(asAdmin).with(csrf())
                    .param("newPassword", PASSWORD).param("confirmPassword", PASSWORD));
            MockHttpSession browser = typePassword(user, "/login/otp");
            String panelCode = lastCode();
            typeCode(browser, panelCode);
            String id = json.readTree(tabletPassword(user, "otp-v1").andReturn().getResponse().getContentAsString()).get("challengeId").asText();
            String tabletCode = lastCode();
            tabletCode(id, tabletCode).andExpect(status().isOk());

            StringBuilder log = new StringBuilder();
            List.copyOf(appender.list).forEach(event -> log.append(event.getFormattedMessage()).append('\n'));
            assertThat(log).contains("UserWebController.changePassword", "AuthApiController.signInWithCode", "OtpSettingsWebController.save");
            for (String secret : List.of(PASSWORD, "typed-now-99", panelCode, tabletCode)) {
                assertThat(log.toString()).doesNotContainPattern("(?<!\\d)" + secret + "(?!\\d)");
            }
            Long trail = jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE entity_type = 'otp_settings' "
                    + "AND (audit_log::text LIKE '%v1:%' OR audit_log::text LIKE '%typed-now-99%')", Long.class);
            assertThat(trail).as("credential in the audit trail").isZero();
        } finally {
            watched.forEach(logger -> logger.setLevel(levels.get(logger)));
            for (String name : List.of("com.hnp.backendofflinefirst", "com.hnp.backendofflinefirst.business",
                    "com.hnp.backendofflinefirst.audittrail")) {
                ((Logger) LoggerFactory.getLogger(name)).detachAppender(appender);
            }
            jdbc.update("DELETE FROM audit_log WHERE entity_type = 'otp_settings'");
        }
    }
}
