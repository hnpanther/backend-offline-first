package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.AssignmentType;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.AttachmentKind;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.*;
import com.hnp.backendofflinefirst.repository.*;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.LogSheetGenerationService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The web fill page edits one asset at a time, in a dialog that saves itself.
 *
 * <p>The page used to hold every asset's inputs in one form and submit the lot. It now shows each
 * asset's stored readings read-only and opens a dialog to change them, and confirming that dialog
 * posts <em>that asset alone</em> to {@code POST /log-sheets/{id}/entries/{entryId}/draft}.
 *
 * <p>Three things had to stay true through that change, and each is asserted here rather than
 * assumed from the fact that the underlying service was not modified:
 *
 * <ol>
 *   <li><b>History.</b> Replacing a reading somebody already took still writes a revision, and
 *       recording one for the first time still does not. This is the property the request named
 *       explicitly, and it comes from {@code applyWebEntryValues} — the same code the old form
 *       used — but a per-entry map is a new shape for it.</li>
 *   <li><b>Isolation.</b> A save that names one asset must not touch, blank, or re-stamp any
 *       other. The old form posted every asset every time, so nothing depended on this; now
 *       everything does.</li>
 *   <li><b>Scope.</b> The path carries a sheet id and an entry id. If the entry is not checked
 *       against the sheet, the first decides access while the second decides what is written.</li>
 * </ol>
 */
class WebFillEntryDialogIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired LogSheetEntryRepository logSheetEntryRepository;
    @Autowired LogSheetEntryRevisionRepository revisionRepository;
    @Autowired AttachmentRepository attachmentRepository;
    @Autowired LogSheetRepository logSheetRepository;
    @Autowired UserRepository userRepository;
    @Autowired RoleRepository roleRepository;
    @Autowired UserRoleRepository userRoleRepository;
    @Autowired UnitOperatorRepository unitOperatorRepository;
    @Autowired OperationalUnitRepository operationalUnitRepository;
    @Autowired LocationRepository locationRepository;
    @Autowired SubFunctionRepository subFunctionRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired FieldDefinitionRepository fieldDefinitionRepository;
    @Autowired LogSheetTemplateRepository templateRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired LogSheetGenerationService generationService;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired jakarta.persistence.EntityManagerFactory entityManagerFactory;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private static final String FILL = "CAP:LOGSHEET_COMPLETE_WEB_ANY";
    private static final String COMPLETE = "POST:/log-sheets/{id}/complete";

    // ── the value, and the summary that comes back ──────────────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void savingOneAssetStoresItsValuesAndAnswersWithThatAssetsSummary() throws Exception {
        Fixture f = seed();

        mockMvc.perform(post("/log-sheets/{id}/entries/{entryId}/draft", f.sheetId(), f.firstEntryId())
                        .param("fd_" + f.firstEntryId() + "_temp", "42")
                        .with(csrf()))
                .andExpect(status().isOk())
                // The answer is the read-only summary the card swaps in, not JSON — so it has to
                // carry the value a person will read.
                .andExpect(content().string(containsString("42")))
                .andExpect(content().string(containsString("data-entry-summary")));

        assertThat(entry(f.firstEntryId()).getFormData()).containsEntry("temp", "42");
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void theSummaryNamesAParameterNobodyAnsweredRatherThanOmittingIt() throws Exception {
        // `tableAll`, not `table`. "Not measured" and "not a parameter of this class" are the two
        // things the person filling the sheet most needs to tell apart.
        Fixture f = seed();

        mockMvc.perform(post("/log-sheets/{id}/entries/{entryId}/draft", f.sheetId(), f.firstEntryId())
                        .param("fd_" + f.firstEntryId() + "_temp", "")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Temperature")))
                .andExpect(content().string(containsString("ثبت نشده")));
    }

    // ── history: the property the request named ─────────────────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void correctingAReadingThroughTheDialogKeepsWhatItReplaced() throws Exception {
        Fixture f = seed();
        save(f.sheetId(), f.firstEntryId(), "temp", "10");

        save(f.sheetId(), f.firstEntryId(), "temp", "99");

        List<LogSheetEntryRevision> history =
                revisionRepository.findByLogSheetEntryIdOrderByIdAsc(f.firstEntryId());
        assertThat(history).hasSize(1);
        assertThat(history.get(0).getFormData()).containsEntry("temp", "10");
        assertThat(entry(f.firstEntryId()).getFormData()).containsEntry("temp", "99");
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void recordingAReadingForTheFirstTimeWritesNoHistory() throws Exception {
        // The counterweight. A revision means "this replaced something"; writing one here would
        // put a correction in the record that never happened.
        Fixture f = seed();

        save(f.sheetId(), f.firstEntryId(), "temp", "10");

        assertThat(revisionRepository.findByLogSheetEntryIdOrderByIdAsc(f.firstEntryId())).isEmpty();
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void confirmingTheDialogWithoutChangingAnythingWritesNoHistory() throws Exception {
        // Opening a dialog to look at a reading and pressing save is not a correction. Without
        // this the table would grow a row every time somebody checked a value.
        Fixture f = seed();
        save(f.sheetId(), f.firstEntryId(), "temp", "10");

        save(f.sheetId(), f.firstEntryId(), "temp", "10");

        assertThat(revisionRepository.findByLogSheetEntryIdOrderByIdAsc(f.firstEntryId())).isEmpty();
    }

    // ── isolation: everything now depends on this ───────────────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void savingOneAssetLeavesTheOtherAssetOnTheSheetUntouched() throws Exception {
        Fixture f = seed();
        save(f.sheetId(), f.secondEntryId(), "temp", "second-value");
        LogSheetEntry before = entry(f.secondEntryId());

        save(f.sheetId(), f.firstEntryId(), "temp", "first-value");

        LogSheetEntry after = entry(f.secondEntryId());
        assertThat(after.getFormData()).containsEntry("temp", "second-value");
        assertThat(after.getUpdatedAt())
                .as("an untouched asset must not be re-stamped by another asset's save")
                .isEqualTo(before.getUpdatedAt());
        assertThat(revisionRepository.findByLogSheetEntryIdOrderByIdAsc(f.secondEntryId()))
                .as("nor gain a revision")
                .isEmpty();
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void aDialogPostCarryingAnotherAssetsFieldsWritesOnlyTheAssetInThePath() throws Exception {
        // The path decides what is written, not the body. A stale page, or a hand-made request,
        // must not be able to write a second asset by naming it in the parameters.
        Fixture f = seed();

        mockMvc.perform(post("/log-sheets/{id}/entries/{entryId}/draft", f.sheetId(), f.firstEntryId())
                        .param("fd_" + f.firstEntryId() + "_temp", "mine")
                        .param("fd_" + f.secondEntryId() + "_temp", "smuggled")
                        .with(csrf()))
                .andExpect(status().isOk());

        assertThat(entry(f.firstEntryId()).getFormData()).containsEntry("temp", "mine");
        assertThat(entry(f.secondEntryId()).getFormData())
                .as("the asset named only in the body must be untouched")
                .doesNotContainEntry("temp", "smuggled");
    }

    // ── scope ───────────────────────────────────────────────────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void anEntryBelongingToAnotherSheetIsRefused() throws Exception {
        // A redirect rather than a 4xx, because this is the web chain: WebExceptionHandler turns
        // the refusal into a flash message and sends the browser somewhere. What matters, and
        // what is asserted, is that nothing was written — the status only says it did not render.
        Fixture mine = seed();
        Fixture other = seed();

        mockMvc.perform(post("/log-sheets/{id}/entries/{entryId}/draft",
                        mine.sheetId(), other.firstEntryId())
                        .param("fd_" + other.firstEntryId() + "_temp", "crossed")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(entry(other.firstEntryId()).getFormData())
                .as("the other sheet's asset must be untouched")
                .doesNotContainEntry("temp", "crossed");
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL})
    void withoutTheCompletePermissionTheDialogCannotSave() throws Exception {
        Fixture f = seed();

        mockMvc.perform(post("/log-sheets/{id}/entries/{entryId}/draft", f.sheetId(), f.firstEntryId())
                        .param("fd_" + f.firstEntryId() + "_temp", "42")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(entry(f.firstEntryId()).getFormData()).doesNotContainEntry("temp", "42");
    }

    // ── the attachment endpoints on this page carry two ids ─────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void anAttachmentFromAnotherSheetCannotBeDeletedThroughThisSheetsUrl() throws Exception {
        // The URL carries a sheet id and an attachment id, and until this was checked they
        // answered different questions: the sheet id decided whether the actor may act, the
        // attachment id decided what was acted on. `AttachmentService.delete` resolves the owning
        // sheet from the attachment itself, so it could never see the mismatch — a user who may
        // fill sheet A could delete a file from sheet B by naming A in the path.
        Fixture mine = seed();
        Fixture other = seed();
        String strangersFile = attachmentOn(other);

        mockMvc.perform(post("/log-sheets/{id}/attachments/{attachmentId}/delete",
                        mine.sheetId(), strangersFile)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(attachmentRepository.findById(strangersFile))
                .as("the other sheet's file must survive")
                .isPresent();
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void anAttachmentOnThisSheetIsStillDeletable() throws Exception {
        // The counterweight. The check above must not cost the page its own delete button.
        Fixture f = seed();
        String ownFile = attachmentOn(f);

        mockMvc.perform(post("/log-sheets/{id}/attachments/{attachmentId}/delete",
                        f.sheetId(), ownFile)
                        .with(csrf()))
                .andExpect(status().isOk());

        assertThat(attachmentRepository.findById(ownFile)).isEmpty();
    }

    /** A stored attachment row on that fixture's first asset. Bytes are irrelevant here. */
    private String attachmentOn(Fixture f) {
        LogSheetEntry entry = entry(f.firstEntryId());
        Attachment attachment = new Attachment();
        attachment.setId(UUID.randomUUID().toString());
        attachment.setLogSheetId(f.sheetId());
        attachment.setAssetId(entry.getAssetId());
        attachment.setFieldKey("photo");
        attachment.setKind(AttachmentKind.IMAGE);
        attachment.setMimeType("image/png");
        attachment.setSizeBytes(1L);
        attachment.setStorageKey("test/" + attachment.getId());
        attachment.setUploadedAt(System.currentTimeMillis());
        return attachmentRepository.saveAndFlush(attachment).getId();
    }

    // ── the rest of the sheet ───────────────────────────────────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void aPerAssetSaveDoesNotClearTheSheetsNotes() throws Exception {
        // The dialog does not show the notes field, so it sends none. `applyWebNotes` reads a
        // null as "not submitted" rather than "cleared" — asserted because the opposite reading
        // would silently erase a supervisor's note on every asset save.
        Fixture f = seed();
        LogSheet sheet = logSheetRepository.findById(f.sheetId()).orElseThrow();
        sheet.setNotes("یادداشت سرپرست");
        logSheetRepository.saveAndFlush(sheet);

        save(f.sheetId(), f.firstEntryId(), "temp", "42");

        assertThat(logSheetRepository.findById(f.sheetId()).orElseThrow().getNotes())
                .isEqualTo("یادداشت سرپرست");
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void aPerAssetSaveMarksTheSheetAsHavingAWebDraft() throws Exception {
        Fixture f = seed();
        assertThat(logSheetRepository.findById(f.sheetId()).orElseThrow().getDraftSavedAt()).isNull();

        save(f.sheetId(), f.firstEntryId(), "temp", "42");

        LogSheet after = logSheetRepository.findById(f.sheetId()).orElseThrow();
        assertThat(after.getDraftSavedAt()).isNotNull();
        assertThat(after.getDraftSource()).isEqualTo("WEB");
    }

    // ── helpers ─────────────────────────────────────────────────────────────────────────────

    // Roadmap §62: a free-text answer is at most 8,000 characters. The input stops typing there, and
    // a value past it — a client that ignores the input — is refused with the worded sentence and
    // stores nothing. The two numbers must stay the same, which is why the attribute is pinned here.
    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE, "GET:/log-sheets/{id}/fill"})
    void aFreeTextAnswerStopsAndIsRefusedAtTheSameLength() throws Exception {
        Fixture f = seed();

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/log-sheets/{id}/entries/{entryId}/editor", f.sheetId(), f.firstEntryId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.matchesPattern(
                        "(?s).*name=\"fd_" + f.firstEntryId() + "_temp\"[^>]*maxlength=\""
                                + com.hnp.backendofflinefirst.domain.FormDataValidationSupport.MAX_FREE_TEXT_LENGTH
                                + "\".*|(?s).*maxlength=\""
                                + com.hnp.backendofflinefirst.domain.FormDataValidationSupport.MAX_FREE_TEXT_LENGTH
                                + "\"[^>]*name=\"fd_" + f.firstEntryId() + "_temp\".*")));

        String tooLong = "ب".repeat(com.hnp.backendofflinefirst.domain.FormDataValidationSupport.MAX_FREE_TEXT_LENGTH + 1);
        mockMvc.perform(post("/log-sheets/{id}/entries/{entryId}/draft", f.sheetId(), f.firstEntryId())
                        .param("fd_" + f.firstEntryId() + "_temp", tooLong)
                        .with(csrf()))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string(containsString("حداکثر 8000 نویسه می‌پذیرد")));

        assertThat(entry(f.firstEntryId()).getFormData() == null
                || !entry(f.firstEntryId()).getFormData().containsKey("temp")).isTrue();
    }

    // ── cost: one asset's save must not grow with the round (roadmap §8c) ───────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE})
    void oneAssetsSaveCostsTheSameOnATwoAssetRoundAndAFortyAssetRound() throws Exception {
        // It read every entry of the sheet three times and every attachment once, so filling a
        // 300-asset round was 300 saves of 900 rows each. Each extra asset here also carries a
        // photo, so a save that still read the whole sheet's media would count it too.
        Fixture small = seed(2, 2);
        Fixture large = seed(40, 2);
        photoOnEveryAsset(large.sheetId());
        photoOnEveryAsset(small.sheetId());
        save(small.sheetId(), small.firstEntryId(), "reading_1", "1");
        save(large.sheetId(), large.firstEntryId(), "reading_1", "1");

        long smallRows = rowsReadBy(small.sheetId(), small.secondEntryId());
        long largeRows = rowsReadBy(large.sheetId(), large.secondEntryId());

        assertThat(largeRows)
                .as("entity rows one save loads: %d on 2 assets, %d on 40", smallRows, largeRows)
                .isEqualTo(smallRows);
        assertThat(entry(large.secondEntryId()).getFormData()).containsEntry("reading_1", "7");
        assertThat(entry(large.firstEntryId()).getFormData())
                .as("the asset saved earlier is untouched")
                .containsEntry("reading_1", "1");
    }

    private long rowsReadBy(Long sheetId, Long entryId) throws Exception {
        var statistics = entityManagerFactory.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        boolean previous = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            save(sheetId, entryId, "reading_1", "7");
            return statistics.getEntityLoadCount();
        } finally {
            statistics.setStatisticsEnabled(previous);
        }
    }

    private void photoOnEveryAsset(Long sheetId) {
        for (LogSheetEntry e : logSheetEntryRepository.findByLogSheetId(sheetId)) {
            Attachment a = new Attachment();
            a.setId(UUID.randomUUID().toString());
            a.setLogSheetId(sheetId);
            a.setAssetId(e.getAssetId());
            a.setFieldKey("photo");
            a.setKind(AttachmentKind.IMAGE);
            a.setMimeType("image/jpeg");
            a.setSizeBytes(10L);
            a.setStorageKey("t/" + a.getId() + ".jpg");
            a.setUploadedAt(System.currentTimeMillis());
            attachmentRepository.save(a);
        }
    }

    private void save(Long sheetId, Long entryId, String key, String value) throws Exception {
        mockMvc.perform(post("/log-sheets/{id}/entries/{entryId}/draft", sheetId, entryId)
                        .param("fd_" + entryId + "_" + key, value)
                        .with(csrf()))
                .andExpect(status().isOk());
    }

    private LogSheetEntry entry(Long entryId) {
        return logSheetEntryRepository.findById(entryId).orElseThrow();
    }

    private record Fixture(Long sheetId, Long firstEntryId, Long secondEntryId) {}

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE, "GET:/log-sheets/{id}/fill"})
    void largeFillPageOpensOneEquipmentEditorAtATime() throws Exception {
        Fixture f = seed(24, 12);
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/log-sheets/{id}/fill", f.sheetId());
        mockMvc.perform(request).andExpect(status().isOk());
        long start = System.nanoTime();
        var page = mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse();
        System.out.printf("Fill fixture: 24 assets x 12 fields, %d bytes, warm render %d ms%n",
                page.getContentAsByteArray().length, (System.nanoTime() - start) / 1_000_000);
        assertThat(page.getContentAsString()).contains("entryCardList", "data-detail-url")
                .doesNotContain("data-entry-dialog=", "fd_" + f.firstEntryId() + "_reading_1");
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/log-sheets/{id}/entries/{entryId}/editor", f.sheetId(), f.firstEntryId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("fd_" + f.firstEntryId() + "_reading_1")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("fd_" + f.secondEntryId() + "_temp"))));
    }

    // ── an alarm carried in from earlier rounds ─────────────────────────────────────────────

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE, "GET:/log-sheets/{id}/fill"})
    void anAlarmFromEarlierRoundsIsNamedBeforeAnythingIsTypedAndApartFromTheValueBeingTyped() throws Exception {
        Fixture f = seed(2, 2);
        LogSheetEntry first = logSheetEntryRepository.findById(f.firstEntryId()).orElseThrow();
        Long unitId = logSheetRepository.findById(f.sheetId()).orElseThrow().getOperationalUnitId();
        Long ruleId = jdbc.queryForObject("""
                INSERT INTO alarm_rules (scope, name, trigger_severity, consecutive_readings, clear_after_readings,
                    priority, expected_action, active, created_at, updated_at)
                VALUES ('FIELDS', ?, 'WARNING', 1, 1, 'MEDIUM', 'بررسی', true, 1, 1) RETURNING id
                """, Long.class, "dlg-rule-" + System.nanoTime());
        jdbc.update("""
                INSERT INTO alarms(alarm_rule_id, asset_id, field_definition_id, field_key, field_label,
                    asset_name, operational_unit_id, state, severity, priority, trigger_severity,
                    consecutive_readings, clear_after_readings, expected_action, occurrence_count,
                    condition_met_at, first_reading_at, last_reading_at, last_value, created_at, updated_at)
                VALUES (?, ?, 1, 'reading_1', 'Reading 1', ?, ?, 'OPEN', 'DANGER', 'MEDIUM', 'DANGER',
                    1, 1, 'بررسی', 1, 5000, 5000, 5000, '95', 5000, 5000)
                """, ruleId, first.getAssetId(), first.getAssetName(), unitId);

        String page = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/log-sheets/{id}/fill", f.sheetId()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        // On the asset's header, with nothing filled: which parameter, and how bad.
        assertThat(page).contains("data-open-alarm-field=\"reading_1\"", "data-open-alarm-severity=\"DANGER\"",
                "هشدار باز از قبل");
        // Beside that one field in the dialog, and nowhere else: the other asset and the other
        // field carry no mark, and the legend explains the mark against the typed-value border.
        assertThat(page.split("data-field-open-alarm=\"DANGER\"", -1)).hasSize(2);
        assertThat(page.split("data-open-alarm-fields", -1)).hasSize(2);
        assertThat(page.split("data-alarm-legend", -1)).hasSize(2);
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {FILL, COMPLETE, "GET:/log-sheets/{id}/fill"})
    void theDeferredEditorRendersAnAssetWhoseLastRoundBreached() throws Exception {
        Fixture f = seed(2, 2);
        LogSheetEntry first = logSheetEntryRepository.findById(f.firstEntryId()).orElseThrow();
        LogSheet open = logSheetRepository.findById(f.sheetId()).orElseThrow();
        long earlier = System.currentTimeMillis() - 86_400_000L;
        LogSheet accepted = new LogSheet();
        accepted.setTemplateName("Dialog earlier round");
        accepted.setOperationalUnitId(open.getOperationalUnitId());
        accepted.setStatus(LogSheetStatus.SUBMITTED);
        accepted.setOrigin(GenerationMode.MANUAL);
        accepted.setCompletedAt(earlier);
        accepted.setCreatedAt(earlier);
        accepted.setUpdatedAt(earlier);
        accepted = logSheetRepository.saveAndFlush(accepted);
        LogSheetEntry breached = new LogSheetEntry();
        breached.setLogSheetId(accepted.getId());
        breached.setAssetId(first.getAssetId());
        breached.setAssetName(first.getAssetName());
        breached.setClassId(first.getClassId());
        breached.setFormData(new java.util.LinkedHashMap<>(java.util.Map.of("reading_1", 95)));
        breached.setCreatedAt(earlier);
        breached.setUpdatedAt(earlier);
        breached = logSheetEntryRepository.saveAndFlush(breached);
        jdbc.update("UPDATE log_sheet_entries SET max_severity = 'DANGER', breached_fields = '[\"reading_1\"]'::jsonb WHERE id = ?",
                breached.getId());

        // The severity dot's label used to be a bean call inside th:attr, which Thymeleaf
        // evaluates in restricted mode: the editor failed for exactly this asset.
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/log-sheets/{id}/entries/{entryId}/editor", f.sheetId(), f.firstEntryId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("asset-card-history-dot")))
                .andExpect(content().string(containsString("aria-label=\"خطر\"")))
                .andExpect(content().string(containsString("data-breached=\"true\"")));
    }

    private Fixture seed() {
        return seed(2, 1);
    }

    private Fixture seed(int assetCount, int fieldCount) {
        long now = System.currentTimeMillis();
        long nano = System.nanoTime();

        OperationalUnit unit = new OperationalUnit();
        unit.setCode("DLG-BU-" + nano);
        unit.setName("Dialog Unit");
        unit.setCreatedAt(now);
        unit.setUpdatedAt(now);
        unit = operationalUnitRepository.saveAndFlush(unit);

        Location location = new Location();
        location.setCode("DLG-LOC-" + nano);
        location.setName("Dialog Hall");
        location.setCreatedAt(now);
        location.setUpdatedAt(now);
        location = locationRepository.saveAndFlush(location);


        AssetClass assetClass = new AssetClass();
        assetClass.setName("Dialog Pump " + nano);
        assetClass.setCreatedAt(now);
        assetClass.setUpdatedAt(now);
        assetClass = assetClassRepository.saveAndFlush(assetClass);

        FieldDefinition def = new FieldDefinition();
        def.setClassId(assetClass.getId());
        def.setKey("temp");
        def.setLabel("Temperature");
        def.setDataType("text");
        def.setRequired(false);
        def.setOrder(1);
        def.setCreatedAt(now);
        def.setUpdatedAt(now);
        fieldDefinitionRepository.saveAndFlush(def);

        // Two assets, because the isolation tests need a second one to leave alone — and one
        // sub-function each, because `ux_asset_entries_active_sub_function` allows only one
        // active asset per sub-function. See docs/hierarchy.md.
        for (int i = 1; i < fieldCount; i++) {
            FieldDefinition extra = new FieldDefinition();
            extra.setClassId(assetClass.getId());
            extra.setKey("reading_" + i);
            extra.setLabel("Reading " + i);
            extra.setDataType("number");
            extra.setOrder(i + 1);
            extra.setCreatedAt(now);
            extra.setUpdatedAt(now);
            fieldDefinitionRepository.save(extra);
        }
        for (int i = 1; i <= assetCount; i++) {
            SubFunction subFunction = new SubFunction();
            subFunction.setCode("DLG-SF" + i + "-" + nano);
            subFunction.setName("Dialog Sub " + i);
            subFunction.setTag("NFC-DLG" + i + "-" + nano);
            subFunction.setCreatedAt(now);
            subFunction.setUpdatedAt(now);
            hierarchyService.applySubFunctionParent(
                    subFunction, AssetHierarchyService.SCOPE_LOCATION, location.getId());
            subFunction = hierarchyService.saveSubFunction(subFunction);

            AssetEntry asset = new AssetEntry();
            asset.setAssetCode("DLG-A" + i + "-" + nano);
            asset.setAssetName("Pump " + i);
            asset.setClassId(assetClass.getId());
            asset.setSubFunctionId(subFunction.getId());
            asset.setCreatedAt(now);
            asset.setUpdatedAt(now);
            assetEntryRepository.saveAndFlush(asset);
        }

        LogSheetTemplate template = new LogSheetTemplate();
        template.setName("Dialog Template " + nano);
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

        LogSheet sheet = generationService.generateFromTemplate(
                template, GenerationMode.MANUAL, null, now);

        User operator = operator(unit.getId(), nano);
        sheet.setAssigneeUserId(operator.getId());
        sheet.setAssignmentType(AssignmentType.SUPERVISOR_ASSIGNED);
        sheet.setAssignedAt(now);
        sheet.setDueAt(now + 3_600_000L);
        sheet.setStatus(LogSheetStatus.IN_PROGRESS);
        logSheetRepository.saveAndFlush(sheet);

        List<LogSheetEntry> entries = logSheetEntryRepository.findByLogSheetId(sheet.getId()).stream()
                .sorted(Comparator.comparing(LogSheetEntry::getId))
                .toList();
        assertThat(entries).hasSize(assetCount);
        return new Fixture(sheet.getId(), entries.get(0).getId(), entries.get(1).getId());
    }

    private User operator(Long unitId, long nano) {
        long now = System.currentTimeMillis();
        User user = new User();
        user.setUsername("dlg-op-" + nano);
        user.setPersonnelCode("PC-" + UUID.randomUUID());
        user.setFullName("Dialog Operator");
        user.setPasswordHash("{noop}x");
        user.setActive(true);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        user = userRepository.saveAndFlush(user);

        UserRole userRole = new UserRole();
        userRole.setUserId(user.getId());
        userRole.setRoleId(roleRepository.findByCode("OPERATOR").orElseThrow().getId());
        userRoleRepository.saveAndFlush(userRole);

        UnitOperator link = new UnitOperator();
        link.setUnitId(unitId);
        link.setUserId(user.getId());
        unitOperatorRepository.saveAndFlush(link);
        return user;
    }
}
