package com.hnp.backendofflinefirst.service.alarm;

import com.hnp.backendofflinefirst.entity.AlarmWebhookEndpoint;
import com.hnp.backendofflinefirst.repository.AlarmWebhookEndpointRepository;
import com.hnp.backendofflinefirst.repository.AlarmWebhookEndpointRuleRepository;
import com.hnp.backendofflinefirst.domain.AlarmCloseReason;
import com.hnp.backendofflinefirst.domain.AlarmPriority;
import com.hnp.backendofflinefirst.domain.AlarmRuleScope;
import com.hnp.backendofflinefirst.domain.AlarmState;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AlarmRule;
import com.hnp.backendofflinefirst.entity.AlarmRuleAssetException;
import com.hnp.backendofflinefirst.entity.AlarmAssetSetting;
import com.hnp.backendofflinefirst.entity.AlarmRuleAssetField;
import com.hnp.backendofflinefirst.entity.AlarmRuleField;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import com.hnp.backendofflinefirst.repository.AlarmRuleAssetExceptionRepository;
import com.hnp.backendofflinefirst.repository.AlarmAssetSettingRepository;
import com.hnp.backendofflinefirst.repository.AlarmRuleAssetFieldRepository;
import com.hnp.backendofflinefirst.repository.AlarmRuleFieldRepository;
import com.hnp.backendofflinefirst.repository.AlarmRuleRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import com.hnp.backendofflinefirst.service.AssetFieldOverrideService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Writing down which parameters raise an alarm (V18: one rule, many parameters, one default).
 *
 * <h2>The two kinds of rule</h2>
 * <ul>
 *   <li><b>The default rule</b> ({@link AlarmRuleScope#ALL_FIELDS}) — at most one. Governs every
 *       parameter no specific rule lists: «three dangers in a row on anything».</li>
 *   <li><b>Specific rules</b> ({@link AlarmRuleScope#FIELDS}) — one or many parameters each, and a
 *       parameter in at most one of them. They override the default for exactly what they list,
 *       <em>even when switched off</em>: a switched-off specific rule silences its parameters,
 *       which is the only way to exempt one from the default.</li>
 * </ul>
 *
 * <p>Every value is checked here, not in the form — a form is not a boundary — and the CHECKs and
 * unique indexes of V17/V18 are the last line, whose errors would reach an administrator as a
 * constraint name.
 */
@Service
@RequiredArgsConstructor
public class AlarmRuleService {

    /** The types whose readings carry a severity at all — {@code FieldValidationSupport.evaluateValue}. */
    // `calculated` (roadmap §64): the server's stamped number, judged on its own bands. A value
    // that could not be computed is read as not answered (AlarmReadingHistory.isAnswered), so a
    // missing operand neither raises nor clears an alarm.
    public static final Set<String> ALARMABLE_TYPES = Set.of("number", "select", "multiselect",
            com.hnp.backendofflinefirst.domain.CalculationSpec.DATA_TYPE);

    public static final String DEFAULT_RULE_NAME = "قاعده عمومی — همه پارامترها";
    static final int MAX_NAME = 200;
    static final int MAX_FIELDS_PER_RULE = 500;

    private final AlarmRuleRepository ruleRepository;
    private final AlarmRuleFieldRepository ruleFieldRepository;
    private final AlarmRuleAssetExceptionRepository exceptionRepository;
    private final AlarmRepository alarmRepository;
    private final FieldDefinitionRepository fieldDefinitionRepository;
    private final AssetEntryRepository assetEntryRepository;
    private final AssetAccessService assetAccessService;
    private final AlarmLifecycle lifecycle;
    private final AlarmWebhookEndpointRuleRepository webhookRuleRepository;
    private final AlarmWebhookEndpointRepository endpointRepository;
    private final AlarmRuleAssetFieldRepository assetFieldRepository;
    private final AlarmAssetSettingRepository assetSettingRepository;
    private final AssetFieldOverrideService assetFieldOverrideService;

    /**
     * What an administrator submits. Raw, as the form sends it.
     *
     * @param scope              {@code ALL_FIELDS}, {@code FIELDS} or {@code ASSET_FIELDS}; ignored
     *                           on update — a rule's scope is its identity
     * @param fieldDefinitionIds the parameters of a {@code FIELDS} rule; ignored for the default
     */
    public record RuleForm(String name, String scope, Collection<Long> fieldDefinitionIds,
                           String triggerSeverity, Integer consecutiveReadings,
                           Integer clearAfterReadings, Integer windowDays, String priority,
                           String expectedAction, boolean active) {}

    /**
     * Every rule, each with its parameter list attached — two statements however many rules there
     * are (the rules, then every link). The only correct way to read a rule's list: a rule read
     * straight from {@link AlarmRuleRepository} has an empty one.
     *
     * <p>Also called by the evaluation, inside its own transaction, which it simply joins.
     */
    @Transactional(readOnly = true)
    public List<AlarmRule> all() {
        List<AlarmRule> rules = ruleRepository.findAllByOrderByIdAsc();
        Map<Long, Set<Long>> fieldsByRule = new HashMap<>();
        for (AlarmRuleField link : ruleFieldRepository.findAllByOrderByAlarmRuleIdAscFieldDefinitionIdAsc()) {
            fieldsByRule.computeIfAbsent(link.getAlarmRuleId(), k -> new LinkedHashSet<>())
                    .add(link.getFieldDefinitionId());
        }
        // V65: an asset rule's parameters live in their own table, keyed by (asset, parameter).
        for (AlarmRuleAssetField link : assetFieldRepository.findAllByOrderByAlarmRuleIdAscFieldDefinitionIdAsc()) {
            fieldsByRule.computeIfAbsent(link.getAlarmRuleId(), k -> new LinkedHashSet<>())
                    .add(link.getFieldDefinitionId());
        }
        for (AlarmRule rule : rules) {
            // A fresh set every time: inside one transaction these are the same managed instances
            // a previous call handed out, and an edit in progress must not see a stale list.
            rule.setFieldDefinitionIds(fieldsByRule.getOrDefault(rule.getId(), new LinkedHashSet<>()));
        }
        return rules;
    }

    /**
     * Parameter id → the class-wide specific rule that lists it. For the page, and for the
     * «already in a rule» check. Asset rules are not in it: they list (asset, parameter) pairs and
     * never take a parameter away from the class rule on another asset.
     */
    @Transactional(readOnly = true)
    public Map<Long, AlarmRule> ruleByField() {
        Map<Long, AlarmRule> out = new LinkedHashMap<>();
        for (AlarmRule rule : all()) {
            if (rule.getScope() != AlarmRuleScope.FIELDS) {
                continue;
            }
            for (Long fieldId : rule.getFieldDefinitionIds()) {
                out.put(fieldId, rule);
            }
        }
        return out;
    }

    // ── Asset rules and the per-asset switch (V65) ──────────────────────────────────────────

    /** Whether this asset follows only its own rules. No settings row means it does not. */
    @Transactional(readOnly = true)
    public boolean ownRulesOnly(Long assetId) {
        return assetId != null && assetSettingRepository.findById(assetId)
                .map(AlarmAssetSetting::isOwnRulesOnly).orElse(false);
    }

    /**
     * What an asset carries of its own in alarm behaviour, for the asset register's badge: its own
     * rules (V65), its exceptions to a class rule (V42) and «only its own rules» (V65).
     */
    public record OwnAlarmSettings(int rules, int exceptions, boolean ownRulesOnly) {
    }

    /** The assets among these with alarm behaviour of their own — one statement for a register page. */
    @Transactional(readOnly = true)
    public Map<Long, OwnAlarmSettings> ownAlarmSettings(Collection<Long> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, OwnAlarmSettings> out = new LinkedHashMap<>();
        for (Object[] row : ruleRepository.ownAlarmSettingsFor(assetIds)) {
            out.put(((Number) row[0]).longValue(), new OwnAlarmSettings(
                    ((Number) row[1]).intValue(), ((Number) row[2]).intValue(), Boolean.TRUE.equals(row[3])));
        }
        return out;
    }

    /** The assets among these that follow only their own rules — one statement for a whole round. */
    @Transactional(readOnly = true)
    public Set<Long> ownRulesOnlyAssets(Collection<Long> assetIds) {
        Set<Long> out = new LinkedHashSet<>();
        if (assetIds == null || assetIds.isEmpty()) {
            return out;
        }
        for (AlarmAssetSetting setting : assetSettingRepository.findByAssetIdInAndOwnRulesOnlyTrue(assetIds)) {
            out.add(setting.getAssetId());
        }
        return out;
    }

    /**
     * Sets whether the asset's parameters that its own rules do not list still follow the class
     * and default rules. Switching to «own rules only» changes what is raised from now on; a live
     * alarm keeps going under the terms it was raised with until it clears or is closed, exactly
     * as when a parameter moves between rules (alarms.md §4).
     */
    @Transactional
    public void setOwnRulesOnly(Long assetId, boolean ownRulesOnly, Long actorUserId) {
        AssetEntry asset = requireAsset(assetId);
        AlarmAssetSetting setting = assetSettingRepository.findById(asset.getId()).orElse(null);
        if (setting == null && !ownRulesOnly) {
            return; // already the default; no row to write
        }
        if (setting == null) {
            setting = new AlarmAssetSetting();
            setting.setAssetId(asset.getId());
        }
        setting.setOwnRulesOnly(ownRulesOnly);
        setting.setUpdatedByUserId(actorUserId);
        setting.setUpdatedAt(System.currentTimeMillis());
        assetSettingRepository.save(setting);
    }

    /** The asset rules of one asset, each with its parameters, oldest first. */
    @Transactional(readOnly = true)
    public List<AlarmRule> assetRules(Long assetId) {
        return all().stream()
                .filter(rule -> rule.getScope() == AlarmRuleScope.ASSET_FIELDS && assetId.equals(rule.getAssetId()))
                .toList();
    }

    /** The asset a rule is for, or null for a class-wide rule. For the panel's redirect after a save. */
    @Transactional(readOnly = true)
    public Long assetIdOf(Long ruleId) {
        return ruleId == null ? null : ruleRepository.findById(ruleId).map(AlarmRule::getAssetId).orElse(null);
    }

    /**
     * The asset's parameters that can carry a severity, as its rounds resolve them today (class
     * chain plus the asset's own layer). Only parameters with a field definition: an alarm's
     * identity is (asset, field definition), so a parameter the asset adds with no definition has
     * no rule here either, as it has none anywhere.
     */
    @Transactional(readOnly = true)
    public List<FieldDefinition> alarmableFieldsOf(AssetEntry asset) {
        return assetFieldOverrideService.effectiveFields(asset).stream()
                .filter(f -> f != null && f.getId() != null && !f.isDeleted()
                        && f.getDataType() != null && ALARMABLE_TYPES.contains(f.getDataType()))
                .toList();
    }

    /**
     * One parameter of an asset and the rule that governs it there — the per-asset page's table.
     *
     * @param source   {@code ASSET}, {@code OWN_ONLY_NONE}, {@code CLASS}, {@code DEFAULT} or {@code NONE}
     * @param silenced the deciding rule lists it but is switched off
     */
    public record ParameterRule(Long fieldDefinitionId, String label, String key, String dataType,
                                String source, Long ruleId, String ruleName, boolean silenced) {

        public boolean raises() {
            return ruleId != null && !silenced;
        }
    }

    /**
     * Which rule governs each alarmable parameter of this asset today, decided by the same
     * {@link AlarmGovernance} the evaluation uses — so the page cannot say one thing while the
     * evaluation does another.
     */
    @Transactional(readOnly = true)
    public List<ParameterRule> parameterRules(AssetEntry asset) {
        AlarmGovernance governance = AlarmGovernance.of(all(), ownRulesOnlyAssets(List.of(asset.getId())));
        List<ParameterRule> rows = new java.util.ArrayList<>();
        Set<Long> seen = new LinkedHashSet<>();
        for (FieldDefinition field : alarmableFieldsOf(asset)) {
            if (!seen.add(field.getId())) {
                continue;
            }
            AlarmGovernance.Decision decision = governance.decide(asset.getId(), field.getId(), field.getDataType());
            rows.add(new ParameterRule(field.getId(),
                    field.getLabel() != null ? field.getLabel() : field.getKey(), field.getKey(),
                    field.getDataType(), decision.source().name(),
                    decision.rule() == null ? null : decision.rule().getId(),
                    decision.rule() == null ? null : decision.rule().getName(),
                    decision.silenced()));
        }
        return rows;
    }

    @Transactional
    public AlarmRule create(RuleForm form, Long actorUserId) {
        return create(form, null, actorUserId);
    }

    /**
     * @param assetId the asset of an {@code ASSET_FIELDS} rule; must be null for the other scopes
     */
    @Transactional
    public AlarmRule create(RuleForm form, Long assetId, Long actorUserId) {
        AlarmRuleScope scope = parseScope(form.scope());
        AlarmRule rule = new AlarmRule();
        rule.setScope(scope);
        if (scope != AlarmRuleScope.ASSET_FIELDS && assetId != null) {
            throw new IllegalArgumentException("نوع قاعده نامعتبر است.");
        }
        if (scope == AlarmRuleScope.ASSET_FIELDS) {
            AssetEntry asset = requireAsset(assetId);
            Set<Long> fields = validatedAssetFields(asset, form.fieldDefinitionIds(), null);
            assertNoAssetException(asset.getId(), fields);
            rule.setAssetId(asset.getId());
            rule.setFieldDefinitionIds(fields);
            rule.setName(nameOr(form.name(), derivedAssetName(asset, fields)));
        } else if (scope == AlarmRuleScope.ALL_FIELDS) {
            if (ruleRepository.findFirstByScope(AlarmRuleScope.ALL_FIELDS).isPresent()) {
                throw new IllegalArgumentException("قاعده عمومی قبلاً تعریف شده است؛ همان را ویرایش کنید.");
            }
            rule.setName(nameOr(form.name(), DEFAULT_RULE_NAME));
        } else {
            Set<Long> fields = validatedFields(form.fieldDefinitionIds(), null);
            assertNoForeignException(null, fields);
            rule.setFieldDefinitionIds(fields);
            rule.setName(nameOr(form.name(), derivedName(fields)));
        }
        apply(rule, form);
        long now = System.currentTimeMillis();
        rule.setCreatedByUserId(actorUserId);
        rule.setUpdatedByUserId(actorUserId);
        rule.setCreatedAt(now);
        rule.setUpdatedAt(now);
        Set<Long> fields = rule.getFieldDefinitionIds();
        AlarmRule saved = ruleRepository.save(rule);
        if (scope == AlarmRuleScope.ASSET_FIELDS) {
            ruleRepository.flush(); // the composite FK of the parameter rows needs the rule's row
            writeAssetFields(saved.getId(), saved.getAssetId(), Set.of(), fields);
        } else {
            writeFields(saved.getId(), Set.of(), fields);
        }
        saved.setFieldDefinitionIds(fields);
        return saved;
    }

    /**
     * Edits a rule. Its scope is its identity and does not change.
     *
     * <p>Live alarms keep the parameters they were raised under (frozen onto the alarm); the edit
     * describes the alarms this rule will raise from now on. A stricter trigger also reaches a live
     * alarm, on the first reading that completes the new condition (AlarmEvaluationService). A parameter taken out of a specific
     * rule goes back to the default rule. Switching a rule off closes the live alarms it raised —
     * «stop bothering anyone about this» has to include the alarms already in a queue.
     */
    @Transactional
    public AlarmRule update(Long id, RuleForm form, Long actorUserId) {
        AlarmRule rule = ruleRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("قاعده آلارم پیدا نشد."));
        boolean wasActive = rule.isActive();
        boolean assetRule = rule.getScope() == AlarmRuleScope.ASSET_FIELDS;
        Set<Long> current = assetRule ? currentAssetFields(rule.getId()) : currentFields(rule.getId());
        Set<Long> fields = new LinkedHashSet<>();
        if (assetRule) {
            AssetEntry asset = requireAsset(rule.getAssetId());
            fields = validatedAssetFields(asset, form.fieldDefinitionIds(), rule.getId());
            Set<Long> added = new LinkedHashSet<>(fields);
            added.removeAll(current);
            assertNoAssetException(asset.getId(), added);
            rule.setName(nameOr(form.name(), derivedAssetName(asset, fields)));
        } else if (rule.getScope() == AlarmRuleScope.FIELDS) {
            fields = validatedFields(form.fieldDefinitionIds(), rule.getId());
            assertFieldsMayChange(rule.getId(), current, fields);
            rule.setName(nameOr(form.name(), derivedName(fields)));
        } else {
            rule.setName(nameOr(form.name(), DEFAULT_RULE_NAME));
        }
        apply(rule, form);
        long now = System.currentTimeMillis();
        rule.setUpdatedByUserId(actorUserId);
        rule.setUpdatedAt(now);
        AlarmRule saved = ruleRepository.save(rule);
        if (assetRule) {
            writeAssetFields(saved.getId(), saved.getAssetId(), current, fields);
        } else {
            writeFields(saved.getId(), current, fields);
        }
        saved.setFieldDefinitionIds(fields);
        if (wasActive && !saved.isActive()) {
            for (Alarm alarm : alarmRepository.findByAlarmRuleIdAndStateIn(saved.getId(), AlarmState.LIVE)) {
                lifecycle.close(alarm, AlarmCloseReason.RULE_DISABLED, actorUserId, null, now);
                alarmRepository.save(alarm);
            }
        }
        return saved;
    }

    /**
     * Deletes a rule that has never raised anything. One that has is history — its alarms point at
     * it — and is switched off instead.
     */
    @Transactional
    public void delete(Long id) {
        AlarmRule rule = ruleRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("قاعده آلارم پیدا نشد."));
        if (rule.isAssetRule()) {
            requireAsset(rule.getAssetId()); // a unit-scoped administrator only for an asset of their units
        }
        if (alarmRepository.existsByAlarmRuleId(rule.getId())) {
            throw new IllegalStateException("این قاعده تاکنون آلارم ایجاد کرده و تاریخچه دارد؛ "
                    + "به‌جای حذف، غیرفعالش کنید.");
        }
        // V21: a webhook that lists only this rule would go silent with nothing to say so — for
        // exactly the sensitive parameter it was set up for. Named, so the administrator knows
        // where to go first.
        List<String> receivers = webhookRuleRepository.findByAlarmRuleId(rule.getId()).stream()
                .map(link -> endpointRepository.findById(link.getEndpointId())
                        .map(AlarmWebhookEndpoint::getName).orElse("#" + link.getEndpointId()))
                .toList();
        if (!receivers.isEmpty()) {
            throw new IllegalStateException("وب‌هوک «" + String.join("، ", receivers)
                    + "» فقط آلارم‌های قواعد انتخاب‌شده را می‌گیرد و این قاعده در فهرست آن است؛ "
                    + "ابتدا قاعده را از آن وب‌هوک بردارید یا قاعده را غیرفعال کنید.");
        }
        // The FK would cascade these, but removed one by one through the repository each one is
        // audited (RepositoryAuditAspect watches delete, not deleteAll), and the deletes are
        // queued before the rule's own.
        for (AlarmRuleField link : ruleFieldRepository.findByAlarmRuleId(rule.getId())) {
            ruleFieldRepository.delete(link);
        }
        for (AlarmRuleAssetField link : assetFieldRepository.findByAlarmRuleId(rule.getId())) {
            assetFieldRepository.delete(link);
        }
        for (AlarmRuleAssetException exception : exceptionRepository.findByAlarmRuleIdOrderByIdAsc(rule.getId())) {
            exceptionRepository.delete(exception);
        }
        ruleRepository.delete(rule);
    }

    /**
     * One asset of a parameter this rule governs may raise sooner or later than the rule's
     * own count. The trigger, the priority and the expected action stay the rule's.
     * A blank clear-after keeps the rule's clear-after. A live alarm keeps the numbers it
     * was raised under.
     */
    @Transactional
    public AlarmRuleAssetException addException(Long ruleId, Long assetId, Long fieldDefinitionId,
                                                 Integer consecutiveReadings, Integer clearAfterReadings) {
        AlarmRule rule = ruleRepository.findById(ruleId)
                .orElseThrow(() -> new IllegalArgumentException("قاعده آلارم پیدا نشد."));
        if (assetId == null) {
            throw new IllegalArgumentException("دارایی را انتخاب کنید.");
        }
        AssetEntry asset = assetEntryRepository.findById(assetId)
                .orElseThrow(() -> new IllegalArgumentException("دارایی پیدا نشد."));
        if (SecurityUtils.isUnitScopedOnly() && assetAccessService.findReportable(asset.getId()).isEmpty()) {
            throw new IllegalArgumentException("دارایی پیدا نشد.");
        }
        FieldDefinition field = fieldDefinitionId == null ? null
                : fieldDefinitionRepository.findById(fieldDefinitionId).orElse(null);
        assertGoverned(rule, field);
        assertNotAssetGoverned(rule, asset.getId(), field.getId());
        if (exceptionRepository.findByAssetIdAndFieldDefinitionId(assetId, field.getId()).isPresent()) {
            throw new IllegalArgumentException("برای این دارایی و پارامتر قبلاً استثنا ثبت شده است.");
        }
        int consecutive = bounded(consecutiveReadings, 1, "تعداد قرائت پیاپی");
        Integer clearAfter = clearAfterReadings == null ? null
                : bounded(clearAfterReadings, 1, "تعداد قرائت عادی برای رفع");
        long now = System.currentTimeMillis();
        AlarmRuleAssetException exception = new AlarmRuleAssetException();
        exception.setAlarmRuleId(rule.getId());
        exception.setAssetId(asset.getId());
        exception.setFieldDefinitionId(field.getId());
        exception.setConsecutiveReadings(consecutive);
        exception.setClearAfterReadings(clearAfter);
        exception.setCreatedAt(now);
        exception.setUpdatedAt(now);
        return exceptionRepository.save(exception);
    }

    @Transactional
    public void removeException(Long ruleId, Long exceptionId) {
        AlarmRuleAssetException exception = exceptionRepository.findById(exceptionId)
                .orElseThrow(() -> new IllegalArgumentException("استثنای دارایی پیدا نشد."));
        if (!exception.getAlarmRuleId().equals(ruleId)) {
            throw new IllegalArgumentException("استثنای دارایی پیدا نشد.");
        }
        exceptionRepository.delete(exception);
    }

    @Transactional(readOnly = true)
    public List<AlarmRuleAssetException> exceptionsOf(Long ruleId) {
        return exceptionRepository.findByAlarmRuleIdOrderByIdAsc(ruleId);
    }

    /**
     * The numbers a new alarm for this asset and parameter is raised under. An exception
     * counts only when it sits on the rule that governs the parameter now.
     */
    public int consecutiveFor(AlarmRule rule, Long assetId, Long fieldDefinitionId,
                              java.util.Map<String, AlarmRuleAssetException> byPair) {
        AlarmRuleAssetException exception = governingException(rule, assetId, fieldDefinitionId, byPair);
        return exception == null ? rule.getConsecutiveReadings() : exception.getConsecutiveReadings();
    }

    public int clearAfterFor(AlarmRule rule, Long assetId, Long fieldDefinitionId,
                             java.util.Map<String, AlarmRuleAssetException> byPair) {
        AlarmRuleAssetException exception = governingException(rule, assetId, fieldDefinitionId, byPair);
        if (exception == null || exception.getClearAfterReadings() == null) {
            return rule.getClearAfterReadings();
        }
        return exception.getClearAfterReadings();
    }

    private static AlarmRuleAssetException governingException(AlarmRule rule, Long assetId, Long fieldDefinitionId,
                                                               java.util.Map<String, AlarmRuleAssetException> byPair) {
        if (byPair == null || rule == null || assetId == null || fieldDefinitionId == null) {
            return null;
        }
        AlarmRuleAssetException exception = byPair.get(assetId + ":" + fieldDefinitionId);
        if (exception == null || !rule.getId().equals(exception.getAlarmRuleId())) {
            return null;
        }
        return exception;
    }

    private void assertGoverned(AlarmRule rule, FieldDefinition field) {
        if (rule.getScope() == AlarmRuleScope.ASSET_FIELDS) {
            // An asset rule already has this asset's own numbers; an exception on it says nothing.
            throw new IllegalArgumentException("قاعده تجهیز عددهای خودش را دارد؛ همان قاعده را ویرایش کنید.");
        }
        if (field == null || field.isDeleted() || field.getDataType() == null
                || !ALARMABLE_TYPES.contains(field.getDataType())) {
            throw new IllegalArgumentException("این پارامتر در این قاعده نیست.");
        }
        if (rule.getScope() == AlarmRuleScope.FIELDS) {
            if (!currentFields(rule.getId()).contains(field.getId())) {
                throw new IllegalArgumentException("این پارامتر در این قاعده نیست.");
            }
            return;
        }
        AlarmRule owner = ruleByField().get(field.getId());
        if (owner != null) {
            throw new IllegalArgumentException(
                    "این پارامتر قاعده اختصاصی دارد؛ استثنا را روی همان قاعده بگذارید.");
        }
    }

    /**
     * An exception on a class or default rule counts only while that rule governs the pair. For an
     * asset whose own rule lists the parameter, or that follows only its own rules, it never would
     * — so it is refused rather than stored to do nothing.
     */
    private void assertNotAssetGoverned(AlarmRule rule, Long assetId, Long fieldDefinitionId) {
        boolean listed = assetFieldRepository.findByAssetId(assetId).stream()
                .anyMatch(link -> link.getFieldDefinitionId().equals(fieldDefinitionId));
        if (listed) {
            throw new IllegalArgumentException("این پارامتر روی این تجهیز قاعده تجهیز دارد؛ "
                    + "عددهای آن را در همان قاعده تغییر دهید.");
        }
        if (ownRulesOnly(assetId)) {
            throw new IllegalArgumentException("این تجهیز فقط از قواعد خودش پیروی می‌کند؛ "
                    + "قواعد کلاس و عمومی روی آن اجرا نمی‌شوند.");
        }
    }

    /**
     * A pair moving into an asset rule while an exception on another rule still names it would
     * leave that row counting nothing — refused, as for a parameter moving between specific rules.
     */
    private void assertNoAssetException(Long assetId, Set<Long> fieldIds) {
        if (fieldIds == null || fieldIds.isEmpty()) {
            return;
        }
        for (Long fieldId : fieldIds) {
            if (exceptionRepository.findByAssetIdAndFieldDefinitionId(assetId, fieldId).isPresent()) {
                throw new IllegalArgumentException("این پارامتر برای همین تجهیز روی قاعده دیگری استثنا دارد. "
                        + "اول آن استثنا را بردارید.");
            }
        }
    }

    private AssetEntry requireAsset(Long assetId) {
        if (assetId == null) {
            throw new IllegalArgumentException("دارایی را انتخاب کنید.");
        }
        AssetEntry asset = assetEntryRepository.findById(assetId)
                .orElseThrow(() -> new IllegalArgumentException("دارایی پیدا نشد."));
        // The same reporting scope the exception form uses: a unit-scoped administrator cannot
        // set rules on an asset outside their units, and is told it does not exist.
        if (SecurityUtils.isUnitScopedOnly() && assetAccessService.findReportable(asset.getId()).isEmpty()) {
            throw new IllegalArgumentException("دارایی پیدا نشد.");
        }
        return asset;
    }

    /**
     * The parameters of an asset rule: each is one of the asset's own alarmable parameters, and no
     * OTHER asset rule of the same asset lists it. A parameter the asset no longer resolves (switched
     * off, removed from the asset) may stay on a rule that already lists it — it reads nothing, so it
     * raises nothing — but cannot be added.
     */
    private Set<Long> validatedAssetFields(AssetEntry asset, Collection<Long> requested, Long ruleId) {
        Set<Long> ids = new LinkedHashSet<>();
        if (requested != null) {
            requested.stream().filter(Objects::nonNull).forEach(ids::add);
        }
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("دست‌کم یک پارامتر برای این قاعده انتخاب کنید.");
        }
        if (ids.size() > MAX_FIELDS_PER_RULE) {
            throw new IllegalArgumentException("یک قاعده حداکثر " + MAX_FIELDS_PER_RULE + " پارامتر می‌گیرد.");
        }
        Map<Long, FieldDefinition> allowed = new LinkedHashMap<>();
        for (FieldDefinition field : alarmableFieldsOf(asset)) {
            allowed.putIfAbsent(field.getId(), field);
        }
        Map<Long, Long> takenBy = new HashMap<>();
        for (AlarmRuleAssetField link : assetFieldRepository.findByAssetId(asset.getId())) {
            takenBy.put(link.getFieldDefinitionId(), link.getAlarmRuleId());
        }
        for (Long id : ids) {
            Long owner = takenBy.get(id);
            boolean alreadyHere = owner != null && owner.equals(ruleId);
            if (!allowed.containsKey(id) && !alreadyHere) {
                throw new IllegalArgumentException("یکی از پارامترهای انتخاب‌شده پارامتر فعال و آلارم‌پذیر این تجهیز نیست.");
            }
            if (owner != null && !alreadyHere) {
                String ownerName = ruleRepository.findById(owner).map(AlarmRule::getName).orElse("#" + owner);
                FieldDefinition field = allowed.get(id);
                String label = field == null ? "پارامتر" : (field.getLabel() != null ? field.getLabel() : field.getKey());
                throw new IllegalArgumentException("پارامتر «" + label + "» این تجهیز در قاعده «" + ownerName
                        + "» است؛ هر پارامتر یک تجهیز فقط در یک قاعده تجهیز می‌آید.");
            }
        }
        return ids;
    }

    private Set<Long> currentAssetFields(Long ruleId) {
        Set<Long> out = new LinkedHashSet<>();
        for (AlarmRuleAssetField link : assetFieldRepository.findByAlarmRuleId(ruleId)) {
            out.add(link.getFieldDefinitionId());
        }
        return out;
    }

    /** As {@link #writeFields} for an asset rule's rows: by difference, row by row, audited. */
    private void writeAssetFields(Long ruleId, Long assetId, Set<Long> before, Set<Long> after) {
        List<AlarmRuleAssetField> removed = assetFieldRepository.findByAlarmRuleId(ruleId).stream()
                .filter(link -> before.contains(link.getFieldDefinitionId())
                        && !after.contains(link.getFieldDefinitionId()))
                .toList();
        if (!removed.isEmpty()) {
            for (AlarmRuleAssetField link : removed) {
                assetFieldRepository.delete(link);
            }
            assetFieldRepository.flush();
        }
        for (Long fieldId : after) {
            if (!before.contains(fieldId)) {
                assetFieldRepository.save(new AlarmRuleAssetField(ruleId, assetId, fieldId));
            }
        }
    }

    private String derivedAssetName(AssetEntry asset, Set<Long> fieldIds) {
        return asset.getAssetCode() + " — " + derivedName(fieldIds);
    }

    private void assertFieldsMayChange(Long ruleId, Set<Long> before, Set<Long> after) {
        Set<Long> removed = new LinkedHashSet<>(before);
        removed.removeAll(after);
        if (!removed.isEmpty() && exceptionRepository.existsByAlarmRuleIdAndFieldDefinitionIdIn(ruleId, removed)) {
            throw new IllegalArgumentException(
                    "این پارامتر برای یک دارایی استثنا دارد. اول استثنا را بردارید.");
        }
        Set<Long> added = new LinkedHashSet<>(after);
        added.removeAll(before);
        assertNoForeignException(ruleId, added);
    }

    private void assertNoForeignException(Long thisRuleId, Set<Long> fieldIds) {
        if (fieldIds == null || fieldIds.isEmpty()) {
            return;
        }
        for (AlarmRuleAssetException exception : exceptionRepository.findByFieldDefinitionIdIn(fieldIds)) {
            if (thisRuleId == null || !thisRuleId.equals(exception.getAlarmRuleId())) {
                throw new IllegalArgumentException(
                        "این پارامتر برای یک دارایی روی قاعده دیگری استثنا دارد. اول آن استثنا را بردارید.");
            }
        }
    }

    private Set<Long> currentFields(Long ruleId) {
        Set<Long> out = new LinkedHashSet<>();
        for (AlarmRuleField link : ruleFieldRepository.findByAlarmRuleId(ruleId)) {
            out.add(link.getFieldDefinitionId());
        }
        return out;
    }

    /**
     * Brings a rule's rows from {@code before} to {@code after} by difference: only what was taken
     * out is deleted and only what was added is inserted. A wholesale delete-then-insert would put
     * a removal and an insertion of the same key in one flush, and Hibernate runs inserts before
     * deletes — a primary-key violation on every save that kept a parameter.
     *
     * <p>Row by row through {@code save} and {@code delete}, never {@code saveAll}/{@code deleteAll}:
     * {@code RepositoryAuditAspect} intercepts the former only, and a rule's parameter list is an
     * administrative decision that belongs in {@code audit_log}. A rule lists at most
     * {@value #MAX_FIELDS_PER_RULE}; this is an administrator's click, not a hot path.
     */
    private void writeFields(Long ruleId, Set<Long> before, Set<Long> after) {
        List<AlarmRuleField> removed = ruleFieldRepository.findByAlarmRuleId(ruleId).stream()
                .filter(link -> before.contains(link.getFieldDefinitionId())
                        && !after.contains(link.getFieldDefinitionId()))
                .toList();
        if (!removed.isEmpty()) {
            for (AlarmRuleField link : removed) {
                ruleFieldRepository.delete(link);
            }
            ruleFieldRepository.flush();
        }
        for (Long fieldId : after) {
            if (!before.contains(fieldId)) {
                ruleFieldRepository.save(new AlarmRuleField(ruleId, fieldId));
            }
        }
    }

    /**
     * The parameters of a specific rule, each one checked: it exists, it is on, it can carry a
     * severity, and no OTHER rule lists it.
     *
     * @param ruleId the rule being edited, whose own parameters are not «taken»; null on create
     */
    private Set<Long> validatedFields(Collection<Long> requested, Long ruleId) {
        Set<Long> ids = new LinkedHashSet<>();
        if (requested != null) {
            requested.stream().filter(Objects::nonNull).forEach(ids::add);
        }
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("دست‌کم یک پارامتر برای این قاعده انتخاب کنید.");
        }
        if (ids.size() > MAX_FIELDS_PER_RULE) {
            throw new IllegalArgumentException("یک قاعده حداکثر " + MAX_FIELDS_PER_RULE
                    + " پارامتر می‌گیرد؛ برای همه پارامترها از قاعده عمومی استفاده کنید.");
        }
        Map<Long, FieldDefinition> fields = new LinkedHashMap<>();
        fieldDefinitionRepository.findAllById(ids).forEach(f -> fields.put(f.getId(), f));
        Map<Long, AlarmRule> taken = ruleByField();
        for (Long id : ids) {
            FieldDefinition field = fields.get(id);
            if (field == null) {
                throw new IllegalArgumentException("یکی از پارامترهای انتخاب‌شده پیدا نشد.");
            }
            String label = field.getLabel() != null ? field.getLabel() : field.getKey();
            AlarmRule owner = taken.get(id);
            boolean alreadyHere = owner != null && owner.getId().equals(ruleId);
            // A parameter switched off after it was put in this rule may stay: it reads nothing,
            // so it raises nothing, and refusing it would make the rule uneditable until somebody
            // found and unticked it. Only ADDING a switched-off parameter is refused.
            if (field.isDeleted() && !alreadyHere) {
                throw new IllegalArgumentException("پارامتر «" + label + "» غیرفعال است و قرائتی نمی‌گیرد.");
            }
            if (!ALARMABLE_TYPES.contains(field.getDataType())) {
                throw new IllegalArgumentException("پارامتر «" + label + "» شدت ندارد؛ فقط پارامترهای "
                        + "عددی، انتخابی و چندانتخابی می‌توانند آلارم بدهند.");
            }
            if (owner != null && !alreadyHere) {
                throw new IllegalArgumentException("پارامتر «" + label + "» در قاعده «" + owner.getName()
                        + "» است؛ هر پارامتر فقط در یک قاعده می‌آید. اول از آن قاعده برش دارید.");
            }
        }
        return ids;
    }

    private String derivedName(Set<Long> fieldIds) {
        FieldDefinition first = fieldDefinitionRepository.findById(fieldIds.iterator().next()).orElse(null);
        String label = first == null ? "پارامتر" : (first.getLabel() != null ? first.getLabel() : first.getKey());
        return fieldIds.size() == 1 ? label : label + " و " + (fieldIds.size() - 1) + " پارامتر دیگر";
    }

    private static String nameOr(String requested, String fallback) {
        String trimmed = requested == null ? "" : requested.trim();
        String name = trimmed.isEmpty() ? fallback : trimmed;
        return name.length() <= MAX_NAME ? name : name.substring(0, MAX_NAME);
    }

    private static AlarmRuleScope parseScope(String raw) {
        if (raw != null && raw.trim().equalsIgnoreCase(AlarmRuleScope.ALL_FIELDS.name())) {
            return AlarmRuleScope.ALL_FIELDS;
        }
        if (raw != null && raw.trim().equalsIgnoreCase(AlarmRuleScope.ASSET_FIELDS.name())) {
            return AlarmRuleScope.ASSET_FIELDS;
        }
        if (raw == null || raw.isBlank() || raw.trim().equalsIgnoreCase(AlarmRuleScope.FIELDS.name())) {
            return AlarmRuleScope.FIELDS;
        }
        throw new IllegalArgumentException("نوع قاعده نامعتبر است.");
    }

    private static void apply(AlarmRule rule, RuleForm form) {
        FieldValidationSeverity trigger = parseTrigger(form.triggerSeverity());
        int consecutive = bounded(form.consecutiveReadings(), 1, "تعداد قرائت پیاپی");
        int clearAfter = bounded(form.clearAfterReadings(), 1, "تعداد قرائت عادی برای رفع");
        Integer window = form.windowDays();
        if (window != null && (window < 1 || window > 365)) {
            throw new IllegalArgumentException("بازه زمانی باید بین ۱ تا ۳۶۵ روز باشد، یا خالی بماند.");
        }
        AlarmPriority priority = AlarmPriority.fromNullable(form.priority());
        if (priority == null) {
            throw new IllegalArgumentException("اولویت آلارم را انتخاب کنید.");
        }
        String action = AlarmLifecycle.trim(form.expectedAction());
        if (action == null) {
            // ISA-18.2: an alarm with no defined response is not an alarm.
            throw new IllegalArgumentException("اقدام مورد انتظار را بنویسید — آلارمی که پاسخ "
                    + "تعریف‌شده ندارد، فقط مزاحمت است.");
        }
        rule.setTriggerSeverity(trigger);
        rule.setConsecutiveReadings(consecutive);
        rule.setClearAfterReadings(clearAfter);
        rule.setWindowDays(window);
        rule.setPriority(priority);
        rule.setExpectedAction(action);
        rule.setActive(form.active());
    }

    private static FieldValidationSeverity parseTrigger(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (FieldValidationSeverity.WARNING.name().equalsIgnoreCase(value)) {
            return FieldValidationSeverity.WARNING;
        }
        if (FieldValidationSeverity.DANGER.name().equalsIgnoreCase(value)) {
            return FieldValidationSeverity.DANGER;
        }
        throw new IllegalArgumentException("شدت آغازگر باید «هشدار یا بدتر» یا «خطر» باشد.");
    }

    private static int bounded(Integer value, int fallback, String label) {
        int resolved = value == null ? fallback : value;
        if (resolved < 1 || resolved > 20) {
            throw new IllegalArgumentException(label + " باید بین ۱ تا ۲۰ باشد.");
        }
        return resolved;
    }
}
