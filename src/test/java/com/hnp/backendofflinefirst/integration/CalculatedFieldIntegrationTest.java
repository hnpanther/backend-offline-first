package com.hnp.backendofflinefirst.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.AssignmentType;
import com.hnp.backendofflinefirst.domain.CalculationSpec;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FieldSource;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.dto.FormDraftRequest;
import com.hnp.backendofflinefirst.dto.LogSheetBatchRequest;
import com.hnp.backendofflinefirst.dto.LogSheetDto;
import com.hnp.backendofflinefirst.dto.LogSheetEntryDto;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetField;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.UnitOperator;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.entity.UserRole;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.LocationRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRevisionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetFieldRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.RoleRepository;
import com.hnp.backendofflinefirst.repository.UnitOperatorRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.repository.UserRoleRepository;
import com.hnp.backendofflinefirst.service.AssetFieldOverrideService;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.service.IntegrationLogSheetService;
import com.hnp.backendofflinefirst.service.LogSheetGenerationService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import com.hnp.backendofflinefirst.web.CalculatedFieldForm;
import com.hnp.backendofflinefirst.web.CalculatedFieldGuard;
import com.hnp.backendofflinefirst.web.CalculationInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A calculated field (roadmap §64), end to end: the server is the only writer of its value on
 * every path a reading arrives by, a missing operand is never read as zero, the bands judge the
 * computed number, and an editor cannot leave a formula reading a field that is gone.
 *
 * <p>The fixture is a pump: discharge {@code p_out} and suction {@code p_in} are typed;
 * {@code dp = p_out − p_in} warns above 1 and is dangerous above 2; {@code kw = p_out × 1.5} is a
 * constant in a formula. The round also asks two questions and computes {@code q_total = q_a + q_b + 10}.
 */
