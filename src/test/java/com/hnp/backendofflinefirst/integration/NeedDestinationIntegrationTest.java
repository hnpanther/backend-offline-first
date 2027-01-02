package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.AttachmentKind;
import com.hnp.backendofflinefirst.domain.FormSubmissionActionType;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.domain.NeedUnitRole;
import com.hnp.backendofflinefirst.domain.SignatureValues;
import com.hnp.backendofflinefirst.dto.FormSubmissionDto;
import com.hnp.backendofflinefirst.dto.FormSubmitRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitResult;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedRepository;
import com.hnp.backendofflinefirst.repository.AttachmentRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.service.AssetIdentificationService;
import com.hnp.backendofflinefirst.service.AttachmentStorageService;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormHistoryService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.service.MaintenanceNeedService;
import com.hnp.backendofflinefirst.service.OperationalUnitService;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Whose work a need is, equipment nobody recognised, and what its reporter is told (V92). */
@Transactional
class NeedDestinationIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired BeanFactory beans;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired FormSubmissionService filings;
    @Autowired FormSubmissionRepository filingRows;
    @Autowired FormDefinitionService forms;
    @Autowired FormFieldService fields;
    @Autowired FormHistoryService history;
    @Autowired MaintenanceNeedService needs;
    @Autowired AssetMaintenanceNeedRepository needRows;
    @Autowired AssetIdentificationService identification;
    @Autowired OperationalUnitService units;
    @Autowired AttachmentRepository attachments;
    @Autowired AttachmentStorageService storage;

    MockMvc mvc;
    FormScenario plant;
    FormDefinition form;

    @BeforeEach
    void plant() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        plant = new FormScenario(beans);
        form = plant.form("اعلام خرابی");
        plant.field(form, "equipment", "تجهیز", "asset",
                Map.of("capture", "OFFLINE", "assetCoverage", "HIERARCHY", "onlineAssetSearchScope", "ALL_ACTIVE"));
        plant.field(form, "kind", "نوع خرابی", "select", Map.of("options", List.of("نشتی", "صدا")));
        plant.field(form, "note", "شرح", "text", null);
        plant.field(form, "team", "واحد مسئول", "unit", UnitFieldIntegrationTest.offering(plant.others, plant.ours));
        plant.field(form, "photo", "عکس", "image", null);
        plant.field(form, "other", "عکس دیگر", "image", null);
        send("ASSET_UNIT");
    }

    // ------------------------------------------------------------------ whose work it is

    @Test
    @DisplayName("the equipment's unit owns the need, every one of them when there are two, and the filing unit only reported it")
    void theEquipmentsUnit() {
        AssetMaintenanceNeed need = raised(plant.theirs, null);
        assertThat(need.getUnits()).isEqualTo(Map.of(plant.others.getId(), NeedUnitRole.OWNER, plant.ours.getId(), NeedUnitRole.REPORTER));
        assertThat(need.getOperationalUnitId()).isEqualTo(plant.others.getId());

        OperationalUnit third = plant.plant.unit(null);
        AssetEntry shared = plant.asset("پمپ مشترک", plant.others, third);
        AssetMaintenanceNeed both = raised(shared, null);
        assertThat(both.owners()).containsExactlyInAnyOrder(plant.others.getId(), third.getId());
        assertThat(both.reporterUnitId()).isEqualTo(plant.ours.getId());

        // Its own equipment: nothing to report to anybody.
        assertThat(raised(plant.mine, null).getUnits()).isEqualTo(Map.of(plant.ours.getId(), NeedUnitRole.OWNER));
        // A place nobody owns, with no owner above it: the filing unit, as before.
        assertThat(raised(plant.asset("پمپ بی‌صاحب"), null).getUnits()).isEqualTo(Map.of(plant.ours.getId(), NeedUnitRole.OWNER));
    }

    @Test
    @DisplayName("the unit chosen in the form owns it; with none chosen, the equipment's")
    void theChosenUnit() {
        send("FORM_UNIT");
        assertThat(raised(plant.mine, plant.others).getUnits())
                .isEqualTo(Map.of(plant.others.getId(), NeedUnitRole.OWNER, plant.ours.getId(), NeedUnitRole.REPORTER));
        assertThat(raised(plant.theirs, null).owners()).containsExactly(plant.others.getId());
        assertThat(raised(plant.theirs, plant.ours).getUnits()).isEqualTo(Map.of(plant.ours.getId(), NeedUnitRole.OWNER));
    }

    @Test
    @DisplayName("without a setting the filing unit owns it, and a setting that cannot work is refused")
    void theSetting() {
        send(null);
        assertThat(raised(plant.theirs, plant.others).getUnits()).isEqualTo(Map.of(plant.ours.getId(), NeedUnitRole.OWNER));
        assertThat(forms.require(form.getId()).getMaintenanceNeedMapping()).doesNotContainKeys("destination", "unitField", "photoField");

        assertThatThrownBy(() -> save("FORM_UNIT", null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> save("FORM_UNIT", "note", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> save("ASSET_UNIT", null, "note")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("a corrected filing moves a need nobody has begun to the right unit, and leaves begun work where it is")
    void aCorrectedFiling() {
        AssetMaintenanceNeed open = raised(plant.theirs, null);
        correct(open.getFormSubmissionId(), plant.mine);
        assertThat(reload(open).getUnits()).isEqualTo(Map.of(plant.ours.getId(), NeedUnitRole.OWNER));
        assertThat(reload(open).getAssetId()).isEqualTo(plant.mine.getId());

        AssetMaintenanceNeed begun = raised(plant.theirs, null);
        move(plant.otherSupervisor, begun, MaintenanceNeedService.Action.START, null);
        correct(begun.getFormSubmissionId(), plant.mine);
        assertThat(reload(begun).getState()).isEqualTo(MaintenanceNeedState.IN_PROGRESS);
        assertThat(reload(begun).owners()).containsExactly(plant.others.getId());
    }

    @Test
    @DisplayName("a voided filing withdraws the other unit's need, and restoring it raises it there again")
    void aVoidedFiling() {
        AssetMaintenanceNeed need = raised(plant.theirs, null);
        review(need.getFormSubmissionId(), FormSubmissionActionType.VOID);
        assertThat(reload(need).getState()).isEqualTo(MaintenanceNeedState.CANCELLED);
        review(need.getFormSubmissionId(), FormSubmissionActionType.UNVOID);
        assertThat(reload(need).getState()).isEqualTo(MaintenanceNeedState.OPEN);
        assertThat(reload(need).getUnits()).hasSize(2);
    }

    // ------------------------------------------------------------------ who does what

    @Test
    @DisplayName("both units see it; only the owner moves it, and a third unit has nothing")
    void whoMovesIt() throws Exception {
        AssetMaintenanceNeed need = raised(plant.theirs, null);
        OperationalUnit third = plant.plant.unit(null);
        User stranger = plant.plant.user("ناهید", "SUPERVISOR", third, true);

        assertThatThrownBy(() -> move(plant.supervisor, need, MaintenanceNeedService.Action.START, null))
                .isInstanceOf(AccessDeniedException.class).hasMessage(MaintenanceNeedService.NOT_OWNER);
        assertThatThrownBy(() -> move(stranger, need, MaintenanceNeedService.Action.START, null)).isInstanceOf(AccessDeniedException.class);

        mvc.perform(get("/maintenance-needs/{id}", need.getId()).with(as(plant.supervisor))).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-need-reporter-only")))
                .andExpect(content().string(not(containsString("شروع پیگیری</button>"))));
        mvc.perform(get("/maintenance-needs/{id}", need.getId()).with(as(plant.otherSupervisor))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("data-need-reporter-only"))))
                .andExpect(content().string(containsString("گزارش از:")))
                .andExpect(content().string(containsString("data-note-is-read")));
        mvc.perform(get("/maintenance-needs/{id}", need.getId()).with(as(stranger))).andExpect(status().is3xxRedirection());
        mvc.perform(post("/maintenance-needs/{id}/transition", need.getId()).param("action", "START").with(csrf()).with(as(plant.supervisor)))
                .andExpect(flash().attribute("errorMessage", MaintenanceNeedService.NOT_OWNER));

        move(plant.otherSupervisor, need, MaintenanceNeedService.Action.START, null);
        assertThat(reload(need).getState()).isEqualTo(MaintenanceNeedState.IN_PROGRESS);
    }

    @Test
    @DisplayName("the list, its role filter and the landing page tell a unit's own work from what it only reported")
    void theList() throws Exception {
        AssetMaintenanceNeed reported = raised(plant.theirs, null);
        AssetMaintenanceNeed own = raised(plant.mine, null);

        assertThat(listed(plant.supervisor, null)).containsExactlyInAnyOrder(reported.getId(), own.getId());
        assertThat(listed(plant.supervisor, NeedUnitRole.OWNER)).containsExactly(own.getId());
        assertThat(listed(plant.supervisor, NeedUnitRole.REPORTER)).containsExactly(reported.getId());
        assertThat(listed(plant.otherSupervisor, null)).containsExactly(reported.getId());
        assertThat(plant.plant.<Long>as(plant.supervisor, "SUPERVISOR", () -> needs.countVisible(MaintenanceNeedState.OPEN))).isEqualTo(2);
        assertThat(plant.plant.<Long>as(plant.supervisor, "SUPERVISOR", () -> needs.countOwned(MaintenanceNeedState.OPEN))).isEqualTo(1);

        mvc.perform(get("/maintenance-needs").param("state", "ALL").param("role", "REPORTER").with(as(plant.supervisor))).andExpect(status().isOk())
                .andExpect(content().string(containsString("گزارش از:"))).andExpect(content().string(containsString("name=\"role\"")));
        byte[] file = mvc.perform(get("/maintenance-needs/export").param("state", "ALL").with(as(plant.otherSupervisor))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(file))) {
            var sheet = book.getSheetAt(0);
            int last = sheet.getRow(0).getLastCellNum() - 1;
            assertThat(sheet.getRow(0).getCell(last).getStringCellValue()).isEqualTo("واحد گزارش‌دهنده");
            assertThat(sheet.getRow(1).getCell(last).getStringCellValue()).contains(plant.ours.getName());
        }
    }

    @Test
    @DisplayName("the owner sees the one picture the form offers, not the filing and not its other picture")
    void thePicture() throws Exception {
        String offered = UUID.randomUUID().toString();
        String hidden = UUID.randomUUID().toString();
        save("ASSET_UNIT", null, "photo");
        AssetMaintenanceNeed need = needOf(filed(answers(plant.theirs, null, Map.of("photo", Map.of("type", "attachments", "ids", List.of(offered)),
                "other", Map.of("type", "attachments", "ids", List.of(hidden))))));
        picture(need.getFormSubmissionId(), "photo", offered);
        picture(need.getFormSubmissionId(), "other", hidden);

        mvc.perform(get("/form-submissions/{id}", need.getFormSubmissionId()).with(as(plant.otherSupervisor))).andExpect(status().is3xxRedirection());
        mvc.perform(get("/maintenance-needs/{id}", need.getId()).with(as(plant.otherSupervisor))).andExpect(status().isOk())
                .andExpect(content().string(containsString(offered))).andExpect(content().string(not(containsString(hidden))))
                .andExpect(content().string(not(containsString("href=\"/form-submissions/" + need.getFormSubmissionId()))));
        mvc.perform(get("/maintenance-needs/{id}/photos/{file}", need.getId(), offered).with(as(plant.otherSupervisor)))
                .andExpect(status().isOk()).andExpect(content().bytes(new byte[]{1, 2, 3}));
        mvc.perform(get("/maintenance-needs/{id}/photos/{file}", need.getId(), hidden).with(as(plant.otherSupervisor)))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/maintenance-needs/{id}", need.getId()).with(as(plant.supervisor)))
                .andExpect(content().string(containsString("href=\"/form-submissions/" + need.getFormSubmissionId())));
        User stranger = plant.plant.user("ناهید", "SUPERVISOR", plant.plant.unit(null), true);
        mvc.perform(get("/maintenance-needs/{id}/photos/{file}", need.getId(), offered).with(as(stranger)))
                .andExpect(status().is3xxRedirection());

        review(need.getFormSubmissionId(), FormSubmissionActionType.VOID);
        mvc.perform(get("/maintenance-needs/{id}/photos/{file}", need.getId(), offered).with(as(plant.otherSupervisor)))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    @DisplayName("two reports of one machine are shown to each other, and only to who may see both")
    void similar() {
        AssetMaintenanceNeed first = raised(plant.theirs, null);
        AssetMaintenanceNeed second = raised(plant.theirs, null);
        send("FORM_UNIT");
        AssetMaintenanceNeed elsewhere = raised(plant.theirs, plant.ours);
        assertThat(similarOf(plant.otherSupervisor, first)).containsExactly(second.getId());
        assertThat(similarOf(plant.supervisor, first)).containsExactlyInAnyOrder(second.getId(), elsewhere.getId());
        move(plant.otherSupervisor, second, MaintenanceNeedService.Action.CANCEL, "تکراری");
        assertThat(similarOf(plant.otherSupervisor, first)).isEmpty();
    }

    @Test
    @DisplayName("a unit named by a need cannot be deleted, as owner or as reporter")
    void theUnitStays() {
        raised(plant.theirs, null);
        for (OperationalUnit unit : List.of(plant.others, plant.ours)) {
            assertThatThrownBy(() -> units.delete(unit.getId())).isInstanceOf(IllegalStateException.class);
        }
    }

    // ------------------------------------------------------------------ equipment nobody recognised

    @Test
    @DisplayName("an unknown code waits in a list, raises no need, and raises it where it belongs once a supervisor names the equipment")
    void identified() throws Exception {
        FormSubmission filing = filed(Map.of("equipment", Map.of("rawCode", "P-نامعلوم", "captureMethod", "MANUAL"), "kind", "نشتی"));
        assertThat(filing.isAwaitingAsset()).isTrue();
        assertThat(needRows.findByFormSubmissionId(filing.getId())).isEmpty();
        String before = SignatureValues.answersHash(filing.getFormData(), fields.resolveForSubmission(filing));

        mvc.perform(get("/form-submissions/awaiting-assets").with(as(plant.supervisor))).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-awaiting-filing=\"" + filing.getId()))).andExpect(content().string(containsString("P-نامعلوم")));
        mvc.perform(get("/form-submissions/awaiting-assets").with(as(plant.otherSupervisor))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("data-awaiting-filing=\"" + filing.getId()))));
        mvc.perform(get("/form-submissions/awaiting-assets/export").with(as(plant.supervisor))).andExpect(status().isOk());
        mvc.perform(get("/form-submissions/{id}", filing.getId()).with(as(plant.supervisor))).andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"assetId\"")));
        mvc.perform(get("/form-submissions/{id}/identify-asset/options", filing.getId()).param("place", "equipment").param("q", plant.theirs.getAssetCode())
                .with(as(plant.supervisor))).andExpect(status().isOk()).andExpect(content().string(containsString(plant.theirs.getAssetCode())));

        mvc.perform(post("/form-submissions/{id}/identify-asset", filing.getId()).param("place", "equipment").param("assetId", "" + plant.theirs.getId())
                .param("expectedUpdatedAt", "1").with(csrf()).with(as(plant.supervisor))).andExpect(flash().attributeExists("errorMessage"));
        mvc.perform(post("/form-submissions/{id}/identify-asset", filing.getId()).param("place", "equipment").param("assetId", "" + plant.theirs.getId())
                .param("expectedUpdatedAt", "" + filing.getUpdatedAt()).with(csrf()).with(as(plant.supervisor))).andExpect(flash().attributeExists("successMessage"));
        flush();

        FormSubmission saved = filingRows.findById(filing.getId()).orElseThrow();
        assertThat(saved.isAwaitingAsset()).isFalse();
        Map<?, ?> answer = (Map<?, ?>) saved.getFormData().get("equipment");
        assertThat(answer.get("code")).isEqualTo(plant.theirs.getAssetCode());
        assertThat(answer.get("rawCode")).isEqualTo("P-نامعلوم");
        assertThat(SignatureValues.answersHash(saved.getFormData(), fields.resolveForSubmission(saved))).as("a signature still covers it").isEqualTo(before);
        assertThat(needRows.findByFormSubmissionId(filing.getId())).singleElement()
                .satisfies(need -> assertThat(need.owners()).containsExactly(plant.others.getId()));
        mvc.perform(get("/form-submissions/{id}", filing.getId()).with(as(plant.supervisor))).andExpect(status().isOk())
                .andExpect(content().string(containsString("در فرم نوشته شده بود"))).andExpect(content().string(containsString("شناسایی تجهیز")));
        assertThatThrownBy(() -> identify(plant.supervisor, filing.getId(), plant.mine)).hasMessageContaining("already been identified");
    }

    @Test
    @DisplayName("only the filing unit's supervisor names it, only equipment the field may hold, and not while it is withdrawn")
    void whoIdentifies() {
        FormSubmission filing = filed(Map.of("equipment", "P-نامعلوم", "kind", "نشتی"));
        assertThatThrownBy(() -> identify(plant.otherSupervisor, filing.getId(), plant.theirs)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> identify(plant.filer, filing.getId(), plant.theirs)).isInstanceOf(AccessDeniedException.class);

        FormDefinition narrow = plant.form("بازدید پمپ ما");
        plant.field(narrow, "equipment", "تجهیز", "asset", Map.of("capture", "OFFLINE", "assetCoverage", "HIERARCHY"));
        em.flush();
        FormSubmitResult result = plant.deliver(plant.filer, narrow, Map.of("equipment", "P-نامعلوم"));
        flush();
        assertThatThrownBy(() -> identify(plant.supervisor, result.getSubmissionId(), plant.theirs)).hasMessageContaining("outside this field's coverage");

        review(filing.getId(), FormSubmissionActionType.VOID);
        assertThatThrownBy(() -> identify(plant.supervisor, filing.getId(), plant.theirs)).isInstanceOf(IllegalStateException.class);
        assertThat(awaiting(plant.supervisor)).doesNotContain(filing.getId()).contains(result.getSubmissionId());
    }

    @Test
    @DisplayName("an unknown code in one row of a group is named by that row, and the other rows stay")
    void inARow() {
        FormDefinition rounds = plant.form("فهرست تجهیزات");
        plant.field(rounds, "items", "موارد", "lines", Map.of("columns", List.of(
                Map.of("key", "machine", "label", "تجهیز", "dataType", "asset", "validation", Map.of("capture", "OFFLINE", "assetCoverage", "HIERARCHY")),
                Map.of("key", "word", "label", "شرح", "dataType", "text"))));
        em.flush();
        FormSubmitResult result = plant.deliver(plant.filer, rounds, Map.of("items", List.of(
                Map.of("rowId", "r1", "machine", "id:" + plant.mine.getId(), "word", "الف"), Map.of("rowId", "r2", "machine", "X-9", "word", "ب"))));
        assertThat(result.getOutcome()).as(result.getMessage()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        flush();
        FormSubmission filing = filingRows.findById(result.getSubmissionId()).orElseThrow();
        var place = identification.places(filing).getFirst();
        assertThat(place.raw()).isEqualTo("X-9");
        plant.plant.as(plant.supervisor, "SUPERVISOR", () -> identification.identify(plant.supervisor.getId(), filing.getId(), place.path(), plant.mine.getId(), null));
        flush();
        List<?> rows = (List<?>) filingRows.findById(filing.getId()).orElseThrow().getFormData().get("items");
        assertThat(rows).hasSize(2);
        assertThat(((Map<?, ?>) ((Map<?, ?>) rows.get(1)).get("machine")).get("code")).isEqualTo(plant.mine.getAssetCode());
        assertThat(((Map<?, ?>) rows.get(1)).get("word")).isEqualTo("ب");
    }

    // ------------------------------------------------------------------ what the reporter is told

    @Test
    @DisplayName("starting and closing the work reach the filer's own history with the note, without changing the filing")
    void theResult() {
        AssetMaintenanceNeed need = raised(plant.theirs, null);
        FormSubmission filing = filingRows.findById(need.getFormSubmissionId()).orElseThrow();
        long seen = filing.getHistoryPosition();

        move(plant.otherSupervisor, need, MaintenanceNeedService.Action.START, null);
        FormSubmissionDto started = pulled(seen);
        assertThat(started.getNeeds()).singleElement().satisfies(result -> {
            assertThat(result.state()).isEqualTo("IN_PROGRESS");
            assertThat(result.typeLabel()).isEqualTo("نشتی");
            assertThat(result.closeNote()).isNull();
        });
        assertThat(started.getUpdatedAt()).isEqualTo(filing.getUpdatedAt());

        move(plant.otherSupervisor, need, MaintenanceNeedService.Action.DONE, "کاسه‌نمد عوض شد");
        assertThat(pulled(seen).getNeeds()).singleElement().satisfies(result -> assertThat(result.closeNote()).isEqualTo("کاسه‌نمد عوض شد"));

        // A note from before the closer was told it would be read stays inside the panel.
        jdbc.update("UPDATE asset_maintenance_needs SET close_note_shared = false WHERE id = ?", need.getId());
        em.clear();
        assertThat(pulled(seen).getNeeds().getFirst().closeNote()).isNull();
        // Somebody else who may open the filing is told nothing of it here.
        assertThat(history.copyFor(plant.supervisor.getId(), filingRows.findById(filing.getId()).orElseThrow()).getNeeds()).isNull();
        assertThat(history.copyFor(plant.filer.getId(), filingRows.findById(filing.getId()).orElseThrow()).getNeeds()).hasSize(1);
    }

    // ------------------------------------------------------------------ helpers

    private void send(String destination) {
        save(destination, "FORM_UNIT".equals(destination) ? "team" : null, null);
    }

    private void save(String destination, String unitField, String photoField) {
        em.flush();
        forms.saveMaintenanceNeedMapping(form.getId(), "equipment", "kind", null, "note", destination, unitField, photoField,
                fields.activeDefinitions(form.getId()));
        em.flush();
    }

    private static Map<String, Object> answers(AssetEntry asset, OperationalUnit team, Map<String, Object> more) {
        Map<String, Object> answers = new LinkedHashMap<>(more);
        answers.put("equipment", "id:" + asset.getId());
        answers.put("kind", "نشتی");
        if (team != null) {
            answers.put("team", team.getId());
        }
        return answers;
    }

    private AssetMaintenanceNeed raised(AssetEntry asset, OperationalUnit team) {
        return needOf(filed(answers(asset, team, Map.of())));
    }

    private AssetMaintenanceNeed needOf(FormSubmission filing) {
        return needRows.findByFormSubmissionId(filing.getId()).getFirst();
    }

    private FormSubmission filed(Map<String, Object> answers) {
        FormSubmitResult result = plant.deliver(plant.filer, form, answers);
        assertThat(result.getOutcome()).as(result.getMessage()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        flush();
        return filingRows.findById(result.getSubmissionId()).orElseThrow();
    }

    private void correct(Long filingId, AssetEntry asset) {
        review(filingId, FormSubmissionActionType.REOPEN);
        FormSubmitRequest again = new FormSubmitRequest();
        again.setSubmissionId(filingId);
        again.setClientActionId("again-" + UUID.randomUUID());
        again.setFormData(answers(asset, null, Map.of()));
        FormSubmitResult result = plant.plant.as(plant.supervisor, "SUPERVISOR", () -> filings.submitFinal(plant.supervisor.getId(), again, ActionSource.WEB));
        assertThat(result.getOutcome()).as(result.getMessage()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        flush();
    }

    private void review(Long filingId, FormSubmissionActionType action) {
        plant.plant.as(plant.supervisor, "SUPERVISOR", () -> filings.review(filingId, plant.supervisor.getId(), ActionSource.WEB, action, "اصلاح", null));
        flush();
    }

    private void move(User user, AssetMaintenanceNeed need, MaintenanceNeedService.Action action, String note) {
        plant.plant.as(user, "SUPERVISOR", () -> {
            needs.transition(need.getId(), action, note, user.getId());
        });
        flush();
    }

    private void identify(User user, Long filingId, AssetEntry asset) {
        plant.plant.as(user, "SUPERVISOR", () -> identification.identify(user.getId(), filingId, "equipment", asset.getId(), null));
    }

    @Test
    @DisplayName("an asset with many open needs costs its page no more questions than one with two")
    void similarIsBounded() {
        AssetMaintenanceNeed first = raised(plant.theirs, null);
        raised(plant.theirs, null);
        long few = questions(first);
        for (int i = 0; i < 6; i++) {
            raised(plant.theirs, null);
        }
        assertThat(questions(first)).isEqualTo(few);
    }

    private long questions(AssetMaintenanceNeed need) {
        em.flush();
        em.clear();
        var statistics = em.getEntityManagerFactory().unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        similarOf(plant.otherSupervisor, need);
        return statistics.getPrepareStatementCount();
    }

    private List<Long> awaiting(User user) {
        return plant.plant.as(user, "SUPERVISOR", () -> identification.findVisible(PageRequest.of(0, 50)).map(FormSubmission::getId).getContent());
    }

    private List<Long> listed(User user, NeedUnitRole role) {
        return plant.plant.as(user, "SUPERVISOR", () -> needs.findVisible(List.of(MaintenanceNeedState.values()), null, null, role, PageRequest.of(0, 50))
                .map(AssetMaintenanceNeed::getId).getContent());
    }

    private List<Long> similarOf(User user, AssetMaintenanceNeed need) {
        return plant.plant.as(user, "SUPERVISOR", () -> needs.similarOpen(needs.requireVisible(need.getId())).stream().map(AssetMaintenanceNeed::getId).toList());
    }

    private FormSubmissionDto pulled(long after) {
        return history.historyPage(plant.filer.getId(), after, null, 0, 50, null).items().getFirst();
    }

    private AssetMaintenanceNeed reload(AssetMaintenanceNeed need) {
        return needRows.findById(need.getId()).orElseThrow();
    }

    private void flush() {
        em.flush();
        em.clear();
    }

    private RequestPostProcessor as(User user) {
        return authentication(plant.plant.signIn(user, "SUPERVISOR"));
    }

    private void picture(Long filingId, String field, String id) throws Exception {
        Attachment file = new Attachment();
        file.setId(id);
        file.setFormSubmissionId(filingId);
        file.setFieldKey(field);
        file.setKind(AttachmentKind.IMAGE);
        file.setMimeType("image/jpeg");
        file.setSizeBytes(3L);
        file.setUploadedAt(1L);
        file.setStorageKey(storage.store(id, new byte[]{1, 2, 3}, "image/jpeg"));
        attachments.saveAndFlush(file);
    }
}
