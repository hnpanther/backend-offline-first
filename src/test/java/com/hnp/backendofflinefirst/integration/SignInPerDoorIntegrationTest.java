package com.hnp.backendofflinefirst.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.captcha.domain.Captcha;
import com.hnp.backendofflinefirst.domain.ClientFeatures;
import com.hnp.backendofflinefirst.domain.SignInScope;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.entity.UserAuthType;
import com.hnp.backendofflinefirst.otp.repository.OtpSettingsRepository;
import com.hnp.backendofflinefirst.otp.service.OtpSender;
import com.hnp.backendofflinefirst.otp.service.OtpSettingsService;
import com.hnp.backendofflinefirst.repository.RoleRepository;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.UserService;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookTargetPolicy;
import com.hnp.backendofflinefirst.service.outbound.OutboundSecretCipher;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.TestPrincipals;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** V86: the captcha and the one-time code, each asked on the panel, on tablets, on both or nowhere. */
class SignInPerDoorIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String PASSWORD = "door-user-pass-1";
    private static final String NEW_APP = "layout-v1,otp-v1,captcha-v1";

    @Autowired WebApplicationContext context;
    @Autowired OtpSettingsService otpSettings;
    @Autowired OtpSettingsRepository otpRepository;
    @Autowired AlarmWebhookTargetPolicy targetPolicy;
    @Autowired OutboundSecretCipher cipher;
    @Autowired AppSettingsService appSettings;
    @Autowired UserService userService;
    @Autowired RoleRepository roles;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    /** Takes every message; what is under test is whether one is asked for. */
    @MockitoBean OtpSender sender;

    private MockMvc mvc;
    private User ticked;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        ask(SignInScope.NONE, SignInScope.BOTH);
        String name = "door-" + System.nanoTime();
        ticked = userService.create(name, "کاربر آزمون", "PC-" + name, null, null, null, name + "@plant.ir", true,
                null, null, null, PASSWORD, UserAuthType.LOCAL, true, List.of(roles.findByCode("OPERATOR").orElseThrow().getId()));
    }

    @AfterEach
    void cleanUp() {
        appSettings.saveLoginCaptchaScope(SignInScope.NONE);
        jdbc.update("UPDATE otp_settings SET scope = 'NONE', url = null, header_name = null, header_value_enc = null, message = null");
        jdbc.update("DELETE FROM api_sessions WHERE user_id = ?", ticked.getId());
        jdbc.update("DELETE FROM user_roles WHERE user_id = ?", ticked.getId());
        jdbc.update("DELETE FROM users WHERE id = ?", ticked.getId());
    }

    private void ask(SignInScope captcha, SignInScope code) {
        appSettings.saveLoginCaptchaScope(captcha);
        otpSettings.save(new OtpSettingsService.Form(code, "http://127.0.0.1:9/send", "X-API-Key", "v", "{code}"),
                null, System.currentTimeMillis());
    }

    @SuppressWarnings("unchecked")
    private String answerOf(String id) {
        Map<String, Captcha> waiting = (Map<String, Captcha>) ReflectionTestUtils.getField(context.getBean("captchaStore"), "waiting");
        return waiting.get(id).answer();
    }

    private static String wrong(String answer) {
        return answer.equals("00000") ? "00001" : "00000";
    }

    // ── the panel ──────────────────────────────────────────────────────────────

    private MockHttpSession openPicture() throws Exception {
        MockHttpSession browser = new MockHttpSession();
        byte[] png = mvc.perform(get("/login/captcha").session(browser)).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(png).startsWith(0x89, 'P', 'N', 'G');
        return browser;
    }

    private String answerFor(MockHttpSession browser) {
        return answerOf((String) browser.getAttribute("loginCaptchaId"));
    }

    private ResultActions panel(MockHttpSession browser, String password, String answer) throws Exception {
        var request = post("/login").session(browser).with(csrf()).param("username", ticked.getUsername()).param("password", password);
        return mvc.perform(answer == null ? request : request.param("captchaAnswer", answer));
    }

    // ── the tablet ─────────────────────────────────────────────────────────────

    private JsonNode tabletPicture() throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/captcha")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private ResultActions tablet(String features, String password, String captchaId, String answer) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("username", ticked.getUsername(), "password", password));
        body.put("captchaId", captchaId);
        body.put("captchaAnswer", answer);
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .header(ClientFeatures.HEADER, features).content(json.writeValueAsString(body)));
    }

    static Stream<Arguments> everyChoice() {
        return Arrays.stream(SignInScope.values()).flatMap(captcha ->
                Arrays.stream(SignInScope.values()).map(code -> Arguments.of(captcha, code)));
    }

    private static boolean onPanel(SignInScope scope) {
        return scope == SignInScope.PANEL || scope == SignInScope.BOTH;
    }

    private static boolean onTablet(SignInScope scope) {
        return scope == SignInScope.TABLET || scope == SignInScope.BOTH;
    }

    @ParameterizedTest
    @MethodSource("everyChoice")
    void eachDoorAsksExactlyWhatWasChosenForIt(SignInScope captcha, SignInScope code) throws Exception {
        ask(captcha, code);

        MockHttpSession browser = new MockHttpSession();
        String loginPage = mvc.perform(get("/login")).andReturn().getResponse().getContentAsString();
        String answer = null;
        if (onPanel(captcha)) {
            assertThat(loginPage).contains("data-login-captcha", "/js/login-captcha.js");
            browser = openPicture();
            answer = answerFor(browser);
        } else {
            assertThat(loginPage).doesNotContain("captcha");
            mvc.perform(get("/login/captcha")).andExpect(status().isNotFound());
        }
        panel(browser, PASSWORD, answer).andExpect(redirectedUrl(onPanel(code) ? "/login/otp" : "/my-inbox"));

        JsonNode picture = tabletPicture();
        assertThat(picture.get("required").asBoolean()).isEqualTo(onTablet(captcha));
        String id = null;
        answer = null;
        if (onTablet(captcha)) {
            assertThat(Base64.getDecoder().decode(picture.get("image").asText())).startsWith(0x89, 'P', 'N', 'G');
            assertThat(picture.get("validSeconds").asInt()).isPositive();
            id = picture.get("captchaId").asText();
            answer = answerOf(id);
        } else {
            assertThat(picture.size()).isOne();
        }
        tablet(NEW_APP, PASSWORD, id, answer).andExpect(onTablet(code) ? status().isAccepted() : status().isOk());
    }

    @Test
    void aWrongPictureStopsBeforeThePasswordOnBothDoors() throws Exception {
        ask(SignInScope.BOTH, SignInScope.NONE);
        for (int i = 0; i < 7; i++) {
            MockHttpSession browser = openPicture();
            panel(browser, "not-the-password", wrong(answerFor(browser))).andExpect(redirectedUrl("/login?error"));
            String id = tabletPicture().get("captchaId").asText();
            tablet(NEW_APP, "not-the-password", id, wrong(answerOf(id))).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("CAPTCHA_WRONG"));
        }
        // More than five wrong passwords would have locked the name.
        MockHttpSession browser = openPicture();
        panel(browser, PASSWORD, answerFor(browser)).andExpect(redirectedUrl("/my-inbox"));
    }

    @Test
    void thePanelSaysWhatIsWrongWithThePictureAndKeepsTheName() throws Exception {
        ask(SignInScope.PANEL, SignInScope.NONE);
        MockHttpSession browser = openPicture();
        String answer = answerFor(browser);
        panel(browser, PASSWORD, wrong(answer)).andExpect(redirectedUrl("/login?error"));
        mvc.perform(get("/login").param("error", "").session(browser))
                .andExpect(content().string(containsString("با تصویر یکی نیست")))
                .andExpect(content().string(containsString("value=\"" + ticked.getUsername() + "\"")));
        mvc.perform(get("/login").session(browser)).andExpect(content().string(not(containsString(ticked.getUsername()))));

        // The picture is used up, and a page that was open before the captcha was switched on has none.
        panel(browser, PASSWORD, answer).andExpect(redirectedUrl("/login?error"));
        panel(new MockHttpSession(), PASSWORD, null).andExpect(redirectedUrl("/login?error"));
        mvc.perform(get("/my-inbox").session(browser)).andExpect(status().is3xxRedirection());
    }

    @Test
    void anOlderAppIsToldToUpdateOnlyWhereItWouldBeAsked() throws Exception {
        ask(SignInScope.TABLET, SignInScope.NONE);
        tablet("layout-v1,otp-v1", PASSWORD, null, null).andExpect(status().isConflict());
        tablet(NEW_APP, PASSWORD, null, null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CAPTCHA_REQUIRED"));
        ask(SignInScope.PANEL, SignInScope.PANEL);
        tablet("layout-v1", PASSWORD, null, null).andExpect(status().isOk());
    }

    /** The way back in: with the property off a stored choice asks nobody and cannot be changed. */
    @Test
    void theServersOwnSwitchForTheCodeIsStrongerThanThePanel() {
        OtpSettingsService off = new OtpSettingsService(otpRepository, targetPolicy, cipher, false);
        assertThat(otpSettings.isEnabled()).isTrue();
        assertThat(off.isEnabled()).isFalse();
        for (var door : com.hnp.backendofflinefirst.domain.SignInChannel.values()) {
            assertThat(off.isAskedAt(door)).isFalse();
        }
        assertThatThrownBy(() -> off.save(new OtpSettingsService.Form(SignInScope.NONE, "", "", "", ""), null, 1L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theChoiceIsMadeOnThePageByWhoeverMay() throws Exception {
        var admin = user(TestPrincipals.of(ticked, Set.of(), List.of("GET:/otp-settings", "POST:/otp-settings/captcha")));
        mvc.perform(post("/otp-settings/captcha").with(admin).with(csrf()).param("scope", "TABLET"))
                .andExpect(redirectedUrl("/otp-settings"));
        assertThat(appSettings.getLoginCaptchaScope()).isEqualTo(SignInScope.TABLET);
        mvc.perform(get("/otp-settings").with(admin)).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-captcha-settings")))
                .andExpect(content().string(containsString("فقط تبلت")))
                .andExpect(content().string(not(containsString("data-captcha-not-allowed"))));

        var reader = user(TestPrincipals.of(ticked, Set.of(), List.of("GET:/otp-settings")));
        mvc.perform(post("/otp-settings/captcha").with(reader).with(csrf()).param("scope", "NONE"));
        assertThat(appSettings.getLoginCaptchaScope()).isEqualTo(SignInScope.TABLET);
    }
}
