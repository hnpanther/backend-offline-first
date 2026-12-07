package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.dto.FormDraftRequest;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.service.ExcelExportService;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSchemaService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A field hint is plain text beside the control. It is frozen with the definition a filing
 * already opened, and a later edit is a new version for the next filing only.
 */
@Transactional
@WithAppUser(roles = "ADMIN", authorities = {
        "GET:/asset-classes/{classId}/fields",
        "POST:/asset-classes/{classId}/fields",
        "POST:/asset-classes/{classId}/fields/{fieldId}",
        "GET:/forms/{id}/fields",
        "POST:/forms/{id}/fields",
        "POST:/forms/{id}/fields/{fieldId}",
        "POST:/form-submissions/draft",
        "GET:/form-submissions/{id}",
        Capabilities.SCOPE_PLANT_WIDE
})
class FieldHelpTextIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired FieldDefinitionRepository fieldDefinitionRepository;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired FormDefinitionService formDefinitionService;
    @Autowired FormFieldService formFieldService;
    @Autowired FormSchemaService formSchemaService;
    @Autowired FormSubmissionService formSubmissionService;
    @Autowired FormSubmissionRepository formSubmissionRepository;
    @Autowired ExcelExportService excelExportService;
    @Autowired JdbcTemplate jdbc;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void aClassFieldKeepsPersianLineBreaksClearsABlankAndRefusesAnOverlongHint() throws Exception {
        AssetClass assetClass = saveClass();
        String hint = "روی گیج بعد از شیر خروجی بخوانید\nواحد bar";
        mockMvc.perform(post("/asset-classes/{classId}/fields", assetClass.getId())
                        .param("key", "pressure").param("label", "فشار خروجی").param("dataType", "number")
                        .param("order", "1").param("helpText", "  " + hint + "  ")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("successMessage"));
        FieldDefinition stored = fieldDefinitionRepository.findByClassIdOrderByIdDesc(assetClass.getId()).get(0);
        assertThat(stored.getHelpText()).isEqualTo(hint);

        String html = mockMvc.perform(get("/asset-classes/{classId}/fields", assetClass.getId())
                        .param("editId", String.valueOf(stored.getId())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("روی گیج بعد از شیر خروجی بخوانید").contains("field-help.js");

        mockMvc.perform(post("/asset-classes/{classId}/fields/{fieldId}", assetClass.getId(), stored.getId())
                        .param("key", "pressure").param("label", "فشار خروجی").param("dataType", "number")
                        .param("order", "1").param("helpText", "   ")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(fieldDefinitionRepository.findById(stored.getId()).orElseThrow().getHelpText()).isNull();

        mockMvc.perform(post("/asset-classes/{classId}/fields/{fieldId}", assetClass.getId(), stored.getId())
                        .param("key", "pressure").param("label", "فشار خروجی").param("dataType", "number")
                        .param("order", "1").param("helpText", "ن".repeat(501))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("errorMessage", "راهنمای فیلد بلندتر از ۵۰۰ نویسه است."));
        assertThat(fieldDefinitionRepository.findById(stored.getId()).orElseThrow().getHelpText()).isNull();
    }

    @Test
    void theExportAppendsTheHintAndLeavesTheEarlierColumnsWhereTheyWere() throws Exception {
        AssetClass assetClass = saveClass();
        FieldDefinition field = new FieldDefinition();
        field.setClassId(assetClass.getId());
        field.setKey("pressure");
        field.setLabel("فشار");
        field.setDataType("number");
        field.setUnit("bar");
        field.setRequired(true);
        field.setHelpText("روی گیج");
        field.setOrder(1);
        field.setCreatedAt(System.currentTimeMillis());
        field.setUpdatedAt(System.currentTimeMillis());
        fieldDefinitionRepository.saveAndFlush(field);

        MockHttpServletResponse response = new MockHttpServletResponse();
        excelExportService.exportFieldDefinitions(assetClass.getId(), response);
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            Row header = book.getSheetAt(0).getRow(0);
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("id");
            assertThat(header.getCell(2).getStringCellValue()).isEqualTo("key");
            assertThat(header.getCell(5).getStringCellValue()).isEqualTo("unit");
            assertThat(header.getCell(6).getStringCellValue()).isEqualTo("required");
            assertThat(header.getCell(7).getStringCellValue()).isEqualTo("helpText");
            Row data = book.getSheetAt(0).getRow(1);
            assertThat(data.getCell(2).getStringCellValue()).isEqualTo("pressure");
            assertThat(data.getCell(5).getStringCellValue()).isEqualTo("bar");
            assertThat(data.getCell(6).getStringCellValue()).isEqualTo("true");
            assertThat(data.getCell(7).getStringCellValue()).isEqualTo("روی گیج");
        }
    }

    @Test
    void aFilingKeepsTheHintItOpenedWithAndHtmlIsShownAsText() throws Exception {
        OperationalUnit unit = saveUnit();
        FormDefinition form = formDefinitionService.create(
                "HINT-" + UUID.randomUUID().toString().substring(0, 8),
                "فرم راهنما", null, List.of(unit.getId()), true);
        var field = formFieldService.create(form.getId(), "pressure", "فشار خروجی", "text", "bar",
                false, Map.of(), 1, "<b>نخوانید</b>\nروی گیج");
        assertThat(field.getHelpText()).isEqualTo("<b>نخوانید</b>\nروی گیج");

        List<FieldDefinitionSnapshot> openedWith = formFieldService.captureSnapshot(form.getId());
        Long firstVersion = formSchemaService.publish(form.getId(), openedWith);
        Long sameVersion = formSchemaService.publish(form.getId(), formFieldService.captureSnapshot(form.getId()));
        assertThat(sameVersion).isEqualTo(firstVersion);
        String stored = jdbc.queryForObject(
                "select fields::text from form_schema_versions where id = ?", String.class, firstVersion);
        assertThat(stored).contains("<b>نخوانید</b>").contains("helpText");

        FormDraftRequest draft = new FormDraftRequest();
        draft.setFormDefinitionId(form.getId());
        draft.setReporterUnitId(unit.getId());
        draft.setLegacyFields(openedWith);
        draft.setLocalId("hint-" + UUID.randomUUID());
        draft.setFormData(Map.of("pressure", "12"));
        var saved = formSubmissionService.upsertDraft(1L, draft, ActionSource.WEB);

        formFieldService.update(form.getId(), field.getId(), "pressure", "فشار خروجی", "text", "bar",
                false, Map.of(), 1, "راهنمای تازه");
        Long nextVersion = formSchemaService.publish(form.getId(), formFieldService.captureSnapshot(form.getId()));
        assertThat(nextVersion).isNotEqualTo(firstVersion);

        var pinned = formSubmissionRepository.findById(saved.getSubmissionId()).orElseThrow();
        assertThat(pinned.getFieldDefinitionsSnapshot()).extracting(FieldDefinitionSnapshot::getHelpText)
                .containsExactly("<b>نخوانید</b>\nروی گیج");

        mockMvc.perform(get("/form-submissions/{id}/edit", saved.getSubmissionId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("field-help-fd_pressure")))
                .andExpect(content().string(containsString("aria-describedby=\"field-help-fd_pressure\"")))
                .andExpect(content().string(containsString("&lt;b&gt;نخوانید&lt;/b&gt;")))
                .andExpect(content().string(containsString("white-space: pre-line")))
                .andExpect(content().string(not(containsString("<b>نخوانید</b>"))))
                .andExpect(content().string(not(containsString("راهنمای تازه"))));

        mockMvc.perform(get("/form-submissions/new").param("formId", String.valueOf(form.getId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("راهنمای تازه")));

        mockMvc.perform(post("/forms/{id}/fields/{fieldId}", form.getId(), field.getId())
                        .param("key", "pressure").param("label", "فشار خروجی").param("dataType", "text")
                        .param("order", "1").param("helpText", "ن".repeat(501))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("errorMessage", "راهنمای فیلد بلندتر از ۵۰۰ نویسه است."));
    }

    private AssetClass saveClass() {
        AssetClass assetClass = new AssetClass();
        assetClass.setName("Hint " + UUID.randomUUID());
        assetClass.setCreatedAt(System.currentTimeMillis());
        assetClass.setUpdatedAt(System.currentTimeMillis());
        return assetClassRepository.saveAndFlush(assetClass);
    }

    private OperationalUnit saveUnit() {
        OperationalUnit unit = new OperationalUnit();
        unit.setCode("HINT-" + UUID.randomUUID().toString().substring(0, 8));
        unit.setName("واحد راهنما");
        unit.setCreatedAt(System.currentTimeMillis());
        unit.setUpdatedAt(System.currentTimeMillis());
        return unitRepository.saveAndFlush(unit);
    }
}
