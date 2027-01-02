package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.FormSubmissionActionType;
import com.hnp.backendofflinefirst.domain.FormSubmissionListFilter;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.domain.UnitValues;
import com.hnp.backendofflinefirst.dto.FormSubmitRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitResult;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormField;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.OutboundTarget;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.FormSubmissionListRow;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.OutboundTargetRepository;
import com.hnp.backendofflinefirst.service.FormAccessService;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.service.OperationalUnitService;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionService;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.FormScenario;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A form field that names an operational unit, and what the unit it names may then see and do (V92). */
@Transactional
class UnitFieldIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired BeanFactory beans;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired FormSubmissionService filings;
    @Autowired FormSubmissionRepository filingRows;
    @Autowired FormAccessService access;
    @Autowired FormDefinitionService forms;
    @Autowired FormFieldService fields;
    @Autowired OperationalUnitService units;
    @Autowired OperationalUnitRepository unitRows;
    @Autowired OutboundActionService actions;
    @Autowired OutboundRequestService requests;
    @Autowired OutboundTargetRepository targets;

    MockMvc mvc;
    FormScenario plant;
    OperationalUnit third;
    FormDefinition form;

    @BeforeEach
    void plant() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        plant = new FormScenario(beans);
        third = plant.plant.unit(null);
        form = plant.form("اعلام خرابی");
        plant.field(form, "team", "واحد مسئول", "unit", offering(plant.others, plant.ours));
        plant.field(form, "note", "شرح", "text", null);
        forms.saveFollowUpUnitField(form.getId(), "team", fields.activeDefinitions(form.getId()));
        em.flush();
    }

    // ------------------------------------------------------------------ the answer

    @Test
    @DisplayName("the server writes the unit's code and name, and a unit the field does not offer is refused")
    void theStamp() {
        FormSubmission filing = filed(Map.of("team", Map.of("type", "unit", "unitId", plant.others.getId(), "name", "نام ساختگی"), "note", "نشتی"));
        Map<?, ?> stored = (Map<?, ?>) filing.getFormData().get("team");
        assertThat(List.of(stored.get("type"), UnitValues.idOf(stored), stored.get("code"), stored.get("name")))
                .isEqualTo(List.of("unit", plant.others.getId(), plant.others.getCode(), plant.others.getName()));
        assertThat(stored).hasSize(4);
        assertThat(filing.getFollowUpUnitId()).isEqualTo(plant.others.getId());

        assertThat(filed(Map.of("team", plant.others.getId())).getFormData().get("team")).isEqualTo(filing.getFormData().get("team"));
        for (Object wrong : List.of(third.getId(), 999_999_999L, Map.of("type", "unit", "unitId", third.getId()))) {
            FormSubmitResult refused = plant.deliver(plant.filer, form, Map.of("team", wrong));
            assertThat(refused.getOutcome()).as("%s", wrong).isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
            assertThat(refused.getMessage()).contains("واحد مسئول");
        }
        assertThat(plant.deliver(plant.filer, form, Map.of("team", "تعمیرات")).getOutcome())
                .isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
        assertThat(filed(Map.of("note", "بدون واحد")).getFollowUpUnitId()).isNull();
    }

    @Test
    @DisplayName("an old answer keeps the name the unit had, and stays valid after the author shortens the list")
    void anOldAnswerStays() throws Exception {
        FormSubmission filing = filed(Map.of("team", plant.others.getId()));
        String before = plant.others.getName();
        plant.plant.as(plant.supervisor, "SUPERVISOR", () -> filings.review(filing.getId(), plant.supervisor.getId(), ActionSource.WEB,
                FormSubmissionActionType.REOPEN, "اصلاح شرح", null));
        jdbc.update("UPDATE operational_units SET name = 'نام تازه' WHERE id = ?", plant.others.getId());
        em.clear();
        // The setting applies to filings that are submitted: while it is being corrected the other unit does not see it.
        assertThat(filingRows.findById(filing.getId()).orElseThrow().getFollowUpUnitId()).isNull();
        mvc.perform(get("/form-submissions/{id}", filing.getId()).with(as(plant.otherSupervisor, "SUPERVISOR"))).andExpect(status().is3xxRedirection());

        mvc.perform(get("/form-submissions/{id}/edit", filing.getId()).with(as(plant.supervisor, "SUPERVISOR"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"fd_team\"")));
        FormSubmitRequest again = new FormSubmitRequest();
        again.setSubmissionId(filing.getId());
        again.setClientActionId("again-" + filing.getId());
        again.setFormData(new LinkedHashMap<>(Map.of("team", String.valueOf(plant.others.getId()), "note", "اصلاح‌شده")));
        FormSubmitResult result = plant.plant.as(plant.supervisor, "SUPERVISOR",
                () -> filings.submitFinal(plant.supervisor.getId(), again, ActionSource.WEB));
        assertThat(result.getOutcome()).as(result.getMessage()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        FormSubmission saved = filingRows.findById(filing.getId()).orElseThrow();
        assertThat(((Map<?, ?>) saved.getFormData().get("team")).get("name")).isEqualTo(before);
        assertThat(saved.getFollowUpUnitId()).isEqualTo(plant.others.getId());
    }

    @Test
    @DisplayName("a field that waits for a chosen unit is judged by the unit's id, whatever it is called today")
    void aConditionOnTheUnit() {
        Map<String, Object> waits = Map.of("dependsOn", Map.of("effect", "REQUIRE",
                "when", List.of(Map.of("field", "team", "op", "in", "values", List.of(String.valueOf(plant.others.getId()))))));
        plant.field(form, "permit", "شمارهٔ مجوز", "text", waits);
        em.flush();
        jdbc.update("UPDATE operational_units SET code = 'NEW-CODE', name = 'نام تازه' WHERE id = ?", plant.others.getId());
        em.clear();
        FormSubmitResult missing = plant.deliver(plant.filer, form, Map.of("team", plant.others.getId()));
        assertThat(missing.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
        assertThat(missing.getMessage()).contains("شمارهٔ مجوز");
        filed(Map.of("team", plant.ours.getId()));
        filed(Map.of("team", plant.others.getId(), "permit", "12"));
    }

    // ------------------------------------------------------------------ who sees it

    @Test
    @DisplayName("the named unit sees the filing, in the list and by its number, and can change nothing of it")
    void theNamedUnitSees() throws Exception {
        FormSubmission filing = filed(Map.of("team", plant.others.getId(), "note", "نشتی آب"));
        FormSubmission own = filed(Map.of("team", plant.ours.getId()));

        for (User user : List.of(plant.otherOperator, plant.otherSupervisor)) {
            String role = user == plant.otherOperator ? "OPERATOR" : "SUPERVISOR";
            mvc.perform(get("/form-submissions").param("formId", "" + form.getId()).with(as(user, role))).andExpect(status().isOk())
                    .andExpect(content().string(containsString("/form-submissions/" + filing.getId() + "\"")))
                    .andExpect(content().string(not(containsString("/form-submissions/" + own.getId() + "\""))))
                    .andExpect(content().string(not(containsString("/form-submissions/new?formId=" + form.getId()))));
        }
        mvc.perform(get("/form-submissions/{id}", filing.getId()).with(as(plant.otherSupervisor, "SUPERVISOR"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("نشتی آب"))).andExpect(content().string(containsString("data-follow-up-viewer")))
                .andExpect(content().string(containsString("data-follow-up-unit")))
                .andExpect(content().string(not(containsString("data-bs-target=\"#approveModal\""))))
                .andExpect(content().string(not(containsString("data-bs-target=\"#voidModal\""))))
                .andExpect(content().string(not(containsString("data-bs-target=\"#reopenModal\""))));
        mvc.perform(get("/form-submissions/{id}", filing.getId()).with(as(plant.supervisor, "SUPERVISOR"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-bs-target=\"#approveModal\"")))
                .andExpect(content().string(not(containsString("data-follow-up-viewer"))));

        for (FormSubmissionActionType change : List.of(FormSubmissionActionType.APPROVE, FormSubmissionActionType.VOID, FormSubmissionActionType.REOPEN)) {
            assertThatThrownBy(() -> plant.plant.as(plant.otherSupervisor, "SUPERVISOR", () -> filings.review(filing.getId(),
                    plant.otherSupervisor.getId(), ActionSource.WEB, change, "دلیل", null))).as("%s", change).isInstanceOf(AccessDeniedException.class);
        }
        mvc.perform(post("/form-submissions/{id}/approve", filing.getId()).with(csrf()).with(as(plant.otherSupervisor, "SUPERVISOR")))
                .andExpect(flash().attribute("errorMessage", "این فرم برای پیگیری به واحد شما ارجاع شده است؛ تغییر آن فقط با واحد ثبت‌کننده است."));
    }

    @Test
    @DisplayName("without the setting the chosen unit sees nothing, and switching it on does not reach back")
    void theSettingDecides() {
        forms.saveFollowUpUnitField(form.getId(), "", fields.activeDefinitions(form.getId()));
        em.flush();
        FormSubmission quiet = filed(Map.of("team", plant.others.getId()));
        assertThat(quiet.getFollowUpUnitId()).isNull();
        assertThat(sees(plant.otherSupervisor, quiet)).isFalse();
        forms.saveFollowUpUnitField(form.getId(), "TEAM", fields.activeDefinitions(form.getId()));
        em.flush();
        assertThat(sees(plant.otherSupervisor, quiet)).isFalse();
        assertThat(sees(plant.otherSupervisor, filed(Map.of("team", plant.others.getId())))).isTrue();
        assertThat(sees(plant.otherSupervisor, filed(Map.of("team", plant.ours.getId())))).isFalse();
        assertThatThrownBy(() -> forms.saveFollowUpUnitField(form.getId(), "note", fields.activeDefinitions(form.getId())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("the list joins both kinds without repeating one, keeps its order and count, and filters to what was referred")
    void theList() throws Exception {
        FormSubmission one = filed(Map.of("team", plant.others.getId()));
        FormSubmission both = filed(Map.of("team", plant.ours.getId()));
        FormSubmission plain = filed(Map.of("note", "بدون واحد"));
        long at = System.currentTimeMillis();
        jdbc.update("UPDATE form_submissions SET updated_at = ? WHERE id = ?", at - 3000, one.getId());
        jdbc.update("UPDATE form_submissions SET updated_at = ? WHERE id = ?", at - 2000, both.getId());
        jdbc.update("UPDATE form_submissions SET updated_at = ? WHERE id = ?", at - 1000, plain.getId());

        assertThat(listed(plant.supervisor, false, 0, 10)).containsExactly(plain.getId(), both.getId(), one.getId());
        assertThat(listed(plant.supervisor, true, 0, 10)).containsExactly(both.getId());
        assertThat(listed(plant.otherSupervisor, false, 0, 10)).containsExactly(one.getId());
        assertThat(listed(plant.otherSupervisor, true, 0, 10)).containsExactly(one.getId());
        assertThat(listed(plant.supervisor, false, 0, 2)).containsExactly(plain.getId(), both.getId());
        assertThat(listed(plant.supervisor, false, 1, 2)).containsExactly(one.getId());
        assertThat(plant.plant.as(plant.supervisor, "SUPERVISOR", () -> filings.pageVisibleFiltered(plant.supervisor.getId(), form.getId(),
                FormSubmissionListFilter.ANY, PageRequest.of(0, 2)).getTotalElements())).isEqualTo(3);
        mvc.perform(get("/form-submissions").param("formId", "" + form.getId()).param("referred", "true").with(as(plant.otherSupervisor, "SUPERVISOR")))
                .andExpect(content().string(containsString("فقط ارجاع‌شده به واحد من"))).andExpect(content().string(containsString("referred=true")));
        mvc.perform(get("/form-submissions/export").param("formId", "" + form.getId()).param("referred", "true").with(as(plant.otherSupervisor, "SUPERVISOR")))
                .andExpect(status().isOk());
        assertThat(plant.plant.as(plant.otherOperator, "OPERATOR", () -> access.navForms(plant.otherOperator.getId()))).extracting(FormDefinition::getId).contains(form.getId());
        assertThat(plant.plant.as(plant.otherOperator, "OPERATOR", () -> access.fillableForms(plant.otherOperator.getId()))).extracting(FormDefinition::getId).doesNotContain(form.getId());
    }

    @Test
    @DisplayName("a button to another system reaches the named unit only when the button's own filter names that unit")
    void buttons() {
        OutboundTarget target = new OutboundTarget();
        target.setName("CMMS " + System.nanoTime());
        target.setUrl("http://127.0.0.1:1/in");
        target.setSigningSecret("secret");
        target.setCreatedAt(1L);
        target.setUpdatedAt(1L);
        Long targetId = targets.saveAndFlush(target).getId();
        Long everyUnit = button(targetId, List.of());
        Long theirs = button(targetId, List.of(plant.others.getId()));
        FormSubmission filing = filed(Map.of("team", plant.others.getId()));

        assertThat(buttonsFor(plant.otherSupervisor, filing)).containsExactly(theirs);
        assertThat(buttonsFor(plant.supervisor, filing)).contains(everyUnit, theirs);
        plant.plant.as(plant.otherSupervisor, "SUPERVISOR", () -> {
            var panel = OutboundRequestService.Presser.panel(plant.otherSupervisor.getId());
            assertThat(requests.press(OutboundSubjectType.FORM_SUBMISSION, filing.getId(), theirs, Map.of(), panel).getId()).isNotNull();
            assertThatThrownBy(() -> requests.press(OutboundSubjectType.FORM_SUBMISSION, filing.getId(), everyUnit, Map.of(), panel))
                    .isInstanceOf(RuntimeException.class);
        });
    }

    // ------------------------------------------------------------------ the tablet and the pages

    @Test
    @DisplayName("the tablet gets the offered units beside the fields, and an app that does not know the type is told to update")
    void theTablet() throws Exception {
        plant.field(form, "anywhere", "هر واحد", "unit", null);
        em.flush();
        String path = "/api/forms/" + form.getId();
        mvc.perform(get(path).with(as(plant.filer, "OPERATOR"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.units[?(@.id == " + third.getId() + ")]", hasSize(1)))
                .andExpect(jsonPath("$.fields[?(@.key == 'team')].validation.unitChoices[*]", hasSize(2)));
        fields.setDeleted(form.getId(), field("anywhere").getId(), true);
        em.flush();
        mvc.perform(get(path).with(as(plant.filer, "OPERATOR"))).andExpect(jsonPath("$.upgradeRequired").value(true))
                .andExpect(jsonPath("$.units", hasSize(2)));
        FormSubmitRequest old = new FormSubmitRequest();
        old.setFormDefinitionId(form.getId());
        old.setReporterUnitId(plant.ours.getId());
        old.setLocalId("old-app");
        old.setClientActionId("old-app");
        old.setLegacyFields(fields.captureSnapshot(form.getId()));
        old.setFormData(new LinkedHashMap<>(Map.of("note", "از اپ قدیمی")));
        assertThatThrownBy(() -> plant.plant.as(plant.filer, "OPERATOR", () -> filings.submitFinal(plant.filer.getId(), old, ActionSource.MOBILE,
                "layout-v1,conditional-v1"))).isInstanceOf(com.hnp.backendofflinefirst.domain.ClientUpgradeRequiredException.class);
        mvc.perform(get("/form-submissions/new").param("formId", "" + form.getId()).with(as(plant.filer, "OPERATOR"))).andExpect(status().isOk())
                .andExpect(content().string(containsString(plant.others.getName()))).andExpect(content().string(not(containsString(third.getName()))));
    }

    @Test
    @DisplayName("the editor stores the list and the equipment card's settings, and refuses a list of nothing")
    void theEditor() throws Exception {
        save("picked", "unit", "unitChoicesMode", "LIST", "unitChoiceIds", "" + third.getId());
        assertThat(field("picked").getValidation()).containsEntry("unitChoices", List.of(third.getId().intValue()));
        save("all", "unit", "unitChoicesMode", "ALL", "unitChoiceIds", "" + third.getId());
        assertThat(field("all").getValidation()).containsEntry("unitChoices", "ALL");
        save("words", "text", "unitChoicesMode", "LIST", "unitChoiceIds", "" + third.getId(), "showAssetState", "true");
        assertThat(field("words").getValidation()).satisfiesAnyOf(v -> assertThat(v).isNull(),
                v -> assertThat(v).doesNotContainKeys("unitChoices", "showAssetState"));
        save("pump", "asset", "assetCapture", "ONLINE", "showAssetState", "true");
        assertThat(field("pump").getValidation()).containsEntry("showAssetState", true).doesNotContainKey("showAssetHistory");
        posted("none", "unit", "unitChoicesMode", "LIST").andExpect(flash().attribute("errorMessage", "برای این فیلد دست‌کم یک واحد انتخاب کنید."));
        posted("gone", "unit", "unitChoicesMode", "LIST", "unitChoiceIds", "999999999")
                .andExpect(flash().attribute("errorMessage", "یکی از واحدهای انتخاب‌شده دیگر وجود ندارد."));
        mvc.perform(get("/forms/{id}/fields", form.getId()).param("editId", "" + field("picked").getId()).with(as(plant.supervisor, "ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(containsString(third.getName())))
                .andExpect(content().string(containsString("name=\"followUpUnitField\"")));
    }

    @Test
    @DisplayName("the field behind the setting stays, and so does a unit that a form offers or a filing was referred to")
    void whatMayNotBeDeleted() {
        assertThatThrownBy(() -> fields.setDeleted(form.getId(), field("team").getId(), true)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> fields.hardDelete(form.getId(), field("team").getId())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> fields.update(form.getId(), field("team").getId(), "team", "x", "text", null, false, null, 1))
                .isInstanceOf(IllegalStateException.class);
        OperationalUnit free = plant.plant.unit(null);
        plant.field(form, "other", "واحد دیگر", "unit", offering(third));
        em.flush();
        assertThatThrownBy(() -> units.delete(third.getId())).isInstanceOf(IllegalStateException.class).hasMessageContaining("named by a form");
        units.delete(free.getId());
        em.flush();
        assertThat(unitRows.existsById(free.getId())).isFalse();
    }

    // ------------------------------------------------------------------ helpers

    static Map<String, Object> offering(OperationalUnit... offered) {
        Map<String, Object> validation = new LinkedHashMap<>();
        UnitValues.applyChoices(validation, "unit", "LIST", java.util.Arrays.stream(offered).map(OperationalUnit::getId).toList());
        return validation;
    }

    private FormSubmission filed(Map<String, Object> answers) {
        FormSubmitResult result = plant.deliver(plant.filer, form, answers);
        assertThat(result.getOutcome()).as(result.getMessage()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        em.flush();
        em.clear();
        return filingRows.findById(result.getSubmissionId()).orElseThrow();
    }

    private boolean sees(User user, FormSubmission filing) {
        return plant.plant.as(user, "SUPERVISOR", () -> access.canView(user.getId(), filing));
    }

    private List<Long> listed(User user, boolean referred, int page, int size) {
        return plant.plant.as(user, "SUPERVISOR", () -> filings.pageVisibleFiltered(user.getId(), form.getId(),
                FormSubmissionListFilter.ANY.onlyReferred(referred), PageRequest.of(page, size)).map(FormSubmissionListRow::getId).getContent());
    }

    private Long button(Long targetId, List<Long> unitIds) {
        return actions.create(new OutboundActionService.Form(
                new com.hnp.backendofflinefirst.service.outbound.OutboundActionService.Shown(OutboundSubjectType.FORM_SUBMISSION, form.getId(), true, false, true, List.of()),
                "دکمه " + System.nanoTime(), targetId, true, true,
                new com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters(List.of(), unitIds, List.of(), List.of(), null, List.of(), List.of(), List.of(), null, List.of()),
                List.of(), com.hnp.backendofflinefirst.domain.OutboundBodyShape.STANDARD, null,
                com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.AnswerMapping.defaults(), null, List.of()), plant.supervisor.getId()).getId();
    }

    private List<Long> buttonsFor(User user, FormSubmission filing) {
        return plant.plant.as(user, "SUPERVISOR", () -> requests.view(OutboundSubjectType.FORM_SUBMISSION, filing.getId(), user.getId(), false, true)
                .buttons().stream().map(b -> b.action().getId()).toList());
    }

    private RequestPostProcessor as(User user, String role) {
        return authentication(plant.plant.signIn(user, role));
    }

    private FormField field(String key) {
        return fields.listForForm(form.getId()).stream().filter(f -> f.getKey().equals(key)).findFirst().orElseThrow();
    }

    private org.springframework.test.web.servlet.ResultActions posted(String key, String type, String... params) throws Exception {
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/forms/{id}/fields", form.getId()).with(csrf())
                .with(as(plant.supervisor, "ADMIN")).param("key", key).param("label", key).param("dataType", type);
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request).andExpect(status().is3xxRedirection());
    }

    private void save(String key, String type, String... params) throws Exception {
        posted(key, type, params).andExpect(flash().attributeExists("successMessage"));
        em.flush();
        em.clear();
    }
}
