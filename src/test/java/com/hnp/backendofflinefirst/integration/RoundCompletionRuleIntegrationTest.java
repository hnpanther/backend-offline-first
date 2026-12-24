package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.AssetSelectionMode;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.dto.LogSheetDto;
import com.hnp.backendofflinefirst.dto.LogSheetSubmitResult;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.CustomLogSheetService;
import com.hnp.backendofflinefirst.service.LogSheetBundleService;
import com.hnp.backendofflinefirst.service.LogSheetGenerationService;
import com.hnp.backendofflinefirst.service.LogSheetService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
 * «بدون پاسخ پرسش‌های اجباری، لاگ شیت تکمیل نشود» (V79, roadmap §44): off by default, set where the
 * questions are defined, frozen onto the round, and judged on both ways of completing one.
 */
@Transactional
@WithAppUser(roles = "ADMIN", authorities = {
        "GET:/log-sheets/{id}",
        "GET:/log-sheets/{id}/fill",
        "GET:/log-sheets/{id}/fields",
        "POST:/log-sheets/{id}/fields",
        "GET:/log-sheet-templates/{id}/fields",
        "POST:/log-sheet-templates/{id}/fields",
        "POST:/log-sheets/{id}/complete"})
class RoundCompletionRuleIntegrationTest extends AbstractPostgresIntegrationTest {

    /** {@code WithAppUserSecurityContextFactory} always mints the principal with id 1. */
    private static final long PRINCIPAL_USER_ID = 1L;

