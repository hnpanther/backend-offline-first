package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.FormSubmissionListFilter;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.dto.FormDraftRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitResult;
import com.hnp.backendofflinefirst.domain.VerificationStage;
import com.hnp.backendofflinefirst.dto.FormVerificationDtos;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.FormVerificationCheck;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.UnitOperator;
import com.hnp.backendofflinefirst.entity.UnitSupervisor;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.FormVerificationCheckRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UnitOperatorRepository;
import com.hnp.backendofflinefirst.repository.UnitSupervisorRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.service.FormVerificationService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.ObservedBlobStore;
import com.hnp.backendofflinefirst.support.WithAppUser;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A form that must be approved, and an approved filing looked up by its number (V74, roadmap §60).
 *
 * <p>The scenario of a plant: an HSE officer files a hot-work permit in unit A, a supervisor of A
 * who did not file it approves it, and a safety operator — of A, of the HSE unit the profile names,
 * or of neither — types or scans the number on a tablet and records «شروع کار». Every verdict, every
 * refusal and the audit row of each lookup is pinned here.
 */
@Transactional
@WithAppUser(roles = "ADMIN", authorities = {
        "GET:/forms", "POST:/forms", "POST:/forms/{id}", "GET:/forms/{id}/fields", "POST:/forms/{id}/fields",
        "GET:/form-submissions", "GET:/form-submissions/all", "GET:/form-submissions/{id}",
        "POST:/form-submissions/draft", "POST:/form-submissions/submit",
        "POST:/form-submissions/{id}/approve", "POST:/form-submissions/{id}/unapprove",
        "POST:/form-submissions/{id}/void", "POST:/form-submissions/{id}/unvoid",
        "POST:/form-submissions/{id}/reopen",
        "POST:/api/form-verifications", "POST:/api/form-verifications/uses",
        Capabilities.SCOPE_PLANT_WIDE, Capabilities.SUPERVISE_ANY_UNIT
})
class FormVerificationIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long HOUR = 3_600_000L;
    private static final Set<String> FILER = Set.of("POST:/form-submissions/draft", "POST:/form-submissions/submit");
    private static final Set<String> VERIFIER = Set.of("POST:/api/form-verifications", "POST:/api/form-verifications/uses");

    @Autowired FormDefinitionService formDefinitionService;
    @Autowired com.hnp.backendofflinefirst.service.FormCatalogService formCatalogService;
    @Autowired FormFieldService formFieldService;
    @Autowired FormSubmissionService formSubmissionService;
    @Autowired FormVerificationService verificationService;
    @Autowired FormSubmissionRepository submissionRepository;
    @Autowired FormVerificationCheckRepository checkRepository;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired UserRepository userRepository;
    @Autowired UnitSupervisorRepository unitSupervisorRepository;
    @Autowired UnitOperatorRepository unitOperatorRepository;
    @Autowired EntityManager entityManager;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.hnp.backendofflinefirst.service.AttachmentStorageService attachmentStorage;
    @Autowired WebApplicationContext context;

    String stamp;
    OperationalUnit unitA;
    OperationalUnit unitHse;
    OperationalUnit unitX;
    FormDefinition permit;
    User filer;
    User supervisorA;
    User hseOperator;
    User operatorA;
    User outsider;

    @BeforeEach
    void seed() {
        stamp = Long.toString(System.nanoTime(), 36).toUpperCase();
        unitA = unit("FV-A-" + stamp);
        unitHse = unit("FV-H-" + stamp);
        unitX = unit("FV-X-" + stamp);
        permit = formDefinitionService.create("FV-" + UUID.randomUUID().toString().substring(0, 8),
                "پرمیت کار گرم", null, List.of(unitA.getId()), true);
        formFieldService.create(permit.getId(), "permit_no", "شمارهٔ پرمیت", "text", null, false, Map.of(), 10);
        formFieldService.create(permit.getId(), "work", "شرح کار", "text", null, true, Map.of(), 20);
        formFieldService.create(permit.getId(), "starts", "شروع اعتبار", "datetime", null, false, Map.of(), 30);
        formFieldService.create(permit.getId(), "ends", "پایان اعتبار", "datetime", null, false, Map.of(), 40);
        formFieldService.create(permit.getId(), "gas_ok", "تست گاز انجام شد", "checkbox", null, false, Map.of(), 50);

        filer = user("fv-filer-" + stamp);
        supervisorA = user("fv-sup-a-" + stamp);
        hseOperator = user("fv-hse-" + stamp);
        operatorA = user("fv-op-a-" + stamp);
        outsider = user("fv-out-" + stamp);
        operate(filer, unitA);
        operate(operatorA, unitA);
        operate(hseOperator, unitHse);
        operate(outsider, unitX);
        UnitSupervisor link = new UnitSupervisor();
        link.setUserId(supervisorA.getId());
        link.setUnitId(unitA.getId());
        unitSupervisorRepository.save(link);
        configure("REQUIRED", true, "FIELD", "permit_no", List.of("TYPED", "QR", "NFC"), "SHOW");
        entityManager.flush();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ approval policy

    @Test
    @DisplayName("a form with no approval refuses one; a filing keeps the policy it was submitted under")
    void policyIsFrozenAtSubmitAndNoneRefusesApproval() {
        configure("NONE", false, null, null, List.of(), "SHOW");
        Long none = submit(Map.of("work", "بازدید"));
        assertThat(filing(none).getApprovalPolicy()).isEqualTo("NONE");
        asScoped(supervisorA, Set.of());
        assertThatThrownBy(() -> formSubmissionService.approve(none, supervisorA.getId(), ActionSource.WEB, null))
                .hasMessageContaining("not approved");

        configure("OPTIONAL", false, null, null, List.of(), "SHOW");
        assertThat(filing(none).getApprovalPolicy()).as("a later change does not re-judge it").isEqualTo("NONE");
        Long optional = submit(Map.of("work", "بازدید"));
        asScoped(filer, Set.of());
        // OPTIONAL is the behaviour before V74: whoever may review approves, filer included.
        SecurityContextHolder.clearContext();
        asScoped(supervisorA, Set.of());
        formSubmissionService.approve(optional, supervisorA.getId(), ActionSource.WEB, null);
        assertThat(filing(optional).getStatus()).isEqualTo(FormSubmissionStatus.APPROVED);

        // A filing submitted before V74 has no stored policy and reads as OPTIONAL.
        jdbc.update("UPDATE form_submissions SET approval_policy = NULL WHERE id = ?", none);
        entityManager.clear();
        assertThat(com.hnp.backendofflinefirst.domain.FormApprovalPolicy.ofSubmission(filing(none)))
                .isEqualTo(com.hnp.backendofflinefirst.domain.FormApprovalPolicy.OPTIONAL);
    }

    @Test
    @DisplayName("a filing that requires approval waits; its filer and last editor cannot approve it; rejecting needs a reason")
    void requiredApprovalIsFourEyesAndRejectionHasAReason() {
        Long id = submitPermit("HW-1001", -HOUR, 4 * HOUR);
        assertThat(filing(id).getStatus()).isEqualTo(FormSubmissionStatus.SUBMITTED);
        asAdmin();
        assertThat(FormSubmissionListFilter.parse("AWAITING_APPROVAL").approvalRequired()).isTrue();
        assertThat(formSubmissionService.pageVisibleFiltered(1L, permit.getId(),
                FormSubmissionListFilter.parse("AWAITING_APPROVAL"), PageRequest.of(0, 20)).getContent())
                .extracting(r -> r.getId()).contains(id);
        assertThat(formSubmissionService.pageVisibleFiltered(1L, permit.getId(),
                FormSubmissionListFilter.parse("SUBMITTED"), PageRequest.of(0, 20)).getContent())
                .as("«ثبت نهایی» lists only accepted filings").extracting(r -> r.getId()).doesNotContain(id);

        // The filer is also made a supervisor of A. With «تأییدکننده باید شخص دیگری باشد» (V76) they
        // may not approve their own permit, and the panel hides the button for them.
        UnitSupervisor selfLink = new UnitSupervisor();
        selfLink.setUserId(filer.getId());
        selfLink.setUnitId(unitA.getId());
        unitSupervisorRepository.save(selfLink);
        setFilerMayApprove(false);
        asScoped(filer, Set.of());
        assertThat(verificationService.selfApprovalBlocked(filing(id), filer.getId())).isTrue();
        assertThat(verificationService.selfApprovalBlocked(filing(id), supervisorA.getId())).isFalse();
        assertThatThrownBy(() -> formSubmissionService.approve(id, filer.getId(), ActionSource.WEB, null))
                .hasMessageContaining("cannot be approved by the person who filed");
        assertThat(filing(id).getStatus()).isEqualTo(FormSubmissionStatus.SUBMITTED);
        // The default since V76: a supervisor who filed it may approve it — read at approval time.
        setFilerMayApprove(true);
        assertThat(verificationService.selfApprovalBlocked(filing(id), filer.getId())).isFalse();

        asScoped(supervisorA, Set.of());
        assertThatThrownBy(() -> formSubmissionService.voidSubmitted(id, supervisorA.getId(), ActionSource.WEB, " "))
                .hasMessageContaining("A reason is required");
        assertThatThrownBy(() -> formSubmissionService.reopen(id, supervisorA.getId(), ActionSource.WEB, null))
                .hasMessageContaining("A reason is required");
        formSubmissionService.approve(id, supervisorA.getId(), ActionSource.WEB, "بررسی شد");
        assertThat(filing(id).getStatus()).isEqualTo(FormSubmissionStatus.APPROVED);
        assertThat(filing(id).getApprovedByUserId()).isEqualTo(supervisorA.getId());
    }

    // ------------------------------------------------------------------ the number

    @Test
    @DisplayName("a typed number is folded, unique within its form for ever, and a refused submit changes nothing")
    void aTypedNumberIsUniqueAndNeverReused() {
        Long first = submitPermit("hw-۱۴۰۳/۰۰۱۲", -HOUR, HOUR);
        assertThat(filing(first).getVerificationNumber()).isEqualTo("hw-۱۴۰۳/۰۰۱۲");
        assertThat(filing(first).getVerificationKey()).isEqualTo("HW14030012");

        Long draft = draft(permitAnswers("HW 1403 0012", -HOUR, HOUR));
        FormSubmitResult refused = finalSubmit(draft, permitAnswers("HW 1403 0012", -HOUR, HOUR));
        assertThat(refused.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
        assertThat(refused.getMessage()).contains("already used");
        entityManager.flush();
        entityManager.clear();
        FormSubmission untouched = filing(draft);
        assertThat(untouched.getStatus()).isEqualTo(FormSubmissionStatus.DRAFT);
        assertThat(untouched.getVerificationKey()).isNull();
        assertThat(untouched.getApprovalPolicy()).isNull();

        // Voided, the number is still taken: an old printed permit must never come to mean a new one.
        asScoped(supervisorA, Set.of());
        formSubmissionService.voidSubmitted(first, supervisorA.getId(), ActionSource.WEB, "ثبت اشتباه");
        SecurityContextHolder.clearContext();
        assertThat(finalSubmit(draft, permitAnswers("HW-14030012", -HOUR, HOUR)).getMessage()).contains("already used");

        // Another form may use the same number.
        FormDefinition other = secondForm("FIELD");
        Long elsewhere = submitTo(other, Map.of("permit_no", "HW-14030012", "work", "جوشکاری"));
        assertThat(filing(elsewhere).getVerificationKey()).isEqualTo("HW14030012");

        // Blank, or a character that is not a letter or digit, is refused rather than stripped.
        assertThat(finalSubmit(draft, permitAnswers("HW#12", -HOUR, HOUR)).getMessage()).contains("a form number is required");
        assertThat(finalSubmit(draft, permitAnswers("", -HOUR, HOUR)).getMessage()).contains("a form number is required");
    }

    @Test
    @DisplayName("the validity window is required when configured, ordered, and judged on the server clock at lookup")
    void theWindowIsRequiredOrderedAndJudgedAtLookup() {
        Long draft = draft(Map.of("permit_no", "W-1", "work", "x"));
        assertThat(finalSubmit(draft, Map.of("permit_no", "W-1", "work", "x")).getMessage())
                .contains("start of validity is required");
        assertThat(finalSubmit(draft, permitAnswers("W-1", 2 * HOUR, HOUR)).getMessage())
                .contains("end of validity must be after its start");

        long now = System.currentTimeMillis();
        Long future = submitPermit("W-2", HOUR, 2 * HOUR);
        Long past = submitPermit("W-3", -2 * HOUR, -HOUR);
        Long current = submitPermit("W-4", -HOUR, HOUR);
        approve(future);
        approve(past);
        approve(current);

        assertThat(lookupAsAdmin("W-2").verdict()).isEqualTo("NOT_YET_VALID");
        assertThat(lookupAsAdmin("W-2").answers()).as("a permit about to open shows what it will allow").isNotEmpty();
        assertThat(lookupAsAdmin("W-2").submissionId()).as("but nothing can be recorded on it").isNull();
        FormVerificationDtos.LookupResult expired = lookupAsAdmin("W-3");
        assertThat(expired.verdict()).isEqualTo("EXPIRED");
        assertThat(expired.answers()).isNull();
        assertThat(expired.validUntil()).isLessThan(now);
        assertThat(lookupAsAdmin("W-4").verdict()).isEqualTo("VALID");

        // Exactly at the end the permit has expired; one millisecond before it is valid.
        FormSubmission f = filing(current);
        assertThat(FormVerificationService.verdictOf(f, f.getVerificationValidUntil()))
                .isEqualTo(com.hnp.backendofflinefirst.domain.VerificationVerdict.EXPIRED);
        assertThat(FormVerificationService.verdictOf(f, f.getVerificationValidUntil() - 1))
                .isEqualTo(com.hnp.backendofflinefirst.domain.VerificationVerdict.VALID);
        assertThat(FormVerificationService.verdictOf(f, f.getVerificationValidFrom()))
                .isEqualTo(com.hnp.backendofflinefirst.domain.VerificationVerdict.VALID);

        // «در جست‌وجو نیاید»: an expired permit answers as an unknown number, and is audited as EXPIRED.
        configure("REQUIRED", true, "FIELD", "permit_no", List.of("TYPED"), "HIDE");
        FormVerificationDtos.LookupResult hidden = lookupAsAdmin("W-3");
        assertThat(hidden.verdict()).isEqualTo("NOT_FOUND");
        assertThat(hidden.formTitle()).isNull();
        assertThat(checkRepository.findById(hidden.checkId()).orElseThrow().getVerdict()).isEqualTo("EXPIRED");
    }

    // ------------------------------------------------------------------ lookup through the lifecycle

    @Test
    @DisplayName("a permit's verdict follows its lifecycle: pending, valid, revoked, restored to pending, under revision")
    void theVerdictFollowsTheLifecycle() {
        Long id = submitPermit("HW-2001", -HOUR, 8 * HOUR);
        asScoped(operatorA, VERIFIER);
        FormVerificationDtos.LookupResult pending = verificationService.lookup(operatorA.getId(), "hw2001", "TYPED", null);
        assertThat(pending.verdict()).isEqualTo("PENDING_APPROVAL");
        assertThat(pending.answers()).isNull();
        assertThat(pending.submissionId()).isNull();

        approve(id);
        asScoped(operatorA, VERIFIER);
        FormVerificationDtos.LookupResult valid = verificationService.lookup(operatorA.getId(), " HW_2001 ", "QR", null);
        assertThat(valid.verdict()).isEqualTo("VALID");
        assertThat(valid.number()).isEqualTo("HW-2001");
        assertThat(valid.submissionId()).isEqualTo(id);
        assertThat(valid.approvedByName()).isNotBlank();
        assertThat(valid.answers()).extracting(FormVerificationDtos.Answer::label)
                .containsExactly("شرح کار", "شروع اعتبار", "پایان اعتبار", "تست گاز انجام شد");
        assertThat(valid.answers()).filteredOn(a -> a.key().equals("gas_ok")).singleElement()
                .satisfies(a -> assertThat(a.value()).isEqualTo("بله"));
        assertThat(valid.answers()).filteredOn(a -> a.key().equals("starts")).singleElement()
                .satisfies(a -> assertThat(a.value()).matches("\\d{4}/\\d{2}/\\d{2} \\d{2}:\\d{2}"));
        assertThat(valid.useActions()).containsExactly("شروع کار", "پایان کار");

        asScoped(supervisorA, Set.of());
        formSubmissionService.voidSubmitted(id, supervisorA.getId(), ActionSource.WEB, "توقف کار");
        assertThat(filing(id).getApprovedByUserId()).as("a revoked permit is no longer approved").isNull();
        asScoped(operatorA, VERIFIER);
        assertThat(verificationService.lookup(operatorA.getId(), "HW-2001", "TYPED", null).verdict()).isEqualTo("REVOKED");

        asScoped(supervisorA, Set.of());
        formSubmissionService.restoreVoided(id, supervisorA.getId(), ActionSource.WEB, "ادامهٔ کار");
        assertThat(filing(id).getStatus()).as("restoring never re-approves").isEqualTo(FormSubmissionStatus.SUBMITTED);
        formSubmissionService.reopen(id, supervisorA.getId(), ActionSource.WEB, "ساعت اشتباه است");
        asScoped(operatorA, VERIFIER);
        assertThat(verificationService.lookup(operatorA.getId(), "HW-2001", "TYPED", null).verdict()).isEqualTo("UNDER_REVISION");
    }

    @Test
    @DisplayName("who may look a number up: the form's units and the profile's verifier units; anyone else is told «یافت نشد»")
    void scopeAndMethodDecideWhatIsFound() {
        Long id = submitPermit("HW-3001", -HOUR, HOUR);
        approve(id);

        asScoped(hseOperator, VERIFIER);
        assertThat(verificationService.lookup(hseOperator.getId(), "HW-3001", "NFC", null).verdict()).isEqualTo("VALID");

        asScoped(outsider, VERIFIER);
        FormVerificationDtos.LookupResult hidden = verificationService.lookup(outsider.getId(), "HW-3001", "TYPED", null);
        assertThat(hidden.verdict()).isEqualTo("NOT_FOUND");
        assertThat(hidden.number()).isNull();
        assertThat(hidden.formTitle()).isNull();
        FormVerificationCheck audited = checkRepository.findById(hidden.checkId()).orElseThrow();
        assertThat(audited.getVerdict()).isEqualTo("OUT_OF_SCOPE");
        assertThat(audited.getFormSubmissionId()).isEqualTo(id);
        assertThat(verificationService.profiles(outsider.getId())).as("nor is the form offered").isEmpty();

        FormVerificationDtos.LookupResult unknown = verificationService.lookup(outsider.getId(), "NOPE-1", "TYPED", null);
        assertThat(unknown.verdict()).isEqualTo("NOT_FOUND");
        assertThat(checkRepository.findById(unknown.checkId()).orElseThrow().getFormSubmissionId()).isNull();

        // A reader the form does not accept finds nothing, even in scope.
        asScoped(operatorA, VERIFIER);
        assertThat(verificationService.lookup(operatorA.getId(), "HW-3001", "BARCODE", null).verdict()).isEqualTo("NOT_FOUND");
        assertThat(verificationService.profiles(operatorA.getId())).extracting(FormVerificationDtos.Profile::formId)
                .contains(permit.getId());

        // Switching the lookup off answers «یافت نشد» for every number of the form at once.
        configure("REQUIRED", false, null, null, List.of(), "SHOW");
        assertThat(verificationService.lookup(operatorA.getId(), "HW-3001", "TYPED", null).verdict()).isEqualTo("NOT_FOUND");

        assertThatThrownBy(() -> verificationService.lookup(operatorA.getId(), "HW#1", "TYPED", null))
                .hasMessageContaining("not valid");
        assertThatThrownBy(() -> verificationService.lookup(operatorA.getId(), "HW1", "CAMERA", null))
                .hasMessageContaining("Unknown verification method");
    }

    @Test
    @DisplayName("one number in two forms asks which form; naming the form answers")
    void aNumberInTwoFormsIsAmbiguousUntilTheFormIsNamed() {
        Long id = submitPermit("CW-77", -HOUR, HOUR);
        approve(id);
        FormDefinition other = secondForm("FIELD");
        Long second = submitTo(other, Map.of("permit_no", "CW-77", "work", "داربست"));
        approve(second);

        FormVerificationDtos.LookupResult both = lookupAsAdmin("CW-77");
        assertThat(both.verdict()).isEqualTo("AMBIGUOUS");
        assertThat(both.candidates()).extracting(FormVerificationDtos.Candidate::formId)
                .containsExactlyInAnyOrder(permit.getId(), other.getId());
        assertThat(both.answers()).isNull();
        FormVerificationDtos.LookupResult named = verificationService.lookup(1L, "CW-77", "TYPED", other.getId());
        assertThat(named.verdict()).isEqualTo("VALID");
        assertThat(named.submissionId()).isEqualTo(second);
    }

    @Test
    @DisplayName("an id-numbered form: the number is the filing id; switching to it after typed numbers is refused")
    void filingIdNumbersAndTheLockedNumberingMode() {
        submitPermit("TYPED-1", -HOUR, HOUR);
        assertThatThrownBy(() -> configure("REQUIRED", true, "FILING_ID", null, List.of("TYPED"), "SHOW"))
                .hasMessageContaining("شمارهٔ دستی دارند");
        assertThatThrownBy(() -> configure("OPTIONAL", true, "FIELD", "permit_no", List.of("TYPED"), "SHOW"))
                .hasMessageContaining("نیازمند تأیید");
        assertThatThrownBy(() -> configure("REQUIRED", true, "FIELD", "work_missing", List.of("TYPED"), "SHOW"))
                .hasMessageContaining("وجود ندارد");
        assertThatThrownBy(() -> configure("REQUIRED", true, "FIELD", "starts", List.of("TYPED"), "SHOW"))
                .hasMessageContaining("متنی");
        assertThatThrownBy(() -> configure("REQUIRED", true, "FIELD", "permit_no", List.of(), "SHOW"))
                .hasMessageContaining("دست‌کم یک روش");

        FormDefinition byId = secondForm("FILING_ID");
        Long id = submitTo(byId, Map.of("work", "برش"));
        assertThat(filing(id).getVerificationNumber()).isEqualTo(String.valueOf(id));
        approve(id);
        asAdmin();
        String persianDigits = String.valueOf(id).chars()
                .mapToObj(c -> String.valueOf((char) ('۰' + (c - '0')))).collect(Collectors.joining());
        assertThat(verificationService.lookup(1L, persianDigits, "TYPED", byId.getId()).verdict()).isEqualTo("VALID");
    }

    // ------------------------------------------------------------------ uses

    @Test
    @DisplayName("a use is recorded at server time against a valid permit only, once per client action, and never after a revoke")
    void usesAreRecordedOnlyWhileValid() {
        Long id = submitPermit("HW-4001", -HOUR, HOUR);
        approve(id);
        asScoped(hseOperator, VERIFIER);
        FormVerificationDtos.LookupResult valid = verificationService.lookup(hseOperator.getId(), "HW-4001", "TYPED", null);

        String action = "use-" + UUID.randomUUID();
        long before = System.currentTimeMillis();
        FormVerificationDtos.UseResult used = verificationService.recordUse(hseOperator.getId(),
                new FormVerificationDtos.UseRequest(id, valid.checkId(), "شروع کار", " مخزن ۳ ", action, null));
        assertThat(used.recorded()).isTrue();
        assertThat(used.duplicate()).isFalse();
        assertThat(used.use().usedAt()).isGreaterThanOrEqualTo(before);
        assertThat(used.use().note()).isEqualTo("مخزن ۳");
        assertThat(used.usesTotal()).isEqualTo(1L);

        FormVerificationDtos.UseResult retried = verificationService.recordUse(hseOperator.getId(),
                new FormVerificationDtos.UseRequest(id, valid.checkId(), "شروع کار", "مخزن ۳", action, null));
        assertThat(retried.duplicate()).isTrue();
        assertThat(retried.use().id()).isEqualTo(used.use().id());
        assertThat(retried.usesTotal()).as("a lost answer retried is not a second use").isEqualTo(1L);

        assertThatThrownBy(() -> verificationService.recordUse(hseOperator.getId(),
                new FormVerificationDtos.UseRequest(id, null, "تحویل", null, "u-" + UUID.randomUUID(), null)))
                .hasMessageContaining("Choose one of the actions");
        assertThatThrownBy(() -> verificationService.recordUse(hseOperator.getId(),
                new FormVerificationDtos.UseRequest(id, null, "شروع کار", "x".repeat(1001), "u-" + UUID.randomUUID(), null)))
                .hasMessageContaining("too long");
        asScoped(operatorA, VERIFIER);
        assertThatThrownBy(() -> verificationService.recordUse(operatorA.getId(),
                new FormVerificationDtos.UseRequest(id, valid.checkId(), "پایان کار", null, "u-" + UUID.randomUUID(), null)))
                .as("someone else's lookup").hasMessageContaining("does not belong");

        asScoped(outsider, VERIFIER);
        FormVerificationDtos.UseResult foreign = verificationService.recordUse(outsider.getId(),
                new FormVerificationDtos.UseRequest(id, null, "پایان کار", null, "u-" + UUID.randomUUID(), null));
        assertThat(foreign.recorded()).isFalse();
        assertThat(foreign.verdict()).isEqualTo("NOT_FOUND");

        asScoped(supervisorA, Set.of());
        formSubmissionService.voidSubmitted(id, supervisorA.getId(), ActionSource.WEB, "نشت گاز");
        asScoped(hseOperator, VERIFIER);
        FormVerificationDtos.UseResult afterRevoke = verificationService.recordUse(hseOperator.getId(),
                new FormVerificationDtos.UseRequest(id, null, "پایان کار", null, "u-" + UUID.randomUUID(), null));
        assertThat(afterRevoke.recorded()).isFalse();
        assertThat(afterRevoke.verdict()).isEqualTo("REVOKED");
        assertThat(verificationService.panelView(filing(id)).usesTotal()).isEqualTo(1L);
    }

    @Test
    @DisplayName("lookups are limited per person per minute")
    void lookupsAreRateLimited() {
        ReflectionTestUtils.setField(verificationService, "maxLookupsPerMinute", 2);
        try {
            asScoped(outsider, VERIFIER);
            verificationService.lookup(outsider.getId(), "R-1", "TYPED", null);
            verificationService.lookup(outsider.getId(), "R-2", "TYPED", null);
            assertThatThrownBy(() -> verificationService.lookup(outsider.getId(), "R-3", "TYPED", null))
                    .isInstanceOf(FormVerificationService.TooManyLookupsException.class);
            asScoped(hseOperator, VERIFIER);
            assertThat(verificationService.lookup(hseOperator.getId(), "R-1", "TYPED", null).verdict())
                    .as("another person has their own count").isEqualTo("NOT_FOUND");
        } finally {
            ReflectionTestUtils.setField(verificationService, "maxLookupsPerMinute", 30);
        }
    }

    // ------------------------------------------------------------------ the wire and the panel

    @Test
    @DisplayName("the API answers no-store JSON, 400 for a malformed number; the panel shows the number, the verdict and the uses")
    void apiAndPanel() throws Exception {
        Long id = submitPermit("HW-5001", -HOUR, HOUR);
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        mvc.perform(get("/form-submissions/" + id))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-verification-number")))
                .andExpect(content().string(containsString("در انتظار تأیید")));
        mvc.perform(get("/form-submissions").param("formId", String.valueOf(permit.getId()))
                        .param("status", "AWAITING_APPROVAL"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("در انتظار تأیید")));

        approve(id);
        mvc.perform(post("/api/form-verifications").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"HW-5001\",\"method\":\"TYPED\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.verdict").value("VALID"))
                .andExpect(jsonPath("$.submissionId").value(id.intValue()))
                .andExpect(jsonPath("$.answers[0].label").value("شرح کار"));
        mvc.perform(post("/api/form-verifications").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"HW#5001\",\"method\":\"TYPED\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/form-verifications/profiles"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.formId == " + permit.getId() + ")].methods[0]").value("TYPED"));
        mvc.perform(post("/api/form-verifications/uses").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"submissionId\":" + id + ",\"action\":\"شروع کار\",\"clientActionId\":\"api-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recorded").value(true));

        mvc.perform(get("/form-submissions/" + id))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("HW-5001")))
                .andExpect(content().string(containsString("data-verification-uses")))
                .andExpect(content().string(containsString("شروع کار")))
                .andExpect(content().string(containsString("ابطال مجوز")));
        mvc.perform(get("/forms/" + permit.getId() + "/fields"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-review-settings")))
                .andExpect(content().string(containsString("data-verification-on")));
        mvc.perform(post("/forms/" + permit.getId() + "/review-settings").with(csrf())
                        .param("approvalPolicy", "OPTIONAL").param("verificationEnabled", "on")
                        .param("numberMode", "FIELD").param("numberField", "permit_no").param("methods", "TYPED"))
                .andExpect(status().is3xxRedirection());
        entityManager.clear();
        assertThat(formDefinitionService.require(permit.getId()).getApprovalPolicy())
                .as("refused: a looked-up form must require approval").isEqualTo("REQUIRED");
        mvc.perform(get("/form-submissions/" + id))
                .andExpect(content().string(not(containsString("data-self-approval-blocked"))));
    }

    // ------------------------------------------------------------------ stages (V75)

    private static final byte[] PNG = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=");

    @Autowired com.hnp.backendofflinefirst.service.AttachmentService attachmentService;
    @Autowired com.hnp.backendofflinefirst.repository.AttachmentRepository attachmentRepository;

    @Test
    @DisplayName("a permit is walked through its stages: start once with a time and a photograph, gas tests after it, end closes it")
    void stagesWalkAPermitToClosure() throws Exception {
        configureStages();
        Long id = submitPermit("HW-6001", -HOUR, 6 * HOUR);
        approve(id);
        asScoped(hseOperator, VERIFIER);
        FormVerificationDtos.LookupResult first = verificationService.lookup(hseOperator.getId(), "HW-6001", "QR", null);
        assertThat(first.useActions()).as("only what may be recorded now").containsExactly("شروع کار");
        assertThat(first.stages()).extracting(FormVerificationDtos.StageView::available).containsExactly(true, false, false);
        assertThat(first.stages().get(2).reason()).contains("«شروع کار»");
        assertThat(first.stages().get(0).fields()).extracting(FormVerificationDtos.StageFieldView::type)
                .containsExactly("datetime", "image", "select");

        assertThatThrownBy(() -> use(id, first.checkId(), "پایان کار", Map.of("f1", System.currentTimeMillis(), "f2", true)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("باید «شروع کار» ثبت شود");
        long started = System.currentTimeMillis() - 60_000;
        assertThatThrownBy(() -> use(id, first.checkId(), "شروع کار", Map.of("f1", started, "f3", "عادی")))
                .as("a required photograph").hasMessageContaining("«عکس محل» را پر کنید");
        assertThatThrownBy(() -> use(id, first.checkId(), "شروع کار", Map.of("f1", started, "f3", "نامعلوم", "f2", List.of(UUID.randomUUID().toString()))))
                .hasMessageContaining("در فهرست نیست");
        assertThatThrownBy(() -> use(id, first.checkId(), "شروع کار", Map.of("f9", "?")))
                .as("a tablet holding an older stage").hasMessageContaining("دوباره استعلام کنید");

        // Someone else's photograph, taken on their own lookup, is not this use's evidence.
        asScoped(operatorA, VERIFIER);
        FormVerificationDtos.LookupResult theirs = verificationService.lookup(operatorA.getId(), "HW-6001", "TYPED", null);
        String foreignPhoto = upload(operatorA, theirs.checkId(), "شروع کار", "f2").id();
        asScoped(hseOperator, VERIFIER);
        assertThatThrownBy(() -> use(id, first.checkId(), "شروع کار",
                Map.of("f1", started, "f2", List.of(foreignPhoto), "f3", "عادی")))
                .hasMessageContaining("برای این استعلام بارگذاری نشده");

        String photo = upload(hseOperator, first.checkId(), "شروع کار", "f2").id();
        assertThat(upload(hseOperator, first.checkId(), "شروع کار", "f2", photo).id())
                .as("the same id re-sent is the stored row").isEqualTo(photo);
        // The answer went stale while the photograph was taken: a fresh lookup still claims it.
        FormVerificationDtos.LookupResult fresh = verificationService.lookup(hseOperator.getId(), "HW-6001", "TYPED", null);
        FormVerificationDtos.UseResult start = use(id, fresh.checkId(), "شروع کار",
                Map.of("f1", started, "f2", List.of(photo), "f3", "عادی"));
        assertThat(start.recorded()).isTrue();
        assertThat(start.verdict()).isEqualTo("VALID");
        assertThat(start.use().values()).extracting(FormVerificationDtos.Answer::label)
                .containsExactly("زمان شروع", "عکس محل", "وضعیت");
        assertThat(start.use().values().get(1).value()).isEqualTo("1 عکس");
        assertThat(start.use().photoIds()).containsExactly(photo);
        assertThat(start.stages()).as("the next step, without a second lookup")
                .extracting(FormVerificationDtos.StageView::available).containsExactly(false, true, true);
        assertThat(attachmentRepository.findById(photo).orElseThrow().getVerificationUseId()).isEqualTo(start.use().id());
        assertThat(attachmentRepository.findById(photo).orElseThrow().getFormSubmissionId())
                .as("not one of the filing's own files").isNull();
        assertThatThrownBy(() -> use(id, first.checkId(), "شروع کار", Map.of("f1", started, "f2", List.of(photo), "f3", "عادی")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("قبلاً ثبت شده");

        FormVerificationDtos.LookupResult second = verificationService.lookup(hseOperator.getId(), "HW-6001", "NFC", null);
        assertThat(second.useActions()).containsExactly("تست گاز مجدد", "پایان کار");
        use(id, second.checkId(), "تست گاز مجدد", Map.of("f1", "4.50"));
        FormVerificationDtos.UseResult gas = use(id, second.checkId(), "تست گاز مجدد", Map.of("f1", 3));
        assertThat(gas.use().values().get(0).value()).isEqualTo("3");
        assertThatThrownBy(() -> use(id, second.checkId(), "تست گاز مجدد", Map.of("f1", "چهار")))
                .hasMessageContaining("عدد");

        FormVerificationDtos.UseResult end = use(id, second.checkId(), "پایان کار",
                Map.of("f1", System.currentTimeMillis(), "f2", true));
        assertThat(end.verdict()).as("the closing stage closes it").isEqualTo("CLOSED");
        assertThat(end.stages()).isNull();
        entityManager.flush();
        entityManager.clear();
        assertThat(filing(id).getVerificationClosedByUseId()).isEqualTo(end.use().id());

        FormVerificationDtos.LookupResult closed = verificationService.lookup(hseOperator.getId(), "HW-6001", "TYPED", null);
        assertThat(closed.verdict()).isEqualTo("CLOSED");
        assertThat(closed.verdictLabel()).isEqualTo("بسته شده");
        assertThat(closed.answers()).as("what it allowed stays readable").isNotEmpty();
        assertThat(closed.uses()).as("start, two gas tests, end").hasSize(4);
        assertThat(closed.submissionId()).as("nothing more can be recorded").isNull();
        assertThat(closed.stages()).isNull();
        assertThat(closed.closedAt()).isNotNull();
        assertThat(checkRepository.findById(closed.checkId()).orElseThrow().getVerdict()).isEqualTo("CLOSED");
        FormVerificationDtos.UseResult late = use(id, closed.checkId(), "تست گاز مجدد", Map.of("f1", 1));
        assertThat(late.recorded()).isFalse();
        assertThat(late.verdict()).isEqualTo("CLOSED");
        assertThatThrownBy(() -> upload(hseOperator, second.checkId(), "شروع کار", "f2"))
                .hasMessageContaining("معتبر نیست");

        FormVerificationService.PanelView panel = verificationService.panelView(filing(id));
        assertThat(panel.verdict().name()).isEqualTo("CLOSED");
        assertThat(panel.closedByStage()).isEqualTo("پایان کار");
        assertThat(panel.uses()).hasSize(4);
    }

    /** Issue R-55: the ceiling was counted without a lock, so two uploads at once both saw room. */
    @Test
    @DisplayName("two stage photographs sent at once cannot both take the last place")
    void twoStagePhotographsAtOnceKeepTheCeiling() throws Exception {
        configureStages();
        Long id = submitPermit("HW-6003", -HOUR, 6 * HOUR);
        approve(id);
        asScoped(hseOperator, VERIFIER);
        Long check = verificationService.lookup(hseOperator.getId(), "HW-6003", "TYPED", null).checkId();
        for (int i = 1; i < FormVerificationService.MAX_UNCLAIMED_PER_FIELD; i++) {
            upload(hseOperator, check, "شروع کار", "f2");
        }
        // Two threads see only what is committed; everything is removed again below.
        TestTransaction.flagForCommit();
        TestTransaction.end();
        try (ObservedBlobStore store = new ObservedBlobStore(attachmentStorage)) {
            CyclicBarrier bothAllowed = new CyclicBarrier(2);
            store.beforePut(() -> bothAllowed.await(10, TimeUnit.SECONDS));
            List<Object> answers = UploadOutsideTransactionIntegrationTest.together(
                    () -> upload(hseOperator, check, "شروع کار", "f2"), () -> upload(hseOperator, check, "شروع کار", "f2"));
            assertThat(answers).filteredOn(FormVerificationDtos.StageFile.class::isInstance).hasSize(1);
            assertThat(answers).filteredOn(IllegalStateException.class::isInstance).hasSize(1);
            assertThat(store.insideTransaction()).isEmpty();
        } finally {
            jdbc.queryForList("SELECT storage_key FROM attachments WHERE verification_check_id = ?", String.class, check)
                    .forEach(attachmentStorage::delete);
            jdbc.update("DELETE FROM attachments WHERE verification_check_id = ?", check);
            jdbc.update("DELETE FROM form_verification_checks WHERE form_submission_id = ?", id);
            purge(jdbc, "DELETE FROM form_submissions WHERE id = ?", id);
            jdbc.update("DELETE FROM form_definitions WHERE id = ?", permit.getId());
            jdbc.update("DELETE FROM unit_operators WHERE unit_id IN (SELECT id FROM operational_units WHERE code LIKE ?)", "FV-%" + stamp);
            jdbc.update("DELETE FROM unit_supervisors WHERE unit_id IN (SELECT id FROM operational_units WHERE code LIKE ?)", "FV-%" + stamp);
            jdbc.update("DELETE FROM users WHERE username LIKE ?", "fv-%" + stamp);
            jdbc.update("DELETE FROM operational_units WHERE code LIKE ?", "FV-%" + stamp);
        }
    }

    @Test
    @DisplayName("stage photographs: a recent lookup of one's own, a ceiling, a retake, who may read one, and the nightly removal")
    void stagePhotographs() throws Exception {
        configureStages();
        Long id = submitPermit("HW-6002", -HOUR, 6 * HOUR);
        approve(id);
        asScoped(hseOperator, VERIFIER);
        FormVerificationDtos.LookupResult look = verificationService.lookup(hseOperator.getId(), "HW-6002", "TYPED", null);

        assertThatThrownBy(() -> upload(hseOperator, look.checkId(), "شروع کار", "f1"))
                .as("not a photo field").hasMessageContaining("دوباره استعلام کنید");
        asScoped(operatorA, VERIFIER);
        assertThatThrownBy(() -> upload(operatorA, look.checkId(), "شروع کار", "f2"))
                .as("someone else's lookup").hasMessageContaining("does not belong");
        asScoped(hseOperator, VERIFIER);

        List<String> ids = new ArrayList<>();
        for (int i = 0; i < FormVerificationService.MAX_UNCLAIMED_PER_FIELD; i++) {
            ids.add(upload(hseOperator, look.checkId(), "شروع کار", "f2").id());
        }
        assertThatThrownBy(() -> upload(hseOperator, look.checkId(), "شروع کار", "f2"))
                .hasMessageContaining("limit");
        assertThat(attachmentService.delete(ids.get(0))).as("a retake withdraws an unclaimed one").isTrue();
        String claimed = upload(hseOperator, look.checkId(), "شروع کار", "f2").id();
        use(id, look.checkId(), "شروع کار", Map.of("f1", System.currentTimeMillis(), "f2", List.of(claimed), "f3", "عادی"));
        assertThatThrownBy(() -> attachmentService.delete(claimed))
                .isInstanceOf(IllegalStateException.class);
        assertThat(attachmentService.download(claimed).attachment().getId()).as("the uploader reads it").isEqualTo(claimed);
        asScoped(outsider, VERIFIER);
        assertThatThrownBy(() -> attachmentService.download(claimed))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);

        // The nightly sweep's first step removes what no use claimed, and only that.
        asAdmin();
        int removed = attachmentService.purgeUnclaimedVerificationFiles(System.currentTimeMillis() + 1, 100);
        assertThat(removed).isEqualTo(FormVerificationService.MAX_UNCLAIMED_PER_FIELD - 1);
        assertThat(attachmentRepository.findById(claimed)).isPresent();

        // A lookup older than the upload window no longer accepts a photograph.
        jdbc.update("UPDATE form_verification_checks SET checked_at = checked_at - ? WHERE id = ?",
                FormVerificationService.STAGE_FILE_WINDOW_MS + 1000, look.checkId());
        entityManager.clear();
        asScoped(hseOperator, VERIFIER);
        assertThatThrownBy(() -> upload(hseOperator, look.checkId(), "شروع کار", "f2"))
                .hasMessageContaining("قدیمی");
        // Nor may a use claim a photograph taken on a lookup that old.
        Long id2 = submitPermit("HW-6004", -HOUR, 6 * HOUR);
        approve(id2);
        asScoped(hseOperator, VERIFIER);
        FormVerificationDtos.LookupResult look2 = verificationService.lookup(hseOperator.getId(), "HW-6004", "TYPED", null);
        String late = upload(hseOperator, look2.checkId(), "شروع کار", "f2").id();
        jdbc.update("UPDATE form_verification_checks SET checked_at = checked_at - ? WHERE id = ?",
                FormVerificationService.STAGE_FILE_WINDOW_MS + 1000, look2.checkId());
        entityManager.clear();
        FormVerificationDtos.LookupResult look3 = verificationService.lookup(hseOperator.getId(), "HW-6004", "TYPED", null);
        assertThatThrownBy(() -> use(id2, look3.checkId(), "شروع کار",
                Map.of("f1", System.currentTimeMillis(), "f2", List.of(late), "f3", "عادی")))
                .hasMessageContaining("بارگذاری نشده");

        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        SecurityContextHolder.clearContext();
        mvc.perform(get("/form-submissions/" + id + "/verification-files/" + claimed))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("image/png")));
        Long other = submitPermit("HW-6003", -HOUR, HOUR);
        mvc.perform(get("/form-submissions/" + other + "/verification-files/" + claimed))
                .andExpect(r -> assertThat(r.getResponse().getStatus()).as("another filing's photograph").isNotEqualTo(200))
                .andExpect(r -> assertThat(r.getResponse().getContentType()).isNotEqualTo("image/png"));
        mvc.perform(get("/form-submissions/" + id))
                .andExpect(content().string(containsString("data-verification-use-values")))
                .andExpect(content().string(containsString("/verification-files/" + claimed)));
    }

    @Test
    @DisplayName("V-01: a lookup answered «یافت نشد» opens nothing — no file, no list, no asset search, no hint that the permit exists")
    void aHiddenLookupOpensNoStage() throws Exception {
        configureStages();
        Long id = submitPermit("HW-6100", -HOUR, 6 * HOUR);
        approve(id);
        asScoped(outsider, VERIFIER);
        FormVerificationDtos.LookupResult hidden = verificationService.lookup(outsider.getId(), "HW-6100", "TYPED", null);
        assertThat(hidden.verdict()).isEqualTo("NOT_FOUND");
        FormVerificationDtos.LookupResult unknown = verificationService.lookup(outsider.getId(), "HW-6199", "TYPED", null);
        for (Long checkId : List.of(hidden.checkId(), unknown.checkId())) {
            assertThatThrownBy(() -> upload(outsider, checkId, "شروع کار", "f2")).hasMessageContaining("does not belong");
            assertThatThrownBy(() -> verificationService.searchStageAssets(outsider.getId(), checkId, "شروع کار", "f1", "P"))
                    .hasMessageContaining("does not belong");
        }
        // Someone who was in scope at the lookup and no longer is: judged again now.
        asScoped(hseOperator, VERIFIER);
        Long own = verificationService.lookup(hseOperator.getId(), "HW-6100", "TYPED", null).checkId();
        jdbc.update("DELETE FROM unit_operators WHERE user_id = ?", hseOperator.getId());
        entityManager.clear();
        assertThatThrownBy(() -> upload(hseOperator, own, "شروع کار", "f2")).hasMessageContaining("does not belong");
    }

    @Test
    @DisplayName("the stage editor: slots bound from the panel, rules refused, keys kept, a V74 profile read as stages")
    void stageEditor() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(post("/forms/" + permit.getId() + "/review-settings").with(csrf())
                        .param("approvalPolicy", "REQUIRED").param("verificationEnabled", "on")
                        .param("numberMode", "FIELD").param("numberField", "permit_no").param("methods", "TYPED")
                        .param("stages[0].label", "شروع کار").param("stages[0].once", "on")
                        .param("stages[0].fields[0].label", "زمان شروع").param("stages[0].fields[0].type", "datetime")
                        .param("stages[0].fields[0].required", "on")
                        .param("stages[0].fields[1].label", "").param("stages[0].fields[1].type", "text")
                        .param("stages[1].label", "پایان کار").param("stages[1].requires", "شروع کار")
                        .param("stages[1].closes", "on")
                        .param("stages[2].label", ""))
                .andExpect(status().is3xxRedirection());
        entityManager.flush();
        entityManager.clear();
        var profile = com.hnp.backendofflinefirst.domain.FormVerificationProfile.parse(
                formDefinitionService.require(permit.getId()).getVerificationProfile());
        assertThat(profile.useActions()).containsExactly("شروع کار", "پایان کار");
        assertThat(profile.stage("شروع کار").fields()).extracting(VerificationStage.StageField::key).containsExactly("f1");
        assertThat(profile.stage("پایان کار").once()).as("a closing stage is once").isTrue();
        assertThat(profile.stage("پایان کار").requires()).isEqualTo("شروع کار");
        mvc.perform(get("/forms/" + permit.getId() + "/fields"))
                .andExpect(content().string(containsString("data-verification-stages")))
                .andExpect(content().string(containsString("stages[0].fields[0].label")));

        assertThatThrownBy(() -> VerificationStage.build(List.of(stageInput("پایان کار", "شروع کار"), stageInput("شروع کار", null))))
                .as("a prerequisite must come earlier").hasMessageContaining("پیش از آن");
        assertThatThrownBy(() -> VerificationStage.build(List.of(stageInput("الف", null), stageInput("الف", null))))
                .hasMessageContaining("یک عنوان");
        VerificationStage.StageInput select = stageInput("وضعیت", null);
        select.getFields().add(fieldInput(null, "نتیجه", "select", ""));
        assertThatThrownBy(() -> VerificationStage.build(List.of(select))).hasMessageContaining("گزینه ندارد");
        VerificationStage.StageInput nameless = stageInput("", null);
        nameless.getFields().add(fieldInput(null, "زمان", "datetime", null));
        assertThatThrownBy(() -> VerificationStage.build(List.of(nameless))).hasMessageContaining("عنوان ندارد");
        VerificationStage.StageInput keyed = stageInput("پایش", null);
        keyed.getFields().add(fieldInput("f2", "قدیمی", "text", null));
        keyed.getFields().add(fieldInput("", "تازه", "number", null));
        assertThat(VerificationStage.build(List.of(keyed)).get(0).fields()).extracting(VerificationStage.StageField::key)
                .as("an existing row keeps its key; a new row takes the next").containsExactly("f2", "f3");

        Map<String, Object> legacy = new HashMap<>(formDefinitionService.require(permit.getId()).getVerificationProfile());
        legacy.remove("stages");
        legacy.put("useActions", List.of("استفاده شد"));
        var read = com.hnp.backendofflinefirst.domain.FormVerificationProfile.parse(legacy);
        assertThat(read.stages()).hasSize(1);
        assertThat(read.stage("استفاده شد").fields()).isEmpty();
        assertThat(read.stage("استفاده شد").once()).isFalse();
    }

    /** Roadmap §60: gas tests with limits, and work that waits after a dangerous one. */
    private void configureGasTests(String dangerMax) {
        VerificationStage.StageInput gas = stageInput("تست گاز مجدد", null);
        VerificationStage.FieldInput lel = fieldInput("f1", "LEL %", "number", null);
        lel.setEntryMin("0");
        lel.setEntryMax("۱۰۰");
        lel.setWarningMax("5");
        lel.setDangerMax(dangerMax);
        gas.getFields().add(lel);
        gas.getFields().add(fieldInput("f2", "توضیح", "text", null));
        VerificationStage.StageInput work = stageInput("ادامهٔ کار", null);
        work.setBlockedAfterDanger("تست گاز مجدد");
        asAdmin();
        formDefinitionService.saveReviewSettings(permit.getId(), "REQUIRED", true, "FIELD", "permit_no", "starts", "ends",
                List.of("TYPED"), List.of("work"), VerificationStage.build(List.of(gas, work)), "SHOW",
                List.of(unitHse.getId()), formFieldService.activeDefinitions(permit.getId()));
        entityManager.flush();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("a gas test: impossible refused, dangerous recorded and marked, work waits until a clean one")
    void aDangerousReadingIsKeptAndHoldsTheWorkBack() throws Exception {
        configureGasTests("10");
        Long id = submitPermit("HW-6100", -HOUR, 6 * HOUR);
        approve(id);
        asScoped(hseOperator, VERIFIER);
        FormVerificationDtos.LookupResult looked = verificationService.lookup(hseOperator.getId(), "HW-6100", "TYPED", null);
        Long check = looked.checkId();
        assertThat(looked.useActions()).containsExactly("تست گاز مجدد", "ادامهٔ کار");
        assertThat(looked.stages().get(0).fields().get(0).validation()).containsKeys("entryRange", "warning", "danger");

        for (String impossible : List.of("-1", "100.5", "۱۰۱")) {
            assertThatThrownBy(() -> use(id, check, "تست گاز مجدد", Map.of("f1", impossible)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("LEL").hasMessageContaining("0–100");
        }
        assertThat(useRepository.countByFormSubmissionId(id)).as("nothing written").isZero();

        FormVerificationDtos.UseResult warned = use(id, check, "تست گاز مجدد", Map.of("f1", "7"));
        assertThat(warned.use().values().get(0).severity()).isEqualTo("WARNING");
        assertThat(warned.stages()).as("a warning holds nothing back")
                .extracting(FormVerificationDtos.StageView::available).containsExactly(true, true);

        FormVerificationDtos.UseResult danger = use(id, check, "تست گاز مجدد", Map.of("f1", "25"));
        assertThat(danger.recorded()).isTrue();
        assertThat(danger.verdict()).as("a reading revokes nothing").isEqualTo("VALID");
        assertThat(danger.use().values().get(0).severity()).isEqualTo("DANGER");
        assertThat(danger.stages()).extracting(FormVerificationDtos.StageView::available).containsExactly(true, false);
        assertThat(danger.stages().get(1).reason()).contains("محدودهٔ خطر");
        assertThatThrownBy(() -> use(id, check, "ادامهٔ کار", Map.of()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("مقدار سالم");

        // A test recorded without its number says nothing about the gas.
        use(id, check, "تست گاز مجدد", Map.of("f2", "باتری تمام شد"));
        assertThat(verificationService.lookup(hseOperator.getId(), "HW-6100", "TYPED", null).useActions())
                .containsExactly("تست گاز مجدد");

        // The administrator widens the band: what was judged stays judged.
        SecurityContextHolder.clearContext();
        configureGasTests("30");
        asScoped(hseOperator, VERIFIER);
        FormVerificationDtos.LookupResult later = verificationService.lookup(hseOperator.getId(), "HW-6100", "TYPED", null);
        assertThat(later.uses()).flatExtracting(FormVerificationDtos.Use::values)
                .filteredOn(v -> v.key().equals("f1")).extracting(FormVerificationDtos.Answer::severity)
                .containsExactly("DANGER", "WARNING");
        assertThat(later.useActions()).containsExactly("تست گاز مجدد");

        FormVerificationDtos.UseResult clean = use(id, check, "تست گاز مجدد", Map.of("f1", "0"));
        assertThat(clean.use().values().get(0).severity()).isNull();
        assertThat(clean.stages()).extracting(FormVerificationDtos.StageView::available).containsExactly(true, true);
        assertThat(use(id, check, "ادامهٔ کار", Map.of()).recorded()).isTrue();

        asAdmin();
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/form-submissions/" + id)).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-stage-severity=\"DANGER\"")))
                .andExpect(content().string(containsString("خارج از حد مجاز")));
        mvc.perform(get("/forms/" + permit.getId() + "/fields")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.matchesPattern(java.util.regex.Pattern.compile(
                        ".*name=\"stages\\[0]\\.fields\\[0]\\.dangerMax\"\\s+value=\"30\".*", java.util.regex.Pattern.DOTALL))))
                .andExpect(content().string(containsString("stages[1].blockedAfterDanger")));
    }

    @Test
    @DisplayName("limits that contradict each other or could hold a stage back for ever are refused in the editor")
    void stageLimitsThatCannotWorkAreRefused() {
        VerificationStage.StageInput gas = stageInput("تست گاز", null);
        VerificationStage.FieldInput lel = fieldInput(null, "LEL", "number", null);
        gas.getFields().add(lel);
        VerificationStage.StageInput work = stageInput("ادامهٔ کار", null);
        work.setBlockedAfterDanger("تست گاز");
        assertThatThrownBy(() -> VerificationStage.build(List.of(gas, work))).hasMessageContaining("محدودهٔ خطر ندارد");
        assertThatThrownBy(() -> VerificationStage.build(List.of(work, gas))).hasMessageContaining("پیش از آن");
        lel.setDangerMax("ده");
        assertThatThrownBy(() -> VerificationStage.build(List.of(gas))).hasMessageContaining("باید عدد باشد");
        lel.setDangerMax("10");
        lel.setDangerMin("20");
        assertThatThrownBy(() -> VerificationStage.build(List.of(gas))).hasMessageContaining("must not be greater");
        lel.setDangerMin("");
        gas.setOnce("on");
        assertThatThrownBy(() -> VerificationStage.build(List.of(gas, work))).hasMessageContaining("فقط یک بار");
        gas.setOnce(null);
        List<VerificationStage> built = VerificationStage.build(List.of(gas, work));
        assertThat(built.get(1).blockedAfterDanger()).isEqualTo("تست گاز");
        // A type changed away from «عدد» leaves its hidden limits behind in the row: they are dropped.
        lel.setType("text");
        assertThat(VerificationStage.build(List.of(gas)).get(0).fields().get(0).validation()).isEmpty();
    }

    private void configureStages() {
        VerificationStage.StageInput start = stageInput("شروع کار", null);
        start.setOnce("on");
        start.getFields().add(fieldInput(null, "زمان شروع", "datetime", null));
        start.getFields().get(0).setRequired("on");
        start.getFields().add(fieldInput(null, "عکس محل", "image", null));
        start.getFields().get(1).setRequired("on");
        start.getFields().add(fieldInput(null, "وضعیت", "select", "عادی\nبا محدودیت"));
        VerificationStage.StageInput gas = stageInput("تست گاز مجدد", "شروع کار");
        gas.getFields().add(fieldInput(null, "LEL %", "number", null));
        gas.getFields().get(0).setRequired("on");
        VerificationStage.StageInput end = stageInput("پایان کار", "شروع کار");
        end.setCloses("on");
        end.getFields().add(fieldInput(null, "زمان پایان", "datetime", null));
        end.getFields().get(0).setRequired("on");
        end.getFields().add(fieldInput(null, "محل تمیز شد", "checkbox", null));
        end.getFields().get(1).setRequired("on");
        asAdmin();
        formDefinitionService.saveReviewSettings(permit.getId(), "REQUIRED", true, "FIELD", "permit_no", "starts", "ends",
                List.of("TYPED", "QR", "NFC"), List.of("work", "starts", "ends", "gas_ok"),
                VerificationStage.build(List.of(start, gas, end)), "SHOW", List.of(unitHse.getId()),
                formFieldService.activeDefinitions(permit.getId()));
        entityManager.flush();
        SecurityContextHolder.clearContext();
    }

    private static VerificationStage.StageInput stageInput(String label, String requires) {
        VerificationStage.StageInput input = new VerificationStage.StageInput();
        input.setLabel(label);
        input.setRequires(requires);
        return input;
    }

    private static VerificationStage.FieldInput fieldInput(String key, String label, String type, String options) {
        VerificationStage.FieldInput input = new VerificationStage.FieldInput();
        input.setKey(key);
        input.setLabel(label);
        input.setType(type);
        input.setOptions(options);
        return input;
    }

    private FormVerificationDtos.UseResult use(Long id, Long checkId, String stage, Map<String, Object> values) {
        Long userId = ((AppUserDetails) SecurityContextHolder.getContext().getAuthentication().getPrincipal()).getUserId();
        return verificationService.recordUse(userId, new FormVerificationDtos.UseRequest(id, checkId, stage, null,
                "st-" + UUID.randomUUID(), values));
    }

    private FormVerificationDtos.StageFile upload(User user, Long checkId, String stage, String fieldKey) throws Exception {
        return upload(user, checkId, stage, fieldKey, UUID.randomUUID().toString());
    }

    private FormVerificationDtos.StageFile upload(User user, Long checkId, String stage, String fieldKey, String fileId)
            throws Exception {
        return verificationService.uploadStageFile(user.getId(), fileId, checkId, stage, fieldKey,
                new java.io.ByteArrayInputStream(PNG), 1, 1);
    }

    // ------------------------------------------------------------------ stage field types (2026-12-20)

    @Autowired com.hnp.backendofflinefirst.service.LookupListService lookupListService;
    @Autowired com.hnp.backendofflinefirst.repository.AssetEntryRepository assetEntryRepository;
    @Autowired com.hnp.backendofflinefirst.repository.LookupItemRepository lookupItemRepository;
    @Autowired com.hnp.backendofflinefirst.repository.FormVerificationUseRepository useRepository;
    @Autowired com.hnp.backendofflinefirst.service.AssetHierarchyService hierarchyService;

    private static final byte[] MP4 = java.util.Arrays.copyOf("____ftypisom".getBytes(java.nio.charset.StandardCharsets.US_ASCII), 16);
    private static final byte[] WEBM = java.util.Arrays.copyOf(new byte[]{0x1A, 0x45, (byte) 0xDF, (byte) 0xA3}, 16);

    /** A pump at a place that belongs to this unit. */
    private com.hnp.backendofflinefirst.entity.AssetEntry pumpAt(OperationalUnit unit, String tag) {
        var location = new com.hnp.backendofflinefirst.entity.Location();
        location.setCode("LOC-" + tag);
        location.setName("LOC-" + tag);
        location.setCreatedAt(1L);
        location.setUpdatedAt(1L);
        Long locationId = hierarchyService.saveLocation(location, List.of(unit.getId())).getId();
        var position = new com.hnp.backendofflinefirst.entity.SubFunction();
        position.setCode("SF-" + tag);
        position.setName("SF-" + tag);
        position.setTag("TAG-" + tag);
        position.setCreatedAt(1L);
        position.setUpdatedAt(1L);
        hierarchyService.applySubFunctionParent(position,
                com.hnp.backendofflinefirst.service.AssetHierarchyService.SCOPE_LOCATION, locationId);
        com.hnp.backendofflinefirst.entity.AssetEntry pump = new com.hnp.backendofflinefirst.entity.AssetEntry();
        pump.setSubFunctionId(hierarchyService.saveSubFunction(position).getId());
        pump.setAssetCode("PMP-" + tag);
        pump.setAssetName("پمپ تزریق " + tag);
        pump.setNfcTagId("NFC-" + tag);
        pump.setCreatedAt(System.currentTimeMillis());
        pump.setUpdatedAt(System.currentTimeMillis());
        return assetEntryRepository.save(pump);
    }

    @Test
    @DisplayName("a stage's asset field may be limited to the unit that issued the filing, in the search and when it is recorded")
    void stageAssetFieldLimitedToTheIssuingUnit() {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        OperationalUnit below = new OperationalUnit();
        below.setCode("SUB-" + tag);
        below.setName("زیرواحد " + tag);
        below.setParentId(unitA.getId());
        below.setCreatedAt(1L);
        below.setUpdatedAt(1L);
        below = unitRepository.save(below);
        var own = pumpAt(unitA, tag + "A");
        var under = pumpAt(below, tag + "B");
        var foreign = pumpAt(unitHse, tag + "C");

        VerificationStage.StageInput start = stageInput("شروع کار", null);
        start.getFields().add(fieldInput(null, "تجهیز واحد", "asset", null));
        start.getFields().get(0).setAssetScope("UNIT");
        start.getFields().add(fieldInput(null, "تجهیز", "asset", null));
        start.getFields().add(fieldInput(null, "توضیح", "text", null));
        start.getFields().get(2).setAssetScope("UNIT");
        asAdmin();
        formDefinitionService.saveReviewSettings(permit.getId(), "REQUIRED", true, "FIELD", "permit_no", "starts", "ends",
                List.of("TYPED"), List.of("work"), VerificationStage.build(List.of(start)), "SHOW", List.of(unitHse.getId()),
                formFieldService.activeDefinitions(permit.getId()));
        entityManager.flush();
        entityManager.clear();
        var fields = com.hnp.backendofflinefirst.domain.FormVerificationProfile
                .parse(entityManager.find(FormDefinition.class, permit.getId()).getVerificationProfile()).stage("شروع کار").fields();
        assertThat(fields).as("stored for an asset field only, and a field without it covers the plant as before")
                .extracting(VerificationStage.StageField::unitAssetsOnly).containsExactly(true, false, false);
        SecurityContextHolder.clearContext();

        Long id = submitPermit("HW-9100", -HOUR, 6 * HOUR);
        approve(id);
        // The verifier is of the safety unit: the limit is the issuing unit, never the verifier's own.
        asScoped(hseOperator, VERIFIER);
        FormVerificationDtos.LookupResult looked = verificationService.lookup(hseOperator.getId(), "HW-9100", "TYPED", null);
        Long check = looked.checkId();
        assertThat(looked.stages().get(0).fields()).as("the tablet's hint says where it searches")
                .extracting(FormVerificationDtos.StageFieldView::unitAssetsOnly).containsExactly(true, null, null);
        assertThat(verificationService.searchStageAssets(hseOperator.getId(), check, "شروع کار", "f1", "PMP-" + tag))
                .extracting(FormVerificationDtos.StageAsset::assetId).containsExactlyInAnyOrder(own.getId(), under.getId());
        assertThat(verificationService.searchStageAssets(hseOperator.getId(), check, "شروع کار", "f2", "PMP-" + tag))
                .extracting(FormVerificationDtos.StageAsset::assetId)
                .containsExactlyInAnyOrder(own.getId(), under.getId(), foreign.getId());
        assertThat(verificationService.searchStageAssets(hseOperator.getId(), check, "شروع کار", "f1", "P"))
                .as("one letter lists nothing, as in the plant-wide search").isEmpty();

        assertThatThrownBy(() -> use(id, check, "شروع کار", Map.of("f1", Map.of("assetId", foreign.getId()))))
                .hasMessageContaining("واحد صادرکننده");
        assertThat(useRepository.countByFormSubmissionId(id)).isZero();
        assertThat(use(id, check, "شروع کار", Map.of("f1", Map.of("assetId", under.getId()),
                "f2", Map.of("assetId", foreign.getId()))).recorded()).isTrue();
    }

    @Test
    @DisplayName("a stage records people from a reference list, an asset, a signature, a video and a sound, each resolved by the server")
    void stageFieldsTakeTheFormsOwnTypes() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        var people = lookupListService.createList("crew_" + tag, "پرسنل اجرا", null, null);
        lookupListService.createItem(people.getId(), "P-100", "علی رضایی", Map.of(), null, null);
        lookupListService.createItem(people.getId(), "P-200", "سارا محمدی", Map.of(), null, null);
        var retired = lookupListService.createItem(people.getId(), "P-300", "بازنشسته", Map.of(), null, null);
        retired.setActive(false);
        retired.setDeactivatedAt(System.currentTimeMillis());
        lookupItemRepository.save(retired);
        com.hnp.backendofflinefirst.entity.AssetEntry pump = pumpAt(unitA, tag);

        VerificationStage.StageInput start = stageInput("شروع کار", null);
        start.getFields().add(fieldInput(null, "پرسنل انجام‌دهنده", "lookupmulti", null));
        start.getFields().get(0).setList(people.getCode());
        start.getFields().get(0).setRequired("on");
        start.getFields().add(fieldInput(null, "تجهیز", "asset", null));
        start.getFields().add(fieldInput(null, "امضای مجری", "signature", null));
        start.getFields().get(2).setRequired("on");
        start.getFields().add(fieldInput(null, "فیلم محل", "video", null));
        start.getFields().add(fieldInput(null, "توضیح صوتی", "audio", null));
        VerificationStage.StageInput missingList = stageInput("x", null);
        missingList.getFields().add(fieldInput(null, "پرسنل", "lookup", null));
        assertThatThrownBy(() -> VerificationStage.build(List.of(missingList))).hasMessageContaining("فهرست مرجع را انتخاب کنید");
        missingList.getFields().get(0).setList("no_such_list_" + tag);
        asAdmin();
        assertThatThrownBy(() -> formDefinitionService.saveReviewSettings(permit.getId(), "REQUIRED", true, "FIELD", "permit_no",
                "starts", "ends", List.of("TYPED"), List.of("work"), VerificationStage.build(List.of(missingList)), "SHOW",
                List.of(unitHse.getId()), formFieldService.activeDefinitions(permit.getId())))
                .hasMessageContaining("وجود ندارد");
        formDefinitionService.saveReviewSettings(permit.getId(), "REQUIRED", true, "FIELD", "permit_no", "starts", "ends",
                List.of("TYPED"), List.of("work"), VerificationStage.build(List.of(start)), "SHOW", List.of(unitHse.getId()),
                formFieldService.activeDefinitions(permit.getId()));
        entityManager.flush();
        SecurityContextHolder.clearContext();

        Long id = submitPermit("HW-9001", -HOUR, 6 * HOUR);
        approve(id);
        asScoped(hseOperator, VERIFIER);
        FormVerificationDtos.LookupResult found = verificationService.lookup(hseOperator.getId(), "HW-9001", "TYPED", null);
        Long check = found.checkId();
        assertThat(found.stages().get(0).fields()).extracting(FormVerificationDtos.StageFieldView::type)
                .containsExactly("lookupmulti", "asset", "signature", "video", "audio");
        assertThat(found.stages().get(0).fields().get(0).list()).isEqualTo(people.getCode());

        // The searches go through this person's own lookup, and only to what the stage names.
        assertThat(verificationService.searchStageList(hseOperator.getId(), check, "شروع کار", "f1", "سارا"))
                .extracting(FormVerificationDtos.StageListItem::code).containsExactly("P-200");
        assertThat(verificationService.searchStageList(hseOperator.getId(), check, "شروع کار", "f1", ""))
                .as("a retired person is never offered").extracting(FormVerificationDtos.StageListItem::code)
                .doesNotContain("P-300");
        assertThatThrownBy(() -> verificationService.searchStageList(operatorA.getId(), check, "شروع کار", "f1", ""))
                .as("another person's lookup").hasMessageContaining("does not belong");
        assertThatThrownBy(() -> verificationService.searchStageList(hseOperator.getId(), check, "شروع کار", "f2", ""))
                .as("an asset field is not a list").hasMessageContaining("دوباره استعلام");
        assertThat(verificationService.searchStageAssets(hseOperator.getId(), check, "شروع کار", "f2", "PMP-" + tag))
                .extracting(FormVerificationDtos.StageAsset::assetId).containsExactly(pump.getId());

        String signature = upload(hseOperator, check, "شروع کار", "f3").id();
        String video = verificationService.uploadStageFile(hseOperator.getId(), UUID.randomUUID().toString(), check,
                "شروع کار", "f4", new java.io.ByteArrayInputStream(MP4), null, null).id();
        String sound = verificationService.uploadStageFile(hseOperator.getId(), UUID.randomUUID().toString(), check,
                "شروع کار", "f5", new java.io.ByteArrayInputStream(WEBM), null, null).id();
        assertThat(attachmentRepository.findById(sound).orElseThrow().getMimeType()).isEqualTo("audio/webm");
        assertThatThrownBy(() -> verificationService.uploadStageFile(hseOperator.getId(), UUID.randomUUID().toString(), check,
                "شروع کار", "f4", new java.io.ByteArrayInputStream(PNG), 1, 1))
                .as("a picture is not a video").hasMessageContaining("expected VIDEO");

        Map<String, Object> values = new HashMap<>();
        values.put("f1", List.of("p-100", Map.of("code", "P-200", "label", "نام جعلی")));
        values.put("f2", Map.of("assetId", pump.getId(), "label", "نام جعلی"));
        values.put("f3", List.of(signature));
        values.put("f4", List.of(video));
        values.put("f5", List.of(sound));
        Map<String, Object> withRetired = new HashMap<>(values);
        withRetired.put("f1", List.of("P-300"));
        assertThatThrownBy(() -> use(id, check, "شروع کار", withRetired)).hasMessageContaining("فعال نیست");
        Map<String, Object> twoSignatures = new HashMap<>(values);
        twoSignatures.put("f3", List.of(signature, UUID.randomUUID().toString()));
        assertThatThrownBy(() -> use(id, check, "شروع کار", twoSignatures)).hasMessageContaining("فقط یک فایل");
        assertThat(useRepository.countByFormSubmissionId(id)).as("a refused use writes nothing").isZero();

        FormVerificationDtos.UseResult recorded = use(id, check, "شروع کار", values);
        assertThat(recorded.recorded()).isTrue();
        com.hnp.backendofflinefirst.entity.FormVerificationUse stored = useRepository.findById(recorded.use().id()).orElseThrow();
        assertThat(stored.getStageValues().get("f1")).as("labels come from the list, never the tablet")
                .isEqualTo(List.of(
                        Map.of("code", "P-100", "label", "علی رضایی", "state", "ACTIVE"),
                        Map.of("code", "P-200", "label", "سارا محمدی", "state", "ACTIVE")));
        assertThat(((Map<?, ?>) stored.getStageValues().get("f2")).get("label")).isEqualTo(pump.getAssetName());
        assertThat(recorded.use().values()).extracting(FormVerificationDtos.Answer::value).hasSize(5)
                .endsWith("امضا شد", "ویدئو ثبت شد", "صدا ثبت شد");
        assertThat(recorded.use().values().get(0).value()).contains("علی رضایی").contains("سارا محمدی");
        assertThat(recorded.use().values().get(1).value()).contains("PMP-" + tag);
        assertThat(recorded.use().photoIds()).as("the tablet counts pictures").containsExactly(signature);
        assertThat(recorded.use().files()).extracting(FormVerificationDtos.UseFile::kind)
                .containsExactlyInAnyOrder("IMAGE", "VIDEO", "AUDIO");
        for (String file : List.of(signature, video, sound)) {
            assertThat(attachmentRepository.findById(file).orElseThrow().getVerificationUseId()).isEqualTo(stored.getId());
        }
    }

    // ------------------------------------------------------------------ V76

    @Test
    @DisplayName("V76: a lookup form is panel-only by default; the tablet's new filing is refused, a held draft still delivers")
    void filingPlaceAndFilerApproval() {
        assertThat(formDefinitionService.require(permit.getId()).isTabletFilingAllowed())
                .as("set up with the lookup on: panel-only by default").isFalse();
        // Lookup off and «تبلت و پنل» chosen.
        formDefinitionService.saveReviewSettings(permit.getId(), "REQUIRED", false, null, null, null, null,
                List.of("TYPED"), List.of(), List.of(), "SHOW", List.of(),
                formFieldService.activeDefinitions(permit.getId()), true, null);
        entityManager.flush();
        assertThat(formDefinitionService.require(permit.getId()).isTabletFilingAllowed()).isTrue();
        // A draft the server holds, started from the tablet while the tablet was allowed.
        FormSubmitResult first = draftFrom(ActionSource.MOBILE, permitAnswers("HW-8001", -HOUR, 6 * HOUR));
        Long held = first.getSubmissionId();
        assertThat(held).as(first.getOutcome() + " " + first.getMessage()).isNotNull();

        // Switching the lookup on makes it panel-only, unless the same save chose the tablet.
        configure("REQUIRED", true, "FIELD", "permit_no", List.of("TYPED"), "SHOW");
        assertThat(formDefinitionService.require(permit.getId()).isTabletFilingAllowed()).isFalse();
        asScoped(filer, FILER);
        var listed = formCatalogService.fillable(filer.getId(), permit.getId());
        assertThat(listed).as("still listed, so a draft on the device opens").hasSize(1);
        assertThat(listed.getFirst().getTabletFiling()).isFalse();
        assertThat(listed.getFirst().getOnlineOnly()).isTrue();

        FormSubmitResult refused = draftFrom(ActionSource.MOBILE, permitAnswers("HW-8002", -HOUR, 6 * HOUR));
        assertThat(refused.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
        assertThat(refused.getMessage()).isEqualTo(FormSubmissionService.PANEL_ONLY_MESSAGE);
        assertThat(com.hnp.backendofflinefirst.ui.ErrorTranslator.toFa(refused.getMessage())).contains("فقط از پنل");
        FormSubmitRequest createOnSubmit = new FormSubmitRequest();
        createOnSubmit.setFormDefinitionId(permit.getId());
        createOnSubmit.setReporterUnitId(unitA.getId());
        createOnSubmit.setLocalId("fv-" + UUID.randomUUID());
        createOnSubmit.setClientActionId("fv-act-" + UUID.randomUUID());
        createOnSubmit.setSchemaVersionId(schemaVersion());
        createOnSubmit.setFormData(permitAnswers("HW-8003", -HOUR, 6 * HOUR));
        assertThat(formSubmissionService.submitFinal(filer.getId(), createOnSubmit, ActionSource.MOBILE).getOutcome())
                .as("a create-on-submit from the tablet too").isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
        assertThat(submissionRepository.findAll()).extracting(FormSubmission::getVerificationNumber)
                .doesNotContain("HW-8002", "HW-8003");

        FormSubmitRequest submitHeld = new FormSubmitRequest();
        submitHeld.setSubmissionId(held);
        submitHeld.setClientActionId("fv-act-" + UUID.randomUUID());
        submitHeld.setSchemaVersionId(schemaVersion());
        submitHeld.setFormData(permitAnswers("HW-8001", -HOUR, 6 * HOUR));
        assertThat(formSubmissionService.submitFinal(filer.getId(), submitHeld, ActionSource.MOBILE).getOutcome())
                .as("work started before the switch is not stranded").isEqualTo(FormSubmissionService.OUTCOME_OK);
        SecurityContextHolder.clearContext();
        assertThat(draftOf(permit, permitAnswers("HW-8004", -HOUR, 6 * HOUR))).as("the panel still files it").isNotNull();

        // The panel's own save keeps an explicit choice: tablet and panel.
        formDefinitionService.saveReviewSettings(permit.getId(), "REQUIRED", true, "FIELD", "permit_no", "starts", "ends",
                List.of("TYPED"), List.of("work"), VerificationStage.fromLines("شروع کار"), "SHOW", List.of(),
                formFieldService.activeDefinitions(permit.getId()), true, false);
        FormDefinition saved = formDefinitionService.require(permit.getId());
        assertThat(saved.isTabletFilingAllowed()).isTrue();
        assertThat(saved.isApprovalByFilerAllowed()).isFalse();

        // A supervisor who filed it approves it when the form allows that.
        formDefinitionService.saveReviewSettings(permit.getId(), "REQUIRED", true, "FIELD", "permit_no", "starts", "ends",
                List.of("TYPED"), List.of("work"), VerificationStage.fromLines("شروع کار"), "SHOW", List.of(),
                formFieldService.activeDefinitions(permit.getId()), null, true);
        UnitSupervisor selfLink = new UnitSupervisor();
        selfLink.setUserId(filer.getId());
        selfLink.setUnitId(unitA.getId());
        unitSupervisorRepository.save(selfLink);
        entityManager.flush();
        asScoped(filer, Set.of());
        formSubmissionService.approve(held, filer.getId(), ActionSource.WEB, null);
        assertThat(filing(held).getStatus()).isEqualTo(FormSubmissionStatus.APPROVED);
        assertThat(filing(held).getApprovedByUserId()).isEqualTo(filer.getId());
    }

    /** The schema version the tablet's catalogue carries, as a tablet would send it. */
    private Long schemaVersion() {
        asScoped(filer, FILER);
        return formCatalogService.fillable(filer.getId(), permit.getId()).getFirst().getSchemaVersionId();
    }

    private FormSubmitResult draftFrom(ActionSource source, Map<String, Object> data) {
        asScoped(filer, FILER);
        FormDraftRequest draft = new FormDraftRequest();
        draft.setFormDefinitionId(permit.getId());
        draft.setReporterUnitId(unitA.getId());
        draft.setLocalId("fv-" + UUID.randomUUID());
        draft.setFormData(data);
        if (source == ActionSource.MOBILE) draft.setSchemaVersionId(schemaVersion());
        FormSubmitResult result = formSubmissionService.upsertDraft(filer.getId(), draft, source);
        SecurityContextHolder.clearContext();
        entityManager.flush();
        return result;
    }

    // ------------------------------------------------------------------ helpers

    private FormVerificationDtos.LookupResult lookupAsAdmin(String number) {
        asAdmin();
        return verificationService.lookup(1L, number, "TYPED", null);
    }

    private void setFilerMayApprove(boolean allowed) {
        FormDefinition form = formDefinitionService.require(permit.getId());
        form.setApprovalByFilerAllowed(allowed);
        entityManager.flush();
    }

    /** Back to the class's plant-wide administrator, which {@code asScoped} never mutates. */
    private void asAdmin() {
        SecurityContextHolder.setContext(TestSecurityContextHolder.getContext());
    }

    private void configure(String policy, boolean enabled, String mode, String numberField, List<String> methods,
                           String afterExpiry) {
        formDefinitionService.saveReviewSettings(permit.getId(), policy, enabled, mode, numberField, "starts", "ends",
                methods, List.of("work", "starts", "ends", "gas_ok"), VerificationStage.fromLines("شروع کار\nپایان کار"), afterExpiry,
                List.of(unitHse.getId()), formFieldService.activeDefinitions(permit.getId()));
        entityManager.flush();
    }

    private FormDefinition secondForm(String mode) {
        FormDefinition other = formDefinitionService.create("FV2-" + UUID.randomUUID().toString().substring(0, 8),
                "پرمیت کار سرد", null, List.of(unitA.getId()), true);
        formFieldService.create(other.getId(), "permit_no", "شماره", "text", null, false, Map.of(), 10);
        formFieldService.create(other.getId(), "work", "شرح کار", "text", null, true, Map.of(), 20);
        formDefinitionService.saveReviewSettings(other.getId(), "REQUIRED", true, mode,
                "FIELD".equals(mode) ? "permit_no" : null, null, null, List.of("TYPED"), List.of("work"), VerificationStage.fromLines("استفاده شد"),
                "SHOW", List.of(), formFieldService.activeDefinitions(other.getId()));
        entityManager.flush();
        return other;
    }

    private Map<String, Object> permitAnswers(String number, long startOffset, long endOffset) {
        long now = System.currentTimeMillis();
        Map<String, Object> data = new HashMap<>();
        if (number != null) data.put("permit_no", number);
        data.put("work", "جوشکاری خط ۲");
        data.put("starts", Map.of("type", "datetime", "epochMs", now + startOffset));
        data.put("ends", Map.of("type", "datetime", "epochMs", now + endOffset));
        data.put("gas_ok", true);
        return data;
    }

    private Long submitPermit(String number, long startOffset, long endOffset) {
        return submit(permitAnswers(number, startOffset, endOffset));
    }

    private Long submit(Map<String, Object> data) {
        return submitTo(permit, data);
    }

    private Long submitTo(FormDefinition form, Map<String, Object> data) {
        Long id = draftOf(form, data);
        FormSubmitResult result = finalSubmit(id, data);
        assertThat(result.getOutcome()).as(result.getMessage()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        SecurityContextHolder.clearContext();
        entityManager.flush();
        return result.getSubmissionId();
    }

    private Long draft(Map<String, Object> data) {
        return draftOf(permit, data);
    }

    private Long draftOf(FormDefinition form, Map<String, Object> data) {
        asScoped(filer, FILER);
        FormDraftRequest draft = new FormDraftRequest();
        draft.setFormDefinitionId(form.getId());
        draft.setReporterUnitId(unitA.getId());
        draft.setLocalId("fv-" + UUID.randomUUID());
        draft.setFormData(data);
        FormSubmitResult drafted = formSubmissionService.upsertDraft(filer.getId(), draft, ActionSource.WEB);
        assertThat(drafted.getOutcome()).as(drafted.getMessage()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        return drafted.getSubmissionId();
    }

    private FormSubmitResult finalSubmit(Long submissionId, Map<String, Object> data) {
        asScoped(filer, FILER);
        FormSubmitRequest submit = new FormSubmitRequest();
        submit.setSubmissionId(submissionId);
        submit.setClientActionId("fv-act-" + UUID.randomUUID());
        submit.setFormData(data);
        return formSubmissionService.submitFinal(filer.getId(), submit, ActionSource.WEB);
    }

    private void approve(Long id) {
        asScoped(supervisorA, Set.of());
        formSubmissionService.approve(id, supervisorA.getId(), ActionSource.WEB, null);
        SecurityContextHolder.clearContext();
        entityManager.flush();
    }

    private FormSubmission filing(Long id) {
        return submissionRepository.findById(id).orElseThrow();
    }

    private void asScoped(User user, Set<String> authorities) {
        Set<String> all = new LinkedHashSet<>(authorities);
        AppUserDetails principal = new AppUserDetails(user, Set.of("OPERATOR"), all);
        List<SimpleGrantedAuthority> granted = new ArrayList<>();
        all.forEach(a -> granted.add(new SimpleGrantedAuthority(a)));
        // A context of its own: setting the authentication on the current one would change the
        // class's @WithAppUser context too, which MockMvc reads.
        SecurityContextHolder.setContext(new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(principal, null, granted)));
    }

    private OperationalUnit unit(String code) {
        OperationalUnit u = new OperationalUnit();
        u.setCode(code);
        u.setName("واحد " + code);
        u.setCreatedAt(System.currentTimeMillis());
        u.setUpdatedAt(System.currentTimeMillis());
        return unitRepository.save(u);
    }

    private User user(String username) {
        User u = new User();
        u.setUsername(username);
        u.setFullName("کاربر " + username);
        u.setPersonnelCode("PC-" + UUID.randomUUID());
        u.setPasswordHash("x");
        u.setActive(true);
        return userRepository.save(u);
    }

    private void operate(User user, OperationalUnit unit) {
        UnitOperator link = new UnitOperator();
        link.setUserId(user.getId());
        link.setUnitId(unit.getId());
        unitOperatorRepository.save(link);
    }
}
