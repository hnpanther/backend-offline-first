package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.printing.document.PrintDocumentAssembler;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.RoundScenario;
import com.hnp.backendofflinefirst.support.TestPrincipals;
import com.hnp.backendofflinefirst.util.DateUtils;
import jakarta.persistence.EntityManager;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The panel and the endpoints of «عذر موجه» (V79), each with the person who really uses it. */
@Transactional
class RoundExcusePagesIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long HOUR = 3_600_000L;
    private static final String PANEL_OPERATOR = "PANEL_OPERATOR";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @Autowired DateUtils dates;
    @Autowired PrintDocumentAssembler documents;

    RoundScenario plant;
    MockMvc mockMvc;
    long now;

    @BeforeEach
    void setUp() {
        plant = new RoundScenario(context, 2);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        now = System.currentTimeMillis();
    }

    @Test
    void fromTheOperatorsButtonToTheSupervisorsVerdict() throws Exception {
        LogSheet sheet = plant.round(plant.ali);

        page(get("/log-sheets/" + sheet.getId()), plant.ali, PANEL_OPERATOR)
                .andExpect(content().string(containsString("نتوانستم انجام دهم")))
                .andExpect(content().string(not(containsString("ثبت عذر موجه"))));
        send(post("/log-sheets/" + sheet.getId() + "/not-done").param("reasonCode", "OTHER"), plant.ali, PANEL_OPERATOR)
                .andExpect(flash().attribute("errorMessage", "برای دلیل «سایر» توضیح لازم است."));
        send(post("/log-sheets/" + sheet.getId() + "/not-done").param("reasonCode", "WEATHER").param("comment", "باد <b>شدید</b>"), plant.ali, PANEL_OPERATOR)
                .andExpect(flash().attribute("successMessage", "دلیل انجام نشدن ثبت شد و منتظر تصمیم سرپرست است."));

        page(get("/log-sheet-excuses"), plant.supervisor, "SUPERVISOR")
                .andExpect(content().string(containsString("باد &lt;b&gt;شدید&lt;/b&gt;")))
                .andExpect(content().string(containsString("بررسی")));
        page(get("/log-sheets/" + sheet.getId()), plant.supervisor, "SUPERVISOR")
                .andExpect(content().string(containsString("پذیرش عذر")))
                .andExpect(content().string(containsString("واحدهای دیگر در همان ساعت‌ها")));

        Long id = jdbc.queryForObject("SELECT id FROM log_sheet_excuses WHERE log_sheet_id = ?", Long.class, sheet.getId());
        String decide = "/log-sheet-excuses/" + id + "/decide";
        send(post(decide).param("logSheetId", "" + sheet.getId()).param("approve", "false"), plant.supervisor, "SUPERVISOR")
                .andExpect(flash().attribute("errorMessage", "دلیل رد عذر را بنویسید."));
        send(post(decide).param("logSheetId", "" + sheet.getId()).param("approve", "true"), plant.supervisor, "SUPERVISOR")
                .andExpect(flash().attribute("successMessage", "عذر پذیرفته شد."));

        entityManager.clear();
        page(get("/log-sheets"), plant.supervisor, "SUPERVISOR").andExpect(content().string(containsString(">موجه<")));
        page(get("/log-sheets/" + sheet.getId()), plant.ali, PANEL_OPERATOR)
                .andExpect(content().string(containsString("شرایط جوی")))
                .andExpect(content().string(not(containsString("excuseApproveModal"))));
        assertThat(documents.round(plant.sheet(sheet)).facts().get("round.excuse").value()).isEqualTo("موجه: شرایط جوی؛ باد <b>شدید</b>");
    }

    @Test
    void anotherUnitSeesNothingAndDecidesNothing() throws Exception {
        LogSheet sheet = plant.round(plant.ali);
        send(post("/log-sheets/" + sheet.getId() + "/not-done").param("reasonCode", "WEATHER"), plant.ali, PANEL_OPERATOR);
        Long id = jdbc.queryForObject("SELECT id FROM log_sheet_excuses WHERE log_sheet_id = ?", Long.class, sheet.getId());
        OperationalUnit other = plant.unit(null);
        User stranger = plant.user("ناظر دیگر", "SUPERVISOR", other, true);

        page(get("/log-sheet-excuses"), stranger, "SUPERVISOR").andExpect(content().string(containsString("عذری یافت نشد")));
        assertThat(rows(get("/log-sheet-excuses/export"), stranger, 0)).isZero();
        assertThat(rows(get("/log-sheet-excuses/export"), plant.supervisor, 0)).isEqualTo(1);
        // Naming a round they may see does not open somebody else's excuse.
        LogSheet own = plant.round(other, null, now + HOUR);
        mockMvc.perform(post("/log-sheet-excuses/" + id + "/decide").param("logSheetId", "" + own.getId()).param("approve", "true")
                .with(csrf()).with(authentication(plant.signIn(stranger, "SUPERVISOR"))));
        assertThat(state(sheet)).isEqualTo("REQUESTED");

        // Without the grant the panel sends the person back with the refusal, and nothing is recorded.
        mockMvc.perform(get("/log-sheet-excuses").with(authentication(plant.signIn(plant.ali, "OPERATOR"))))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("errorMessage"));
        mockMvc.perform(post("/log-sheet-excuses/" + id + "/decide").param("logSheetId", "" + sheet.getId()).param("approve", "true")
                        .with(csrf()).with(authentication(plant.signIn(plant.ali, "OPERATOR"))))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("errorMessage"));
        assertThat(state(sheet)).isEqualTo("REQUESTED");
    }

    @Test
    void aStormIsRecordedOnItsPageAndCountedInTheReports() throws Exception {
        LogSheet stormy = expired(now - 2 * HOUR);
        expired(now - 20 * HOUR);

        send(post("/log-sheet-excuse-events").param("title", "طوفان").param("reasonCode", "WEATHER")
                .param("fromAt", dates.formatInputHidden(now - 3 * HOUR)).param("toAt", dates.formatInputHidden(now + HOUR))
                .param("unitIds", "" + plant.unit.getId()), plant.supervisor, "SUPERVISOR")
                .andExpect(flash().attribute("successMessage", "رویداد ثبت شد و 1 لاگ‌شیت منقضی موجه شد."));
        assertThat(state(stormy)).isEqualTo("APPROVED");

        page(get("/log-sheet-excuse-events"), plant.supervisor, "SUPERVISOR")
                .andExpect(content().string(containsString("طوفان")))
                .andExpect(content().string(containsString(plant.unit.getName())));
        page(get("/log-sheets/" + stormy.getId()), plant.supervisor, "SUPERVISOR")
                .andExpect(content().string(containsString("از رویداد")));
        page(get("/reports/excuses"), plant.supervisor, "SUPERVISOR")
                .andExpect(content().string(containsString("شرایط جوی")))
                .andExpect(content().string(containsString(plant.unit.getName())));
        page(get("/reports/compliance"), plant.supervisor, "SUPERVISOR").andExpect(content().string(containsString("با احتساب عذر")));
        page(get("/reports/overview"), plant.supervisor, "SUPERVISOR").andExpect(content().string(containsString("با احتساب عذر: 0.0٪")));
        assertThat(rows(get("/log-sheet-excuse-events/export"), plant.supervisor, 0)).isEqualTo(1);
        assertThat(rows(get("/reports/excuses/export"), plant.supervisor, 0)).isEqualTo(1);
        assertThat(rows(get("/reports/compliance/export"), plant.supervisor, 0)).isEqualTo(1);

        // The unit list of the dialog offers only what they supervise.
        plant.unit(null);
        mockMvc.perform(get("/log-sheet-excuse-events/options/units").with(authentication(plant.signIn(plant.supervisor, "SUPERVISOR"))))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void aRoundIsFinishedInPartFromTheFillPage() throws Exception {
        LogSheet sheet = plant.round(plant.supervisor);
        page(get("/log-sheets/" + sheet.getId() + "/fill"), plant.supervisor, "SUPERVISOR")
                .andExpect(content().string(containsString("پایان ناتمام با دلیل")))
                .andExpect(content().string(containsString("data-excuse-submit")));

        String complete = "/log-sheets/" + sheet.getId() + "/complete";
        send(post(complete).param("unfinished", "true"), plant.supervisor, "SUPERVISOR")
                .andExpect(flash().attribute("errorMessage", "یک دلیل انتخاب کنید."));
        assertThat(jdbc.queryForObject("SELECT status FROM log_sheets WHERE id = ?", String.class, sheet.getId())).isEqualTo("IN_PROGRESS");

        // An unused reason left in the closed dialog does not make a normal completion unfinished.
        send(post(complete).param("unfinished", "true").param("unfinishedReason", "WEATHER"), plant.supervisor, "SUPERVISOR")
                .andExpect(flash().attribute("successMessage", "لاگ شیت «ناتمام» ثبت شد و دلیل آن منتظر تصمیم سرپرست است."));
        entityManager.flush();
        assertThat(jdbc.queryForObject("SELECT status || '/' || excuse_kind || '/' || excuse_state FROM log_sheets WHERE id = ?", String.class, sheet.getId()))
                .isEqualTo("SUBMITTED/UNFINISHED/REQUESTED");

        LogSheet normal = plant.round(plant.supervisor);
        send(post("/log-sheets/" + normal.getId() + "/complete").param("unfinishedReason", "WEATHER"), plant.supervisor, "SUPERVISOR");
        entityManager.flush();
        assertThat(state(normal)).isNull();

        // Afterwards a supervisor may still say that a finished round was excusably incomplete.
        send(post("/log-sheet-excuses").param("logSheetId", "" + normal.getId()).param("reasonCode", "SAFETY_STOP"), plant.supervisor, "SUPERVISOR")
                .andExpect(flash().attribute("successMessage", "عذر این لاگ‌شیت ثبت و پذیرفته شد."));
        assertThat(state(normal)).isEqualTo("APPROVED");
    }

    @Test
    void theTabletsEndpointAnswersEachItemInPersian() throws Exception {
        LogSheet mine = plant.round(plant.ali);
        LogSheet rezas = plant.round(plant.reza);
        String body = """
                {"items":[{"logSheetId":%d,"reasonCode":"WEATHER","deviceAt":%d,"clientActionId":"p-1"},
                          {"logSheetId":%d,"reasonCode":"WEATHER","clientActionId":"p-2"},
                          {"logSheetId":null,"clientActionId":"p-3"}]}""".formatted(mine.getId(), now - 5000, rezas.getId());

        mockMvc.perform(post("/api/log-sheets/excuses").contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(authentication(plant.signIn(plant.ali, "OPERATOR"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].outcome").value("RECORDED"))
                .andExpect(jsonPath("$[1].outcome").value("REFUSED"))
                .andExpect(jsonPath("$[1].error").value("این لاگ شیت دیگر به نام شما نیست."))
                .andExpect(jsonPath("$[2].outcome").value("ERROR"));
        assertThat(state(mine)).isEqualTo("REQUESTED");
        assertThat(state(rezas)).isNull();

        mockMvc.perform(post("/api/log-sheets/excuses").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/bootstrap").with(authentication(plant.signIn(plant.ali, "OPERATOR"))))
                .andExpect(jsonPath("$.excuseReasons.length()").value(7));
    }

    // ------------------------------------------------------------------ steps

    /** An operator whose role was also given completion in the panel; the shipped role is tablet only. */
    private Authentication signIn(User who, String role) {
        Authentication signedIn = plant.signIn(who, role.equals(PANEL_OPERATOR) ? "OPERATOR" : role);
        if (!role.equals(PANEL_OPERATOR)) {
            return signedIn;
        }
        Set<String> permissions = signedIn.getAuthorities().stream().map(a -> a.getAuthority()).collect(Collectors.toSet());
        permissions.addAll(Set.of("POST:/log-sheets/{id}/complete", "GET:/log-sheets/{id}"));
        var principal = TestPrincipals.of(who, Set.of("OPERATOR"), permissions);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
    }

    private org.springframework.test.web.servlet.ResultActions page(MockHttpServletRequestBuilder request, User who, String role) throws Exception {
        entityManager.flush();
        entityManager.clear();
        return mockMvc.perform(request.with(authentication(signIn(who, role)))).andExpect(status().isOk());
    }

    private org.springframework.test.web.servlet.ResultActions send(MockHttpServletRequestBuilder request, User who, String role) throws Exception {
        entityManager.flush();
        entityManager.clear();
        return mockMvc.perform(request.with(csrf()).with(authentication(signIn(who, role)))).andExpect(status().is3xxRedirection());
    }

    /** Rows of one sheet of a downloaded file, under its header. */
    private int rows(MockHttpServletRequestBuilder request, User who, int sheet) throws Exception {
        byte[] file = page(request, who, "SUPERVISOR").andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(file))) {
            Sheet first = book.getSheetAt(sheet);
            int header = first.getRow(0).getLastCellNum();
            int filled = 0;
            for (Row row : first) {
                Cell cell = row.getCell(0);
                if (row.getRowNum() > 0 && cell != null && !cell.toString().isBlank()) {
                    assertThat(row.getLastCellNum()).as("every column has a header").isLessThanOrEqualTo((short) header);
                    filled++;
                }
            }
            return filled;
        }
    }

    private LogSheet expired(long dueAt) {
        LogSheet sheet = plant.round(plant.unit, null, dueAt);
        sheet.setStatus(LogSheetStatus.EXPIRED);
        entityManager.flush();
        return sheet;
    }

    private String state(LogSheet sheet) {
        return jdbc.queryForObject("SELECT excuse_state FROM log_sheets WHERE id = ?", String.class, sheet.getId());
    }
}
