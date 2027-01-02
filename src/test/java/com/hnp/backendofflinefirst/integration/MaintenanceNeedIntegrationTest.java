package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.AssetConditionState;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedMapping;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedEventType;
import com.hnp.backendofflinefirst.domain.AlarmEventType;
import com.hnp.backendofflinefirst.dto.AssetCardDto;
import com.hnp.backendofflinefirst.dto.FormDraftRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitResult;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetCondition;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.UnitSupervisor;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetConditionRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedEventRepository;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UnitSupervisorRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.service.AssetCardService;
import com.hnp.backendofflinefirst.service.AssetConditionService;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.service.MaintenanceNeedService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import org.springframework.web.context.WebApplicationContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Maintenance needs raised by field-form filings, and the asset condition built from live alarms
 * and needs with an engineer's review on top (V58).
 */
@Transactional
@WithAppUser(roles = "ADMIN", authorities = {
        "GET:/forms", "POST:/forms/{id}", "GET:/forms/{id}/fields",
        "GET:/maintenance-needs", "POST:/maintenance-needs/{id}/transition",
        "GET:/asset-conditions", "POST:/asset-conditions/{assetId}/review",
        "GET:/form-submissions/{id}", "GET:/alarms",
        Capabilities.SCOPE_PLANT_WIDE, Capabilities.SUPERVISE_ANY_UNIT
})
class MaintenanceNeedIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long ADMIN_ID = 1L;

    @Autowired FormDefinitionService formDefinitionService;
    @Autowired FormFieldService formFieldService;
    @Autowired FormSubmissionService formSubmissionService;
    @Autowired FormSubmissionRepository submissionRepository;
    @Autowired MaintenanceNeedService needService;
    @Autowired AssetConditionService conditionService;
    @Autowired AssetCardService cardService;
    @Autowired AssetMaintenanceNeedRepository needRepository;
    @Autowired AssetMaintenanceNeedEventRepository needEventRepository;
    @Autowired AssetConditionRepository conditionRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired UserRepository userRepository;
    @Autowired UnitSupervisorRepository unitSupervisorRepository;
    @Autowired EntityManager entityManager;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;

    String stamp;
    OperationalUnit unitA;
    OperationalUnit unitB;
    FormDefinition form;
    AssetEntry pump;
    AssetEntry fan;
    User supervisorB;

    @BeforeEach
    void seed() {
        stamp = Long.toString(System.nanoTime(), 36).toUpperCase();
        unitA = unit("OU-MN-A-" + stamp);
        unitB = unit("OU-MN-B-" + stamp);
        AssetClass pumps = new AssetClass();
        pumps.setName("MN pumps " + stamp);
        pumps.setCreatedAt(1L);
        pumps.setUpdatedAt(1L);
        pumps = assetClassRepository.save(pumps);
        Long locationA = location("LOC-MN-A-" + stamp, List.of(unitA.getId()));
        pump = asset("MNP" + stamp, "پمپ تغذیه", pumps.getId(), locationA);
        fan = asset("MNF" + stamp, "فن خنک‌کن", pumps.getId(), locationA);

        form = formDefinitionService.create("MN-" + UUID.randomUUID().toString().substring(0, 8),
                "گزارش عیب", null, List.of(unitA.getId(), unitB.getId()), true);
        formFieldService.create(form.getId(), "equipment", "تجهیز", "asset", null, true,
                Map.of("capture", "ONLINE", "assetCoverage", "HIERARCHY",
                        "onlineAssetSearchScope", "ALL_ACTIVE"), 10);
        formFieldService.create(form.getId(), "kind", "نوع نیاز", "multiselect", null, true,
                Map.of("options", List.of("روانکاری", "تعویض بیرینگ", "هم‌راستایی")), 20);
        formFieldService.create(form.getId(), "urgency", "اولویت", "select", null, false,
                Map.of("options", List.of("کم", "متوسط", "زیاد")), 30);
        formFieldService.create(form.getId(), "details", "شرح", "textarea", null, false, Map.of(), 40);
        formDefinitionService.saveMaintenanceNeedMapping(form.getId(), "equipment", "kind", "urgency", "details", null, null, null,
                formFieldService.activeDefinitions(form.getId()));

        supervisorB = new User();
        supervisorB.setUsername("mn-sup-b-" + stamp);
        supervisorB.setPersonnelCode("PC-" + UUID.randomUUID());
        supervisorB.setPasswordHash("x");
        supervisorB.setActive(true);
        supervisorB = userRepository.save(supervisorB);
        UnitSupervisor link = new UnitSupervisor();
        link.setUserId(supervisorB.getId());
        link.setUnitId(unitB.getId());
        unitSupervisorRepository.save(link);
        entityManager.flush();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ raised by a filing

    @Test
    @DisplayName("an accepted filing raises one need per chosen type, with its priority, text and unit")
    void aFilingRaisesOneNeedPerType() {
        Long filing = submit(pump, List.of("روانکاری", "تعویض بیرینگ"), "زیاد", "صدای غیرعادی یاتاقان");

        List<AssetMaintenanceNeed> needs = needRepository.findByFormSubmissionId(filing);
        assertThat(needs).extracting(AssetMaintenanceNeed::getNeedTypeLabel)
                .containsExactlyInAnyOrder("روانکاری", "تعویض بیرینگ");
        assertThat(needs).allSatisfy(need -> {
            assertThat(need.getState()).isEqualTo(MaintenanceNeedState.OPEN);
            assertThat(need.getPriority()).isEqualTo(MaintenanceNeedPriority.HIGH);
            assertThat(need.getAssetId()).isEqualTo(pump.getId());
            assertThat(need.getAssetCode()).isEqualTo(pump.getAssetCode());
            assertThat(need.getOperationalUnitId()).isEqualTo(unitA.getId());
            assertThat(need.getDescription()).isEqualTo("صدای غیرعادی یاتاقان");
            assertThat(need.getRaisedByUserId()).isEqualTo(ADMIN_ID);
        });
        assertThat(needEventRepository.findByNeedIdOrderByOccurredAtAscIdAsc(needs.getFirst().getId()))
                .extracting(event -> event.getEventType().name()).containsExactly("RAISED");
    }

    @Test
    @DisplayName("a form that requires approval raises its needs only once approved, and withdraws them on unapprove or revoke")
    void aFormThatRequiresApprovalRaisesNeedsOnlyWhenApproved() {
        formDefinitionService.saveReviewSettings(form.getId(), "REQUIRED", false, null, null, null, null,
                List.of(), List.of(), null, null, List.of(), formFieldService.activeDefinitions(form.getId()));
        Long filing = submit(pump, List.of("روانکاری"), "زیاد", "نشتی روغن");
        assertThat(submissionRepository.findById(filing).orElseThrow().getApprovalPolicy()).isEqualTo("REQUIRED");
        assertThat(needRepository.findByFormSubmissionId(filing)).as("pending approval raises nothing").isEmpty();

        // A second person who may review any unit approves it; the filer (ADMIN_ID) may not.
        var principal = new com.hnp.backendofflinefirst.security.AppUserDetails(supervisorB, Set.of("SUPERVISOR"),
                Set.of(Capabilities.SUPERVISE_ANY_UNIT, Capabilities.SCOPE_PLANT_WIDE));
        var previous = SecurityContextHolder.getContext();
        SecurityContextHolder.setContext(new org.springframework.security.core.context.SecurityContextImpl(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal, null,
                        principal.getAuthorities())));
        try {
            formSubmissionService.approve(filing, supervisorB.getId(), ActionSource.WEB, null);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
        assertThat(needRepository.findByFormSubmissionId(filing)).singleElement()
                .satisfies(need -> assertThat(need.getState()).isEqualTo(MaintenanceNeedState.OPEN));

        formSubmissionService.unapprove(filing, ADMIN_ID, ActionSource.WEB, "بررسی دوباره");
        assertThat(needRepository.findByFormSubmissionId(filing)).singleElement().satisfies(need -> {
            assertThat(need.getState()).isEqualTo(MaintenanceNeedState.CANCELLED);
            assertThat(need.getCloseReason()).isEqualTo(AssetMaintenanceNeed.CLOSE_SOURCE_WITHDRAWN);
        });
    }

    @Test
    void anUnknownPriorityWordIsMediumAndASyncIsIdempotent() {
        Long filing = submit(pump, List.of("روانکاری"), null, null);
        var submission = submissionRepository.findById(filing).orElseThrow();
        needService.syncFromFiling(submission);
        needService.syncFromFiling(submission);
        assertThat(needRepository.findByFormSubmissionId(filing)).singleElement()
                .satisfies(need -> assertThat(need.getPriority()).isEqualTo(MaintenanceNeedPriority.MEDIUM));
        assertThat(MaintenanceNeedPriority.fromAnswer(" HIGH ")).isEqualTo(MaintenanceNeedPriority.HIGH);
        assertThat(MaintenanceNeedPriority.fromAnswer("فوری")).isEqualTo(MaintenanceNeedPriority.HIGH);
        assertThat(MaintenanceNeedPriority.fromAnswer("whatever")).isEqualTo(MaintenanceNeedPriority.MEDIUM);
    }

    @Test
    void aFormWithoutAMappingRaisesNothing() {
        formDefinitionService.saveMaintenanceNeedMapping(form.getId(), "", "", "", "", "", "", "",
                formFieldService.activeDefinitions(form.getId()));
        Long filing = submit(pump, List.of("روانکاری"), "زیاد", null);
        assertThat(needRepository.findByFormSubmissionId(filing)).isEmpty();
    }

    @Test
    void aMappingThatCannotFireIsRefused() {
        var fields = formFieldService.activeDefinitions(form.getId());
        assertThatThrownBy(() -> MaintenanceNeedMapping.build("equipment", null, null, null, null, null, null, fields))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MaintenanceNeedMapping.build("kind", "equipment", null, null, null, null, null, fields))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("تجهیز");
        assertThatThrownBy(() -> MaintenanceNeedMapping.build("equipment", "missing", null, null, null, null, null, fields))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("missing");
        assertThatThrownBy(() -> MaintenanceNeedMapping.build("equipment", "kind", "kind", null, null, null, null, fields))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MaintenanceNeedMapping.build("", "", "urgency", null, null, null, null, fields))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(MaintenanceNeedMapping.build("EQUIPMENT", "Kind", null, null, null, null, null, fields)).isNotNull();
    }

    // ------------------------------------------------------------------ a withdrawn filing

    @Test
    @DisplayName("voiding closes only the needs nobody started; restoring reopens exactly those")
    void voidWithdrawsOnlyUnstartedWork() {
        Long filing = submit(pump, List.of("روانکاری", "تعویض بیرینگ"), "متوسط", null);
        AssetMaintenanceNeed started = need(filing, "تعویض بیرینگ");
        needService.transition(started.getId(), MaintenanceNeedService.Action.START, null, ADMIN_ID);

        formSubmissionService.voidSubmitted(filing, ADMIN_ID, ActionSource.WEB, "اشتباه");
        AssetMaintenanceNeed withdrawn = need(filing, "روانکاری");
        assertThat(withdrawn.getState()).isEqualTo(MaintenanceNeedState.CANCELLED);
        assertThat(withdrawn.getCloseReason()).isEqualTo(AssetMaintenanceNeed.CLOSE_SOURCE_WITHDRAWN);
        assertThat(withdrawn.getClosedByUserId()).isNull();
        assertThat(need(filing, "تعویض بیرینگ").getState()).isEqualTo(MaintenanceNeedState.IN_PROGRESS);

        formSubmissionService.restoreVoided(filing, ADMIN_ID, ActionSource.WEB, null);
        AssetMaintenanceNeed restored = need(filing, "روانکاری");
        assertThat(restored.getState()).isEqualTo(MaintenanceNeedState.OPEN);
        assertThat(restored.getClosedAt()).isNull();
        assertThat(needEventRepository.findByNeedIdOrderByOccurredAtAscIdAsc(restored.getId()))
                .extracting(event -> event.getEventType().name())
                .containsExactly("RAISED", "SOURCE_WITHDRAWN", "SOURCE_RESTORED");
    }

    @Test
    void aPersonsCancelIsNeverUndoneByTheFiling() {
        Long filing = submit(pump, List.of("روانکاری"), null, null);
        AssetMaintenanceNeed need = need(filing, "روانکاری");
        needService.transition(need.getId(), MaintenanceNeedService.Action.CANCEL, "تکراری", ADMIN_ID);
        formSubmissionService.voidSubmitted(filing, ADMIN_ID, ActionSource.WEB, "x");
        formSubmissionService.restoreVoided(filing, ADMIN_ID, ActionSource.WEB, null);
        assertThat(need(filing, "روانکاری").getState()).isEqualTo(MaintenanceNeedState.CANCELLED);
        assertThat(need(filing, "روانکاری").getCloseReason()).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("a reopened filing that changes its asset moves the need still open")
    void anOpenNeedFollowsItsCorrectedFiling() {
        Long filing = submit(pump, List.of("روانکاری", "هم‌راستایی"), null, null);
        formSubmissionService.reopen(filing, ADMIN_ID, ActionSource.WEB, "تجهیز اشتباه");
        assertThat(needRepository.findByFormSubmissionId(filing))
                .allSatisfy(need -> assertThat(need.getState()).isEqualTo(MaintenanceNeedState.CANCELLED));

        resubmit(filing, fan, List.of("روانکاری"), "زیاد");
        AssetMaintenanceNeed moved = need(filing, "روانکاری");
        assertThat(moved.getState()).isEqualTo(MaintenanceNeedState.OPEN);
        assertThat(moved.getAssetId()).isEqualTo(fan.getId());
        assertThat(moved.getPriority()).isEqualTo(MaintenanceNeedPriority.HIGH);
        assertThat(need(filing, "هم‌راستایی").getState()).isEqualTo(MaintenanceNeedState.CANCELLED);
    }

    // ------------------------------------------------------------------ a person's decision

    @Test
    void finishingAndCancellingNeedAWrittenNoteAndClosedIsFinal() {
        Long filing = submit(pump, List.of("روانکاری"), null, null);
        AssetMaintenanceNeed need = need(filing, "روانکاری");
        assertThatThrownBy(() -> needService.transition(need.getId(), MaintenanceNeedService.Action.DONE, "  ", ADMIN_ID))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> needService.transition(need.getId(), null, "x", ADMIN_ID))
                .isInstanceOf(IllegalArgumentException.class);

        AssetMaintenanceNeed done = needService.transition(need.getId(), MaintenanceNeedService.Action.DONE,
                "گریس زده شد", ADMIN_ID);
        assertThat(done.getState()).isEqualTo(MaintenanceNeedState.DONE);
        assertThat(done.getClosedByUserId()).isEqualTo(ADMIN_ID);
        assertThat(done.getCloseNote()).isEqualTo("گریس زده شد");
        assertThatThrownBy(() -> needService.transition(need.getId(), MaintenanceNeedService.Action.START, null, ADMIN_ID))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("another unit's supervisor neither sees nor moves the need, and the card reduces it")
    void scopeFollowsTheFilingUnit() {
        Long filing = submit(pump, List.of("روانکاری"), "زیاد", "شرح داخلی واحد الف");
        AssetMaintenanceNeed need = need(filing, "روانکاری");

        authenticateScoped(supervisorB, Set.of("GET:/maintenance-needs", "POST:/maintenance-needs/{id}/transition"));
        assertThat(needService.findVisible(null, null, PageRequest.of(0, 50)).getContent())
                .extracting(AssetMaintenanceNeed::getId).doesNotContain(need.getId());
        assertThatThrownBy(() -> needService.requireVisible(need.getId())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> needService.transition(need.getId(), MaintenanceNeedService.Action.START, null,
                supervisorB.getId())).isInstanceOf(AccessDeniedException.class);

        AssetCardDto card = cardService.cardsFor(List.of(pump.getId()), null).get(pump.getId());
        assertThat(card.needs()).singleElement().satisfies(reduced -> {
            assertThat(reduced.restricted()).isTrue();
            assertThat(reduced.typeLabel()).isEqualTo("روانکاری");
            assertThat(reduced.priority()).isEqualTo("HIGH");
            assertThat(reduced.needId()).isNull();
            assertThat(reduced.description()).isNull();
            assertThat(reduced.state()).isNull();
        });
    }

    // ------------------------------------------------------------------ condition

    @Test
    @DisplayName("a high-priority need suggests MONITORING; closing it returns the asset to NORMAL")
    void theConditionFollowsLiveNeeds() {
        Long filing = submit(pump, List.of("تعویض بیرینگ"), "زیاد", null);
        runBeforeCommit();
        AssetCondition condition = conditionRepository.findById(pump.getId()).orElseThrow();
        assertThat(condition.getSuggestedState()).isEqualTo(AssetConditionState.MONITORING);
        assertThat(condition.getEffectiveState()).isEqualTo(AssetConditionState.MONITORING);
        assertThat(condition.getSuggestedReason()).contains("تعویض بیرینگ");
        assertThat(cardService.cardsFor(List.of(pump.getId()), null).get(pump.getId()).condition())
                .isEqualTo("MONITORING");

        needService.transition(need(filing, "تعویض بیرینگ").getId(), MaintenanceNeedService.Action.DONE, "تعویض شد", ADMIN_ID);
        runBeforeCommit();
        assertThat(conditionRepository.findById(pump.getId()).orElseThrow().getEffectiveState())
                .isEqualTo(AssetConditionState.NORMAL);
        assertThat(conditionService.history(pump.getId(), 10)).extracting(event -> event.getStateAfter())
                .containsExactly(AssetConditionState.NORMAL, AssetConditionState.MONITORING);
    }

    @Test
    void aMediumNeedDoesNotWriteARow() {
        submit(fan, List.of("روانکاری"), "متوسط", null);
        runBeforeCommit();
        assertThat(conditionRepository.findById(fan.getId())).isEmpty();
        assertThat(cardService.cardsFor(List.of(fan.getId()), null).get(fan.getId()).condition()).isEqualTo("NORMAL");
    }

    @Test
    @DisplayName("an alarm change refreshes the condition through the alarm lifecycle, before commit")
    void anAlarmMovesTheSuggestion() {
        Long ruleId = jdbc.queryForObject("""
                INSERT INTO alarm_rules (scope, name, trigger_severity, consecutive_readings, clear_after_readings,
                    priority, expected_action, active, created_at, updated_at)
                VALUES ('FIELDS', ?, 'WARNING', 1, 1, 'MEDIUM', 'بررسی', true, 1, 1) RETURNING id
                """, Long.class, "mn-rule-" + stamp);
        Long alarmId = jdbc.queryForObject("""
                INSERT INTO alarms(alarm_rule_id, asset_id, field_definition_id, field_key, field_label,
                    asset_name, operational_unit_id, state, severity, priority, trigger_severity,
                    consecutive_readings, clear_after_readings, expected_action, occurrence_count,
                    condition_met_at, first_reading_at, last_reading_at, last_value, created_at, updated_at)
                VALUES (?, ?, 77, 'vib', 'ارتعاش', 'x', ?, 'OPEN', 'DANGER', 'MEDIUM', 'DANGER', 1, 1, 'x', 1,
                        5000, 5000, 5000, '9', 5000, 5000) RETURNING id
                """, Long.class, ruleId, pump.getId(), unitA.getId());
        conditionService.refresh(List.of(pump.getId()));
        assertThat(conditionRepository.findById(pump.getId()).orElseThrow().getEffectiveState())
                .isEqualTo(AssetConditionState.DANGER);

        alarmService.close(alarmId, ADMIN_ID, "تعمیر شد");
        runBeforeCommit();
        entityManager.clear();
        assertThat(conditionRepository.findById(pump.getId()).orElseThrow().getEffectiveState())
                .isEqualTo(AssetConditionState.NORMAL);
    }

    @Autowired com.hnp.backendofflinefirst.service.alarm.AlarmService alarmService;

    @Test
    @DisplayName("a review stands over a moving suggestion, is flagged stale, and can be cleared")
    void anEngineersReviewStandsUntilReviewedAgain() {
        assertThatThrownBy(() -> conditionService.review(pump.getId(), AssetConditionState.CRITICAL, " ", ADMIN_ID))
                .isInstanceOf(IllegalArgumentException.class);
        AssetCondition reviewed = conditionService.review(pump.getId(), AssetConditionState.CRITICAL,
                "ترک روی پوسته", ADMIN_ID);
        assertThat(reviewed.getEffectiveState()).isEqualTo(AssetConditionState.CRITICAL);
        assertThat(reviewed.getReviewBasis()).isEqualTo(AssetConditionState.NORMAL);
        assertThat(reviewed.isReviewStale()).isFalse();

        submit(pump, List.of("تعویض بیرینگ"), "زیاد", null);
        runBeforeCommit();
        AssetCondition moved = conditionRepository.findById(pump.getId()).orElseThrow();
        assertThat(moved.getSuggestedState()).isEqualTo(AssetConditionState.MONITORING);
        assertThat(moved.getEffectiveState()).isEqualTo(AssetConditionState.CRITICAL);
        assertThat(moved.isReviewStale()).isTrue();

        AssetCondition cleared = conditionService.review(pump.getId(), null, "تعمیر اساسی انجام شد", ADMIN_ID);
        assertThat(cleared.getEffectiveState()).isEqualTo(AssetConditionState.MONITORING);
        assertThat(cleared.getReviewedState()).isNull();
        assertThatThrownBy(() -> conditionService.review(fan.getId(), null, "x", ADMIN_ID))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aReviewerOutsideTheAssetsUnitsIsRefused() {
        authenticateScoped(supervisorB, Set.of("POST:/asset-conditions/{assetId}/review"));
        assertThatThrownBy(() -> conditionService.review(pump.getId(), AssetConditionState.WARNING, "x", supervisorB.getId()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void theDashboardCountsEveryVisibleAssetAndListsTheOthers() {
        conditionService.review(pump.getId(), AssetConditionState.DANGER, "نشتی", ADMIN_ID);
        var dashboard = conditionService.dashboard(null, 0, 20);
        long total = dashboard.counts().values().stream().mapToLong(Long::longValue).sum();
        assertThat(total).isEqualTo(dashboard.totalAssets());
        assertThat(dashboard.counts().get(AssetConditionState.DANGER)).isGreaterThanOrEqualTo(1);
        assertThat(conditionService.dashboard(AssetConditionState.DANGER, 0, 20).rows())
                .extracting(AssetCondition::getAssetId).contains(pump.getId());

        authenticateScoped(supervisorB, Set.of("GET:/asset-conditions"));
        assertThat(conditionService.dashboard(null, 0, 20).rows())
                .extracting(AssetCondition::getAssetId).doesNotContain(pump.getId());
    }

    @Test
    @DisplayName("a search finds a sound asset as NORMAL, narrows by state, and never widens the scope")
    void aSearchFindsHealthyAssetsTooAndKeepsTheScope() throws Exception {
        conditionService.review(pump.getId(), AssetConditionState.DANGER, "نشتی", ADMIN_ID);
        entityManager.flush();

        var byCode = conditionService.dashboard(null, fan.getAssetCode(), 0, 20);
        assertThat(byCode.rows()).extracting(AssetCondition::getAssetId).containsExactly(fan.getId());
        assertThat(byCode.rows().get(0).getEffectiveState())
                .as("a fan with no condition row is listed as NORMAL, not left out")
                .isEqualTo(AssetConditionState.NORMAL);
        assertThat(byCode.rowCount()).isEqualTo(1);
        assertThat(conditionRepository.findById(fan.getId()))
                .as("the placeholder is never saved")
                .isEmpty();

        // The Persian name, case- and LIKE-safe: «%» is a character, not a wildcard.
        assertThat(conditionService.dashboard(null, "پمپ تغذیه", 0, 20).rows())
                .extracting(AssetCondition::getAssetId).contains(pump.getId()).doesNotContain(fan.getId());
        assertThat(conditionService.dashboard(null, "%", 0, 20).rows()).isEmpty();
        // Worst first: the reviewed pump leads a search that finds both.
        String shared = pump.getAssetCode().substring(0, 2);
        assertThat(conditionService.dashboard(AssetConditionState.DANGER, shared, 0, 20).rows())
                .extracting(AssetCondition::getAssetId).contains(pump.getId()).doesNotContain(fan.getId());

        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/asset-conditions").param("q", fan.getAssetCode()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-condition-asset=\"" + fan.getId() + "\"")))
                .andExpect(content().string(containsString("name=\"q\"")));

        authenticateScoped(supervisorB, Set.of("GET:/asset-conditions"));
        assertThat(conditionService.dashboard(null, pump.getAssetCode(), 0, 20).rows())
                .as("a search reaches only the assets the viewer may see")
                .isEmpty();
    }

    // ------------------------------------------------------------------ the panel

    @Test
    void theNeedsAndConditionsFilesHoldWhatTheirPagesShow() throws Exception {
        Long filing = submit(pump, List.of("روانکاری"), "زیاد", "صدای یاتاقان");
        submit(fan, List.of("تعویض بیرینگ"), "کم", "لرزش");
        AssetMaintenanceNeed lubrication = need(filing, "روانکاری");
        conditionService.review(fan.getId(), AssetConditionState.CRITICAL, "ترک بدنه", ADMIN_ID);
        entityManager.flush();
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        mvc.perform(get("/maintenance-needs"))
                .andExpect(content().string(containsString("/maintenance-needs/export")));
        List<List<String>> needs = xlsx(mvc.perform(get("/maintenance-needs/export")
                        .param("assetId", String.valueOf(pump.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(needs.getFirst()).startsWith("شناسه", "اولویت", "کد تجهیز");
        assertThat(needs).hasSize(2);
        assertThat(needs.get(1)).startsWith(String.valueOf(lubrication.getId()), "زیاد", pump.getAssetCode());
        assertThat(needs.get(1)).contains("روانکاری", "صدای یاتاقان", "باز");
        // Closed needs are not in the default (live) list, so not in its file either.
        assertThat(xlsx(mvc.perform(get("/maintenance-needs/export").param("state", "DONE"))
                .andReturn().getResponse().getContentAsByteArray())).hasSize(1);

        mvc.perform(get("/asset-conditions"))
                .andExpect(content().string(containsString("/asset-conditions/export")))
                // Each tile says what its state means; CRITICAL is an engineer's decision.
                .andExpect(content().string(containsString("تصمیم مهندسی: نیاز به توقف یا اقدام فوری")))
                .andExpect(content().string(containsString("نیاز نگهداری با اولویت زیاد ثبت شده، آلارم باز ندارد")));
        List<List<String>> critical = xlsx(mvc.perform(get("/asset-conditions/export").param("state", "CRITICAL"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(critical).hasSize(2);
        assertThat(critical.get(1)).startsWith(fan.getAssetCode(), "فن خنک‌کن");
        assertThat(critical.get(1)).contains("بحرانی", "ترک بدنه");
        // NORMAL is the remainder, never listed: the file is the not-normal list, as on the page.
        List<List<String>> normal = xlsx(mvc.perform(get("/asset-conditions/export").param("state", "NORMAL"))
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(normal.stream().skip(1).map(row -> row.get(3))).doesNotContain("عادی", "نرمال");
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/form-submissions", "GET:/form-submissions/all",
            Capabilities.SCOPE_PLANT_WIDE, Capabilities.SUPERVISE_ANY_UNIT})
    void oneFormsFileCarriesItsAnswersInTheFormsOrder() throws Exception {
        Long filing = submit(pump, List.of("روانکاری", "تعویض بیرینگ"), "زیاد", "صدای یاتاقان");
        entityManager.flush();
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        mvc.perform(get("/form-submissions").param("formId", String.valueOf(form.getId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/form-submissions/export?formId=" + form.getId())));
        List<List<String>> rows = xlsx(mvc.perform(get("/form-submissions/export")
                        .param("formId", String.valueOf(form.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(rows.getFirst()).containsSubsequence("شناسه", "فرم", "وضعیت", "تجهیز", "نوع نیاز", "اولویت", "شرح");
        List<String> row = rows.stream().filter(r -> r.getFirst().equals(String.valueOf(filing))).findFirst().orElseThrow();
        int asset = rows.getFirst().indexOf("تجهیز");
        assertThat(row.get(2)).isEqualTo("ثبت نهایی");
        assertThat(row.get(asset)).contains(pump.getAssetCode()).doesNotContain("{");
        assertThat(row.get(asset + 1)).isEqualTo("روانکاری، تعویض بیرینگ");
        assertThat(row.get(asset + 2)).isEqualTo("زیاد");
        assertThat(row.get(asset + 3)).isEqualTo("صدای یاتاقان");

        // Every form at once: the list's own columns, no answers (there are no common questions).
        List<List<String>> all = xlsx(mvc.perform(get("/form-submissions/export"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(all.getFirst()).hasSize(9).doesNotContain("تجهیز");
    }

    private static List<List<String>> xlsx(byte[] bytes) throws Exception {
        List<List<String>> rows = new java.util.ArrayList<>();
        var formatter = new org.apache.poi.ss.usermodel.DataFormatter();
        try (var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(bytes))) {
            for (var row : workbook.getSheetAt(0)) {
                List<String> cells = new java.util.ArrayList<>();
                for (int i = 0; i < row.getLastCellNum(); i++) {
                    cells.add(row.getCell(i) == null ? "" : formatter.formatCellValue(row.getCell(i)));
                }
                rows.add(cells);
            }
        }
        return rows;
    }

    @Test
    void thePanelPagesRenderAndTheTransitionPostsThroughTheForm() throws Exception {
        Long filing = submit(pump, List.of("روانکاری"), "زیاد", "شرح");
        AssetMaintenanceNeed need = need(filing, "روانکاری");
        conditionService.review(pump.getId(), AssetConditionState.WARNING, "بررسی میدانی", ADMIN_ID);
        entityManager.flush();
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        mvc.perform(get("/maintenance-needs"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-need-state=\"OPEN\"")))
                // The source filing, by its form's title, and a link to it (2026-12-12).
                .andExpect(content().string(containsString(form.getTitle() + " #" + filing)))
                .andExpect(content().string(containsString("/form-submissions/" + filing)));
        // The filing's own page lists the need it raised, linked to the need.
        mvc.perform(get("/form-submissions/" + filing))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-form-related-needs")))
                .andExpect(content().string(containsString("/maintenance-needs/" + need.getId())));
        mvc.perform(get("/maintenance-needs").param("assetId", String.valueOf(pump.getId())).param("state", "bogus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-asset-filter")));
        mvc.perform(get("/maintenance-needs/" + need.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-need-timeline")))
                .andExpect(content().string(containsString("از فرم «" + form.getTitle() + "» #" + filing)));
        mvc.perform(post("/maintenance-needs/" + need.getId() + "/transition").with(csrf())
                        .param("action", "START"))
                .andExpect(redirectedUrl("/maintenance-needs/" + need.getId()));
        assertThat(needRepository.findById(need.getId()).orElseThrow().getState())
                .isEqualTo(MaintenanceNeedState.IN_PROGRESS);

        mvc.perform(get("/asset-conditions").param("state", "WARNING"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-condition-asset=\"" + pump.getId() + "\"")));
        mvc.perform(get("/asset-conditions/" + pump.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("بررسی میدانی")));
        mvc.perform(post("/asset-conditions/" + pump.getId() + "/review").with(csrf())
                        .param("state", "UNKNOWN").param("note", "دسترسی نبود"))
                .andExpect(redirectedUrl("/asset-conditions/" + pump.getId()));
        assertThat(conditionRepository.findById(pump.getId()).orElseThrow().getEffectiveState())
                .isEqualTo(AssetConditionState.UNKNOWN);

        mvc.perform(get("/forms/" + form.getId() + "/fields"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-need-mapping-on")));
        mvc.perform(post("/forms/" + form.getId() + "/maintenance-need-mapping").with(csrf())
                        .param("assetField", "equipment").param("typeField", ""))
                .andExpect(redirectedUrl("/forms/" + form.getId() + "/fields"));
        entityManager.clear();
        assertThat(MaintenanceNeedMapping.parse(formDefinitionService.require(form.getId()).getMaintenanceNeedMapping()))
                .as("a refused mapping leaves the saved one in place").isNotNull();
    }

    // ------------------------------------------------------------------ from an alarm (V67)

    @Autowired com.hnp.backendofflinefirst.repository.AlarmEventRepository alarmEventRepository;
    @Autowired com.hnp.backendofflinefirst.service.AppSettingsService appSettingsService;

    @Test
    @DisplayName("a need raised from an alarm takes the alarm's unit, priority and text, once per type, and neither closes the other")
    void anAlarmRaisesANeedThatLivesOnItsOwn() {
        Long alarmId = alarm(unitA, "HIGH");

        AssetMaintenanceNeed need = needService.raiseFromAlarm(alarmId, null, "تعویض بیرینگ", null, null, ADMIN_ID);

        assertThat(need.getAlarmId()).isEqualTo(alarmId);
        assertThat(need.getFormSubmissionId()).isNull();
        assertThat(need.getFormDefinitionId()).isNull();
        assertThat(need.getAssetId()).isEqualTo(pump.getId());
        assertThat(need.getOperationalUnitId()).isEqualTo(unitA.getId());
        assertThat(need.getPriority()).isEqualTo(MaintenanceNeedPriority.HIGH);
        assertThat(need.getNeedTypeCode()).isEqualTo("تعویض بیرینگ");
        assertThat(need.getDescription()).contains("آلارم #" + alarmId).contains("ارتعاش").contains("9").contains("خطر");
        assertThat(need.getRaisedByUserId()).isEqualTo(ADMIN_ID);
        assertThat(needEventRepository.findByNeedIdOrderByOccurredAtAscIdAsc(need.getId()))
                .extracting(e -> e.getEventType()).containsExactly(MaintenanceNeedEventType.RAISED);
        assertThat(alarmEventRepository.findByAlarmIdOrderByOccurredAtAscIdAsc(alarmId))
                .anySatisfy(event -> {
                    assertThat(event.getEventType()).isEqualTo(AlarmEventType.NEED_RAISED);
                    assertThat(event.getComment()).contains("#" + need.getId());
                    assertThat(event.getActorUserId()).isEqualTo(ADMIN_ID);
                });

        assertThatThrownBy(() -> needService.raiseFromAlarm(alarmId, null, "تعویض بیرینگ", "LOW", "x", ADMIN_ID))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("#" + need.getId());
        AssetMaintenanceNeed second = needService.raiseFromAlarm(alarmId, null, "روانکاری", "LOW", "شرح خودم", ADMIN_ID);
        assertThat(second.getPriority()).isEqualTo(MaintenanceNeedPriority.LOW);
        assertThat(second.getDescription()).isEqualTo("شرح خودم");
        assertThat(needService.forAlarm(alarmId)).extracting(AssetMaintenanceNeed::getId)
                .containsExactly(second.getId(), need.getId());
        assertThatThrownBy(() -> needService.raiseFromAlarm(alarmId, null, "  ", null, null, ADMIN_ID))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> needService.raiseFromAlarm(alarmId, null, "x", "URGENT", null, ADMIN_ID))
                .isInstanceOf(IllegalArgumentException.class);

        alarmService.close(alarmId, ADMIN_ID, "تعمیر شد");
        assertThat(needRepository.findById(need.getId()).orElseThrow().getState()).isEqualTo(MaintenanceNeedState.OPEN);
        // A closed alarm may still raise work.
        assertThat(needService.raiseFromAlarm(alarmId, null, "هم‌راستایی", null, null, ADMIN_ID).getId()).isNotNull();
        needService.transition(need.getId(), MaintenanceNeedService.Action.DONE, "انجام شد", ADMIN_ID);
        assertThat(needRepository.findById(need.getId()).orElseThrow().getState()).isEqualTo(MaintenanceNeedState.DONE);

        // A need from an alarm has no filing; the database refuses one with two sources or none.
        assertThatThrownBy(() -> jdbc.update("UPDATE asset_maintenance_needs SET alarm_id = NULL WHERE id = ?", need.getId()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("with a reference list chosen, the type is an active item of it and its label is stamped")
    void theTypeComesFromTheChosenList() {
        String code = "NT" + stamp.substring(0, Math.min(stamp.length(), 10));
        Long listId = jdbc.queryForObject("INSERT INTO lookup_lists(code, name, created_at, updated_at) VALUES (?, 'نوع نیاز', 1, 1) RETURNING id",
                Long.class, code);
        jdbc.update("INSERT INTO lookup_items(list_id, code, label, sort_order, created_at, updated_at) VALUES (?, 'BRG', 'تعویض بیرینگ', 2, 1, 1)", listId);
        jdbc.update("INSERT INTO lookup_items(list_id, code, label, sort_order, created_at, updated_at) VALUES (?, 'LUB', 'روانکاری', 1, 1, 1)", listId);
        jdbc.update("INSERT INTO lookup_items(list_id, code, label, active, deactivated_at, created_at, updated_at) VALUES (?, 'OLD', 'قدیمی', false, 5, 1, 1)", listId);
        assertThatThrownBy(() -> needService.validateNeedTypeList("NO-SUCH-LIST")).isInstanceOf(IllegalArgumentException.class);
        needService.validateNeedTypeList(code);
        appSettingsService.saveMaintenanceNeedTypeList(code);
        Long alarmId = alarm(unitA, "MEDIUM");

        assertThat(needService.typesFromList()).isTrue();
        assertThat(needService.needTypeOptions()).extracting(MaintenanceNeedService.NeedTypeOption::code)
                .containsExactly("LUB", "BRG");
        AssetMaintenanceNeed need = needService.raiseFromAlarm(alarmId, "brg", "ignored", null, null, ADMIN_ID);
        assertThat(need.getNeedTypeCode()).isEqualTo("BRG");
        assertThat(need.getNeedTypeLabel()).isEqualTo("تعویض بیرینگ");
        assertThat(need.getPriority()).isEqualTo(MaintenanceNeedPriority.MEDIUM);
        assertThatThrownBy(() -> needService.raiseFromAlarm(alarmId, "OLD", null, null, null, ADMIN_ID))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> needService.raiseFromAlarm(alarmId, null, "متن آزاد", null, null, ADMIN_ID))
                .isInstanceOf(IllegalArgumentException.class);

        appSettingsService.saveMaintenanceNeedTypeList("");
        assertThat(needService.typesFromList()).isFalse();
    }

    @Test
    @DisplayName("only someone who sees the alarm may raise from it; a filing never touches an alarm's need")
    void scopeAndTheFilingSyncLeaveAnAlarmsNeedAlone() {
        Long alarmId = alarm(unitA, "LOW");
        AssetMaintenanceNeed need = needService.raiseFromAlarm(alarmId, null, "روانکاری", null, null, ADMIN_ID);
        Long filing = submit(pump, List.of("روانکاری"), "کم", "شرح");
        formSubmissionService.voidSubmitted(filing, ADMIN_ID, ActionSource.WEB, "خطا");
        assertThat(needRepository.findById(need.getId()).orElseThrow().getState()).isEqualTo(MaintenanceNeedState.OPEN);

        authenticateScoped(supervisorB, Set.of("GET:/alarms", "POST:/alarms/{id}/maintenance-need"));
        assertThatThrownBy(() -> needService.raiseFromAlarm(alarmId, null, "هم‌راستایی", null, null, supervisorB.getId()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void theRaisePermissionIsDerivedFromClosingAnAlarm() {
        Integer missing = jdbc.queryForObject("""
                SELECT count(*) FROM role_permissions rp
                  JOIN permissions src ON src.id = rp.permission_id AND src.code = 'POST:/alarms/{id}/close'
                 WHERE NOT EXISTS (SELECT 1 FROM role_permissions o JOIN permissions p ON p.id = o.permission_id
                                    WHERE o.role_id = rp.role_id AND p.code = 'POST:/alarms/{id}/maintenance-need')
                """, Integer.class);
        assertThat(missing).isZero();
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/alarms", "POST:/alarms/{id}/maintenance-need",
            "GET:/maintenance-needs", Capabilities.SCOPE_PLANT_WIDE, Capabilities.SUPERVISE_ANY_UNIT})
    void theAlarmPageRaisesANeedAndTheListFiltersBySource() throws Exception {
        Long alarmId = alarm(unitA, "HIGH");
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/alarms/" + alarmId))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/alarms/" + alarmId + "/maintenance-need")))
                .andExpect(content().string(containsString("از این آلارم هنوز نیاز نگهداری ثبت نشده است.")));
        mvc.perform(post("/alarms/" + alarmId + "/maintenance-need").with(csrf())
                        .param("typeText", "تعویض بیرینگ").param("priority", "HIGH"))
                .andExpect(redirectedUrl("/alarms/" + alarmId));
        AssetMaintenanceNeed need = needService.forAlarm(alarmId).getFirst();
        mvc.perform(get("/alarms/" + alarmId))
                .andExpect(content().string(containsString("/maintenance-needs/" + need.getId())))
                .andExpect(content().string(containsString("ثبت نیاز نگهداری")));
        mvc.perform(get("/maintenance-needs").param("source", "ALARM"))
                .andExpect(content().string(containsString("data-source-alarm")))
                .andExpect(content().string(containsString("آلارم #" + alarmId)));
        mvc.perform(get("/maintenance-needs").param("source", "FORM"))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("آلارم #" + alarmId))));
        mvc.perform(get("/maintenance-needs/" + need.getId()))
                .andExpect(content().string(containsString("آلارم مبدأ")))
                .andExpect(content().string(containsString("/alarms/" + alarmId)));
    }

    private Long alarm(OperationalUnit unit, String priority) {
        Long ruleId = jdbc.queryForObject("""
                INSERT INTO alarm_rules (scope, name, trigger_severity, consecutive_readings, clear_after_readings,
                    priority, expected_action, active, created_at, updated_at)
                VALUES ('FIELDS', ?, 'WARNING', 1, 1, ?, 'بررسی', true, 1, 1) RETURNING id
                """, Long.class, "mn-need-rule-" + UUID.randomUUID(), priority);
        return jdbc.queryForObject("""
                INSERT INTO alarms(alarm_rule_id, asset_id, field_definition_id, field_key, field_label,
                    asset_name, operational_unit_id, state, severity, priority, trigger_severity,
                    consecutive_readings, clear_after_readings, expected_action, occurrence_count,
                    condition_met_at, first_reading_at, last_reading_at, last_value, created_at, updated_at)
                VALUES (?, ?, 77, 'vib', 'ارتعاش', 'x', ?, 'OPEN', 'DANGER', ?, 'DANGER', 1, 1, 'بازدید فوری', 1,
                        5000, 5000, 5000, '9', 5000, 5000) RETURNING id
                """, Long.class, ruleId, pump.getId(), unit.getId(), priority);
    }

    // ------------------------------------------------------------------ fixture

    /** Fire the before-commit callbacks the test transaction would run, without committing it. */
    private void runBeforeCommit() {
        TransactionSynchronizationUtils.triggerBeforeCommit(false);
    }

    private AssetMaintenanceNeed need(Long filing, String label) {
        entityManager.flush();
        entityManager.clear();
        return needRepository.findByFormSubmissionId(filing).stream()
                .filter(need -> label.equals(need.getNeedTypeLabel())).findFirst().orElseThrow();
    }

    private Long submit(AssetEntry asset, List<String> kinds, String urgency, String details) {
        Map<String, Object> data = answers(asset, kinds, urgency, details);
        FormDraftRequest draft = new FormDraftRequest();
        draft.setFormDefinitionId(form.getId());
        draft.setReporterUnitId(unitA.getId());
        draft.setLocalId("mn-" + UUID.randomUUID());
        draft.setFormData(data);
        FormSubmitResult drafted = formSubmissionService.upsertDraft(ADMIN_ID, draft, ActionSource.WEB);
        assertThat(drafted.getOutcome()).as(drafted.getMessage()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        FormSubmitRequest submit = new FormSubmitRequest();
        submit.setSubmissionId(drafted.getSubmissionId());
        submit.setClientActionId("mn-act-" + UUID.randomUUID());
        submit.setFormData(data);
        FormSubmitResult result = formSubmissionService.submitFinal(ADMIN_ID, submit, ActionSource.WEB);
        assertThat(result.getOutcome()).as(result.getMessage()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        return result.getSubmissionId();
    }

    private void resubmit(Long filing, AssetEntry asset, List<String> kinds, String urgency) {
        Map<String, Object> data = answers(asset, kinds, urgency, null);
        FormDraftRequest edit = new FormDraftRequest();
        edit.setSubmissionId(filing);
        edit.setFormDefinitionId(form.getId());
        edit.setReporterUnitId(unitA.getId());
        edit.setFormData(data);
        assertThat(formSubmissionService.upsertDraft(ADMIN_ID, edit, ActionSource.WEB).getOutcome())
                .isEqualTo(FormSubmissionService.OUTCOME_OK);
        FormSubmitRequest submit = new FormSubmitRequest();
        submit.setSubmissionId(filing);
        submit.setClientActionId("mn-re-" + UUID.randomUUID());
        submit.setFormData(data);
        assertThat(formSubmissionService.submitFinal(ADMIN_ID, submit, ActionSource.WEB).getOutcome())
                .isEqualTo(FormSubmissionService.OUTCOME_OK);
    }

    private static Map<String, Object> answers(AssetEntry asset, List<String> kinds, String urgency, String details) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("equipment", "id:" + asset.getId());
        data.put("kind", kinds);
        if (urgency != null) {
            data.put("urgency", urgency);
        }
        if (details != null) {
            data.put("details", details);
        }
        return data;
    }

    private void authenticateScoped(User user, Set<String> authorities) {
        AppUserDetails principal = new AppUserDetails(user, Set.of("SUPERVISOR"), authorities);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null,
                authorities.stream().map(SimpleGrantedAuthority::new).collect(Collectors.toList())));
    }

    private OperationalUnit unit(String code) {
        OperationalUnit unit = new OperationalUnit();
        unit.setCode(code);
        unit.setName(code);
        unit.setCreatedAt(1L);
        unit.setUpdatedAt(1L);
        return unitRepository.save(unit);
    }

    private Long location(String code, List<Long> unitIds) {
        Location location = new Location();
        location.setCode(code);
        location.setName(code);
        location.setCreatedAt(1L);
        location.setUpdatedAt(1L);
        return hierarchyService.saveLocation(location, unitIds).getId();
    }

    private AssetEntry asset(String code, String name, Long classId, Long locationId) {
        SubFunction sf = new SubFunction();
        sf.setCode("SF-" + code);
        sf.setName(code);
        sf.setTag("TAG-" + code);
        sf.setCreatedAt(1L);
        sf.setUpdatedAt(1L);
        hierarchyService.applySubFunctionParent(sf, AssetHierarchyService.SCOPE_LOCATION, locationId);
        AssetEntry asset = new AssetEntry();
        asset.setAssetCode(code);
        asset.setAssetName(name);
        asset.setClassId(classId);
        asset.setSubFunctionId(hierarchyService.saveSubFunction(sf).getId());
        asset.setActive(true);
        asset.setCreatedAt(1L);
        asset.setUpdatedAt(1L);
        return assetEntryRepository.saveAndFlush(asset);
    }
}
