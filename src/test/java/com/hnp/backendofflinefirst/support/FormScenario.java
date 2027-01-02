package com.hnp.backendofflinefirst.support;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.dto.FormSubmitRequest;
import com.hnp.backendofflinefirst.dto.FormSubmitResult;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.FormDefinitionService;
import com.hnp.backendofflinefirst.service.FormFieldService;
import com.hnp.backendofflinefirst.service.FormSubmissionService;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Two units beside each other, the filing unit «ours» and «others», their people, one pump under each, and forms the
 * filing unit fills. The people and the units are {@link RoundScenario}'s.
 */
public final class FormScenario {

    private static final AtomicLong SEQUENCE = new AtomicLong(System.nanoTime());

    public final RoundScenario plant;
    public final OperationalUnit ours;
    public final OperationalUnit others;
    /** Fills forms for «ours». */
    public final User filer;
    /** Supervises «ours». */
    public final User supervisor;
    public final User otherOperator;
    public final User otherSupervisor;
    public final AssetEntry mine;
    public final AssetEntry theirs;
    private final BeanFactory beans;

    public FormScenario(BeanFactory beans) {
        this.beans = beans;
        plant = new RoundScenario(beans, 0);
        ours = plant.unit;
        filer = plant.ali;
        supervisor = plant.supervisor;
        others = plant.unit(null);
        otherOperator = plant.user("بهرام", "OPERATOR", others, false);
        otherSupervisor = plant.user("مینا", "SUPERVISOR", others, true);
        mine = asset("پمپ ما", ours);
        theirs = asset("پمپ واحد دیگر", others);
    }

    public Location location(OperationalUnit... units) {
        Location location = new Location();
        location.setCode("FS-L-" + SEQUENCE.incrementAndGet());
        location.setName("سالن " + location.getCode());
        location.setCreatedAt(1L);
        location.setUpdatedAt(1L);
        return bean(AssetHierarchyService.class).saveLocation(location, java.util.Arrays.stream(units).map(OperationalUnit::getId).toList());
    }

    public AssetEntry asset(String name, OperationalUnit... units) {
        return assetAt(name, location(units).getId());
    }

    public AssetEntry assetAt(String name, Long locationId) {
        AssetHierarchyService hierarchy = bean(AssetHierarchyService.class);
        String code = "FS-P-" + SEQUENCE.incrementAndGet();
        SubFunction position = new SubFunction();
        position.setCode("SF-" + code);
        position.setName(code);
        position.setTag("TAG-" + code);
        position.setCreatedAt(1L);
        position.setUpdatedAt(1L);
        hierarchy.applySubFunctionParent(position, AssetHierarchyService.SCOPE_LOCATION, locationId);
        AssetEntry asset = new AssetEntry();
        asset.setAssetCode(code);
        asset.setAssetName(name);
        asset.setNfcTagId("NFC-" + code);
        asset.setClassId(plant.pumps.getId());
        asset.setSubFunctionId(hierarchy.saveSubFunction(position).getId());
        asset.setActive(true);
        asset.setCreatedAt(1L);
        asset.setUpdatedAt(1L);
        return bean(AssetEntryRepository.class).saveAndFlush(asset);
    }

    /** A form only these units may fill; «ours» when none is named. */
    public FormDefinition form(String title, OperationalUnit... units) {
        List<Long> ids = units.length == 0 ? List.of(ours.getId()) : java.util.Arrays.stream(units).map(OperationalUnit::getId).toList();
        return bean(FormDefinitionService.class).create("FS-" + SEQUENCE.incrementAndGet() % 1_000_000_000L, title, null, ids, true);
    }

    public void field(FormDefinition form, String key, String label, String type, Map<String, Object> validation) {
        bean(FormFieldService.class).create(form.getId(), key, label, type, null, false, validation == null ? null : new LinkedHashMap<>(validation), 10);
    }

    /** A filing as a tablet delivers it; the result may be a refusal. */
    public FormSubmitResult deliver(User user, FormDefinition form, Map<String, Object> answers) {
        return deliver(user, form, "fs-" + SEQUENCE.incrementAndGet(), answers);
    }

    public FormSubmitResult deliver(User user, FormDefinition form, String localId, Map<String, Object> answers) {
        FormSubmitRequest request = new FormSubmitRequest();
        request.setFormDefinitionId(form.getId());
        request.setReporterUnitId(ours.getId());
        request.setLegacyFields(bean(FormFieldService.class).captureSnapshot(form.getId()));
        request.setLocalId(localId);
        request.setClientActionId("act-" + localId);
        request.setFormData(new LinkedHashMap<>(answers));
        return plant.as(user, "OPERATOR", () -> bean(FormSubmissionService.class).submitFinal(user.getId(), request, ActionSource.MOBILE,
                com.hnp.backendofflinefirst.domain.ClientFeatures.EVERY_FORM));
    }

    /** An open alarm of this unit on the asset's vibration, last read at 7.2. */
    public void openAlarm(AssetEntry asset, OperationalUnit unit) {
        JdbcTemplate jdbc = bean(JdbcTemplate.class);
        Long rule = jdbc.queryForObject("""
                INSERT INTO alarm_rules (scope, name, trigger_severity, consecutive_readings, clear_after_readings, priority, expected_action,
                    active, created_at, updated_at)
                VALUES ('FIELDS', ?, 'WARNING', 1, 1, 'MEDIUM', 'بررسی', true, 1, 1) RETURNING id
                """, Long.class, "fs-rule-" + SEQUENCE.incrementAndGet());
        Long definition = jdbc.queryForObject("SELECT min(id) FROM field_definitions WHERE class_id = ?", Long.class, plant.pumps.getId());
        jdbc.update("""
                INSERT INTO alarms(alarm_rule_id, asset_id, field_definition_id, field_key, field_label, asset_name, operational_unit_id, state,
                    severity, priority, trigger_severity, consecutive_readings, clear_after_readings, expected_action, occurrence_count,
                    condition_met_at, first_reading_at, last_reading_at, last_value, created_at, updated_at)
                VALUES (?, ?, ?, 'vibration', 'لرزش', ?, ?, 'OPEN', 'DANGER', 'MEDIUM', 'DANGER', 1, 1, 'بازدید', 1, 5000, 5000, 5000, '7.2', 5000, 5000)
                """, rule, asset.getId(), definition, asset.getAssetName(), unit.getId());
    }

    public <T> T bean(Class<T> type) {
        return beans.getBean(type);
    }
}
