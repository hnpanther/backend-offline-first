package com.hnp.backendofflinefirst.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.controller.FormApiController;
import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.FieldCaptureSupport;
import com.hnp.backendofflinefirst.domain.PersianSearchNormalizer;
import com.hnp.backendofflinefirst.dto.FormDraftRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitResult;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.UnitOperator;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UnitOperatorRepository;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * An asset field marked «search every active asset while online» (roadmap §58 A, V56).
 *
 * <p>The principal is unit-scoped: a filer of unit A with no plant-wide capability, which is the
 * operator the checkbox exists for. «theirs» sits under a location no unit of theirs owns.
 */
@Transactional
@WithAppUser(authorities = {"GET:/api/forms", "GET:/api/forms/{id}", "POST:/api/forms/drafts"})
class PlantWideAssetSearchIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long SCOPED_USER_ID = 1L;

    @Autowired FormApiController mobileForms;
    @Autowired com.hnp.backendofflinefirst.web.FormWebController webForms;
    @Autowired AssetFieldQueryService queryService;
    @Autowired FormDefinitionService formDefinitionService;
    @Autowired FormFieldService formFieldService;
    @Autowired FormSubmissionService formSubmissionService;
    @Autowired FormSubmissionRepository submissionRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired UnitOperatorRepository unitOperatorRepository;
    @Autowired EntityManager entityManager;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;

    String stamp;
    OperationalUnit unit;
    FormDefinition form;
    AssetEntry mine;
    AssetEntry theirs;
    AssetEntry retired;

    @BeforeEach
    void seed() {
        stamp = Long.toString(System.nanoTime(), 36).toUpperCase();
        unit = new OperationalUnit();
        unit.setCode("OU-PW-" + stamp);
        unit.setName("واحد الف");
        unit.setCreatedAt(1L);
        unit.setUpdatedAt(1L);
        unit = unitRepository.save(unit);
        UnitOperator link = new UnitOperator();
        link.setUnitId(unit.getId());
        link.setUserId(SCOPED_USER_ID);
        unitOperatorRepository.saveAndFlush(link);

        AssetClass pumps = new AssetClass();
        pumps.setName("Pumps " + stamp);
        pumps.setCreatedAt(1L);
        pumps.setUpdatedAt(1L);
        pumps = assetClassRepository.save(pumps);

        Long myLocation = location("LOC-PW-MINE-" + stamp, List.of(unit.getId()));
        Long theirLocation = location("LOC-PW-THEIRS-" + stamp, List.of());
        mine = asset("PWM" + stamp + "-1", "پمپ خودی", pumps.getId(), myLocation, true);
        theirs = asset("PWT" + stamp + "-1", "کمپرسور واحد ب", pumps.getId(), theirLocation, true);
        retired = asset("PWR" + stamp + "-1", "retired compressor", pumps.getId(), theirLocation, false);

        form = formDefinitionService.create("PW-" + UUID.randomUUID().toString().substring(0, 8),
                "گزارش تجهیز", null, List.of(unit.getId()), true);
        formFieldService.create(form.getId(), "scoped", "تجهیز واحد", "asset", null, false,
                Map.of("capture", "ONLINE", "assetCoverage", "HIERARCHY"), 10);
        formFieldService.create(form.getId(), "anywhere", "هر تجهیز", "asset", null, false,
                Map.of("capture", "ONLINE", "assetCoverage", "HIERARCHY",
                        FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE, FieldCaptureSupport.ALL_ACTIVE), 20);
        formFieldService.create(form.getId(), "anywhereOffline", "هر تجهیز، آفلاین", "asset", null, false,
                Map.of("capture", "OFFLINE", "assetCoverage", "HIERARCHY",
                        FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE, FieldCaptureSupport.ALL_ACTIVE), 30);
        entityManager.flush();
        entityManager.clear();
    }

    // ------------------------------------------------------------------ search

    @Test
    @DisplayName("without the tick a scoped filer cannot find another unit's asset; with it they can")
    void theTickIsWhatWidensTheSearch() {
        assertThat(codes(search("scoped", theirs.getAssetCode()))).isEmpty();
        assertThat(codes(search("anywhere", theirs.getAssetCode()))).containsExactly(theirs.getAssetCode());
        assertThat(codes(search("anywhere", mine.getAssetCode()))).containsExactly(mine.getAssetCode());
    }

    @Test
    @WithAppUser(authorities = {"POST:/form-submissions/draft"})
    @DisplayName("a line's parameters are answered only for a form this person may fill")
    void lineParametersNeedAFillableForm() {
        OperationalUnit other = new OperationalUnit();
        other.setCode("OU-PW2-" + stamp);
        other.setName("واحد ب");
        other.setCreatedAt(1L);
        other.setUpdatedAt(1L);
        other = unitRepository.saveAndFlush(other);
        FormDefinition foreign = formDefinitionService.create("PWF-" + UUID.randomUUID().toString().substring(0, 8),
                "فرم واحد دیگر", null, List.of(other.getId()), true);
        entityManager.flush();

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> webForms.lineParametersForNewFill(foreign.getId(), "group", mine.getId()))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        // Their own form passes the gate, and only then is told the group does not exist.
        assertThat(webForms.lineParametersForNewFill(form.getId(), "group", mine.getId()).getStatusCode().value())
                .isEqualTo(404);
    }

    @Test
    void aRetiredAssetIsNeverOffered() {
        assertThat(codes(search("anywhere", retired.getAssetCode()))).isEmpty();
        assertThat(codes(search("anywhere", "retired compressor"))).isEmpty();
    }

    @Test
    @DisplayName("one character keeps the field's own coverage")
    void aOneCharacterTermStaysInsideTheCoverage() {
        List<String> found = codes(search("anywhere", "P"));
        assertThat(found).doesNotContain(theirs.getAssetCode());
    }

    @Test
    @DisplayName("the offline directory of a ticked field still holds only the field's coverage")
    void theDirectoryIsNeverPlantWide() {
        Map<?, ?> page = (Map<?, ?>) mobileForms.assetField(form.getId(), "anywhereOffline", null, null,
                0, null, 100);
        List<?> assets = (List<?>) page.get("assets");
        List<String> listed = assets.stream()
                .map(hit -> ((AssetFieldQueryService.AssetHit) hit).code()).toList();
        assertThat(listed).contains(mine.getAssetCode()).doesNotContain(theirs.getAssetCode());
    }

    @Test
    @DisplayName("an exact code comes first, then a code prefix, then a match anywhere in the name")
    void exactThenPrefixThenContains() {
        Long location = location("LOC-PW-RANK-" + stamp, List.of());
        Long classId = theirs.getClassId();
        String base = "RK" + stamp;
        asset(base + "-10", "second by prefix", classId, location, true);
        asset("ZZ" + stamp, "named after " + base.toLowerCase() + " in the name", classId, location, true);
        asset(base, "exact", classId, location, true);
        entityManager.flush();

        assertThat(codes(search("anywhere", base.toLowerCase())))
                .containsExactly(base, base + "-10", "ZZ" + stamp);
    }

    @Test
    @DisplayName("a typed % or _ is a letter, not a wildcard")
    void wildcardsAreEscaped() {
        assertThat(search("anywhere", "%%")).isEmpty();
        assertThat(search("anywhere", "__")).isEmpty();
    }

    @Test
    @DisplayName("Arabic kaf and yeh, and Persian digits, find what Persian letters and Latin digits name")
    void persianNormalisationAppliesToTheIndexedText() {
        Long location = location("LOC-PW-FA-" + stamp, List.of());
        asset("FA" + stamp + "-123", "پمپ كمپرسور شمالي", theirs.getClassId(), location, true);
        entityManager.flush();

        assertThat(codes(search("anywhere", "کمپرسور شمالی"))).contains("FA" + stamp + "-123");
        assertThat(codes(search("anywhere", "fa" + stamp.toLowerCase() + "-۱۲۳"))).contains("FA" + stamp + "-123");
    }

    @Test
    void theAnswerHoldsOnlyWhatAPickerShows() {
        AssetFieldQueryService.AssetHit hit = search("anywhere", theirs.getAssetCode()).getFirst();
        assertThat(hit.assetId()).isEqualTo(theirs.getId());
        assertThat(hit.label()).isEqualTo("کمپرسور واحد ب");
        assertThat(hit.positionId()).isEqualTo(theirs.getSubFunctionId());
    }

    // ------------------------------------------------------------------ writes

    @Test
    @DisplayName("the server stamps another unit's asset only on a ticked field")
    void theWriteFollowsTheFieldsOwnPolicy() {
        FormSubmitResult refused = draft("pw-refused", Map.of("scoped", "id:" + theirs.getId()));
        assertThat(refused.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);

        FormSubmitResult accepted = draft("pw-accepted", Map.of("anywhere", "id:" + theirs.getId()));
        assertThat(accepted.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        Map<?, ?> stored = (Map<?, ?>) submissionRepository.findById(accepted.getSubmissionId())
                .orElseThrow().getFormData().get("anywhere");
        assertThat(((Number) stored.get(AssetValues.KEY_ASSET_ID)).longValue()).isEqualTo(theirs.getId());
        assertThat(stored.get(AssetValues.KEY_RESOLUTION)).isEqualTo(AssetValues.RESOLVED);
    }

    @Test
    void aRetiredAssetIsRefusedEvenOnATickedField() {
        FormSubmitResult refused = draft("pw-retired", Map.of("anywhere", "id:" + retired.getId()));
        assertThat(refused.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_VALIDATION_ERROR);
    }

    @Test
    @DisplayName("a code typed offline is identified across the plant when it reaches the server")
    void anOfflineCodeIsResolvedPlantWideAtSync() {
        FormSubmitResult synced = draft("pw-offline", Map.of("anywhereOffline", "code:" + theirs.getAssetCode().toLowerCase()));
        assertThat(synced.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        Map<?, ?> stored = (Map<?, ?>) submissionRepository.findById(synced.getSubmissionId())
                .orElseThrow().getFormData().get("anywhereOffline");
        assertThat(stored.get(AssetValues.KEY_RESOLUTION)).isEqualTo(AssetValues.RESOLVED);
        assertThat(((Number) stored.get(AssetValues.KEY_ASSET_ID)).longValue()).isEqualTo(theirs.getId());
    }

    @Test
    @DisplayName("an unknown code typed offline is kept as evidence, as before")
    void anUnknownOfflineCodeStillWaits() {
        FormSubmitResult synced = draft("pw-unknown", Map.of("anywhereOffline", "code:NOPE-" + stamp));
        assertThat(synced.getOutcome()).isEqualTo(FormSubmissionService.OUTCOME_OK);
        Map<?, ?> stored = (Map<?, ?>) submissionRepository.findById(synced.getSubmissionId())
                .orElseThrow().getFormData().get("anywhereOffline");
        assertThat(stored.get(AssetValues.KEY_RESOLUTION)).isEqualTo(AssetValues.AWAITING);
    }

    // ------------------------------------------------------------------ the editor

    @Test
    @WithAppUser(authorities = {"POST:/forms/{id}/fields", "CAP:SCOPE_PLANT_WIDE"})
    @DisplayName("the editor's tick is stored on an asset field and dropped from any other type")
    void theEditorStoresTheTick() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(post("/forms/{id}/fields", form.getId()).with(csrf())
                        .param("key", "picked").param("label", "تجهیز").param("dataType", "asset")
                        .param("assetCapture", "ONLINE").param("assetCoverage", "HIERARCHY")
                        .param("onlineAssetSearchAll", "true").param("_onlineAssetSearchAll", "on"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/forms/{id}/fields", form.getId()).with(csrf())
                        .param("key", "remark").param("label", "توضیح").param("dataType", "text")
                        .param("onlineAssetSearchAll", "true").param("_onlineAssetSearchAll", "on"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/forms/{id}/fields", form.getId()).with(csrf())
                        .param("key", "unticked").param("label", "تجهیز").param("dataType", "asset")
                        .param("assetCapture", "ONLINE").param("_onlineAssetSearchAll", "on"))
                .andExpect(status().is3xxRedirection());

        assertThat(formFieldService.requireActiveField(form.getId(), "picked").getValidation())
                .containsEntry(FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE, FieldCaptureSupport.ALL_ACTIVE);
        Map<String, Object> remark = formFieldService.requireActiveField(form.getId(), "remark").getValidation();
        assertThat(remark == null ? Map.of() : remark).doesNotContainKey(FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE);
        assertThat(formFieldService.requireActiveField(form.getId(), "unticked").getValidation())
                .doesNotContainKey(FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE);
    }

    /**
     * Regression: {@code FieldValidationSupport.build} returns null for an asset field with no
     * scan source, and the capture controls used to be written onto that null and lost.
     */
    @Test
    @WithAppUser(authorities = {"POST:/forms/{id}/fields", "CAP:SCOPE_PLANT_WIDE"})
    void anOfflineChoiceSurvivesAnAssetFieldWithNoScanSource() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(post("/forms/{id}/fields", form.getId()).with(csrf())
                        .param("key", "walked").param("label", "تجهیز").param("dataType", "asset")
                        .param("assetCapture", "OFFLINE").param("assetCoverage", "TEMPLATES")
                        .param("assetIncludeDefinitions", "true").param("_assetIncludeDefinitions", "on")
                        .param("_scanManual", "on"))
                .andExpect(status().is3xxRedirection());

        assertThat(formFieldService.requireActiveField(form.getId(), "walked").getValidation())
                .containsEntry("capture", "OFFLINE")
                .containsEntry("assetCoverage", "TEMPLATES")
                .containsEntry("assetIncludeDefinitions", true);
    }

    // ------------------------------------------------------------------ the database half

    @Test
    @DisplayName("asset_search_norm is PersianSearchNormalizer, case for case")
    void theSqlNormaliserRunsTheSharedCases() throws IOException {
        JsonNode cases = new ObjectMapper().readTree(
                Files.readString(Path.of("src", "test", "js", "persian-search-cases.json"))).get("normalize");
        for (JsonNode c : cases) {
            String in = c.get("in").isNull() ? null : c.get("in").asText();
            String sql = jdbc.queryForObject("SELECT asset_search_norm(?)", String.class, in);
            assertThat(sql).as("asset_search_norm(%s)", in).isEqualTo(c.get("out").asText());
            assertThat(sql).isEqualTo(PersianSearchNormalizer.normalize(in));
        }
    }

    @Test
    void theThreeIndexPathsExist() {
        List<String> names = jdbc.queryForList(
                "SELECT indexname FROM pg_indexes WHERE tablename = 'asset_entries'", String.class);
        assertThat(names).contains("idx_asset_entries_active_code_prefix",
                "idx_asset_entries_active_tag_prefix", "idx_asset_entries_search_trgm");
    }

    // ------------------------------------------------------------------ fixture

    private List<AssetFieldQueryService.AssetHit> search(String key, String q) {
        Object answer = mobileForms.assetField(form.getId(), key, q, null, 0, null, null);
        List<?> rows = (List<?>) answer;
        return rows.stream().map(AssetFieldQueryService.AssetHit.class::cast).toList();
    }

    private static List<String> codes(List<AssetFieldQueryService.AssetHit> hits) {
        return hits.stream().map(AssetFieldQueryService.AssetHit::code).toList();
    }

    private FormSubmitResult draft(String localId, Map<String, Object> data) {
        FormDraftRequest draft = new FormDraftRequest();
        draft.setFormDefinitionId(form.getId());
        draft.setReporterUnitId(unit.getId());
        draft.setSubjectUnitId(unit.getId());
        draft.setLegacyFields(formFieldService.captureSnapshot(form.getId()));
        draft.setLocalId(localId + "-" + stamp);
        draft.setFormData(new LinkedHashMap<>(data));
        return formSubmissionService.upsertDraft(SCOPED_USER_ID, draft, ActionSource.MOBILE);
    }

    private Long location(String code, List<Long> unitIds) {
        Location location = new Location();
        location.setCode(code);
        location.setName(code);
        location.setCreatedAt(1L);
        location.setUpdatedAt(1L);
        return hierarchyService.saveLocation(location, unitIds).getId();
    }

    private AssetEntry asset(String code, String name, Long classId, Long locationId, boolean active) {
        SubFunction sf = new SubFunction();
        sf.setCode("SF-" + code);
        sf.setName(code);
        sf.setTag("TAG-" + code);
        sf.setCreatedAt(1L);
        sf.setUpdatedAt(1L);
        hierarchyService.applySubFunctionParent(sf, AssetHierarchyService.SCOPE_LOCATION, locationId);
        Long sfId = hierarchyService.saveSubFunction(sf).getId();
        AssetEntry asset = new AssetEntry();
        asset.setAssetCode(code);
        asset.setAssetName(name);
        asset.setClassId(classId);
        asset.setSubFunctionId(sfId);
        asset.setActive(active);
        asset.setCreatedAt(1L);
        asset.setUpdatedAt(1L);
        return assetEntryRepository.saveAndFlush(asset);
    }
}
