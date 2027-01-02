package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.AssetSelectionMode;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.RecurrenceUnit;
import com.hnp.backendofflinefirst.domain.TemplateParameterRules;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.LogSheetTemplateAsset;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateAssetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.service.LogSheetGenerationService;
import com.hnp.backendofflinefirst.service.LogSheetTemplateService;
import com.hnp.backendofflinefirst.service.TemplateCoverageService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.RoundScenario;
import com.hnp.backendofflinefirst.support.WithAppUser;
import jakarta.persistence.EntityManager;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Retired equipment on a hand-picked template is said, found and replaced (issue R-88, roadmap §37). */
@Transactional
@WithAppUser(roles = "ADMIN", authorities = {"GET:/log-sheet-templates", "GET:/asset-entries", "POST:/asset-entries/{id}",
        "POST:/log-sheet-templates/{id}/assets/{assetId}/replace"})
class TemplateCoverageIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired TemplateCoverageService coverage;
    @Autowired LogSheetTemplateService templateService;
    @Autowired LogSheetGenerationService generation;
    @Autowired LogSheetTemplateRepository templates;
    @Autowired LogSheetTemplateAssetRepository members;
    @Autowired LogSheetEntryRepository entries;
    @Autowired AssetEntryRepository assets;
    @Autowired AssetClassRepository classes;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;

    MockMvc mvc;
    RoundScenario plant;
    LogSheetTemplate daily;
    long now;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        plant = new RoundScenario(context, 3);
        now = System.currentTimeMillis();
        daily = template("عملیات روزانه پمپ‌ها", plant.assets);
    }

    @Test
    void theCountIsRightForNoneOneAndEveryAssetInactive() throws Exception {
        assertThat(coverage.retiredByTemplate(List.of(daily.getId()))).isEmpty();
        assertThat(page("/log-sheet-templates")).doesNotContain("data-retired-assets");
        assertThat(filtered()).isEmpty();

        retire(pump(1));
        assertThat(coverage.retiredByTemplate(List.of(daily.getId())).get(daily.getId())).hasSize(1);
        assertThat(page("/log-sheet-templates")).contains("data-retired-assets", "1 تجهیز غیرفعال در فهرست", pump(1).getAssetCode());
        assertThat(filtered()).containsExactly(daily.getId());

        retire(pump(0));
        retire(pump(2));
        assertThat(coverage.gapsOf(daily)).hasSize(3).noneMatch(TemplateCoverageService.Gap::replaceable);
        assertThat(generation.listAssetsInScope(daily)).isEmpty();

        // Reactivating is all it takes to come back, and the mark goes.
        for (AssetEntry pump : plant.assets) {
            pump.setActive(true);
        }
        em.flush();
        assertThat(filtered()).isEmpty();
        assertThat(generation.listAssetsInScope(daily)).hasSize(3);
    }

    @Test
    void theTemplatesAreNamedBeforeAndAfterAnAssetIsMadeInactive() throws Exception {
        LogSheetTemplate off = template("قالب خاموش", plant.assets);
        off.setActive(false);
        em.flush();
        String dialog = page("/asset-entries/" + pump(1).getId() + "/edit-form");
        assertThat(dialog).contains("data-template-holders", "عملیات روزانه پمپ‌ها").doesNotContain("قالب خاموش");

        AssetEntry p = pump(1);
        mvc.perform(post("/asset-entries/{id}", p.getId()).with(csrf()).param("assetCode", p.getAssetCode()).param("assetName", p.getAssetName())
                        .param("classId", "" + p.getClassId()).param("subFunctionId", "" + p.getSubFunctionId()).param("active", "false"))
                .andExpect(flash().attribute("successMessage", org.hamcrest.Matchers.containsString("«عملیات روزانه پمپ‌ها")));

        em.flush();
        em.clear();
        assertThat(assets.findById(p.getId()).orElseThrow().isActive()).isFalse();
        assertThat(page("/asset-entries/" + p.getId() + "/edit-form")).doesNotContain("data-template-holders");
    }

    @Test
    void aConfirmedReplacementIsInTheNextRoundAndNotInTheOneAlreadyIssued() throws Exception {
        LogSheet issued = generation.generateFromTemplate(daily, GenerationMode.MANUAL, null, now);
        retire(pump(1));
        AssetEntry fresh = installed(pump(1), plant.pumps.getId());
        LogSheet before = generation.generateFromTemplate(daily, GenerationMode.MANUAL, null, now + 1);
        assertThat(read(before)).as("the silent gap this is about").containsExactlyInAnyOrder(pump(0).getId(), pump(2).getId());

        assertThat(page("/log-sheet-templates/" + daily.getId() + "/preview-assets")).contains("retiredAssets", fresh.getAssetCode(), "جایگزینی");
        mvc.perform(post("/log-sheet-templates/{id}/assets/{a}/replace", daily.getId(), pump(1).getId()).with(csrf())
                .param("replacementId", "" + fresh.getId())).andExpect(flash().attributeExists("successMessage"));
        em.flush();

        assertThat(members.findAssetIdsByTemplateId(daily.getId()))
                .containsExactlyInAnyOrder(pump(0).getId(), fresh.getId(), pump(2).getId());
        assertThat(filtered()).isEmpty();
        assertThat(read(generation.generateFromTemplate(daily, GenerationMode.MANUAL, null, now + 2))).contains(fresh.getId()).hasSize(3);
        assertThat(read(issued)).contains(pump(1).getId()).doesNotContain(fresh.getId());
        assertThat(read(before)).hasSize(2);
    }

    @Test
    void theNextScheduledOccurrenceRunsWithAndWithoutTheReplacement() {
        daily.setGenerationMode(GenerationMode.SCHEDULED);
        daily.setRecurrenceUnit(RecurrenceUnit.HOUR);
        daily.setRecurrenceEvery(1);
        daily.setScheduleActive(true);
        daily.setNextRunAt(now);
        templates.saveAndFlush(daily);
        retire(pump(1));
        AssetEntry fresh = installed(pump(1), plant.pumps.getId());

        generation.runScheduled(reload(), now, 0);
        coverage.replace(daily.getId(), pump(1).getId(), fresh.getId());
        em.flush();
        generation.runScheduled(reload(), now + 3_600_000, 0);

        em.flush();
        assertThat(jdbc.queryForList("SELECT count(e.id) FROM log_sheets s JOIN log_sheet_entries e ON e.log_sheet_id = s.id "
                + "WHERE s.template_id = ? GROUP BY s.id ORDER BY s.id", Long.class, daily.getId())).containsExactly(2L, 3L);
    }

    @Test
    void onlyTheAssetThePersonSawAtThatPositionMayTakeThePlace() {
        assertThatThrownBy(() -> coverage.replace(daily.getId(), pump(1).getId(), pump(0).getId()))
                .as("still active").hasMessage("This asset is no longer an inactive member of the template.");
        retire(pump(1));
        assertThatThrownBy(() -> coverage.replace(daily.getId(), pump(1).getId(), pump(0).getId()))
                .as("another position").hasMessage("The active asset at this position has changed. Open the page again.");

        AssetClass motors = new AssetClass();
        BeanUtils.copyProperties(plant.pumps, motors, "id", "name");
        motors.setName("موتور " + System.nanoTime());
        motors = classes.saveAndFlush(motors);
        AssetEntry motor = installed(pump(1), motors.getId());
        assertThat(coverage.gapsOf(daily)).singleElement().satisfies(gap -> {
            assertThat(gap.otherClass()).isTrue();
            assertThat(gap.replaceable()).isTrue();
        });
        LogSheetTemplateAsset row = new LogSheetTemplateAsset();
        row.setTemplateId(daily.getId());
        row.setAssetId(motor.getId());
        members.saveAndFlush(row);
        assertThat(coverage.gapsOf(daily)).singleElement().satisfies(gap -> {
            assertThat(gap.replacementListed()).isTrue();
            assertThat(gap.replaceable()).isFalse();
        });
    }

    @Test
    void aRetiredAssetNeitherBlocksAnEditOfTheTemplateNorMayBeNewlyChosen() {
        retire(pump(1));
        LogSheetTemplate form = new LogSheetTemplate();
        BeanUtils.copyProperties(daily, form);
        form.setName("نام تازه");
        List<Long> listed = plant.assets.stream().map(AssetEntry::getId).toList();
        templateService.update(daily.getId(), form, listed);
        assertThat(members.findAssetIdsByTemplateId(daily.getId())).containsExactlyInAnyOrderElementsOf(listed);

        LogSheetTemplate other = template("قالب دیگر", List.of(pump(0)));
        LogSheetTemplate otherForm = new LogSheetTemplate();
        BeanUtils.copyProperties(other, otherForm);
        assertThatThrownBy(() -> templateService.update(other.getId(), otherForm, listed))
                .hasMessage("Some selected assets are not available for this template.");
    }

    @Test
    void aParameterRuleForTheRetiredAssetAloneIsSaidAndDoesNotStopTheNextRound() throws Exception {
        daily.setParameterRules(new TemplateParameterRules(TemplateParameterRules.Mode.ALL_EXCEPT, Map.of(),
                Map.of(pump(1).getId(), new TemplateParameterRules.AssetRule(Set.of(), Set.of(), true))));
        templates.saveAndFlush(daily);
        retire(pump(1));
        AssetEntry fresh = installed(pump(1), plant.pumps.getId());
        assertThat(page("/log-sheet-templates/" + daily.getId() + "/preview-assets")).contains("انتخاب پارامتر جداگانه");

        coverage.replace(daily.getId(), pump(1).getId(), fresh.getId());
        em.flush();

        assertThat(read(generation.generateFromTemplate(reload(), GenerationMode.MANUAL, null, now))).contains(fresh.getId());
    }

    @Test
    void theExportFollowsTheFilterAndNamesTheAssets() throws Exception {
        template("قالب سالم", List.of(pump(0)));
        retire(pump(1));
        byte[] file = mvc.perform(get("/log-sheet-templates/export").param("gap", "retired")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(file))) {
            var sheet = book.getSheetAt(0);
            assertThat(sheet.getLastRowNum()).isEqualTo(1);
            assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo(daily.getName());
            assertThat(sheet.getRow(1).getCell(sheet.getRow(0).getLastCellNum() - 1).getStringCellValue()).isEqualTo(pump(1).getAssetCode());
        }
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = "POST:/log-sheet-templates/{id}")
    void editingTemplatesAloneDoesNotAllowTheReplacement() throws Exception {
        mvc.perform(post("/log-sheet-templates/{id}/assets/{a}/replace", daily.getId(), pump(1).getId()).with(csrf())
                .param("replacementId", "1")).andExpect(flash().attributeExists("errorMessage")).andExpect(status().is3xxRedirection());
        assertThat(members.findAssetIdsByTemplateId(daily.getId())).contains(pump(1).getId());
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM role_permissions old JOIN permissions p ON p.id = old.permission_id AND p.code = 'POST:/log-sheet-templates/{id}'
                 WHERE NOT EXISTS (SELECT 1 FROM role_permissions rp JOIN permissions n ON n.id = rp.permission_id
                                    WHERE rp.role_id = old.role_id AND n.code = 'POST:/log-sheet-templates/{id}/assets/{assetId}/replace')
                """, Long.class)).isZero();
    }

    private AssetEntry pump(int index) {
        return plant.assets.get(index);
    }

    private LogSheetTemplate reload() {
        em.clear();
        return templates.findById(daily.getId()).orElseThrow();
    }

    private List<Long> filtered() {
        em.flush();
        return templateService.findVisibleWithRetiredAssets(null, PageRequest.of(0, 20)).getContent().stream()
                .map(LogSheetTemplate::getId).toList();
    }

    private String page(String path) throws Exception {
        em.flush();
        String html = mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        // A request ends by clearing the principal; the services called next need it again.
        SecurityContextHolder.setContext(TestSecurityContextHolder.getContext());
        return html;
    }

    private Set<Long> read(LogSheet sheet) {
        return entries.findByLogSheetId(sheet.getId()).stream().map(LogSheetEntry::getAssetId).collect(java.util.stream.Collectors.toSet());
    }

    private void retire(AssetEntry asset) {
        asset.setActive(false);
        assets.saveAndFlush(asset);
    }

    /** A new active asset on the position of a retired one. */
    private AssetEntry installed(AssetEntry retired, Long classId) {
        AssetEntry fresh = new AssetEntry();
        fresh.setAssetCode(retired.getAssetCode() + "-NEW");
        fresh.setAssetName("پمپ تازه");
        fresh.setClassId(classId);
        fresh.setSubFunctionId(retired.getSubFunctionId());
        fresh.setActive(true);
        fresh.setCreatedAt(now);
        fresh.setUpdatedAt(now);
        return assets.saveAndFlush(fresh);
    }

    private LogSheetTemplate template(String name, List<AssetEntry> listed) {
        LogSheetTemplate template = new LogSheetTemplate();
        template.setName(name + " " + System.nanoTime());
        template.setOperationalUnitId(plant.unit.getId());
        template.setAssetSelectionMode(AssetSelectionMode.EXPLICIT);
        template.setGenerationMode(GenerationMode.MANUAL);
        template.setActive(true);
        template.setScheduleActive(false);
        template.setCreatedAt(now);
        template.setUpdatedAt(now);
        LogSheetTemplate saved = templates.saveAndFlush(template);
        List<LogSheetTemplateAsset> rows = new ArrayList<>();
        for (AssetEntry asset : listed) {
            LogSheetTemplateAsset row = new LogSheetTemplateAsset();
            row.setTemplateId(saved.getId());
            row.setAssetId(asset.getId());
            rows.add(row);
        }
        members.saveAllAndFlush(rows);
        return saved;
    }
}
