package com.hnp.backendofflinefirst.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.domain.IntegrationFormScope;
import com.hnp.backendofflinefirst.domain.IntegrationKeyScope;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.ApiKeyScopeService;
import com.hnp.backendofflinefirst.service.ApiKeyService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The integration API's form filings (V68, roadmap §68), through HTTP — the scope, the window, every
 * filter, the paging and the detail, against rows whose timestamps the test controls.
 *
 * <p>Five filings, all in a window of the year 2001 no other test writes into: three of form one
 * (SUBMITTED in unit A, APPROVED in unit B, VOIDED in unit A), one of form two (SUBMITTED in unit A,
 * an asset named inside a line), and a draft of form one that must never leave. Not
 * {@code @Transactional}: usage and audit rows are written on other threads.
 */
class IntegrationFormApiIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String BASE = "/integration/v1/form-submissions";

    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper objectMapper;
    @Autowired ApiKeyService apiKeyService;
    @Autowired ApiKeyScopeService apiKeyScopeService;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired UserRepository userRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.hnp.backendofflinefirst.service.AttachmentStorageService attachmentStorageService;
    @Autowired com.hnp.backendofflinefirst.security.IntegrationApiKeyFilter integrationApiKeyFilter;

    private MockMvc mockMvc;
    private final List<Long> keyIds = new ArrayList<>();
    private final List<Long> filingIds = new ArrayList<>();
    private final List<String> storedFiles = new ArrayList<>();
    private String tag;
    private long t0;
    private OperationalUnit unitA;
    private OperationalUnit unitB;
    private User reporter;
    private Long formOne;
    private Long formTwo;
    private Long submittedA;
    private Long approvedB;
    private Long voidedA;
    private Long lineFiling;
    private Long draft;
    private final long pumpId = 900_000_000L + ThreadLocalRandom.current().nextLong(1_000_000L);
    private final long motorId = pumpId + 1;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        tag = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        // A window in 2001 nobody else writes into, moved per run so two runs never meet.
        t0 = Instant.parse("2001-01-01T00:00:00Z").toEpochMilli()
                + ThreadLocalRandom.current().nextLong(300L) * 86_400_000L;
        long now = System.currentTimeMillis();
        unitA = unit("IFA-" + tag, "واحد فرم الف", now);
        unitB = unit("IFB-" + tag, "واحد فرم ب", now);
        User u = new User();
        u.setUsername("if-" + tag.toLowerCase());
        u.setFullName("گزارشگر آزمایشی");
        u.setPersonnelCode("PC-" + tag);
        u.setPasswordHash("x");
        u.setActive(true);
        reporter = userRepository.save(u);

        formOne = form("IF1_" + tag, "فرم بازدید ایمنی", now);
        formTwo = form("IF2_" + tag, "فرم ثبت خرابی", now);

        submittedA = filing(formOne, "SUBMITTED", unitA, t0 + 1_000, t0 + 1_000,
                "{\"note\":\"first\",\"pump\":{\"assetId\":" + pumpId + ",\"code\":\"P-1\",\"label\":\"پمپ\","
                        + "\"resolution\":\"RESOLVED\"}}");
        approvedB = filing(formOne, "APPROVED", unitB, t0 + 2_000, t0 + 5_000, "{\"note\":\"second\"}");
        voidedA = filing(formOne, "VOIDED", unitA, t0 + 3_000, t0 + 3_000, "{\"note\":\"third\"}");
        lineFiling = filing(formTwo, "SUBMITTED", unitA, t0 + 1_500, t0 + 1_500,
                "{\"items\":[{\"rowId\":\"r1\",\"equipment\":{\"assetId\":" + motorId
                        + ",\"code\":\"M-1\",\"resolution\":\"RESOLVED\"},\"qty\":2}]}");
        draft = filing(formOne, "DRAFT", unitA, null, t0 + 1_200, "{\"note\":\"unfinished\"}");

        jdbc.update("UPDATE form_submissions SET approved_at = ?, approved_by_user_id = ? WHERE id = ?",
                t0 + 5_000, reporter.getId(), approvedB);
        jdbc.update("""
                INSERT INTO form_submission_action_log (form_submission_id, action, source, actor_user_id,
                    action_at, recorded_at, comment)
                VALUES (?, 'SUBMIT', 'MOBILE', ?, ?, ?, NULL), (?, 'APPROVE', 'WEB', ?, ?, ?, 'درست است')""",
                approvedB, reporter.getId(), t0 + 2_000, t0 + 2_000,
                approvedB, reporter.getId(), t0 + 5_000, t0 + 5_000);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        storedFiles.forEach(attachmentStorageService::delete);
        for (Long id : keyIds) {
            deleteKey(id);
        }
        for (Long id : filingIds) {
            jdbc.update("DELETE FROM attachments WHERE form_submission_id = ?", id);
            jdbc.update("DELETE FROM form_submission_action_log WHERE form_submission_id = ?", id);
            purge(jdbc, "DELETE FROM form_submissions WHERE id = ?", id);
        }
        jdbc.update("DELETE FROM form_definitions WHERE id IN (?, ?)", formOne, formTwo);
        jdbc.update("DELETE FROM users WHERE id = ?", reporter.getId());
        jdbc.update("DELETE FROM operational_units WHERE id IN (?, ?)", unitA.getId(), unitB.getId());
    }

    // ── Whether a key reads forms at all ────────────────────────────────────

    @Test
    void aKeyIssuedWithoutAFormScopeIsRefusedOnBothEndpoints() throws Exception {
        String key = key(IntegrationFormScope.NONE);
        mockMvc.perform(window(get(BASE).header("X-API-Key", key)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("forbidden"));
        mockMvc.perform(get(BASE + "/" + submittedA).header("X-API-Key", key))
                .andExpect(status().isForbidden());
        // The usage log names it a scope refusal, not a malformed request: the fix is the
        // administrator's. Usage rows are written on another thread, hence the poll.
        long noneKeyId = keyIds.get(keyIds.size() - 1);
        String outcome = null;
        for (int attempt = 0; attempt < 100 && outcome == null; attempt++) {
            List<String> rows = jdbc.queryForList(
                    "SELECT outcome FROM api_key_usage WHERE api_key_id = ? AND status_code = 403", String.class, noneKeyId);
            if (!rows.isEmpty()) {
                outcome = rows.get(0);
            } else {
                Thread.sleep(50);
            }
        }
        assertThat(outcome).isEqualTo("FORBIDDEN");
        // The older overload — every caller that predates V68 — issues exactly that key.
        var legacy = apiKeyService.create("IF legacy " + tag, null, null, IntegrationKeyScope.UNRESTRICTED, null);
        keyIds.add(legacy.key().getId());
        assertThat(jdbc.queryForObject("SELECT form_scope FROM api_keys WHERE id = ?", String.class,
                legacy.key().getId())).isEqualTo("NONE");
    }

    @Test
    void aSelectedKeyWithNoFormReadsNothingAndIsNotRefused() throws Exception {
        String key = key(IntegrationFormScope.ALL);
        jdbc.update("UPDATE api_keys SET form_scope = 'SELECTED' WHERE id = ?", keyIds.get(0));
        assertThat(ids(list(key, get(BASE)))).isEmpty();
        mockMvc.perform(get(BASE + "/" + submittedA).header("X-API-Key", key)).andExpect(status().isNotFound());
    }

    // ── The default list, the statuses and the window ──────────────────────

    @Test
    void theDefaultIsSubmittedAndApprovedOldestFirstAndNeverADraft() throws Exception {
        String key = key(IntegrationFormScope.ALL);
        assertThat(ids(list(key, get(BASE)))).containsExactly(submittedA, lineFiling, approvedB);
        assertThat(ids(list(key, get(BASE).param("statuses", "voided")))).containsExactly(voidedA);
        mockMvc.perform(window(get(BASE).header("X-API-Key", key).param("statuses", "DRAFT")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_request"));
        mockMvc.perform(get(BASE + "/" + draft).header("X-API-Key", key)).andExpect(status().isNotFound());
    }

    @Test
    void theWindowIsHalfOpenOnTheChosenTimestamp() throws Exception {
        String key = key(IntegrationFormScope.ALL);
        assertThat(ids(list(key, get(BASE).param("from", iso(t0 + 1_000)).param("to", iso(t0 + 2_000)))))
                .containsExactly(submittedA, lineFiling);
        // Approved at +5000: outside a SUBMITTED window starting at +4000, inside an UPDATED one.
        assertThat(ids(list(key, get(BASE).param("from", iso(t0 + 4_000)).param("to", iso(t0 + 6_000)))))
                .isEmpty();
        assertThat(ids(list(key, get(BASE).param("window", "updated")
                .param("from", iso(t0 + 4_000)).param("to", iso(t0 + 6_000)))))
                .containsExactly(approvedB);
        mockMvc.perform(get(BASE).header("X-API-Key", key).param("from", iso(t0)).param("to", iso(t0))
                        .param("window", "SUBMITTED"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(window(get(BASE).header("X-API-Key", key).param("window", "CREATED")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("SUBMITTED, UPDATED")));
    }

    // ── The key's forms, and the filters ────────────────────────────────────

    @Test
    void aKeyLimitedToOneFormSeesOnlyThatFormAndNeverWidensByFilter() throws Exception {
        String key = key(IntegrationFormScope.selected(Set.of(formTwo)));
        assertThat(ids(list(key, get(BASE)))).containsExactly(lineFiling);
        assertThat(ids(list(key, get(BASE).param("formId", formOne.toString())))).isEmpty();
        mockMvc.perform(get(BASE + "/" + submittedA).header("X-API-Key", key))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("not_found"));
        mockMvc.perform(get(BASE + "/" + lineFiling).header("X-API-Key", key)).andExpect(status().isOk());
    }

    @Test
    void aNarrowedFormScopeTakesEffectOnTheVeryNextRequest() throws Exception {
        String key = key(IntegrationFormScope.ALL);
        assertThat(ids(list(key, get(BASE)))).containsExactly(submittedA, lineFiling, approvedB);
        apiKeyService.updateScope(keyIds.get(0), IntegrationKeyScope.UNRESTRICTED,
                IntegrationFormScope.selected(Set.of(formOne)), null);
        assertThat(ids(list(key, get(BASE)))).containsExactly(submittedA, approvedB);
    }

    @Test
    void formUnitAndAssetFiltersCombine() throws Exception {
        String key = key(IntegrationFormScope.ALL);
        assertThat(ids(list(key, get(BASE).param("formCode", ("if1_" + tag).toLowerCase()))))
                .containsExactly(submittedA, approvedB);
        assertThat(ids(list(key, get(BASE).param("formCode", "NO_SUCH_FORM_" + tag)))).isEmpty();
        assertThat(ids(list(key, get(BASE).param("formId", formOne + "," + formTwo).param("unitId",
                unitB.getId().toString())))).containsExactly(approvedB);
        // Top-level asset field, and an asset inside a line row.
        assertThat(ids(list(key, get(BASE).param("assetId", String.valueOf(pumpId))))).containsExactly(submittedA);
        assertThat(ids(list(key, get(BASE).param("assetId", String.valueOf(motorId))))).containsExactly(lineFiling);
        assertThat(ids(list(key, get(BASE).param("assetId", pumpId + "," + motorId))))
                .containsExactly(submittedA, lineFiling);
        mockMvc.perform(window(get(BASE).header("X-API-Key", key).param("assetId", "0")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void pagesWalkAFixedWindowWithoutSkippingOrRepeating() throws Exception {
        String key = key(IntegrationFormScope.ALL);
        List<Long> walked = new ArrayList<>();
        int page = 0;
        JsonNode body;
        do {
            body = list(key, get(BASE).param("size", "1").param("page", String.valueOf(page++)));
            assertThat(body.get("size").asInt()).isEqualTo(1);
            assertThat(body.get("totalElements").asLong()).isEqualTo(3);
            walked.addAll(ids(body));
            // A filing submitted after the window closes changes nothing about the pages inside it.
            if (page == 1) {
                filing(formOne, "SUBMITTED", unitA, t0 + 9_000_000_000L, t0 + 9_000_000_000L, "{\"note\":\"later\"}");
            }
        } while (body.get("hasNext").asBoolean());
        assertThat(walked).containsExactly(submittedA, lineFiling, approvedB);
    }

    /** Issue R-86, the same for filings: one approved between two pages used to hide the one behind it. */
    @Test
    void theNextCursorDoesNotSkipAFilingWhenAnotherOneChangesBetweenTwoPages() throws Exception {
        String key = key(IntegrationFormScope.ALL);
        JsonNode first = list(key, get(BASE).param("window", "UPDATED").param("size", "1"));
        Long moved = ids(first).getFirst();
        List<Long> all = ids(list(key, get(BASE).param("window", "UPDATED")));
        jdbc.update("UPDATE form_submissions SET updated_at = ? WHERE id = ?", t0 + 9_000_000_000L, moved);
        List<Long> walked = new ArrayList<>();
        JsonNode body = first;
        while (!body.get("next").isNull()) {
            body = list(key, get(BASE).param("window", "UPDATED").param("size", "1").param("after", body.get("next").asText()));
            walked.addAll(ids(body));
        }
        assertThat(walked).containsExactlyElementsOf(all.subList(1, all.size()));
        mockMvc.perform(get(BASE).header("X-API-Key", key).param("from", "2000-01-01").param("to", "2100-01-01")
                .param("after", first.get("next").asText())).andExpect(status().isBadRequest());
    }

    // ── One filing in full ──────────────────────────────────────────────────

    @Test
    void theDetailCarriesTheFrozenFieldsTheAnswersAndTheReview() throws Exception {
        String key = key(IntegrationFormScope.ALL);
        String attachmentId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO attachments (id, form_submission_id, field_key, kind, mime_type, size_bytes,
                    storage_key, uploaded_at)
                VALUES (?, ?, 'photo', 'IMAGE', 'image/jpeg', 1234, ?, ?)""",
                attachmentId, approvedB, "test/" + attachmentId, t0 + 2_100);
        jdbc.update("UPDATE form_submissions SET form_data = form_data || CAST(? AS jsonb) WHERE id = ?",
                "{\"photo\":{\"type\":\"attachment\",\"ids\":[\"" + attachmentId + "\"]}}", approvedB);
        jdbc.update("UPDATE form_submissions SET follow_up_unit_id = ? WHERE id = ?", unitA.getId(), approvedB);

        JsonNode detail = objectMapper.readTree(mockMvc.perform(get(BASE + "/" + approvedB).header("X-API-Key", key))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        JsonNode summary = detail.get("summary");
        assertThat(summary.get("status").asText()).isEqualTo("APPROVED");
        assertThat(summary.get("form").get("code").asText()).isEqualTo("IF1_" + tag);
        assertThat(summary.get("unit").get("code").asText()).isEqualTo(unitB.getCode());
        assertThat(summary.get("followUpUnit").get("code").asText()).as("who follows it up (V92)").isEqualTo(unitA.getCode());
        assertThat(summary.get("reportedBy").get("username").asText()).isEqualTo(reporter.getUsername());
        assertThat(summary.get("approvedBy").get("personnelCode").asText()).isEqualTo("PC-" + tag);
        assertThat(summary.get("submittedAt").asText()).isEqualTo(iso(t0 + 2_000));
        assertThat(summary.get("updatedAt").asText()).isEqualTo(iso(t0 + 5_000));
        assertThat(summary.get("attachmentCount").asInt()).isEqualTo(1);
        assertThat(summary.has("reportedByUserId")).isFalse();

        assertThat(detail.get("fields")).extracting(f -> f.get("key").asText())
                .containsExactly("note", "photo", "pump", "items");
        assertThat(detail.get("fields").get(3).get("columns")).isEmpty();
        JsonNode values = detail.get("values");
        assertThat(values.get(0).get("label").asText()).isEqualTo("توضیح");
        assertThat(values.get(0).get("value").asText()).isEqualTo("second");
        assertThat(values.get(1).get("value").isNull()).isTrue();
        assertThat(values.get(1).get("attachments").get(0).get("id").asText()).isEqualTo(attachmentId);
        assertThat(values.get(1).get("attachments").get(0).get("mimeType").asText()).isEqualTo("image/jpeg");
        assertThat(values.get(2).get("value").isNull()).as("unanswered is published, as null").isTrue();

        assertThat(detail.get("actions")).extracting(a -> a.get("action").asText()).containsExactly("SUBMIT", "APPROVE");
        assertThat(detail.get("actions").get(1).get("comment").asText()).isEqualTo("درست است");
        assertThat(detail.get("revisionCount").asInt()).isZero();
    }

    @Test
    void aLineIsPublishedAsItsRows() throws Exception {
        String key = key(IntegrationFormScope.ALL);
        JsonNode detail = objectMapper.readTree(mockMvc.perform(get(BASE + "/" + lineFiling).header("X-API-Key", key))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode items = detail.get("values").get(3);
        assertThat(items.get("dataType").asText()).isEqualTo("lines");
        assertThat(items.get("value").get(0).get("equipment").get("assetId").asLong()).isEqualTo(motorId);
        assertThat(items.get("value").get(0).get("qty").asInt()).isEqualTo(2);
    }

    // ── Attachment files (V69) ──────────────────────────────────────────────

    private static byte[] jpegBytes() {
        byte[] bytes = new byte[300];
        bytes[0] = (byte) 0xFF;
        bytes[1] = (byte) 0xD8;
        bytes[2] = (byte) 0xFF;
        for (int i = 3; i < bytes.length; i++) {
            bytes[i] = (byte) (i * 7);
        }
        return bytes;
    }

    /** A photo stored as an upload stores it, on {@code filingId}, optionally on a line's cell. */
    private String storedPhoto(Long filingId, String fieldKey, String lineRowId, String lineColumnKey) throws Exception {
        String id = UUID.randomUUID().toString();
        byte[] bytes = jpegBytes();
        String storageKey = attachmentStorageService.store(id, bytes, "image/jpeg");
        storedFiles.add(storageKey);
        jdbc.update("""
                INSERT INTO attachments (id, form_submission_id, field_key, line_row_id, line_column_key, kind,
                    mime_type, size_bytes, sha256, storage_key, uploaded_at)
                VALUES (?, ?, ?, ?, ?, 'IMAGE', 'image/jpeg', ?, ?, ?, ?)""",
                id, filingId, fieldKey, lineRowId, lineColumnKey, bytes.length,
                com.hnp.backendofflinefirst.service.AttachmentStorageService.sha256Hex(bytes), storageKey, t0 + 2_100);
        return id;
    }

    private void namePhoto(Long filingId, String attachmentId) {
        jdbc.update("UPDATE form_submissions SET form_data = form_data || CAST(? AS jsonb) WHERE id = ?",
                "{\"photo\":{\"type\":\"attachment\",\"ids\":[\"" + attachmentId + "\"]}}", filingId);
    }

    private String key(IntegrationFormScope formScope, boolean attachments) {
        var issued = apiKeyService.create("IF " + tag + " " + keyIds.size(), "form api test", null,
                IntegrationKeyScope.UNRESTRICTED, formScope, attachments, null);
        keyIds.add(issued.key().getId());
        return issued.apiKey();
    }

    private static String contentPath(Long filingId, String attachmentId) {
        return BASE + "/" + filingId + "/attachments/" + attachmentId + "/content";
    }

    @Test
    void aFilingsPhotoIsDownloadableOnlyByAKeyAllowedAttachments() throws Exception {
        String photo = storedPhoto(approvedB, "photo", null, null);
        namePhoto(approvedB, photo);
        String sha = com.hnp.backendofflinefirst.service.AttachmentStorageService.sha256Hex(jpegBytes());

        String metadataOnly = key(IntegrationFormScope.ALL);
        JsonNode announced = objectMapper.readTree(mockMvc.perform(get(BASE + "/" + approvedB)
                        .header("X-API-Key", metadataOnly)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("values").get(1).get("attachments").get(0);
        assertThat(announced.get("contentPath").asText()).isEqualTo(contentPath(approvedB, photo));
        assertThat(announced.get("sha256").asText()).isEqualTo(sha);
        mockMvc.perform(get(contentPath(approvedB, photo)).header("X-API-Key", metadataOnly))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("forbidden"));

        String allowed = key(IntegrationFormScope.ALL, true);
        var response = mockMvc.perform(get(contentPath(approvedB, photo)).header("X-API-Key", allowed))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentAsByteArray()).isEqualTo(jpegBytes());
        assertThat(response.getContentType()).isEqualTo("image/jpeg");
        assertThat(response.getHeader("ETag")).isEqualTo("\"" + sha + "\"");
        assertThat(response.getHeader("Content-Disposition")).startsWith("attachment").contains(photo + ".jpg");
        mockMvc.perform(get(contentPath(approvedB, photo)).header("X-API-Key", allowed)
                        .header("If-None-Match", "\"" + sha + "\""))
                .andExpect(status().isNotModified());
    }

    @Test
    void aPhotoOnALineIsReachableThroughItsFiling() throws Exception {
        String photo = storedPhoto(lineFiling, "items", "r1", "picture");
        jdbc.update("""
                UPDATE form_submissions SET form_data = jsonb_set(form_data, '{items,0,picture}', CAST(? AS jsonb))
                WHERE id = ?""", "{\"type\":\"attachment\",\"ids\":[\"" + photo + "\"]}", lineFiling);
        String key = key(IntegrationFormScope.ALL, true);
        JsonNode items = objectMapper.readTree(mockMvc.perform(get(BASE + "/" + lineFiling).header("X-API-Key", key))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("values").get(3);
        assertThat(items.get("attachments").get(0).get("contentPath").asText()).isEqualTo(contentPath(lineFiling, photo));
        mockMvc.perform(get(contentPath(lineFiling, photo)).header("X-API-Key", key))
                .andExpect(status().isOk());
    }

    @Test
    void everyOtherRouteToAFilingsFileIsRefusedTheSameWay() throws Exception {
        String photo = storedPhoto(approvedB, "photo", null, null);
        namePhoto(approvedB, photo);
        String onDraft = storedPhoto(draft, "photo", null, null);
        namePhoto(draft, onDraft);
        String unnamed = storedPhoto(submittedA, "photo", null, null);
        String key = key(IntegrationFormScope.ALL, true);

        for (String path : List.of(
                contentPath(submittedA, photo),                  // another filing's path
                contentPath(draft, onDraft),                     // a draft is never an owner here
                contentPath(submittedA, unnamed),                // named by no answer
                contentPath(approvedB, UUID.randomUUID().toString()),
                "/integration/v1/log-sheets/" + Long.MAX_VALUE + "/attachments/" + photo + "/content")) {
            mockMvc.perform(get(path).header("X-API-Key", key))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("not_found"));
        }
        // A form outside the key's list: the same 404 — and a key with no form access: 403.
        mockMvc.perform(get(contentPath(approvedB, photo))
                        .header("X-API-Key", key(IntegrationFormScope.selected(Set.of(formTwo)), true)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(contentPath(approvedB, photo))
                        .header("X-API-Key", key(IntegrationFormScope.NONE, true)))
                .andExpect(status().isForbidden());
        // Reopened for correction: the filing is a draft again, and its file goes with it.
        jdbc.update("UPDATE form_submissions SET status = 'DRAFT', submitted_at = NULL WHERE id = ?", approvedB);
        mockMvc.perform(get(contentPath(approvedB, photo)).header("X-API-Key", key))
                .andExpect(status().isNotFound());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aKeyAtItsConcurrentDownloadLimitIsToldToWait() throws Exception {
        String photo = storedPhoto(approvedB, "photo", null, null);
        namePhoto(approvedB, photo);
        String key = key(IntegrationFormScope.ALL, true);
        Long keyId = keyIds.get(keyIds.size() - 1);
        var slots = (java.util.concurrent.ConcurrentMap<Long, Integer>)
                org.springframework.test.util.ReflectionTestUtils.getField(integrationApiKeyFilter, "runningDownloads");
        // Every slot of this key taken, as by downloads still streaming.
        slots.put(keyId, 2);
        try {
            mockMvc.perform(get(contentPath(approvedB, photo)).header("X-API-Key", key))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.error").value("too_many_requests"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                            .exists("Retry-After"));
            // The same file asked for with its path percent-encoded is the same download.
            mockMvc.perform(get(java.net.URI.create(contentPath(approvedB, photo).replace("/content", "/conten%74")))
                            .header("X-API-Key", key))
                    .andExpect(status().isTooManyRequests());
            // Listing is not a download, and is never held back by one.
            mockMvc.perform(window(get(BASE).header("X-API-Key", key))).andExpect(status().isOk());
            // One of them ends: there is room again, and the finished download gives its place back.
            slots.put(keyId, 1);
            mockMvc.perform(get(contentPath(approvedB, photo)).header("X-API-Key", key)).andExpect(status().isOk());
            org.assertj.core.api.Assertions.assertThat(slots).containsEntry(keyId, 1);
            slots.remove(keyId);
            mockMvc.perform(get(contentPath(approvedB, photo)).header("X-API-Key", key)).andExpect(status().isOk());
            org.assertj.core.api.Assertions.assertThat(slots).as("an idle key keeps no entry").doesNotContainKey(keyId);
        } finally {
            slots.remove(keyId);
        }
        String outcome = null;
        for (int attempt = 0; attempt < 100 && outcome == null; attempt++) {
            List<String> rows = jdbc.queryForList(
                    "SELECT outcome FROM api_key_usage WHERE api_key_id = ? AND status_code = 429", String.class, keyId);
            if (rows.isEmpty()) {
                Thread.sleep(50);
            } else {
                outcome = rows.get(0);
            }
        }
        assertThat(outcome).isEqualTo("THROTTLED");
        // And the slot is given back after a download, success or not.
        mockMvc.perform(get(contentPath(approvedB, photo)).header("X-API-Key", key)).andExpect(status().isOk());
        mockMvc.perform(get(contentPath(approvedB, photo)).header("X-API-Key", key)).andExpect(status().isOk());
        mockMvc.perform(get(contentPath(approvedB, photo)).header("X-API-Key", key)).andExpect(status().isOk());
    }

    @Test
    @WithAppUser(authorities = {"GET:/integration-keys", "POST:/integration-keys/{id}/scope"})
    void thePageGrantsAndWithdrawsAttachmentDownloads() throws Exception {
        key(IntegrationFormScope.NONE);
        Long keyId = keyIds.get(keyIds.size() - 1);
        assertThat(jdbc.queryForObject("SELECT attachment_access FROM api_keys WHERE id = ?", Boolean.class, keyId))
                .as("off unless an administrator ticks it").isFalse();
        mockMvc.perform(post("/integration-keys/" + keyId + "/scope").with(csrf())
                        .param("formScope", "ALL").param("attachmentAccess", "true"))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.queryForObject("SELECT attachment_access FROM api_keys WHERE id = ?", Boolean.class, keyId)).isTrue();
        // The box unticked posts nothing, which is «not allowed».
        mockMvc.perform(post("/integration-keys/" + keyId + "/scope").with(csrf()).param("formScope", "ALL"))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.queryForObject("SELECT attachment_access FROM api_keys WHERE id = ?", Boolean.class, keyId)).isFalse();
    }

    // ── The key's page ──────────────────────────────────────────────────────

    @Test
    @WithAppUser(authorities = {"GET:/integration-keys", "POST:/integration-keys/{id}/scope"})
    void thePageWritesOneAuditedRowPerFormAndRefusesAnEmptySelection() throws Exception {
        key(IntegrationFormScope.NONE);
        Long keyId = keyIds.get(0);
        mockMvc.perform(post("/integration-keys/" + keyId + "/scope").with(csrf())
                        .param("formScope", "SELECTED")
                        .param("formIds", formOne.toString(), formTwo.toString()))
                .andExpect(status().is3xxRedirection());
        assertThat(formScopeOf(keyId).mode()).isEqualTo(IntegrationFormScope.Mode.SELECTED);
        assertThat(formScopeOf(keyId).formIds()).containsExactlyInAnyOrder(formOne, formTwo);
        assertThat(awaitAudit(keyId, "CREATE", 2)).isEqualTo(2);

        mockMvc.perform(post("/integration-keys/" + keyId + "/scope").with(csrf())
                        .param("formScope", "SELECTED").param("formIds", formTwo.toString()))
                .andExpect(status().is3xxRedirection());
        assertThat(formScopeOf(keyId).formIds()).containsExactly(formTwo);
        assertThat(awaitAudit(keyId, "DELETE", 1)).isEqualTo(1);

        // Nothing ticked under «selected» is refused, and the key keeps what it had.
        mockMvc.perform(post("/integration-keys/" + keyId + "/scope").with(csrf()).param("formScope", "SELECTED"))
                .andExpect(status().is3xxRedirection());
        assertThat(formScopeOf(keyId).formIds()).containsExactly(formTwo);

        String page = mockMvc.perform(get("/integration-keys")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(page).contains("فرم ثبت خرابی").contains("data-form-scope=\"SELECTED\"");
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private IntegrationFormScope formScopeOf(Long keyId) {
        return apiKeyScopeService.formScopeOf(new com.hnp.backendofflinefirst.security.IntegrationClient(keyId, "test", "test"));
    }

    private long awaitAudit(Long keyId, String action, long expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        long found;
        do {
            found = jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE entity_type = 'api_key_forms' "
                    + "AND action = ? AND entity_id LIKE ?", Long.class, action, "apiKeyId=" + keyId + ",%");
            if (found >= expected) {
                return found;
            }
            Thread.sleep(50);
        } while (System.currentTimeMillis() < deadline);
        return found;
    }

    private OperationalUnit unit(String code, String name, long now) {
        OperationalUnit unit = new OperationalUnit();
        unit.setCode(code);
        unit.setName(name);
        unit.setCreatedAt(now);
        unit.setUpdatedAt(now);
        return unitRepository.save(unit);
    }

    private Long form(String code, String title, long now) {
        return jdbc.queryForObject("""
                INSERT INTO form_definitions (code, title, active, created_at, updated_at)
                VALUES (?, ?, true, ?, ?) RETURNING id""", Long.class, code, title, now, now);
    }

    /** The frozen field list every filing here carries: a text, a photo, an asset and a line group. */
    private static final String SNAPSHOT = """
            [{"key":"note","label":"توضیح","dataType":"text","required":true,"order":10},
             {"key":"photo","label":"عکس","dataType":"image","required":false,"order":20},
             {"key":"pump","label":"تجهیز","dataType":"asset","required":false,"order":30},
             {"key":"items","label":"اقلام","dataType":"lines","required":false,"order":40}]""";

    private Long filing(Long formId, String status, OperationalUnit unit, Long submittedAt, long updatedAt,
                        String formData) {
        Long id = jdbc.queryForObject("""
                INSERT INTO form_submissions (form_definition_id, status, reporter_unit_id, subject_unit_id,
                    form_data, field_definitions_snapshot, reported_by_user_id, reported_by_name,
                    last_saved_by_user_id, source, created_at, updated_at, submitted_at, device_time_at,
                    history_position)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, 'گزارشگر', ?, 'MOBILE', ?, ?, ?, ?,
                    (SELECT COALESCE(max(history_position), 0) + 1 FROM form_submissions WHERE reported_by_user_id = ?))
                RETURNING id""", Long.class,
                formId, status, unit.getId(), unit.getId(), formData, SNAPSHOT, reporter.getId(), reporter.getId(),
                updatedAt - 10_000, updatedAt, submittedAt, submittedAt, reporter.getId());
        filingIds.add(id);
        return id;
    }

    private String key(IntegrationFormScope formScope) {
        var issued = apiKeyService.create("IF " + tag + " " + keyIds.size(), "form api test", null,
                IntegrationKeyScope.UNRESTRICTED, formScope, null);
        keyIds.add(issued.key().getId());
        return issued.apiKey();
    }

    private void deleteKey(Long id) throws InterruptedException {
        for (int attempt = 0; ; attempt++) {
            jdbc.update("DELETE FROM api_key_usage WHERE api_key_id = ?", id);
            try {
                jdbc.update("DELETE FROM api_keys WHERE id = ?", id);
                return;
            } catch (org.springframework.dao.DataIntegrityViolationException e) {
                if (attempt >= 50) {
                    throw e;
                }
                Thread.sleep(100);
            }
        }
    }

    private MockHttpServletRequestBuilder window(MockHttpServletRequestBuilder request) {
        return request.param("from", iso(t0)).param("to", iso(t0 + 86_400_000L));
    }

    /** The test's window unless the request names its own. */
    private JsonNode list(String key, MockHttpServletRequestBuilder request) throws Exception {
        MockHttpServletRequestBuilder withKey = request.header("X-API-Key", key);
        var built = withKey.buildRequest(context.getServletContext());
        if (built.getParameter("from") == null) {
            withKey.param("from", iso(t0)).param("to", iso(t0 + 86_400_000L));
        }
        String body = mockMvc.perform(withKey).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    /** Only this test's rows, in the order the page gave them. */
    private List<Long> ids(JsonNode page) {
        List<Long> out = new ArrayList<>();
        for (JsonNode item : page.get("items")) {
            long id = item.get("id").asLong();
            if (filingIds.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    private static String iso(long epochMillis) {
        return Instant.ofEpochMilli(epochMillis).toString();
    }
}
