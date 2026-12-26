package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.repository.FormSubmissionListRow;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import org.springframework.data.domain.PageRequest;
import com.hnp.backendofflinefirst.dto.FormDraftRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitResult;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.service.LookupGrantService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.context.support.WithSecurityContextTestExecutionListener;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.context.support.DirtiesContextTestExecutionListener;
import org.springframework.test.context.transaction.TransactionalTestExecutionListener;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Carrier-3 form submissions: draft sync, freeze, final immutability, idempotent resubmit,
 * filing-unit FILL (subject mirrors reporter), and lookup lease for fillable forms.
 */
@Transactional
@WithAppUser(roles = "ADMIN", authorities = {
        "GET:/forms", "POST:/forms", "POST:/forms/{id}", "POST:/forms/{id}/delete",
        "GET:/forms/{id}/fields", "POST:/forms/{id}/fields",
        "POST:/forms/{id}/fields/{fieldId}", "POST:/forms/{id}/fields/{fieldId}/delete",
        "POST:/forms/{id}/fields/{fieldId}/state",
        "GET:/form-submissions", "GET:/form-submissions/{id}",
        "GET:/api/forms", "GET:/api/forms/{id}",
        "POST:/api/forms/drafts", "POST:/api/forms/submit",
        "GET:/api/form-submissions", "GET:/api/form-submissions/{id}",
        "CAP:SCOPE_PLANT_WIDE"
})
@TestExecutionListeners(listeners = {
        DependencyInjectionTestExecutionListener.class,
        DirtiesContextTestExecutionListener.class,
        TransactionalTestExecutionListener.class,
        WithSecurityContextTestExecutionListener.class
}, mergeMode = TestExecutionListeners.MergeMode.MERGE_WITH_DEFAULTS)
class FormSubmissionIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired com.hnp.backendofflinefirst.controller.FormApiController mobileForms;
    @Autowired FormDefinitionService formDefinitionService;
    @Autowired FormFieldService formFieldService;
    @Autowired com.hnp.backendofflinefirst.service.FormSchemaService schemas;
    @Autowired FormSubmissionService formSubmissionService;
    @Autowired FormSubmissionRepository submissionRepository;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired LookupGrantService lookupGrantService;
    @Autowired com.hnp.backendofflinefirst.repository.FormSubmissionListQuery listQuery;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired com.hnp.backendofflinefirst.repository.FormFieldRepository formFieldRepository;

    OperationalUnit unitA;
    OperationalUnit unitB;
    FormDefinition form;
    Long adminUserId = 1L;

    @BeforeEach
    void seed() {
        unitA = saveUnit("UNIT-A", "واحد الف");
        unitB = saveUnit("UNIT-B", "واحد ب");
        form = formDefinitionService.create(
                "OBS-" + UUID.randomUUID().toString().substring(0, 8),
                "مشاهده میدانی",
                null,
                List.of(unitA.getId(), unitB.getId()),
                true);
        formFieldService.create(form.getId(), "note", "توضیح", "text", null, true, Map.of(), 10);
        formFieldService.create(form.getId(), "severity", "شدت", "select", null, false,
                Map.of("options", List.of("کم", "زیاد")), 20);
    }

    @Test
    void anOfflineDirectoryRevalidatesOnlyAfterCheckingTheActiveField() {
        var field = formFieldService.create(form.getId(), "pump", "Equipment", "asset", null, false,
                Map.of("capture", "OFFLINE", "assetCoverage", "HIERARCHY"), 30);
        var first = (Map<?, ?>) mobileForms.assetField(form.getId(), "pump", null, null, 0, null, 1);
        String revision = (String) first.get("revision");
        assertThat(revision).isNotBlank();
        assertThat(mobileForms.assetField(form.getId(), "pump", null, null, 0, revision, 1))
                .isEqualTo(Map.of("revision", revision, "unchanged", true));
        formFieldService.setDeleted(form.getId(), field.getId(), true);
        assertThatThrownBy(() -> mobileForms.assetField(form.getId(), "pump", null, null, 0, revision, 1))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    void dateOutsideRecordingWindowIsRefusedWithoutPersistingAndLegacyUsesServerClock() {
        long recorded = System.currentTimeMillis() - 4 * 60 * 60 * 1000L;
        formFieldService.create(form.getId(), "observed", "Observed", "datetime", null, false,
                Map.of("dateTimeRelative", Map.of("beforeMinutes", 5, "afterMinutes", 2)), 30);
        var request = draftRequest("invalid-date", Map.of("note", "offline",
                "observed", Map.of("type", "datetime", "epochMs", recorded - 300001)));
        request.setDeviceTimeAt(recorded);
        assertThat(formSubmissionService.upsertDraft(adminUserId, request, ActionSource.MOBILE).getOutcome())
                .isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
        assertThat(submissionRepository.findByReportedByUserIdAndLocalId(adminUserId, "invalid-date")).isEmpty();
        request.setDeviceTimeAt(null);
        request.setFormData(Map.of("note", "legacy", "observed", Map.of("type", "datetime", "epochMs", recorded)));
        assertThat(formSubmissionService.upsertDraft(adminUserId, request, ActionSource.MOBILE).getOutcome())
                .isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
    }

    @Test
    void relativeDateUsesDeviceRecordingTimeDespiteLateDelivery() {
        long recorded = System.currentTimeMillis() - 4 * 60 * 60 * 1000L;
        formFieldService.create(form.getId(), "observed", "Observed", "datetime", null, false,
                Map.of("dateTimeRelative", Map.of("beforeMinutes", 5, "afterMinutes", 2)), 30);
        var request = draftRequest("delayed-date", Map.of("note", "offline",
                "observed", Map.of("type", "datetime", "epochMs", recorded - 60000)));
        request.setDeviceTimeAt(recorded);
        var result = formSubmissionService.upsertDraft(adminUserId, request, ActionSource.MOBILE);
        assertThat(result.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        var submit = new FormSubmitRequest();
        submit.setSubmissionId(result.getSubmissionId());
        submit.setClientActionId("delayed-final");
        submit.setDeviceTimeAt(recorded);
        submit.setFormData(request.getFormData());
        assertThat(formSubmissionService.submitFinal(adminUserId, submit, ActionSource.MOBILE).getOutcome())
                .isEqualTo(FormSubmissionService.OUTCOME_OK);
    }

    /** V81: a filing's time is as uncertain as a round's when the tablet's clock was wrong. */
    @Test
    void aFilingRecordedOnAWrongClockIsListedAndAcceptedAndAPanelFilingNeverIs() {
        long now = System.currentTimeMillis();
        assertThat(clockIssueOf(finalOf("behind", now - 60_000, 3_600_000L, 0L), ActionSource.MOBILE)).isEqualTo("BEHIND_SERVER");
        assertThat(clockIssueOf(finalOf("future", now + 86_400_000L, null, 0L), ActionSource.MOBILE)).isEqualTo("FUTURE_REPLACED");
        assertThat(clockIssueOf(finalOf("fixed", now, null, -600_000L), ActionSource.MOBILE)).isEqualTo("CORRECTED");
        assertThat(clockIssueOf(finalOf("fine", now, 60_000L, 60_000L), ActionSource.MOBILE)).isNull();
        assertThat(clockIssueOf(finalOf("panel", now, 3_600_000L, 3_600_000L), ActionSource.WEB)).isNull();
    }

    private FormSubmitRequest finalOf(String key, long deviceTime, Long behindMs, Long offsetMs) {
        FormSubmitRequest submit = new FormSubmitRequest();
        submit.setFormDefinitionId(form.getId());
        submit.setSchemaVersionId(schemas.publish(form.getId(), formFieldService.captureSnapshot(form.getId())));
        submit.setReporterUnitId(unitA.getId());
        submit.setLocalId("clock-" + key);
        submit.setClientActionId("clock-final-" + key);
        submit.setFormData(Map.of("note", "x"));
        submit.setDeviceTimeAt(deviceTime);
        submit.setClientClockBehindMs(behindMs);
        submit.setClientClockOffsetMs(offsetMs);
        return submit;
    }

    private String clockIssueOf(FormSubmitRequest request, ActionSource source) {
        var result = formSubmissionService.submitFinal(adminUserId, request, source);
        assertThat(result.getOutcome()).as(result.getMessage()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        submissionRepository.flush();
        // A repeat of the delivery adds nothing.
        formSubmissionService.submitFinal(adminUserId, request, source);
        List<String> issues = jdbc.queryForList("SELECT issue FROM device_clock_reports WHERE form_submission_id = ?",
                String.class, result.getSubmissionId());
        assertThat(issues).hasSizeLessThanOrEqualTo(1);
        return issues.isEmpty() ? null : issues.getFirst();
    }

    @Test
    void offlineVersionPreservesAnAnswerWhoseLiveFieldWasDisabled() {
        Long version = schemas.publish(form.getId(), formFieldService.captureSnapshot(form.getId()));
        var note = formFieldService.listForForm(form.getId()).stream()
                .filter(f -> f.getKey().equals("note")).findFirst().orElseThrow();
        formFieldService.setDeleted(form.getId(), note.getId(), true);
        var request = draftRequest("offline-version", Map.of("note", "preserved"));
        request.setSchemaVersionId(version);
        var result = formSubmissionService.upsertDraft(adminUserId, request, ActionSource.MOBILE);
        assertThat(result.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        assertThat(submissionRepository.findById(result.getSubmissionId()).orElseThrow().getFormData())
                .containsEntry("note", "preserved");
    }

    @Test
    void oldScaleRequiresAnExactServerDefinitionOnFirstDraftAndFinal() {
        var scale = formFieldService.create(form.getId(), "severity_scale", "Severity (1-5)", "number",
                null, false, Map.of("entryRange", Map.of("max", 5)), 50);
        var old = draftRequest("old-scale", Map.of("note", "inspection", "severity_scale", 3));
        var published = old.getLegacyFields();
        formFieldService.update(form.getId(), scale.getId(), "severity_scale", "Severity (1-10)", "number",
                null, false, Map.of("entryRange", Map.of("max", 10)), 50);
        assertThat(formSubmissionService.upsertDraft(adminUserId, old, ActionSource.MOBILE).getOutcome())
                .isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
        var direct = new FormSubmitRequest();
        direct.setFormDefinitionId(form.getId());
        direct.setReporterUnitId(unitA.getId());
        direct.setClientActionId("old-scale-final");
        direct.setLocalId("direct-scale");
        direct.setFormData(old.getFormData());
        assertThat(formSubmissionService.submitFinal(adminUserId, direct, ActionSource.MOBILE).getOutcome())
                .isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
        assertThat(submissionRepository.findByReportedByUserIdAndLocalId(adminUserId, "old-scale")).isEmpty();
        schemas.publish(form.getId(), published);
        direct.setLegacyFields(published);
        var delivered = formSubmissionService.submitFinal(adminUserId, direct, ActionSource.MOBILE);
        assertThat(delivered.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        var stored = submissionRepository.findById(delivered.getSubmissionId()).orElseThrow();
        assertThat(stored.getFieldDefinitionsSnapshot()).isEqualTo(published);
        assertThat(stored.getFormData()).containsEntry("severity_scale", 3);
    }

    @Test
    void legacyUnknownAnswerIsRefusedRatherThanDiscarded() {
        var result = formSubmissionService.upsertDraft(adminUserId,
                draftRequest("unknown-answer", Map.of("removed", "must survive")), ActionSource.MOBILE);
        assertThat(result.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
        assertThat(submissionRepository.findByReportedByUserIdAndLocalId(adminUserId, "unknown-answer"))
                .isEmpty();
    }

    @Test
    void schemaVersionCannotBeBorrowedFromAnotherDefinition() {
        var other = formDefinitionService.create("OTHER-VERSION", "Other", null, List.of(unitA.getId()), true);
        Long version = schemas.publish(other.getId(), List.of());
        var request = draftRequest("wrong-version", Map.of("note", "kept locally"));
        request.setSchemaVersionId(version);
        var result = formSubmissionService.upsertDraft(adminUserId, request, ActionSource.MOBILE);
        assertThat(result.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
    }

    @Test
    void firstDraftFreezesSchemaAndLaterDefinitionEditDoesNotChangeIt() {
        FormDraftRequest draft = draftRequest("local-1", Map.of("note", "اول"));
        FormSubmitResult r = formSubmissionService.upsertDraft(adminUserId, draft, ActionSource.MOBILE);
        assertThat(r.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);

        FormSubmission saved = submissionRepository.findById(r.getSubmissionId()).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(FormSubmissionStatus.DRAFT);
        assertThat(saved.getFieldDefinitionsSnapshot()).isNotEmpty();
        int frozenCount = saved.getFieldDefinitionsSnapshot().size();

        formFieldService.create(form.getId(), "extra", "اضافی", "text", null, false, Map.of(), 30);

        FormDraftRequest again = draftRequest("local-1", Map.of("note", "دوم"));
        again.setSubmissionId(saved.getId());
        again.setLegacyFields(draft.getLegacyFields());
        formSubmissionService.upsertDraft(adminUserId, again, ActionSource.MOBILE);

        FormSubmission reloaded = submissionRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getFieldDefinitionsSnapshot()).hasSize(frozenCount);
        assertThat(reloaded.getFormData()).containsEntry("note", "دوم");
        assertThat(reloaded.getFormData()).doesNotContainKey("extra");
    }

    @Test
    void finalSubmitIsImmutableAndIdempotentOnClientActionId() {
        FormDraftRequest draft = draftRequest("local-2", Map.of("note", "آماده"));
        FormSubmitResult drafted = formSubmissionService.upsertDraft(adminUserId, draft, ActionSource.MOBILE);

        FormSubmitRequest submit = new FormSubmitRequest();
        submit.setSubmissionId(drafted.getSubmissionId());
        submit.setLocalId("local-2");
        submit.setClientActionId("act-final-1");
        submit.setFormData(Map.of("note", "آماده"));
        FormSubmitResult first = formSubmissionService.submitFinal(adminUserId, submit, ActionSource.MOBILE);
        assertThat(first.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        assertThat(first.getStatus()).isEqualTo("SUBMITTED");

        FormSubmitResult replay = formSubmissionService.submitFinal(adminUserId, submit, ActionSource.MOBILE);
        assertThat(replay.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_DUPLICATE);
        assertThat(replay.getSubmissionId()).isEqualTo(first.getSubmissionId());

        FormDraftRequest mutate = draftRequest("local-2", Map.of("note", "تلاش برای ویرایش"));
        mutate.setSubmissionId(first.getSubmissionId());
        FormSubmitResult denied = formSubmissionService.upsertDraft(adminUserId, mutate, ActionSource.MOBILE);
        assertThat(denied.getOutcome()).isIn(
                FormSubmissionService.OUTCOME_VALIDATION_ERROR,
                FormSubmissionService.OUTCOME_IMMUTABLE,
                FormSubmissionService.OUTCOME_DENIED);
    }

    @Test
    void subjectUnitIdIsForcedToReporterUnitOnWrite() {
        // Older clients may still send a different subjectUnitId — server ignores it.
        FormDraftRequest draft = new FormDraftRequest();
        draft.setFormDefinitionId(form.getId());
        draft.setReporterUnitId(unitA.getId());
        draft.setSubjectUnitId(unitB.getId());
        draft.setLocalId("mirror-1");
        draft.setFormData(Map.of("note", "فقط واحد ثبت‌کننده"));
        FormSubmitResult r = formSubmissionService.upsertDraft(adminUserId, draft, ActionSource.WEB);
        assertThat(r.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);

        FormSubmission saved = submissionRepository.findById(r.getSubmissionId()).orElseThrow();
        assertThat(saved.getReporterUnitId()).isEqualTo(unitA.getId());
        assertThat(saved.getSubjectUnitId()).isEqualTo(unitA.getId());
    }

    @Test
    void createRefusesFormWithNoOperationalUnits() {
        assertThatThrownBy(() -> formDefinitionService.create(
                "EMPTY-" + UUID.randomUUID().toString().substring(0, 8),
                "بدون واحد",
                null,
                List.of(),
                true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("At least one operational unit");
    }

    @Test
    void updateRefusesClearingEveryOperationalUnit() {
        assertThatThrownBy(() -> formDefinitionService.update(
                form.getId(), null, form.getTitle(), null, List.of(), true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("At least one operational unit");
        assertThat(formDefinitionService.unitIds(form.getId()))
                .containsExactlyInAnyOrder(unitA.getId(), unitB.getId());
    }

    @Test
    void aDraftWithoutAFormOrWithAnUnknownOneIsAValidationResultNotAServerError() {
        // Found by the 2026-12-17 penetration pass: both answered 500, because the refusal inside
        // FormDefinitionService.require marked the draft's transaction rollback-only and the
        // commit after the VALIDATION_ERROR result then failed.
        FormDraftRequest noForm = new FormDraftRequest();
        noForm.setReporterUnitId(unitA.getId());
        noForm.setLocalId("no-form");
        noForm.setFormData(Map.of("note", "x"));
        FormSubmitResult missing = formSubmissionService.upsertDraft(adminUserId, noForm, ActionSource.MOBILE);
        assertThat(missing.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
        assertThat(missing.getMessage()).contains("formDefinitionId is required");

        FormDraftRequest unknown = new FormDraftRequest();
        unknown.setFormDefinitionId(Long.MAX_VALUE);
        unknown.setReporterUnitId(unitA.getId());
        unknown.setLocalId("unknown-form");
        unknown.setFormData(Map.of("note", "x"));
        FormSubmitResult notFound = formSubmissionService.upsertDraft(adminUserId, unknown, ActionSource.MOBILE);
        assertThat(notFound.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);

        assertThat(submissionRepository.findAll())
                .noneMatch(s -> "no-form".equals(s.getLocalId()) || "unknown-form".equals(s.getLocalId()));
    }

    @Test
    void filingUnitNotLinkedIsRefused() {
        OperationalUnit outsider = saveUnit("UNIT-X", "خارج");
        FormDraftRequest draft = new FormDraftRequest();
        draft.setFormDefinitionId(form.getId());
        draft.setReporterUnitId(outsider.getId());
        draft.setLocalId("bad-filing");
        draft.setFormData(Map.of("note", "x"));
        FormSubmitResult r = formSubmissionService.upsertDraft(adminUserId, draft, ActionSource.MOBILE);
        assertThat(r.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_DENIED);
    }

    @Test
    void fillableFormLookupsAreLeasedEvenWithoutOpenRound() {
        // No open round; form has no lookup field yet — empty lease is still a stable answer.
        Set<String> codes = lookupGrantService.listsForFillableForms(adminUserId);
        assertThat(codes).isNotNull();
        // Adding a lookup-typed field would need a real lookup list; emptiness here proves the
        // union path runs without requiring an assigned log sheet.
        assertThat(lookupGrantService.requiredListsForFillableForms(adminUserId)).isNotNull();
    }

    /**
     * Issue R-32: the search grant reads every fillable form's fields in one query. An
     * online-only list stays searchable and stays out of the device lease; a list no form or
     * round names is refused.
     */
    @Test
    void anOnlineOnlyFormListIsSearchableButNotLeased() {
        long now = System.currentTimeMillis();
        com.hnp.backendofflinefirst.entity.FormField online = new com.hnp.backendofflinefirst.entity.FormField();
        online.setFormDefinitionId(form.getId());
        online.setKey("operator_code_r32");
        online.setLabel("کد اپراتور");
        online.setDataType("lookup");
        online.setValidation(Map.of("lookupList", "PERSONNEL_R32", "capture", "ONLINE"));
        online.setOrder(990);
        online.setVersion(1);
        online.setCreatedAt(now);
        online.setUpdatedAt(now);
        formFieldRepository.saveAndFlush(online);
        com.hnp.backendofflinefirst.entity.FormField offline = new com.hnp.backendofflinefirst.entity.FormField();
        offline.setFormDefinitionId(form.getId());
        offline.setKey("site_code_r32");
        offline.setLabel("کد محل");
        offline.setDataType("lookup");
        offline.setValidation(Map.of("lookupList", "SITES_R32"));
        offline.setOrder(991);
        offline.setVersion(1);
        offline.setCreatedAt(now);
        offline.setUpdatedAt(now);
        formFieldRepository.saveAndFlush(offline);

        assertThat(lookupGrantService.listsForFillableForms(adminUserId))
                .contains("sites_r32").doesNotContain("personnel_r32");
        assertThat(lookupGrantService.userMaySearchList(adminUserId, "PERSONNEL_R32")).isTrue();
        assertThat(lookupGrantService.userMaySearchList(adminUserId, "sites_r32")).isTrue();
        assertThat(lookupGrantService.userMaySearchList(adminUserId, "NOT_NAMED_R32")).isFalse();
        assertThat(lookupGrantService.userMaySearchList(null, "PERSONNEL_R32")).isFalse();
    }

    /**
     * Issue R-20: the list adds only the filters given, orders by (updated_at, id) so equal times
     * keep their place, and scopes a unit viewer to the subject unit.
     */
    @Test
    void theListOrdersByLastChangeThenIdAndAppliesOnlyTheFiltersGiven() {
        Long first = formSubmissionService.upsertDraft(adminUserId, draftRequest("list-1", Map.of("note", "1")), ActionSource.MOBILE).getSubmissionId();
        Long second = formSubmissionService.upsertDraft(adminUserId, draftRequest("list-2", Map.of("note", "2")), ActionSource.MOBILE).getSubmissionId();
        var inB = draftRequest("list-3", Map.of("note", "3"));
        inB.setReporterUnitId(unitB.getId());
        inB.setSubjectUnitId(unitB.getId());
        Long third = formSubmissionService.upsertDraft(adminUserId, inB, ActionSource.MOBILE).getSubmissionId();
        long sameTime = System.currentTimeMillis() + 60_000L;
        jdbc.update("UPDATE form_submissions SET updated_at = ? WHERE id IN (?, ?, ?)", sameTime, first, second, third);

        var everything = listQuery.page(null, form.getId(), null, PageRequest.of(0, 10));
        assertThat(everything.getContent()).extracting(FormSubmissionListRow::getId).containsExactly(third, second, first);
        assertThat(everything.getTotalElements()).isEqualTo(3);

        assertThat(listQuery.page(java.util.Set.of(unitB.getId()), form.getId(), null, PageRequest.of(0, 10)).getContent())
                .extracting(FormSubmissionListRow::getId).containsExactly(third);
        assertThat(listQuery.page(java.util.Set.of(), form.getId(), null, PageRequest.of(0, 10)).getContent()).isEmpty();
        assertThat(listQuery.page(null, form.getId(), FormSubmissionStatus.SUBMITTED, PageRequest.of(0, 10)).getContent()).isEmpty();

        var secondPage = listQuery.page(null, form.getId(), null, PageRequest.of(1, 2));
        assertThat(secondPage.getContent()).extracting(FormSubmissionListRow::getId).containsExactly(first);
        assertThat(secondPage.getTotalElements()).isEqualTo(3);
    }

    @Test
    void thePlantWideListReadsTheOrderFromAnIndex() {
        // A test table holds a handful of rows, where a scan plus a sort is cheapest. Switching
        // those off asks the real question: can an index deliver this order with no sort?
        jdbc.execute("SET LOCAL enable_seqscan = off");
        jdbc.execute("SET LOCAL enable_bitmapscan = off");
        String plan = String.join(" | ", jdbc.queryForList(
                "EXPLAIN SELECT id FROM form_submissions ORDER BY updated_at DESC, id DESC LIMIT 20", String.class));
        assertThat(plan).contains("idx_form_submissions_updated").doesNotContain("Sort");
        String perForm = String.join(" | ", jdbc.queryForList(
                "EXPLAIN SELECT id FROM form_submissions WHERE form_definition_id = 1 ORDER BY updated_at DESC, id DESC LIMIT 20",
                String.class));
        assertThat(perForm).contains("idx_form_submissions_form_updated").doesNotContain("Sort");
    }

    @Test
    void requiredFieldBlocksFinalButNotDraft() {
        FormDraftRequest draft = draftRequest("local-req", Map.of());
        FormSubmitResult d = formSubmissionService.upsertDraft(adminUserId, draft, ActionSource.MOBILE);
        assertThat(d.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);

        FormSubmitRequest submit = new FormSubmitRequest();
        submit.setSubmissionId(d.getSubmissionId());
        submit.setLocalId("local-req");
        submit.setClientActionId("act-req-1");
        submit.setFormData(Map.of());
        FormSubmitResult refused = formSubmissionService.submitFinal(adminUserId, submit, ActionSource.MOBILE);
        assertThat(refused.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
    }

    private FormDraftRequest draftRequest(String localId, Map<String, Object> data) {
        FormDraftRequest draft = new FormDraftRequest();
        draft.setFormDefinitionId(form.getId());
        draft.setReporterUnitId(unitA.getId());
        draft.setSubjectUnitId(unitA.getId());
        draft.setLegacyFields(formFieldService.captureSnapshot(form.getId()));
        draft.setLocalId(localId);
        draft.setFormData(data);
        return draft;
    }

    private OperationalUnit saveUnit(String code, String name) {
        OperationalUnit u = new OperationalUnit();
        u.setCode(code);
        u.setName(name);
        u.setCreatedAt(System.currentTimeMillis());
        u.setUpdatedAt(System.currentTimeMillis());
        return unitRepository.save(u);
    }
}
