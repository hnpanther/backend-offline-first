package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.ClientFeatures;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.dto.FormSubmitRequest;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.RoundScenario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A field that waits for another answer (roadmap §84) on every way an answer arrives: a tablet's submit
 * and progress push, the panel's dialog, a round's own questions and a form — and in the editors, which
 * may not leave a condition nobody could judge.
 */
@Transactional
class DependentFieldIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Map<String, Object> STATE = Map.of("options", List.of("روشن", "خاموش"));

    @Autowired WebApplicationContext context;
    @Autowired FieldDefinitionRepository classFields;
    @Autowired FormDefinitionService forms;
    @Autowired FormFieldService formFields;
    @Autowired FormSubmissionService filings;
    @Autowired FormSubmissionRepository filed;

    RoundScenario plant;
    MockMvc mvc;

    @BeforeEach
    void seed() {
        plant = new RoundScenario(context, 1);
        plant.field("state", "وضعیت", "select", 3, STATE);
        plant.field("reason", "علت خاموشی", "text", 4, waits("SHOW", "state", "خاموش"));
        plant.field("limited", "حد نصاب", "number", 5, Map.of("danger", Map.of("max", 10),
                "dependsOn", waits("ENABLE", "state", "روشن").get("dependsOn")));
        FieldDefinition reason = field("reason");
        reason.setRequired(true);
        classFields.saveAndFlush(reason);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // ------------------------------------------------------------------ a round

    @Test
    @DisplayName("a tablet's answer to a field nobody was asked is dropped, not refused, and raises nothing")
    void aSubmitStoresOnlyWhatWasAsked() {
        LogSheet sheet = plant.round(plant.ali);
        var result = plant.submit(plant.ali, plant.submission(sheet, System.currentTimeMillis(), null,
                plant.reading(0, Map.of("state", "خاموش", "reason", "تعمیر", "limited", "99"), System.currentTimeMillis())));

        assertThat(result.getOutcome()).isEqualTo("SUBMITTED");
        LogSheetEntry entry = plant.entry(sheet, 0);
        assertThat(entry.getFormData()).containsOnlyKeys("state", "reason");
        assertThat(entry.getMaxSeverity()).as("the answer that was not asked is no danger").isNotEqualTo("DANGER");
    }

    @Test
    @DisplayName("a required field holds the submit only while it is asked")
    void requiredOnlyWhileAsked() {
        LogSheet running = plant.round(plant.ali);
        long now = System.currentTimeMillis();
        assertThat(plant.submit(plant.ali, plant.submission(running, now, null,
                plant.reading(0, Map.of("state", "روشن"), now))).getOutcome()).isEqualTo("SUBMITTED");

        LogSheet stopped = plant.round(plant.ali);
        assertThat(plant.submit(plant.ali, plant.submission(stopped, now, null,
                plant.reading(0, Map.of("state", "خاموش"), now))).getOutcome()).isEqualTo("VALIDATION_ERROR");
        assertThat(plant.sheet(stopped).getStatus()).isEqualTo(LogSheetStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("the panel's dialog follows a changed answer, and the page says «پرسیده نشد»")
    void thePanelDialog() throws Exception {
        LogSheet sheet = plant.round(plant.ali);
        Long entry = plant.entry(sheet, 0).getId();
        String fill = mvc.perform(get("/log-sheets/" + sheet.getId() + "/fill").with(admin())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(fill).contains("field-dependencies.js");
        String detail = page(get("/log-sheets/" + sheet.getId() + "/entries/" + entry + "/editor"));
        assertThat(detail).contains("data-dependent-fields=", "data-field-cell=\"reason\"", "فقط وقتی وضعیت یکی از: خاموش");

        draft(sheet, entry, "state", "خاموش", "reason", "تعمیر", "limited", "7");
        assertThat(plant.entry(sheet, 0).getFormData()).containsOnlyKeys("state", "reason");
        // The browser still holds the old answers; only what is asked now is stored.
        draft(sheet, entry, "state", "روشن", "reason", "تعمیر", "limited", "7");
        assertThat(plant.entry(sheet, 0).getFormData()).containsOnlyKeys("state", "limited");

        assertThat(page(get("/log-sheets/" + sheet.getId()))).contains("پرسیده نشد");
    }

    @Test
    @DisplayName("a round's own questions wait for each other and hold the completion only while asked")
    void roundQuestions() {
        var state = RoundScenario.question("shift_ok", "شیفت عادی بود؟", "select", true);
        state.setValidation(Map.of("options", List.of("بله", "خیر")));
        var why = RoundScenario.question("why", "چه شد؟", "text", true);
        why.setValidation(waits("SHOW", "shift_ok", "خیر"));
        long now = System.currentTimeMillis();

        for (var c : Map.of("بله", "SUBMITTED", "خیر", "VALIDATION_ERROR").entrySet()) {
            LogSheet sheet = plant.round(plant.ali);
            plant.ask(sheet, state, why);
            LogSheet strict = plant.sheet(sheet);
            strict.setRequireRoundAnswers(true);
            var dto = plant.submission(sheet, now, Map.of("shift_ok", c.getKey()), plant.reading(0, Map.of("temp", "20"), now));
            var result = plant.submit(plant.ali, dto);
            assertThat(result.getOutcome()).as(c.getKey() + ": " + result.getError()).isEqualTo(c.getValue());
        }
    }

    @Test
    @DisplayName("a photograph uploaded before the answer that opened its field is saved waits for that save")
    void aPhotographOfAFieldThatIsNotAskedYet() throws Exception {
        plant.field("photo", "عکس", "image", 6, waits("SHOW", "state", "خاموش"));
        LogSheet sheet = plant.round(plant.ali);
        Long entry = plant.entry(sheet, 0).getId();
        draft(sheet, entry, "state", "روشن");
        String id = upload(sheet);
        assertThat(plant.entry(sheet, 0).getFormData()).as("closed without saving, nothing is left").containsOnlyKeys("state");
        draft(sheet, entry, "state", "خاموش", "reason", "تعمیر", "photo", id);
        assertThat(plant.entry(sheet, 0).getFormData()).containsKey("photo");
        String second = upload(sheet);
        assertThat(plant.entry(sheet, 0).getFormData().get("photo").toString()).contains(id, second);
    }

    // ------------------------------------------------------------------ a form

    @Test
    @DisplayName("a form: chained fields, a required one that opened, and an answer left behind")
    void aForm() {
        FormDefinition form = form();
        FormSubmitRequest closed = filing(form, Map.of("kind", "عادی", "part", "یاتاقان", "note", "x"));
        var stored = plant.as(plant.ali, "OPERATOR", () -> filings.submitFinal(plant.ali.getId(), closed, ActionSource.MOBILE,
                "layout-v1,conditional-v1"));
        assertThat(stored.getSubmissionId()).as(stored.getMessage()).isNotNull();
        assertThat(filed.findById(stored.getSubmissionId()).orElseThrow().getFormData()).containsOnlyKeys("kind");

        FormSubmitRequest open = filing(form, Map.of("kind", "خرابی"));
        var refused = plant.as(plant.ali, "OPERATOR", () -> filings.submitFinal(plant.ali.getId(), open, ActionSource.MOBILE,
                "layout-v1,conditional-v1"));
        assertThat(refused.getSubmissionId()).isNull();
        assertThat(refused.getMessage()).contains("قطعه");
    }

    @Test
    @DisplayName("an app that does not know dependent fields may not start one, and still delivers what it started")
    void anOlderApp() throws Exception {
        LogSheet sheet = plant.round(plant.ali);
        String bundle = "/api/log-sheets/" + sheet.getId() + "/bundle";
        LogSheet frozen = plant.sheet(sheet);
        frozen.setFieldDefinitionsSnapshot(classFields.findByClassId(plant.pumps.getId()).stream()
                .map(com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot::from).toList());
        mvc.perform(get(bundle).with(ali()).header(ClientFeatures.HEADER, "layout-v1")).andExpect(status().isConflict());
        mvc.perform(get(bundle).with(ali()).header(ClientFeatures.HEADER, "layout-v1,conditional-v1")).andExpect(status().isOk());

        FormDefinition form = form();
        mvc.perform(get("/api/forms").with(ali())).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + form.getId() + ")].upgradeRequired").value(true));
        String body = """
                {"formDefinitionId":%d,"reporterUnitId":%d,"localId":"%s","clientActionId":"%s","formData":{"kind":"عادی"}}"""
                .formatted(form.getId(), plant.unit.getId(), UUID.randomUUID(), UUID.randomUUID());
        MockHttpServletRequestBuilder old = post("/api/forms/submit").with(ali()).contentType(MediaType.APPLICATION_JSON).content(body);
        mvc.perform(old.header(ClientFeatures.HEADER, "layout-v1")).andExpect(status().isConflict());
        assertThat(plant.submit(plant.ali, plant.submission(sheet, System.currentTimeMillis(), null,
                plant.reading(0, Map.of("state", "روشن", "reason", "x"), System.currentTimeMillis()))).getOutcome()).isEqualTo("SUBMITTED");
    }

    // ------------------------------------------------------------------ the editors

    @Test
    @DisplayName("the class editor stores a condition, shows it again, and guards the field it reads")
    void theClassEditor() throws Exception {
        String base = "/asset-classes/" + plant.pumps.getId() + "/fields";
        mvc.perform(editor(base, "photo", "image", "SHOW",
                "[{\"field\":\"temp\",\"op\":\"severity\",\"values\":[\"DANGER\"]}]")).andExpect(flash().attributeExists("successMessage"));
        FieldDefinition photo = field("photo");
        assertThat(photo.getValidation()).containsEntry("dependsOn", Map.of("v", 1, "effect", "SHOW", "match", "ALL",
                "when", List.of(Map.of("field", "temp", "op", "severity", "values", List.of("DANGER")))));

        String page = page(get(base).param("editId", photo.getId().toString()));
        assertThat(page).contains("نمایش داده شود وقتی دما در وضعیت خطر", "answer-conditions.js",
                "{&quot;field&quot;:&quot;temp&quot;,&quot;op&quot;:&quot;severity&quot;");

        refused(editor(base, "x", "text", "SHOW", "[]"), "حداقل یک شرط");
        // A row left half-written was once stored as a rule that never applied.
        refused(editor(base, "x", "text", "SHOW", "[{\"field\":\"\",\"op\":\"\"}]"), "فیلد را انتخاب کنید");
        refused(editor(base, "x", "text", "SHOW", "[{\"field\":\"temp\",\"op\":\"\"}]"), "نوع مقایسه را انتخاب کنید");
        refused(editor(base, "x", "text", "SHOW", "[{\"field\":\"temp\",\"op\":\"gt\",\"value\":\"\"}]"), "بنویسید");
        refused(editor(base, "x", "text", "SHOW", "[{\"field\":\"gone\",\"op\":\"answered\"}]"), "پیدا نشد");
        refused(editor(base, "x", "text", "REQUIRE", "[{\"field\":\"temp\",\"op\":\"answered\"}]").param("required", "true"), "همیشه اجباری");
        refused(post(base + "/" + field("temp").getId() + "/state").param("disabled", "true"), "در شرط");
        refused(post(base + "/" + field("state").getId() + "/delete"), "در شرط");
        refused(editor(base + "/" + field("state").getId(), "state", "select", "", "").param("selectOptions", "روشن"), "«خاموش»");

        // Editing the dependent field keeps or removes its condition with the block's own choice.
        mvc.perform(editor(base + "/" + photo.getId(), "photo", "image", "", "[]")).andExpect(flash().attributeExists("successMessage"));
        assertThat(field("photo").getValidation() == null || !field("photo").getValidation().containsKey("dependsOn")).isTrue();
    }

    @Test
    @DisplayName("the form editor uses the same block and the same guard")
    void theFormEditor() throws Exception {
        FormDefinition form = form();
        String base = "/forms/" + form.getId() + "/fields";
        mvc.perform(editor(base, "extra", "text", "ENABLE", "[{\"field\":\"kind\",\"op\":\"in\",\"values\":[\"خرابی\"]}]"))
                .andExpect(flash().attributeExists("successMessage"));
        assertThat(page(get(base))).contains("فعال شود وقتی نوع یکی از: خرابی");
        Long kind = formFields.listForForm(form.getId()).stream().filter(f -> f.getKey().equals("kind")).findFirst().orElseThrow().getId();
        refused(post(base + "/" + kind + "/state").param("disabled", "true"), "در شرط");
        assertThat(page(get("/form-submissions/new").param("formId", form.getId().toString())))
                .contains("data-dependent-fields=", "data-field-cell=\"part\"");
    }

    // ------------------------------------------------------------------ helpers

    private FormDefinition form() {
        FormDefinition form = forms.create("DEP-" + UUID.randomUUID().toString().substring(0, 8), "فرم وابسته", null,
                List.of(plant.unit.getId()), true);
        formFields.create(form.getId(), "kind", "نوع", "select", null, true, Map.of("options", List.of("عادی", "خرابی")), 1, null);
        formFields.create(form.getId(), "part", "قطعه", "text", null, true, waits("SHOW", "kind", "خرابی"), 2, null);
        formFields.create(form.getId(), "note", "توضیح قطعه", "text", null, false,
                Map.of("dependsOn", Map.of("v", 1, "effect", "SHOW", "match", "ALL",
                        "when", List.of(Map.of("field", "part", "op", "answered")))), 3, null);
        return form;
    }

    private FormSubmitRequest filing(FormDefinition form, Map<String, Object> answers) {
        FormSubmitRequest request = new FormSubmitRequest();
        request.setFormDefinitionId(form.getId());
        request.setReporterUnitId(plant.unit.getId());
        request.setLocalId(UUID.randomUUID().toString());
        request.setClientActionId(UUID.randomUUID().toString());
        request.setLegacyFields(formFields.captureSnapshot(form.getId()));
        request.setFormData(answers);
        return request;
    }

    private static Map<String, Object> waits(String effect, String field, String value) {
        return Map.of("dependsOn", Map.of("v", 1, "effect", effect, "match", "ALL",
                "when", List.of(Map.of("field", field, "op", "in", "values", List.of(value)))));
    }

    private FieldDefinition field(String key) {
        return classFields.findByClassId(plant.pumps.getId()).stream().filter(f -> key.equals(f.getKey())).findFirst().orElseThrow();
    }

    private void draft(LogSheet sheet, Long entry, String... pairs) throws Exception {
        MockHttpServletRequestBuilder request = post("/log-sheets/" + sheet.getId() + "/entries/" + entry + "/draft")
                .param("fd_present_" + entry, "1").with(admin()).with(csrf());
        for (int i = 0; i < pairs.length; i += 2) {
            request.param("fd_" + entry + "_" + pairs[i], pairs[i + 1]);
        }
        mvc.perform(request).andExpect(status().isOk());
    }

    private String upload(LogSheet sheet) throws Exception {
        var image = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", image);
        String body = mvc.perform(multipart("/log-sheets/" + sheet.getId() + "/attachments")
                        .file(new MockMultipartFile("file", "shot.png", "image/png", image.toByteArray()))
                        .param("assetId", plant.assets.getFirst().getId().toString()).param("fieldKey", "photo")
                        .with(admin()).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(body, "$.id");
    }

    private MockHttpServletRequestBuilder editor(String path, String key, String type, String effect, String conditions) {
        return post(path).param("key", key).param("label", key).param("dataType", type).param("order", "9")
                .param("dependsEffect", effect).param("dependsMatch", "ALL").param("dependsConditions", conditions)
                .with(admin()).with(csrf());
    }

    private void refused(MockHttpServletRequestBuilder request, String because) throws Exception {
        mvc.perform(request.with(admin()).with(csrf())).andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("errorMessage", containsString(because)));
    }

    private String page(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(admin())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private User boss;

    private RequestPostProcessor admin() {
        if (boss == null) {
            boss = plant.user("مدیر", "ADMIN", plant.unit, true);
        }
        return authentication(plant.signIn(boss, "ADMIN"));
    }

    private RequestPostProcessor ali() {
        return authentication(plant.signIn(plant.ali, "OPERATOR"));
    }
}