    @Autowired WebApplicationContext context;
    @Autowired CustomLogSheetService customLogSheetService;
    @Autowired LogSheetService logSheetService;
    @Autowired LogSheetGenerationService generationService;
    @Autowired LogSheetBundleService bundleService;
    @Autowired LogSheetRepository logSheetRepository;
    @Autowired LogSheetTemplateRepository templateRepository;
    @Autowired OperationalUnitRepository operationalUnitRepository;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void theSwitchIsOffUntilSomebodyTurnsItOnAndThenARoundRaisedFromTheTemplateCarriesIt() throws Exception {
        LogSheetTemplate template = templateWithQuestions();
        LogSheet before = raise(template);

        mockMvc.perform(get("/log-sheet-templates/{id}/fields", template.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-completion-rule")))
                .andExpect(content().string(containsString("ذخیره شرط تکمیل")));
        rule("/log-sheet-templates/", template.getId(), true);
        LogSheet after = raise(templateRepository.findById(template.getId()).orElseThrow());

        // Frozen: the round that was already out keeps the rule it was raised with.
        assertThat(fresh(before).isRequireRoundAnswers()).isFalse();
        assertThat(fresh(after).isRequireRoundAnswers()).isTrue();

        rule("/log-sheet-templates/", template.getId(), false);
        assertThat(templateRepository.findById(template.getId()).orElseThrow().isRequireRoundAnswers()).isFalse();
        assertThat(fresh(after).isRequireRoundAnswers()).isTrue();
    }

    @Test
    void theTabletIsToldTheRuleInTheRoundItDownloads() throws Exception {
        LogSheet sheet = claimed(customSheet(true));

        assertThat(bundleService.buildFullBundle(sheet.getId()).getSheet().isRequireRoundAnswers()).isTrue();
    }

    @Test
    void aSubmissionWithAnUnansweredRequiredQuestionIsRefusedByNameAndNothingIsStored() throws Exception {
        LogSheet sheet = claimed(customSheet(true));

        LogSheetSubmitResult refused = submit(sheet, "a1", Map.of("remark", "باد شدید"));

        assertThat(refused.getOutcome()).isEqualTo("VALIDATION_ERROR");
        assertThat(ErrorTranslator.toFa(refused.getError()))
                .isEqualTo("این پرسش‌های اجباری لاگ‌شیت پاسخ ندارند: «آیا همه لوله‌ها بازدید شد؟»، «نفر همراه»");
        LogSheet stored = fresh(sheet);
        assertThat(stored.getStatus()).isEqualTo(LogSheetStatus.IN_PROGRESS);
        assertThat(stored.getSheetFormData()).isNull();

        // Corrected and sent again: the same round, now accepted.
        LogSheetSubmitResult accepted = submit(sheet, "a2", Map.of("pipes_ok", "no", "partner", "رضا"));
        assertThat(accepted.getError()).isNull();
        assertThat(fresh(sheet).getStatus()).isEqualTo(LogSheetStatus.SUBMITTED);
    }

    @Test
    void anAppThatSendsNoAnswersIsJudgedOnWhatTheRoundAlreadyHolds() throws Exception {
        LogSheet sheet = claimed(customSheet(true));
        assertThat(submit(sheet, "b1", null).getOutcome()).isEqualTo("VALIDATION_ERROR");

        logSheetService.saveDraftFromWeb(sheet.getId(), Map.of(), null, Map.of("pipes_ok", "yes", "partner", "رضا"));

        assertThat(submit(sheet, "b2", null).getError()).isNull();
        assertThat(fresh(sheet).getSheetFormData()).containsEntry("partner", "رضا");
    }

    @Test
    void theSwitchOffLeavesTheOldRuleStanding() throws Exception {
        LogSheet sheet = claimed(customSheet(false));

        assertThat(submit(sheet, "c1", null).getError()).isNull();
        assertThat(fresh(sheet).getStatus()).isEqualTo(LogSheetStatus.SUBMITTED);
    }

    @Test
    void thePanelRefusesTheSameCompletionAndADraftIsNeverRefused() throws Exception {
        LogSheet sheet = claimed(customSheet(true));

        logSheetService.saveDraftFromWeb(sheet.getId(), Map.of(), null, Map.of("pipes_ok", "yes"));
        assertThatThrownBy(() -> logSheetService.completeFromWeb(
                sheet.getId(), Map.of(), null, Map.of("pipes_ok", "yes")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("«نفر همراه»").hasMessageNotContaining("لوله");

        logSheetService.completeFromWeb(sheet.getId(), Map.of(), null, Map.of("pipes_ok", "yes", "partner", "رضا"));
        assertThat(fresh(sheet).getStatus()).isEqualTo(LogSheetStatus.SUBMITTED);
    }

    @Test
    void theRuleOfACustomRoundClosesWithItsQuestions() throws Exception {
        LogSheet sheet = claimed(customSheet(false));
        logSheetService.saveDraftFromWeb(sheet.getId(), Map.of(), null, Map.of("pipes_ok", "yes"));

        mockMvc.perform(post("/log-sheets/{id}/fields/completion-rule", sheet.getId())
                        .param("requireRoundAnswers", "true").with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));

        assertThat(fresh(sheet).isRequireRoundAnswers()).isFalse();
    }

    @Test
    void aTemplateRaisedRoundTakesItsRuleFromTheTemplateOnly() throws Exception {
        LogSheet sheet = raise(templateWithQuestions());

        mockMvc.perform(post("/log-sheets/{id}/fields/completion-rule", sheet.getId())
                        .param("requireRoundAnswers", "true").with(csrf()))
                .andExpect(flash().attributeExists("errorMessage"));

        assertThat(fresh(sheet).isRequireRoundAnswers()).isFalse();
    }

    @Test
    void theFillPageSaysWhichQuestionsAreRequired() throws Exception {
        LogSheet sheet = claimed(customSheet(true));

        mockMvc.perform(get("/log-sheets/{id}/fill", sheet.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-require-answers=\"true\"")))
                .andExpect(content().string(containsString("شرط تأیید نهایی")));
        mockMvc.perform(get("/log-sheets/{id}/fill", claimed(customSheet(false)).getId()))
                .andExpect(content().string(not(containsString("شرط تأیید نهایی"))));
    }

    // ------------------------------------------------------------------ fixtures

    /** A MockMvc request clears the thread's context when it ends; the service calls need it back. */
    private static void signedIn() {
        SecurityContextHolder.setContext(TestSecurityContextHolder.getContext());
    }

    private LogSheet customSheet(boolean required) throws Exception {
        signedIn();
        long now = System.currentTimeMillis();
        LogSheet sheet = customLogSheetService.createCustom(unit().getId(), "بازدید " + System.nanoTime(),
                now + 3_600_000L, List.of(), true, PRINCIPAL_USER_ID, now);
        questions("/log-sheets/", sheet.getId());
        if (required) {
            rule("/log-sheets/", sheet.getId(), true);
        }
        return fresh(sheet);
    }

    private LogSheetTemplate templateWithQuestions() throws Exception {
        long now = System.currentTimeMillis();
        LogSheetTemplate template = new LogSheetTemplate();
        template.setName("RCR " + System.nanoTime());
        template.setOperationalUnitId(unit().getId());
        template.setAssetSelectionMode(AssetSelectionMode.NONE);
        template.setScopeType(AssetHierarchyService.SCOPE_LOCATION);
        template.setGenerationMode(GenerationMode.MANUAL);
        template.setScheduleActive(false);
        template.setActive(true);
        template.setCreatedAt(now);
        template.setUpdatedAt(now);
        template = templateRepository.saveAndFlush(template);
        questions("/log-sheet-templates/", template.getId());
        return template;
    }

    /** Two required questions and one that is not. */
    private void questions(String owner, Long id) throws Exception {
        question(owner, id, "pipes_ok", "آیا همه لوله‌ها بازدید شد؟", 1, true);
        question(owner, id, "partner", "نفر همراه", 2, true);
        question(owner, id, "remark", "توضیح", 3, false);
    }

    private void question(String owner, Long id, String key, String label, int order, boolean required)
            throws Exception {
        mockMvc.perform(post(owner + id + "/fields")
                        .param("key", key).param("label", label).param("dataType", "text")
                        .param("order", String.valueOf(order)).param("required", String.valueOf(required))
                        .with(csrf()))
                .andExpect(flash().attributeExists("successMessage"));
    }

    private void rule(String owner, Long id, boolean required) throws Exception {
        var request = post(owner + id + "/fields/completion-rule").with(csrf());
        if (required) {
            request.param("requireRoundAnswers", "true");
        }
        mockMvc.perform(request).andExpect(flash().attributeExists("successMessage"));
    }

    private LogSheet raise(LogSheetTemplate template) {
        return generationService.generateFromTemplate(template, GenerationMode.MANUAL, null, System.currentTimeMillis());
    }

    private LogSheet claimed(LogSheet sheet) {
        sheet.setStatus(LogSheetStatus.IN_PROGRESS);
        sheet.setAssigneeUserId(PRINCIPAL_USER_ID);
        sheet.setDueAt(System.currentTimeMillis() + 3_600_000L);
        signedIn();
        return logSheetRepository.saveAndFlush(sheet);
    }

    private LogSheet fresh(LogSheet sheet) {
        return logSheetRepository.findById(sheet.getId()).orElseThrow();
    }

    private LogSheetSubmitResult submit(LogSheet sheet, String action, Map<String, Object> answers) {
        LogSheetDto dto = new LogSheetDto();
        dto.setServerId(sheet.getId());
        dto.setLocalId("local-" + sheet.getId());
        dto.setClientActionId(sheet.getId() + "-" + action);
        dto.setCompletedAt(System.currentTimeMillis());
        dto.setEntries(List.of());
        dto.setSheetFormData(answers);
        return logSheetService.submitBatch(List.of(dto)).getFirst();
    }

    private OperationalUnit unit() {
        long now = System.currentTimeMillis();
        OperationalUnit unit = new OperationalUnit();
        unit.setCode("RCR-" + System.nanoTime());
        unit.setName("واحد آزمون");
        unit.setCreatedAt(now);
        unit.setUpdatedAt(now);
        return operationalUnitRepository.saveAndFlush(unit);
    }
}
