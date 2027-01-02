package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.AnswerCondition;
import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.OutboundBodyShape;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.domain.ReadingDecisionKind;
import com.hnp.backendofflinefirst.dto.FormSubmitRequest;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.entity.OutboundTarget;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRevisionRepository;
import com.hnp.backendofflinefirst.repository.OutboundActionRepository;
import com.hnp.backendofflinefirst.repository.OutboundRequestRepository;
import com.hnp.backendofflinefirst.repository.OutboundTargetRepository;
import com.hnp.backendofflinefirst.repository.RoleRepository;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.service.ReadingDecisionService;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.AnswerMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyRow;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Offered;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Prefill;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Question;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.QuestionKind;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.WhenEmpty;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionService;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionService.Shown;
import com.hnp.backendofflinefirst.service.outbound.OutboundCatalogue;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestService;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestService.Presser;
import com.hnp.backendofflinefirst.support.RoundScenario;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Buttons to other systems on every kind of record (V89): on a filing, a round, one asset of a round
 * and an asset itself — who sees which, on the panel or the tablet, what leaves, and that one press is
 * one request. The delivery itself is {@code OutboundActionIntegrationTest}'s.
 */
@Transactional
class RecordActionIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired WebApplicationContext context;
    @Autowired OutboundActionService actions;
    @Autowired OutboundRequestService requests;
    @Autowired OutboundRequestRepository requestRows;
    @Autowired OutboundActionRepository actionRows;
    @Autowired OutboundTargetRepository targets;
    @Autowired RoleRepository roles;
    @Autowired FormDefinitionService forms;
    @Autowired FormFieldService formFields;
    @Autowired FormSubmissionService filings;
    @Autowired ReadingDecisionService readings;
    @Autowired LogSheetEntryRevisionRepository revisions;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    RoundScenario plant;
    MockMvc mvc;
    Long targetId;
    long now;

    @BeforeEach
    void setUp() {
        plant = new RoundScenario(context, 2);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        now = System.currentTimeMillis();
        OutboundTarget target = new OutboundTarget();
        target.setName("CMMS " + UUID.randomUUID());
        target.setUrl("http://127.0.0.1:1/in");
        target.setSigningSecret("secret");
        target.setCreatedAt(now);
        target.setUpdatedAt(now);
        targetId = targets.saveAndFlush(target).getId();
        jdbc.update("INSERT INTO location_units (location_id, unit_id) SELECT sf.location_id, ? FROM sub_functions sf WHERE sf.id = ?",
                plant.unit.getId(), plant.assets.getFirst().getSubFunctionId());
    }

    // ------------------------------------------------------------------ a round and its assets

    @Test
    @DisplayName("an operator presses a tablet button on one asset of a round; the ticked answer leaves, the others do not")
    void anAssetOfARoundFromTheTablet() throws Exception {
        LogSheet sheet = submitted(85);
        OutboundAction button = button(shown(OutboundSubjectType.LOG_SHEET_ASSET, null, false, true), Filters.none(), List.of("temp"),
                List.of(new Question("why", "علت", QuestionKind.SHORT_TEXT, true, List.of(), Prefill.NONE)));
        String path = "/api/log-sheets/" + sheet.getId() + "/assets/" + plant.assets.getFirst().getId() + "/actions";

        mvc.perform(get(path).with(operator(plant.reza))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.buttons", hasSize(1)))
                .andExpect(jsonPath("$.buttons[0].questions[0].kind").value("SHORT_TEXT"))
                .andExpect(jsonPath("$.buttons[0].sentFields[0]").value("دما"))
                .andExpect(jsonPath("$.requests", hasSize(0)));

        UUID id = UUID.randomUUID();
        String body = "{\"requestId\":\"" + id + "\",\"answers\":{\"why\":\"لرزش\"}}";
        // The first answer is lost on the way and the tablet asks again: one request.
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(path + "/" + button.getId()).with(operator(plant.reza)).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()))
                    .andExpect(jsonPath("$.state").value("QUEUED"));
        }
        assertThat(requestRows.findBySubjectAndRecordIdOrderByRequestedAtDesc(OutboundSubjectType.LOG_SHEET_ASSET, entryId(sheet)))
                .singleElement().satisfies(r -> {
                    assertThat(r.getSource()).isEqualTo(ActionSource.MOBILE);
                    assertThat(r.getLogSheetId()).isEqualTo(sheet.getId());
                    JsonNode envelope = JSON.readTree(r.getBody());
                    assertThat(envelope.path("type").asText()).isEqualTo("round-asset.action.requested.v1");
                    assertThat(envelope.path("subject").asText()).isEqualTo("log-sheet-entry/" + entryId(sheet));
                    JsonNode data = envelope.path("data");
                    assertThat(data.path("round").path("id").asLong()).isEqualTo(sheet.getId());
                    assertThat(data.path("reading").path("severity").asText()).isEqualTo("DANGER");
                    assertThat(data.path("asset").path("code").asText()).isEqualTo(plant.assets.getFirst().getAssetCode());
                    assertThat(data.path("fields").toString()).contains("temp", "85").doesNotContain("note", "محرمانه");
                });
        // It is on the round's history, and the page of the round shows the dot on that asset.
        assertThat(jdbc.queryForList("SELECT comment FROM log_sheet_action_log WHERE log_sheet_id = ? AND action = 'EXTERNAL_REQUEST'",
                String.class, sheet.getId())).singleElement().asString().contains("پمپ 1", button.getLabel());
        mvc.perform(get("/log-sheets/" + sheet.getId()).with(supervisor())).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-asset-actions")))
                .andExpect(content().string(containsString("record-request-dot")));
    }

    @Test
    @DisplayName("a button is seen only where it was put: panel or tablet, chosen role, category, severity, answer")
    void aButtonIsSeenOnlyWhereItWasPut() {
        LogSheet sheet = submitted(85);
        Long entry = entryId(sheet);
        OutboundSubjectType type = OutboundSubjectType.LOG_SHEET_ASSET;
        OutboundAction panelOnly = button(shown(type, null, true, false), Filters.none());
        OutboundAction tabletOnly = button(shown(type, null, false, true), Filters.none());
        OutboundAction supervisors = button(new Shown(type, null, true, true, false, List.of(roleId("SUPERVISOR"))), Filters.none());
        OutboundAction dangerous = button(shown(type, null, true, true), filters(null, List.of(), List.of(), "DANGER"));
        OutboundAction hot = button(shown(type, null, true, true), filters(null, List.of(), List.of(), null,
                new AnswerCondition("temp", "gt", null, 80.0)));
        OutboundAction cold = button(shown(type, null, true, true), filters(null, List.of(), List.of(), null,
                new AnswerCondition("temp", "lt", null, 80.0)));
        OutboundAction safety = button(shown(type, null, true, true), filters(null, List.of(category("ایمنی")), List.of(), null));
        OutboundAction approved = button(shown(type, null, true, true), filters(Offered.AFTER_APPROVAL, List.of(), List.of(), null));

        assertThat(seen(plant.reza, "OPERATOR", type, entry, true)).containsExactlyInAnyOrder(tabletOnly.getId(), dangerous.getId(), hot.getId());
        assertThat(seen(plant.supervisor, "SUPERVISOR", type, entry, false))
                .containsExactlyInAnyOrder(panelOnly.getId(), supervisors.getId(), dangerous.getId(), hot.getId());

        // Not seeing it is not the protection: the same press is refused.
        for (OutboundAction hidden : List.of(panelOnly, supervisors, cold, safety, approved)) {
            assertThatThrownBy(() -> pressAs(plant.reza, "OPERATOR", type, entry, hidden, true)).isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> pressAs(plant.supervisor, "SUPERVISOR", type, entry, tabletOnly, false)).isInstanceOf(IllegalStateException.class);

        jdbc.update("UPDATE log_sheets SET category_id = (SELECT id FROM log_sheet_categories WHERE name = 'ایمنی'), category_name = 'ایمنی', status = 'APPROVED' WHERE id = ?", sheet.getId());
        em.clear();
        assertThat(seen(plant.reza, "OPERATOR", type, entry, true)).contains(safety.getId(), approved.getId());
    }

    @Test
    @DisplayName("a new role presses nothing until it is given the permission, and a role can be left off one button")
    void aNewRole() throws Exception {
        LogSheet sheet = submitted(20);
        Long guest = jdbc.queryForObject("INSERT INTO roles (code, name) VALUES ('RA_GUEST', 'بازدیدکننده') RETURNING id", Long.class);
        User visitor = plant.user("مهمان", "OPERATOR", plant.unit, false);
        jdbc.update("UPDATE user_roles SET role_id = ? WHERE user_id = ?", guest, visitor.getId());
        for (String code : List.of("GET:/log-sheets/{id}", "GET:/log-sheets")) {
            grant("RA_GUEST", code);
        }
        em.clear();
        OutboundAction forAll = button(shown(OutboundSubjectType.LOG_SHEET, null, true, true), Filters.none());
        String panel = "/log-sheets/" + sheet.getId() + "/actions/" + forAll.getId();
        String tablet = "/api/log-sheets/" + sheet.getId() + "/actions";

        mvc.perform(get("/log-sheets/" + sheet.getId()).with(signedIn(visitor, "RA_GUEST"))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("data-outbound-action"))));
        mvc.perform(post(panel).with(csrf()).with(signedIn(visitor, "RA_GUEST"))).andExpect(status().is3xxRedirection());
        assertThat(requestRows.findBySubjectAndRecordIdOrderByRequestedAtDesc(OutboundSubjectType.LOG_SHEET, sheet.getId())).isEmpty();
        mvc.perform(get(tablet).with(signedIn(visitor, "RA_GUEST"))).andExpect(status().isForbidden());

        grant("RA_GUEST", "POST:/log-sheets/{id}/actions/{actionId}");
        mvc.perform(get("/log-sheets/" + sheet.getId()).with(signedIn(visitor, "RA_GUEST")))
                .andExpect(content().string(containsString("data-outbound-action=\"" + forAll.getId() + "\"")));
        // Now this one button is kept from the new role: everyone else is chosen.
        actionRows.removeRoles(forAll.getId());
        jdbc.update("UPDATE outbound_actions SET all_roles = FALSE WHERE id = ?", forAll.getId());
        jdbc.update("INSERT INTO outbound_action_roles (action_id, role_id) VALUES (?, ?)", forAll.getId(), roleId("SUPERVISOR"));
        em.clear();
        assertThat(seen(visitor, "RA_GUEST", OutboundSubjectType.LOG_SHEET, sheet.getId(), false)).isEmpty();
        assertThat(seen(plant.supervisor, "SUPERVISOR", OutboundSubjectType.LOG_SHEET, sheet.getId(), false)).containsExactly(forAll.getId());
    }

    @Test
    @DisplayName("supervisor and operator hold every press permission after the upgrade")
    void theDefaultRoles() {
        for (OutboundSubjectType type : OutboundSubjectType.values()) {
            List<String> codes = new ArrayList<>(List.of(type.panelPermission()));
            if (type.mayBeOnTablet()) codes.add(type.tabletPermission());
            for (String code : codes) {
                if (type == OutboundSubjectType.MAINTENANCE_NEED) continue; // V71's own grants, unchanged.
                assertThat(jdbc.queryForList("""
                        SELECT r.code FROM role_permissions rp JOIN roles r ON r.id = rp.role_id
                          JOIN permissions p ON p.id = rp.permission_id WHERE p.code = ?""", String.class, code))
                        .as(code).contains("ADMIN", "SUPERVISOR", "OPERATOR");
            }
        }
    }

    @Test
    @DisplayName("an unfinished, a voided and another unit's round send nothing")
    void closedAndForeignRounds() throws Exception {
        OutboundAction button = button(shown(OutboundSubjectType.LOG_SHEET, null, true, true), Filters.none());
        LogSheet open = plant.round(plant.reza);
        mvc.perform(get("/api/log-sheets/" + open.getId() + "/actions").with(operator(plant.reza))).andExpect(status().isOk())
                .andExpect(jsonPath("$.buttons", hasSize(0))).andExpect(jsonPath("$.closedReason", containsString("ثبت نهایی نشده")));
        assertThatThrownBy(() -> pressAs(plant.reza, "OPERATOR", OutboundSubjectType.LOG_SHEET, open.getId(), button, true))
                .hasMessageContaining("ثبت نهایی نشده");

        LogSheet done = submitted(20);
        User stranger = plant.user("غریبه", "OPERATOR", plant.unit(null), false);
        mvc.perform(get("/api/log-sheets/" + done.getId() + "/actions").with(operator(stranger))).andExpect(status().isForbidden());
        assertThatThrownBy(() -> pressAs(stranger, "OPERATOR", OutboundSubjectType.LOG_SHEET, done.getId(), button, true))
                .isInstanceOf(AccessDeniedException.class);
        jdbc.update("UPDATE log_sheets SET status = 'VOIDED' WHERE id = ?", done.getId());
        em.clear();
        assertThatThrownBy(() -> pressAs(plant.supervisor, "SUPERVISOR", OutboundSubjectType.LOG_SHEET, done.getId(), button, false))
                .hasMessageContaining("ابطال");
    }

    @Test
    @DisplayName("an asset of another round is not reached through this round's address")
    void anEntryBelongsToItsRound() throws Exception {
        LogSheet one = submitted(20);
        LogSheet two = submitted(20);
        button(shown(OutboundSubjectType.LOG_SHEET_ASSET, null, true, true), Filters.none());
        mvc.perform(get("/log-sheets/" + one.getId() + "/entries/" + entryId(one) + "/actions").with(supervisor()))
                .andExpect(status().isOk()).andExpect(content().string(containsString("data-outbound-action")));
        String wrong = mvc.perform(get("/log-sheets/" + one.getId() + "/entries/" + entryId(two) + "/actions").with(supervisor()))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(wrong).doesNotContain("data-outbound-action");
    }

    @ParameterizedTest
    @EnumSource(value = OutboundSubjectType.class, names = {"LOG_SHEET", "LOG_SHEET_ASSET"})
    @DisplayName("a request says it is outdated when the reading behind it was put back, corrected or rejected, whatever the times say")
    void outdatedByWhatTheRecordSays(OutboundSubjectType type) {
        LogSheet sheet = submitted(60);
        Long record = type == OutboundSubjectType.LOG_SHEET ? sheet.getId() : entryId(sheet);
        OutboundAction button = manyTimes(shown(type, null, true, true), Filters.none());
        OutboundRequest about60 = pressAs(plant.supervisor, "SUPERVISOR", type, record, button, false);
        assertThat(outdated(type, record)).isEmpty();

        decide(sheet, ReadingDecisionKind.CORRECT, null, Map.of("temp", 90));
        assertThat(outdated(type, record)).containsExactly(about60.getId());
        OutboundRequest about90 = pressAs(plant.supervisor, "SUPERVISOR", type, record, button, false);
        assertThat(outdated(type, record)).containsExactly(about60.getId());

        // The older reading comes back with its own, older time.
        decide(sheet, ReadingDecisionKind.RESTORE, revisions.findByLogSheetEntryIdOrderByIdAsc(entryId(sheet)).getFirst().getId(), null);
        assertThat(plant.entry(sheet, 0).getFormData()).containsEntry("temp", 60);
        assertThat(outdated(type, record)).containsExactly(about90.getId());
        assertThat(pressAs(plant.supervisor, "SUPERVISOR", type, record, button, false).getContentDigest()).isEqualTo(about60.getContentDigest());

        decide(sheet, ReadingDecisionKind.REJECT, null, null);
        assertThat(outdated(type, record)).hasSize(3);
    }

    @Test
    @DisplayName("a request made before V90 is still compared by time")
    void anOlderRequestIsComparedByTime() {
        LogSheet sheet = submitted(60);
        OutboundAction button = manyTimes(shown(OutboundSubjectType.LOG_SHEET_ASSET, null, true, true), Filters.none());
        OutboundRequest old = pressAs(plant.supervisor, "SUPERVISOR", OutboundSubjectType.LOG_SHEET_ASSET, entryId(sheet), button, false);
        jdbc.update("UPDATE outbound_requests SET content_digest = NULL WHERE id = ?", old.getId());
        em.clear();
        assertThat(outdated(OutboundSubjectType.LOG_SHEET_ASSET, entryId(sheet))).isEmpty();
        jdbc.update("UPDATE outbound_requests SET requested_at = 1 WHERE id = ?", old.getId());
        em.clear();
        assertThat(outdated(OutboundSubjectType.LOG_SHEET_ASSET, entryId(sheet))).containsExactly(old.getId());
    }

    @Test
    @DisplayName("sending again asks for the role, the channel and the approval the button asks for now")
    void aResendIsAPress() {
        LogSheet sheet = submitted(60);
        jdbc.update("UPDATE log_sheets SET status = 'APPROVED' WHERE id = ?", sheet.getId());
        em.clear();
        OutboundSubjectType type = OutboundSubjectType.LOG_SHEET;
        OutboundAction button = button(new Shown(type, null, true, true, false, List.of(roleId("SUPERVISOR"))),
                filters(Offered.AFTER_APPROVAL, List.of(), List.of(), null));
        OutboundRequest request = pressAs(plant.supervisor, "SUPERVISOR", type, sheet.getId(), button, false);
        failed(request);

        assertThatThrownBy(() -> resendAs(plant.reza, "OPERATOR", request)).hasMessageContaining("نقش شما");
        jdbc.update("UPDATE log_sheets SET status = 'SUBMITTED' WHERE id = ?", sheet.getId());
        em.clear();
        assertThatThrownBy(() -> resendAs(plant.supervisor, "SUPERVISOR", request)).hasMessageContaining("شرایط دکمه");
        assertThat(resendable(sheet)).isEmpty();
        jdbc.update("UPDATE log_sheets SET status = 'APPROVED' WHERE id = ?", sheet.getId());
        jdbc.update("UPDATE outbound_actions SET on_panel = FALSE WHERE id = ?", button.getId());
        em.clear();
        assertThatThrownBy(() -> resendAs(plant.supervisor, "SUPERVISOR", request)).hasMessageContaining("نقش شما");
        jdbc.update("UPDATE outbound_actions SET on_panel = TRUE, active = FALSE WHERE id = ?", button.getId());
        em.clear();
        // Off is not «open to everybody»: this is what let an operator resend a supervisor's request.
        assertThatThrownBy(() -> resendAs(plant.reza, "OPERATOR", request)).hasMessageContaining("غیرفعال یا حذف");
        assertThat(requestRows.findById(request.getId()).orElseThrow().getState().name()).isEqualTo("FAILED");

        jdbc.update("UPDATE outbound_actions SET active = TRUE WHERE id = ?", button.getId());
        em.clear();
        assertThat(resendable(sheet)).containsExactly(request.getId());
        assertThat(resendAs(plant.supervisor, "SUPERVISOR", request).getId()).isEqualTo(request.getId());
    }

    private void failed(OutboundRequest request) {
        em.flush();
        jdbc.update("UPDATE outbound_requests SET state = 'FAILED' WHERE id = ?", request.getId());
        em.clear();
    }

    private OutboundRequest resendAs(User user, String role, OutboundRequest request) {
        return plant.as(user, role, () -> requests.resendFrom(request.getSubject(), request.getLogSheetId(), request.getId(), user.getId()));
    }

    private java.util.Set<UUID> resendable(LogSheet sheet) {
        return plant.as(plant.supervisor, "SUPERVISOR", () -> requests.view(OutboundSubjectType.LOG_SHEET, sheet.getId(),
                plant.supervisor.getId(), false, true).resendable());
    }

    private java.util.Set<UUID> outdated(OutboundSubjectType type, Long recordId) {
        em.flush();
        em.clear();
        return plant.as(plant.supervisor, "SUPERVISOR", () -> requests.view(type, recordId, plant.supervisor.getId(), false, true).outdated());
    }

    private void decide(LogSheet sheet, ReadingDecisionKind kind, Long source, Map<String, Object> values) {
        em.flush();
        em.clear();
        plant.as(plant.supervisor, "SUPERVISOR", () -> readings.decide(sheet.getId(), entryId(sheet),
                new ReadingDecisionService.Choice(kind, source, values, "بررسی سرپرست", plant.sheet(sheet).getUpdatedAt()), plant.supervisor.getId()));
        em.flush();
        em.clear();
    }

    private OutboundAction manyTimes(Shown shown, Filters filters) {
        OutboundAction button = button(shown, filters);
        button.setOneOpen(false);
        return actionRows.saveAndFlush(button);
    }

    // ------------------------------------------------------------------ a filing

    @Test
    @DisplayName("a filing's button sends its fields under the target's names, names the earlier request, and says it is outdated")
    void aFiling() throws Exception {
        FormDefinition form = form();
        Long id = file(form, Map.of("place", "انبار", "amount", 3));
        BodyMapping mapping = new BodyMapping(List.of(
                new BodyRow("PLACE", "fields.place", null, null, null, null, WhenEmpty.OMIT, true, null),
                new BodyRow("QTY", "fields.amount", null, null, null, null, WhenEmpty.OMIT, true, null),
                new BodyRow("DOC", "filing.id", null, null, null, null, WhenEmpty.OMIT, true, null)), null);
        OutboundAction button = actions.create(new OutboundActionService.Form(
                shown(OutboundSubjectType.FORM_SUBMISSION, form.getId(), true, true), "درخواست " + UUID.randomUUID(), targetId, true, false,
                Filters.none(), List.of(), OutboundBodyShape.MAPPED, mapping, AnswerMapping.defaults(), null, List.of()), plant.supervisor.getId());

        OutboundRequest first = pressAs(plant.reza, "OPERATOR", OutboundSubjectType.FORM_SUBMISSION, id, button, true);
        assertThat(JSON.readTree(first.getBody())).isEqualTo(JSON.readTree("{\"PLACE\":\"انبار\",\"QTY\":3,\"DOC\":" + id + "}"));
        OutboundRequest second = pressAs(plant.reza, "OPERATOR", OutboundSubjectType.FORM_SUBMISSION, id, button, true);
        assertThat(second.getPreviousRequestId()).isEqualTo(first.getId());

        // The filing is submitted again after a reopen: both requests carried the older answers.
        jdbc.update("UPDATE form_submissions SET submitted_at = ? WHERE id = ?", System.currentTimeMillis() + 60_000, id);
        em.clear();
        mvc.perform(get("/api/form-submissions/" + id + "/actions").with(operator(plant.reza))).andExpect(status().isOk())
                .andExpect(jsonPath("$.requests", hasSize(2))).andExpect(jsonPath("$.requests[0].outdated").value(true))
                .andExpect(jsonPath("$.buttons[0].sentFields", hasSize(2)));
        mvc.perform(get("/form-submissions/" + id).with(supervisor())).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-request-outdated")))
                .andExpect(content().string(containsString("data-outbound-action")));

        // Another form's filing has no such button.
        FormDefinition other = form();
        Long otherId = file(other, Map.of("place", "دفتر", "amount", 1));
        assertThat(seen(plant.supervisor, "SUPERVISOR", OutboundSubjectType.FORM_SUBMISSION, otherId, false)).isEmpty();
    }

    @Test
    @DisplayName("a form field a button sends or asks about is not disabled, deleted or renamed under it")
    void aFormFieldAButtonUses() throws Exception {
        FormDefinition form = form();
        OutboundAction button = button(shown(OutboundSubjectType.FORM_SUBMISSION, form.getId(), true, false),
                filters(Offered.AFTER_SUBMIT, List.of(), List.of(), null, new AnswerCondition("amount", "gt", List.of(), 1.0)),
                List.of("place"), List.of());
        em.flush();
        for (var field : formFields.listForForm(form.getId())) {
            String url = "/forms/" + form.getId() + "/fields/" + field.getId();
            mvc.perform(post(url + "/state").with(admin()).with(csrf()).param("disabled", "true"));
            mvc.perform(post(url + "/delete").with(admin()).with(csrf()));
        }
        assertThat(formFields.listForForm(form.getId())).hasSize(2).noneMatch(f -> f.isDeleted());
        assertThatThrownBy(() -> actions.requireFormFieldUnused(form.getId(), "PLACE", "محل")).hasMessageContaining(button.getLabel());

        actions.delete(button.getId(), plant.supervisor.getId());
        em.flush();
        actions.requireFormFieldUnused(form.getId(), "place", "محل");
    }

    @Test
    @DisplayName("a request id that belongs to another press is refused, never answered with somebody else's request")
    void aRequestIdIsOnePress() {
        LogSheet sheet = submitted(20);
        OutboundAction button = button(shown(OutboundSubjectType.LOG_SHEET, null, true, true), Filters.none());
        UUID id = UUID.randomUUID();
        plant.as(plant.reza, "OPERATOR", () -> requests.press(OutboundSubjectType.LOG_SHEET, sheet.getId(), button.getId(), Map.of(),
                Presser.tablet(plant.reza.getId(), id)));
        plant.as(plant.ali, "OPERATOR", () -> assertThatThrownBy(() -> requests.press(OutboundSubjectType.LOG_SHEET, sheet.getId(),
                button.getId(), Map.of(), Presser.tablet(plant.ali.getId(), id))).isInstanceOf(IllegalArgumentException.class));
    }

    // ------------------------------------------------------------------ an asset, and the administrator's pages

    @Test
    @DisplayName("an asset's own page offers its button on the panel only")
    void anAsset() throws Exception {
        assertThat(button(shown(OutboundSubjectType.ASSET, null, true, true), Filters.none()).isOnTablet())
                .as("a tablet has no page of an asset").isFalse();
        OutboundAction button = button(shown(OutboundSubjectType.ASSET, null, true, false), Filters.none());
        Long asset = plant.assets.getFirst().getId();
        mvc.perform(post("/asset-conditions/" + asset + "/actions/" + button.getId()).with(csrf()).with(supervisor()))
                .andExpect(status().is3xxRedirection());
        assertThat(requestRows.findBySubjectAndRecordIdOrderByRequestedAtDesc(OutboundSubjectType.ASSET, asset)).hasSize(1);
        mvc.perform(get("/asset-conditions/" + asset).with(supervisor())).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-outbound-requests")));
    }

    @ParameterizedTest
    @EnumSource(OutboundSubjectType.class)
    @DisplayName("the form of a button opens for every kind of record, saves, opens again and previews")
    void theButtonForm(OutboundSubjectType type) throws Exception {
        FormDefinition form = form();
        LogSheet sheet = submitted(85);
        if (type == OutboundSubjectType.FORM_SUBMISSION) file(form, Map.of("place", "انبار", "amount", 3));
        String label = "دکمهٔ " + UUID.randomUUID();
        mvc.perform(get("/outbound-actions/new").param("subject", type.name()).with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-field-choices")));
        var post = post("/outbound-actions").with(csrf()).with(admin()).param("label", label).param("targetId", String.valueOf(targetId))
                .param("subject", type.name()).param("onPanel", "true").param("active", "true").param("bodyShape", "STANDARD")
                .param("roleScope", "CHOSEN").param("roleId", String.valueOf(roleId("SUPERVISOR")), String.valueOf(roleId("ADMIN")));
        if (type == OutboundSubjectType.FORM_SUBMISSION) {
            post.param("formId", String.valueOf(form.getId())).param("sentFields", "[\"place\"]")
                    .param("conditions", "[{\"field\":\"amount\",\"op\":\"gt\",\"value\":\"2\"}]");
        } else if (type == OutboundSubjectType.LOG_SHEET_ASSET) {
            post.param("filterClassId", String.valueOf(plant.pumps.getId())).param("sentFields", "[\"temp\"]").param("filterMinSeverity", "WARNING")
                    .param("conditions", "[{\"field\":\"temp\",\"op\":\"gte\",\"value\":\"80\"}]");
        }
        mvc.perform(post).andExpect(status().is3xxRedirection());
        OutboundAction saved = actionRows.findAll().stream().filter(a -> label.equals(a.getLabel())).findFirst().orElseThrow();
        assertThat(saved.getSubject()).isEqualTo(type);
        assertThat(saved.isAllRoles()).isFalse();
        assertThat(actionRows.roleIds(saved.getId())).containsExactlyInAnyOrder(roleId("SUPERVISOR"), roleId("ADMIN"));
        mvc.perform(get("/outbound-actions/" + saved.getId() + "/edit").with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString(label)));
        if (type != OutboundSubjectType.MAINTENANCE_NEED) {
            mvc.perform(get("/outbound-actions/" + saved.getId() + "/preview").with(admin())).andExpect(status().isOk())
                    .andExpect(content().string(containsString(type.eventType())));
        }
        mvc.perform(get("/outbound-actions").with(admin())).andExpect(status().isOk()).andExpect(content().string(containsString(label)));
        mvc.perform(get("/outbound-requests").param("subject", type.name()).with(admin())).andExpect(status().isOk());
        assertThat(sheet.getId()).isNotNull();
    }

    @ParameterizedTest
    @EnumSource(value = OutboundSubjectType.class, names = "MAINTENANCE_NEED", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("every catalogue row offered for a kind of record can be saved and builds")
    void everyRowBuilds(OutboundSubjectType type) throws Exception {
        FormDefinition form = form();
        LogSheet sheet = submitted(85);
        Long id = switch (type) {
            case FORM_SUBMISSION -> file(form, Map.of("place", "انبار", "amount", 3));
            case LOG_SHEET -> sheet.getId();
            case LOG_SHEET_ASSET -> entryId(sheet);
            default -> plant.assets.getFirst().getId();
        };
        List<BodyRow> rows = new ArrayList<>();
        for (OutboundCatalogue.Entry entry : OutboundCatalogue.entries()) {
            if (OutboundCatalogue.isOffered(entry.key(), type)) {
                rows.add(new BodyRow("F" + rows.size(), entry.key(), null, null, null, null, WhenEmpty.NULL, false, null));
            }
        }
        assertThat(rows).hasSizeGreaterThan(5);
        OutboundAction all = actions.create(new OutboundActionService.Form(
                shown(type, type == OutboundSubjectType.FORM_SUBMISSION ? form.getId() : null, true, false), "همه " + UUID.randomUUID(), targetId,
                true, false, Filters.none(), List.of(), OutboundBodyShape.MAPPED, new BodyMapping(rows, null), AnswerMapping.defaults(), null,
                List.of()), plant.supervisor.getId());
        assertThat(JSON.readTree(pressAs(plant.supervisor, "SUPERVISOR", type, id, all, false).getBody())).hasSize(rows.size());
    }

    @Test
    @DisplayName("a long history (R-83): the newest fifty, the one still open and a press asked for by id, and how many more there are")
    void aLongHistory() throws Exception {
        LogSheet sheet = submitted(85);
        OutboundAction open = button(shown(OutboundSubjectType.LOG_SHEET, null, true, true), Filters.none());
        OutboundRequest stillOpen = pressAs(plant.supervisor, "SUPERVISOR", OutboundSubjectType.LOG_SHEET, sheet.getId(), open, false);
        em.flush();
        String columns = "action_label, target_id, target_name, subject, log_sheet_id, source, answers, body, body_shape, mapping_version, "
                + "requested_by_user_id, attempts, next_attempt_at, updated_at";
        // Sixty finished ones of one millisecond, all newer than the open one.
        jdbc.update("INSERT INTO outbound_requests (id, state, exclusive, requested_at, " + columns + ") SELECT gen_random_uuid(), 'FAILED', false, "
                + "requested_at + 1000, " + columns + " FROM outbound_requests, generate_series(1, 60) WHERE id = ?", stillOpen.getId());
        List<UUID> order = jdbc.queryForList("SELECT id FROM outbound_requests WHERE log_sheet_id = ? AND NOT exclusive ORDER BY id DESC", UUID.class,
                sheet.getId());
        UUID unheard = order.getLast();
        em.clear();

        String path = "/api/log-sheets/" + sheet.getId() + "/actions";
        mvc.perform(get(path).with(operator(plant.reza))).andExpect(status().isOk())
                .andExpect(jsonPath("$.requests", hasSize(51)))
                .andExpect(jsonPath("$.requests[0].id").value(order.getFirst().toString()))
                .andExpect(jsonPath("$.requests[50].id").value(stillOpen.getId().toString()))
                .andExpect(jsonPath("$.buttons[0].openRequest.id").value(stillOpen.getId().toString()));
        mvc.perform(get(path).param("pressed", unheard.toString(), UUID.randomUUID().toString()).with(operator(plant.reza)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.requests", hasSize(52)))
                .andExpect(jsonPath("$.requests[*].id", org.hamcrest.Matchers.hasItem(unheard.toString())));
        // Another round's page does not show it, whoever names it.
        LogSheet elsewhere = plant.round(plant.reza);
        mvc.perform(get("/api/log-sheets/" + elsewhere.getId() + "/actions").param("pressed", unheard.toString()).with(operator(plant.reza)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.requests", hasSize(0)));

        mvc.perform(get("/log-sheets/" + sheet.getId()).with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("10 درخواست قدیمی‌تر")))
                .andExpect(content().string(containsString("61 درخواست")))
                .andExpect(content().string(containsString("/outbound-requests?subject=LOG_SHEET&amp;recordId=" + sheet.getId())));
        mvc.perform(get("/log-sheets/" + sheet.getId()).with(supervisor())).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/outbound-requests?subject"))));
    }

    // ------------------------------------------------------------------ helpers

    private LogSheet submitted(int temperature) {
        LogSheet sheet = plant.round(plant.reza);
        assertThat(plant.submit(plant.reza, plant.submission(sheet, now, null,
                plant.reading(0, Map.of("temp", temperature, "note", "محرمانه"), now - 5_000L),
                plant.reading(1, Map.of("temp", 20), now - 4_000L))).getOutcome()).isEqualTo("SUBMITTED");
        em.flush();
        em.clear();
        return plant.sheet(sheet);
    }

    private Long entryId(LogSheet sheet) {
        return plant.entry(sheet, 0).getId();
    }

    private FormDefinition form() {
        FormDefinition form = forms.create("RA-" + UUID.randomUUID().toString().substring(0, 8), "درخواست کالا", null,
                List.of(plant.unit.getId()), true);
        formFields.create(form.getId(), "place", "محل", "text", null, true, new HashMap<>(), 10);
        formFields.create(form.getId(), "amount", "تعداد", "number", null, false, new HashMap<>(), 20);
        em.flush();
        return form;
    }

    private Long file(FormDefinition form, Map<String, Object> answers) {
        return plant.as(plant.reza, "OPERATOR", () -> {
            var draft = new com.hnp.backendofflinefirst.dto.FormDraftRequest();
            draft.setFormDefinitionId(form.getId());
            draft.setReporterUnitId(plant.unit.getId());
            draft.setClientActionId("ra-d-" + UUID.randomUUID());
            draft.setFormData(answers);
            Long id = filings.upsertDraft(plant.reza.getId(), draft, ActionSource.WEB).getSubmissionId();
            FormSubmitRequest submit = new FormSubmitRequest();
            submit.setSubmissionId(id);
            submit.setClientActionId("ra-s-" + UUID.randomUUID());
            submit.setFormData(answers);
            var result = filings.submitFinal(plant.reza.getId(), submit, ActionSource.WEB);
            assertThat(result.getOutcome()).as(result.getMessage()).isEqualTo(FormSubmissionService.OUTCOME_OK);
            em.flush();
            em.clear();
            return id;
        });
    }

    private Shown shown(OutboundSubjectType type, Long formId, boolean panel, boolean tablet) {
        return new Shown(type, formId, panel, tablet, true, List.of());
    }

    private OutboundAction button(Shown shown, Filters filters) {
        return button(shown, filters, List.of(), List.of());
    }

    private OutboundAction button(Shown shown, Filters filters, List<String> sent, List<Question> questions) {
        return actions.create(new OutboundActionService.Form(shown, "دکمه " + UUID.randomUUID(), targetId, true, true, filters, questions,
                OutboundBodyShape.STANDARD, null, AnswerMapping.defaults(), null, sent), plant.supervisor.getId());
    }

    private static Filters filters(Offered offered, List<Long> categories, List<Long> templates, String minSeverity,
                                   AnswerCondition... conditions) {
        return new Filters(List.of(), List.of(), List.of(), List.of(), offered, categories, templates, List.of(), minSeverity, List.of(conditions));
    }

    private List<Long> seen(User user, String role, OutboundSubjectType type, Long recordId, boolean tablet) {
        return plant.as(user, role, () -> requests.view(type, recordId, user.getId(), tablet, true).buttons().stream()
                .map(b -> b.action().getId()).toList());
    }

    private OutboundRequest pressAs(User user, String role, OutboundSubjectType type, Long recordId, OutboundAction button, boolean tablet) {
        return plant.as(user, role, () -> requests.press(type, recordId, button.getId(), Map.of(),
                tablet ? Presser.tablet(user.getId(), UUID.randomUUID()) : Presser.panel(user.getId())));
    }

    private Long category(String name) {
        return jdbc.queryForObject("INSERT INTO log_sheet_categories (code, name, created_at, updated_at) VALUES (?, ?, ?, ?) RETURNING id",
                Long.class, "RA-" + UUID.randomUUID().toString().substring(0, 8), name, now, now);
    }

    private Long roleId(String code) {
        return roles.findByCode(code).orElseThrow().getId();
    }

    private void grant(String role, String permission) {
        jdbc.update("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r CROSS JOIN permissions p "
                + "WHERE r.code = ? AND p.code = ? ON CONFLICT DO NOTHING", role, permission);
    }

    private RequestPostProcessor signedIn(User user, String role) {
        return authentication(plant.signIn(user, role));
    }

    private RequestPostProcessor operator(User user) {
        return signedIn(user, "OPERATOR");
    }

    private RequestPostProcessor supervisor() {
        return signedIn(plant.supervisor, "SUPERVISOR");
    }

    private RequestPostProcessor admin() {
        return signedIn(plant.supervisor, "ADMIN");
    }
}