@Transactional
class CalculatedFieldIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String PASSWORD = "op12345";
    private static final String FILL = "CAP:LOGSHEET_COMPLETE_WEB_ANY";
    private static final String COMPLETE = "POST:/log-sheets/{id}/complete";

    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserRepository userRepository;
    @Autowired RoleRepository roleRepository;
    @Autowired UserRoleRepository userRoleRepository;
    @Autowired UnitOperatorRepository unitOperatorRepository;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired OperationalUnitRepository operationalUnitRepository;
    @Autowired LocationRepository locationRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired FieldDefinitionRepository fieldDefinitionRepository;
    @Autowired LogSheetTemplateRepository templateRepository;
    @Autowired LogSheetFieldRepository logSheetFieldRepository;
    @Autowired LogSheetRepository logSheetRepository;
    @Autowired LogSheetEntryRepository logSheetEntryRepository;
    @Autowired LogSheetEntryRevisionRepository entryRevisionRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired LogSheetGenerationService generationService;
    @Autowired AssetFieldOverrideService fieldOverrideService;
    @Autowired IntegrationLogSheetService integrationLogSheetService;
    @Autowired FormDefinitionService formDefinitionService;
    @Autowired FormFieldService formFieldService;
    @Autowired FormSubmissionService formSubmissionService;
    @Autowired FormSubmissionRepository formSubmissionRepository;
    @Autowired com.hnp.backendofflinefirst.repository.LogSheetVoidSubmissionRepository voidSubmissionRepository;
    @Autowired com.hnp.backendofflinefirst.service.LogSheetVoidSubmissionViewService voidSubmissionViewService;
    @Autowired com.hnp.backendofflinefirst.service.LogSheetAssignmentService assignmentService;
    @Autowired com.hnp.backendofflinefirst.service.AssetFieldQueryService assetFieldQueryService;
    @Autowired com.hnp.backendofflinefirst.service.ParameterSampleHistory parameterSampleHistory;
    @Autowired com.hnp.backendofflinefirst.repository.UnitSupervisorRepository unitSupervisorRepository;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // ── the tablet ─────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a final submit stores the server's value, discards the client's, and judges the band on it")
    void mobileSubmitIsStampedAndJudged() throws Exception {
        Fixture f = seed();

        Map<String, Object> readings = new HashMap<>();
        readings.put("p_out", "7.25");
        readings.put("p_in", "4.75");
        readings.put("dp", "0.1");                       // an invented value: must not survive
        readings.put("kw", Map.of("type", "calculated", "value", "1", "state", "OK"));
        mockMvc.perform(submit(f, readings, Map.of("q_a", "1", "q_b", "2.5", "q_total", "0")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].outcome").value("SUBMITTED"));

        LogSheetEntry entry = entry(f);
        assertThat(entry.getFormData().get("dp")).isEqualTo(stamp("2.50", f.dpHash()));
        assertThat(entry.getFormData().get("kw")).isEqualTo(stamp("10.9", f.kwHash()));
        assertThat(entry.getMaxSeverity()).as("2.50 is above the danger maximum 2").isEqualTo("DANGER");

        LogSheet sheet = logSheetRepository.findById(f.sheetId()).orElseThrow();
        assertThat(sheet.getStatus()).isEqualTo(LogSheetStatus.SUBMITTED);
        assertThat(sheet.getSheetFormData().get("q_total"))
                .as("a round question computes too, a constant included")
                .isEqualTo(stamp("13.50", f.questionHash()));

        String record = objectMapper.writeValueAsString(integrationLogSheetService.findDetail(f.sheetId()).orElseThrow());
        assertThat(record).as("the integration record carries the typed value")
                .contains("\"type\":\"calculated\"").contains("\"value\":\"2.50\"").doesNotContain("\"0.1\"");
    }

    @Test
    @DisplayName("late, kept, extended, re-sent: the kept record shows the computed value, the round stores it")
    void aLateCompletionIsKeptThenExtendedAndResent() throws Exception {
        Fixture f = seed();
        LogSheet sheet = logSheetRepository.findById(f.sheetId()).orElseThrow();
        sheet.setDueAt(System.currentTimeMillis() - 60_000L);
        logSheetRepository.saveAndFlush(sheet);

        Map<String, Object> readings = new HashMap<>();
        readings.put("p_out", "7.25");
        readings.put("p_in", "4.75");
        readings.put("dp", "999");                       // an old build's text box: never the value
        mockMvc.perform(submit(f, readings, Map.of()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].outcome").value("EXPIRED"))
                .andExpect(jsonPath("$[0].kept").value(true));
        assertThat(entry(f).getFormData()).as("refused work writes nothing to the round").isEmpty();

        LogSheetVoidSubmission kept = voidSubmissionRepository.findByLogSheetId(f.sheetId()).get(0);
        String shown = objectMapper.writeValueAsString(voidSubmissionViewService.toRows(kept));
        assertThat(shown).as("the reviewer sees the server's arithmetic on what was sent, not the device's text")
                .contains("\"value\":\"2.50\"").doesNotContain("\"value\":\"999");

        User supervisor = user(sheet.getOperationalUnitId(), "calc-sv-" + System.nanoTime(), "SUPERVISOR");
        com.hnp.backendofflinefirst.entity.UnitSupervisor link = new com.hnp.backendofflinefirst.entity.UnitSupervisor();
        link.setUserId(supervisor.getId());
        link.setUnitId(sheet.getOperationalUnitId());
        unitSupervisorRepository.saveAndFlush(link);
        assignmentService.extend(f.sheetId(), supervisor.getId(), System.currentTimeMillis() + 3_600_000L, ActionSource.WEB);
        assertThat(logSheetRepository.findById(f.sheetId()).orElseThrow().getStatus()).isEqualTo(LogSheetStatus.IN_PROGRESS);

        mockMvc.perform(submit(f, readings, Map.of()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].outcome").value("SUBMITTED"));
        assertThat(entry(f).getFormData().get("dp")).isEqualTo(stamp("2.50", f.dpHash()));
        assertThat(entry(f).getFormData().get("p_out")).isEqualTo("7.25");
    }

    @Test
    @DisplayName("a form line never offers a calculated parameter, and a previous reading shows its number")
    void aFormLineCannotTypeACalculatedValue() throws Exception {
        Fixture f = seed();
        assertThat(assetFieldQueryService.parametersOfAsset(f.assetId()))
                .extracting(com.hnp.backendofflinefirst.service.AssetFieldQueryService.ClassParameter::key)
                .as("a line row has no operands — the value could only be typed")
                .contains("p_out", "p_in").doesNotContain("dp", "kw");

        Map<String, Object> computed = stamp("2.50", f.dpHash());
        Map<String, Object> unavailable = Map.of("type", "calculated", "state", "UNAVAILABLE",
                "reason", "MISSING_OPERAND", "formulaHash", f.dpHash());
        assertThat(parameterSampleHistory.displayValues(objectMapper.writeValueAsString(
                Map.of("p_out", "7.25", "dp", computed))))
                .containsEntry("dp", "2.50");
        assertThat(parameterSampleHistory.displayValues(objectMapper.writeValueAsString(
                Map.of("p_out", "7.25", "dp", unavailable))))
                .doesNotContainKey("dp");
    }

    @Test
    @DisplayName("a missing operand is UNAVAILABLE — never zero, never a breach")
    void aMissingOperandIsNotZero() throws Exception {
        Fixture f = seed();

        mockMvc.perform(submit(f, Map.of("p_out", "9"), Map.of()))
                .andExpect(jsonPath("$[0].outcome").value("SUBMITTED"));

        LogSheetEntry entry = entry(f);
        @SuppressWarnings("unchecked")
        Map<String, Object> dp = (Map<String, Object>) entry.getFormData().get("dp");
        assertThat(dp).containsEntry("state", "UNAVAILABLE").containsEntry("reason", "MISSING_OPERAND")
                .doesNotContainKey("value");
        assertThat(entry.getFormData().get("kw")).isEqualTo(stamp("13.5", f.kwHash()));
        assertThat(entry.getMaxSeverity()).isNotIn("WARNING", "DANGER");
    }

    @Test
    @DisplayName("a progress push is stamped the same way")
    void progressPushIsStamped() throws Exception {
        Fixture f = seed();

        JsonNode result = progress(f, Map.of("p_out", "5.2", "p_in", "4.35", "dp", "77"));
        assertThat(result.get("outcome").asText()).isEqualTo("SAVED");
        assertThat(entry(f).getFormData().get("dp")).isEqualTo(stamp("0.85", f.dpHash()));
    }

    // ── the panel ──────────────────────────────────────────────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE, "GET:/log-sheets/{id}/fill", "GET:/log-sheets/{id}"})
    @DisplayName("the dialog recomputes from what it posts, an unchanged save writes no revision, and the page shows the value")
    void webDialogIsStampedAndAnUnchangedSaveIsNotARevision() throws Exception {
        Fixture f = seed();
        Long entryId = entry(f).getId();

        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/log-sheets/{id}/entries/{entryId}/draft", f.sheetId(), entryId)
                            .param("fd_" + entryId + "_p_out", "5.5")
                            .param("fd_" + entryId + "_p_in", "5")
                            .param("fd_" + entryId + "_dp", "123")
                            .with(csrf()))
                    .andExpect(status().isOk());
        }
        assertThat(entry(f).getFormData().get("dp")).isEqualTo(stamp("0.50", f.dpHash()));
        assertThat(entryRevisionRepository.countByLogSheetId(f.sheetId()))
                .as("the same answers stamp the same bytes").isZero();

        mockMvc.perform(post("/log-sheets/{id}/entries/{entryId}/draft", f.sheetId(), entryId)
                        .param("fd_" + entryId + "_p_out", "6.5")
                        .param("fd_" + entryId + "_p_in", "5")
                        .with(csrf()))
                .andExpect(status().isOk());
        assertThat(entry(f).getFormData().get("dp")).isEqualTo(stamp("1.50", f.dpHash()));
        assertThat(entry(f).getMaxSeverity()).isEqualTo("WARNING");
        assertThat(entryRevisionRepository.countByLogSheetId(f.sheetId())).isEqualTo(1);

        String html = mockMvc.perform(get("/log-sheets/{id}/fill", f.sheetId()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("fill-calculated").contains(">1.50<")
                .as("nothing is posted for a calculated field").doesNotContain("name=\"fd_" + entryId + "_dp\"");
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {
            "GET:/asset-classes/{classId}/fields", "POST:/asset-classes/{classId}/fields",
            "POST:/asset-classes/{classId}/fields/{fieldId}", "POST:/asset-classes/{classId}/fields/{fieldId}/state",
            "POST:/asset-classes/{classId}/fields/{fieldId}/delete"})
    @DisplayName("the class editor stores a formula with a constant, and refuses one the server could not compute")
    void classEditorStoresAndRefuses() throws Exception {
        AssetClass c = saveClass();
        FieldDefinition flow = classField(c.getId(), "flow", "number", null, 1);
        classField(c.getId(), "note", "text", null, 2);

        mockMvc.perform(calculated(c.getId(), "density_x", "multiply", "3", false, "flow", "#const")
                        .param("calcConstant", "", "0.998")
                        .param("warningMax", "10"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("successMessage"));
        FieldDefinition stored = fieldDefinitionRepository.findByClassIdOrderByIdDesc(c.getId()).get(0);
        assertThat(stored.getDataType()).isEqualTo("calculated");
        assertThat(stored.getValidation().get("calculation")).isEqualTo(Map.of("v", 1, "op", "multiply", "scale", 3,
                "operands", List.of(Map.of("field", "flow"), Map.of("const", "0.998"))));
        assertThat(stored.getValidation()).containsKey("warning")
                .as("no entry limit, rate or scan for a value nobody types").doesNotContainKeys("entryRange", "scan");

        assertRefused(calculated(c.getId(), "r1", "sum", "2", true, "flow", "#const").param("calcConstant", "", "1"),
                "فیلد محاسباتی اجباری نمی‌شود؛ سرور مقدارش را حساب می‌کند.");
        assertRefused(calculated(c.getId(), "r2", "sum", "2", false, "flow", "note"),
                "فرمول فقط فیلد عددی می‌پذیرد: note");
        assertRefused(calculated(c.getId(), "r3", "sum", "2", false, "r3", "flow"),
                "فیلد محاسباتی نمی‌تواند از خودش استفاده کند.");
        assertRefused(calculated(c.getId(), "r4", "sum", "2", false, "#const", "#const").param("calcConstant", "1", "2"),
                "فرمول دست‌کم یک فیلد لازم دارد؛ فقط عدد ثابت قرائت نیست.");
        assertRefused(calculated(c.getId(), "r5", "sum", "2", false, "flow", "ghost"), "فیلد فرمول پیدا نشد: ghost");
        assertRefused(calculated(c.getId(), "r6", "divide", "2", false, "flow", "flow", "flow"),
                "تفریق و تقسیم دقیقاً دو ورودی می‌گیرند.");
        assertRefused(calculated(c.getId(), "r7", "sum", "9", false, "flow", "flow"),
                "تعداد رقم اعشار باید بین ۰ و ۶ باشد.");
        assertRefused(calculated(c.getId(), "r8", "sum", "2", false, "flow", "#const").param("calcConstant", "", "1e9"),
                "عدد ثابت باید عددی با حداکثر ۱۵ رقم و ۶ رقم اعشار باشد.");
        assertThat(fieldDefinitionRepository.findByClassIdOrderByIdDesc(c.getId())).hasSize(3);

        // The operand cannot go while the formula reads it — not renamed, retyped, disabled or deleted.
        String used = "این فیلد در فرمول یک فیلد محاسباتی به کار رفته است: density_x";
        assertRefused(post("/asset-classes/{classId}/fields/{fieldId}", c.getId(), flow.getId())
                .param("key", "flow2").param("label", "flow").param("dataType", "number").param("order", "1")
                .with(csrf()), used);
        assertRefused(post("/asset-classes/{classId}/fields/{fieldId}", c.getId(), flow.getId())
                .param("key", "flow").param("label", "flow").param("dataType", "text").param("order", "1")
                .with(csrf()), used);
        assertRefused(post("/asset-classes/{classId}/fields/{fieldId}/state", c.getId(), flow.getId())
                .param("disabled", "true").with(csrf()), used);
        assertRefused(post("/asset-classes/{classId}/fields/{fieldId}/delete", c.getId(), flow.getId())
                .with(csrf()), used);
        FieldDefinition kept = fieldDefinitionRepository.findById(flow.getId()).orElseThrow();
        assertThat(kept.getKey()).isEqualTo("flow");
        assertThat(kept.isDeleted()).isFalse();

        // Editing the operand without changing its key or type is fine.
        mockMvc.perform(post("/asset-classes/{classId}/fields/{fieldId}", c.getId(), flow.getId())
                        .param("key", "flow").param("label", "دبی").param("dataType", "number").param("order", "1")
                        .with(csrf()))
                .andExpect(flash().attributeExists("successMessage"));

        String html = mockMvc.perform(get("/asset-classes/{classId}/fields", c.getId())
                        .param("editId", String.valueOf(stored.getId())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("calculation-block").contains("value=\"0.998\"").contains("محاسباتی (فرمول)");
    }

    @Test
    @DisplayName("one asset cannot add a calculated parameter of its own")
    void anAssetCannotAddACalculatedField() {
        Fixture f = seed();
        Map<String, Object> own = new LinkedHashMap<>();
        own.put("label", "Own");
        own.put("dataType", "calculated");
        assertThatThrownBy(() -> fieldOverrideService.save(f.assetId(), FieldSource.FULL, Map.of("own_calc", own)))
                .hasMessageContaining("belongs to the class");
    }

    // ── a form ─────────────────────────────────────────────────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {com.hnp.backendofflinefirst.security.Capabilities.SCOPE_PLANT_WIDE})
    @DisplayName("a form filing is stamped by the server and the client's value is discarded")
    void aFormFilingIsStamped() {
        OperationalUnit unit = saveUnit();
        FormDefinition form = formDefinitionService.create(
                "CALC-" + UUID.randomUUID().toString().substring(0, 8), "فرم محاسباتی", null, List.of(unit.getId()), true);
        formFieldService.create(form.getId(), "length", "طول", "number", "m", false, Map.of(), 1, null);
        formFieldService.create(form.getId(), "width", "عرض", "number", "m", false, Map.of(), 2, null);
        Map<String, Object> area = FieldValidationSupport.withCalculation(null, "calculated",
                CalculationSpec.parse(Map.of("op", "multiply", "scale", 2, "operands", List.of("length", "width"))));
        formFieldService.create(form.getId(), "area", "مساحت", "calculated", "m2", false, area, 3, null);
        List<FieldDefinitionSnapshot> openedWith = formFieldService.captureSnapshot(form.getId());

        FormDraftRequest draft = new FormDraftRequest();
        draft.setFormDefinitionId(form.getId());
        draft.setReporterUnitId(unit.getId());
        draft.setLegacyFields(openedWith);
        draft.setLocalId("calc-" + UUID.randomUUID());
        draft.setFormData(Map.of("length", "2.5", "width", "4", "area", "1"));
        var saved = formSubmissionService.upsertDraft(1L, draft, ActionSource.WEB);
        assertThat(saved.getSubmissionId()).as(String.valueOf(saved)).isNotNull();

        Map<String, Object> stored = formSubmissionRepository.findById(saved.getSubmissionId()).orElseThrow().getFormData();
        @SuppressWarnings("unchecked")
        Map<String, Object> value = (Map<String, Object>) stored.get("area");
        assertThat(value).containsEntry("type", "calculated").containsEntry("value", "10.00").containsEntry("state", "OK");
    }

    // ── helpers ────────────────────────────────────────────────────────────────────────────

    /** Roadmap §85: average(p1, 2) of group 1, two answers enough, times a constant — posted, stored, shown again. */
    @Test
    void theEditorStoresAGroupAndRefusesOneNobodyUses() {
        CalculationInput input = new CalculationInput();
        input.setCalcOp("multiply");
        input.setCalcScale("1");
        input.setCalcOperand(List.of("#g2", "#const", ""));
        input.setCalcConstant(List.of("", "1.5", ""));
        input.setCalcGroupOp(List.of("sum", "average", "sum"));
        List<String> inner = new java.util.ArrayList<>(java.util.Collections.nCopies(24, ""));
        inner.set(8, "t1");
        inner.set(10, "t2");
        input.setCalcGroupOperand(inner);
        input.setCalcGroupConstant(java.util.Collections.nCopies(24, ""));
        input.setCalcSkipEmpty(List.of("top", "g2"));
        input.setCalcMinAnswered(List.of("", "", "1", ""));
        List<CalculatedFieldGuard.Field> siblings = List.of(
                new CalculatedFieldGuard.Field(1L, "t1", "دما ۱", "number", false, null),
                new CalculatedFieldGuard.Field(2L, "t2", "دما ۲", "number", false, null));

        Map<String, Object> stored = CalculatedFieldForm.apply(null, "calculated", false, input, "load", siblings);
        assertThat(CalculatedFieldForm.op(stored)).isEqualTo("multiply");
        assertThat(CalculatedFieldForm.rows(stored).get(0)).containsEntry("operand", "#g1");
        assertThat(CalculatedFieldForm.minAnswered(stored)).as("a product leaves nothing out; the hidden tick is dropped").isNull();
        CalculatedFieldForm.GroupView group = CalculatedFieldForm.groups(stored).get(0);
        assertThat(group.op()).isEqualTo("average");
        assertThat(group.minAnswered()).isEqualTo(1);
        assertThat(group.rows()).hasSize(8).extracting(r -> r.get("operand")).startsWith("t1", "t2", "");
        CalculatedFieldGuard.Field owner = new CalculatedFieldGuard.Field(3L, "load", "بار", "calculated", false, stored);
        assertThatThrownBy(() -> CalculatedFieldGuard.assertUnused(siblings.get(1), List.of(owner)))
                .as("a field inside a group is an operand too").hasMessageContaining("بار");

        inner.set(0, "t1");
        assertThatThrownBy(() -> CalculatedFieldForm.apply(null, "calculated", false, input, "load", siblings))
                .hasMessageContaining("not used");
    }

    private void assertRefused(MockHttpServletRequestBuilder request, String message) throws Exception {
        mockMvc.perform(request)
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("errorMessage", message));
    }

    private MockHttpServletRequestBuilder calculated(Long classId, String key, String op, String scale,
                                                     boolean required, String... operands) {
        MockHttpServletRequestBuilder b = post("/asset-classes/{classId}/fields", classId)
                .param("key", key).param("label", key).param("dataType", "calculated").param("order", "5")
                .param("calcOp", op).param("calcScale", scale)
                .param("calcOperand", operands)
                .with(csrf());
        if (required) b.param("required", "true");
        return b;
    }

    private static Map<String, Object> stamp(String value, String hash) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "calculated");
        m.put("value", value);
        m.put("state", "OK");
        m.put("formulaHash", hash);
        return m;
    }

    private LogSheetEntry entry(Fixture f) {
        return logSheetEntryRepository.findByLogSheetId(f.sheetId()).get(0);
    }

    private MockHttpServletRequestBuilder submit(Fixture f, Map<String, Object> readings,
                                                 Map<String, Object> questions) throws Exception {
        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(f.sheetId());
        dto.setLocalId("local-" + UUID.randomUUID());
        dto.setCompletedAt(System.currentTimeMillis());
        dto.setClientActionId("client-" + UUID.randomUUID());
        LogSheetEntryDto e = new LogSheetEntryDto();
        e.setAssetId(f.assetId());
        e.setFormData(readings);
        dto.setEntries(List.of(e));
        if (!questions.isEmpty()) dto.setSheetFormData(questions);
        LogSheetBatchRequest request = new LogSheetBatchRequest();
        request.setLogSheets(List.of(dto));
        return post("/api/log-sheets/batch")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(f))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request));
    }

    private JsonNode progress(Fixture f, Map<String, Object> formData) throws Exception {
        String body = """
                {"logSheets":[{"serverId":%d,"localId":"local-1","operatorName":"Op","entries":[{"assetId":%d,"formData":%s}]}]}
                """.formatted(f.sheetId(), f.assetId(), objectMapper.writeValueAsString(formData));
        MvcResult result = mockMvc.perform(post("/api/log-sheets/progress")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(f))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get(0);
    }

    private String token(Fixture f) throws Exception {
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", f.operatorUsername(), "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(login.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private record Fixture(Long sheetId, Long assetId, String operatorUsername,
                           String dpHash, String kwHash, String questionHash) {}

    private Fixture seed() {
        long now = System.currentTimeMillis();
        long nano = System.nanoTime();
        OperationalUnit unit = saveUnit();

        Location location = new Location();
        location.setCode("CALC-LOC-" + nano);
        location.setName("Calc Hall");
        location.setCreatedAt(now);
        location.setUpdatedAt(now);
        location = locationRepository.saveAndFlush(location);

        AssetClass assetClass = saveClass();
        classField(assetClass.getId(), "p_out", "number", null, 1);
        classField(assetClass.getId(), "p_in", "number", null, 2);
        Map<String, Object> dpValidation = FieldValidationSupport.withCalculation(
                FieldValidationSupport.build("calculated", null, null, 1.0, null, 2.0, null, null),
                "calculated", CalculationSpec.parse(Map.of("op", "subtract", "scale", 2,
                        "operands", List.of("p_out", "p_in"))));
        FieldDefinition dp = classField(assetClass.getId(), "dp", "calculated", dpValidation, 3);
        FieldDefinition kw = classField(assetClass.getId(), "kw", "calculated",
                FieldValidationSupport.withCalculation(null, "calculated", CalculationSpec.parse(Map.of(
                        "op", "multiply", "scale", 1,
                        "operands", List.of(Map.of("field", "p_out"), Map.of("const", "1.5"))))), 4);

        SubFunction subFunction = new SubFunction();
        subFunction.setCode("CALC-SF-" + nano);
        subFunction.setName("Calc Sub");
        subFunction.setTag("NFC-CALC-" + nano);
        subFunction.setCreatedAt(now);
        subFunction.setUpdatedAt(now);
        hierarchyService.applySubFunctionParent(subFunction, AssetHierarchyService.SCOPE_LOCATION, location.getId());
        subFunction = hierarchyService.saveSubFunction(subFunction);

        AssetEntry asset = new AssetEntry();
        asset.setAssetCode("CALC-A-" + nano);
        asset.setAssetName("Pump");
        asset.setClassId(assetClass.getId());
        asset.setSubFunctionId(subFunction.getId());
        asset.setCreatedAt(now);
        asset.setUpdatedAt(now);
        Long assetId = assetEntryRepository.saveAndFlush(asset).getId();

        LogSheetTemplate template = new LogSheetTemplate();
        template.setName("Calc Template " + nano);
        template.setScopeType(AssetHierarchyService.SCOPE_LOCATION);
        template.setScopeId(location.getId());
        template.setClassId(assetClass.getId());
        template.setOperationalUnitId(unit.getId());
        template.setGenerationMode(GenerationMode.MANUAL);
        template.setScheduleActive(false);
        template.setActive(true);
        template.setCreatedAt(now);
        template.setUpdatedAt(now);
        template = templateRepository.saveAndFlush(template);

        question(template.getId(), "q_a", "number", null, 1);
        question(template.getId(), "q_b", "number", null, 2);
        LogSheetField total = question(template.getId(), "q_total", "calculated",
                FieldValidationSupport.withCalculation(null, "calculated", CalculationSpec.parse(Map.of(
                        "op", "sum", "operands", List.of("q_a", "q_b", Map.of("const", "10"))))), 3);

        LogSheet sheet = generationService.generateFromTemplate(template, GenerationMode.MANUAL, null, now);
        User operator = operator(unit.getId(), nano);
        sheet.setAssigneeUserId(operator.getId());
        sheet.setAssignmentType(AssignmentType.SUPERVISOR_ASSIGNED);
        sheet.setAssignedAt(now);
        sheet.setDueAt(now + 3_600_000L);
        sheet.setStatus(LogSheetStatus.IN_PROGRESS);
        logSheetRepository.saveAndFlush(sheet);
        assertThat(logSheetEntryRepository.findByLogSheetId(sheet.getId())).hasSize(1);

        return new Fixture(sheet.getId(), assetId, operator.getUsername(),
                CalculationSpec.of(dp).hash(), CalculationSpec.of(kw).hash(),
                CalculationSpec.parse(total.getValidation().get("calculation")).hash());
    }

    private AssetClass saveClass() {
        AssetClass assetClass = new AssetClass();
        assetClass.setName("Calc " + UUID.randomUUID());
        assetClass.setCreatedAt(System.currentTimeMillis());
        assetClass.setUpdatedAt(System.currentTimeMillis());
        return assetClassRepository.saveAndFlush(assetClass);
    }

    private OperationalUnit saveUnit() {
        OperationalUnit unit = new OperationalUnit();
        unit.setCode("CALC-" + UUID.randomUUID().toString().substring(0, 8));
        unit.setName("واحد محاسبه");
        unit.setCreatedAt(System.currentTimeMillis());
        unit.setUpdatedAt(System.currentTimeMillis());
        return operationalUnitRepository.saveAndFlush(unit);
    }

    private FieldDefinition classField(Long classId, String key, String type, Map<String, Object> validation, int order) {
        long now = System.currentTimeMillis();
        FieldDefinition d = new FieldDefinition();
        d.setClassId(classId);
        d.setKey(key);
        d.setLabel(key);
        d.setDataType(type);
        d.setRequired(false);
        d.setOrder(order);
        d.setValidation(validation);
        d.setVersion(1);
        d.setCreatedAt(now);
        d.setUpdatedAt(now);
        return fieldDefinitionRepository.saveAndFlush(d);
    }

    private LogSheetField question(Long templateId, String key, String type, Map<String, Object> validation, int order) {
        long now = System.currentTimeMillis();
        LogSheetField q = new LogSheetField();
        q.setTemplateId(templateId);
        q.setKey(key);
        q.setLabel(key);
        q.setDataType(type);
        q.setOrder(order);
        q.setValidation(validation);
        q.setVersion(1);
        q.setDeleted(false);
        q.setCreatedAt(now);
        q.setUpdatedAt(now);
        return logSheetFieldRepository.saveAndFlush(q);
    }

    private User operator(Long unitId, long nano) {
        return user(unitId, "calc-op-" + nano, "OPERATOR");
    }

    private User user(Long unitId, String username, String roleCode) {
        long now = System.currentTimeMillis();
        User user = new User();
        user.setUsername(username);
        user.setPersonnelCode("PC-" + UUID.randomUUID());
        user.setFullName("Calc Operator");
        user.setPasswordHash(passwordEncoder.encode(PASSWORD));
        user.setActive(true);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        user = userRepository.saveAndFlush(user);

        UserRole userRole = new UserRole();
        userRole.setUserId(user.getId());
        userRole.setRoleId(roleRepository.findByCode(roleCode).orElseThrow().getId());
        userRoleRepository.save(userRole);

        UnitOperator link = new UnitOperator();
        link.setUnitId(unitId);
        link.setUserId(user.getId());
        unitOperatorRepository.save(link);
        return user;
    }
}
