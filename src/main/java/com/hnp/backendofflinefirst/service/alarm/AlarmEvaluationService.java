package com.hnp.backendofflinefirst.service.alarm;

import com.hnp.backendofflinefirst.domain.AlarmCloseReason;
import com.hnp.backendofflinefirst.domain.AlarmCondition;
import com.hnp.backendofflinefirst.domain.AlarmCondition.Reading;
import com.hnp.backendofflinefirst.domain.AlarmEventType;
import com.hnp.backendofflinefirst.domain.AlarmState;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AlarmRule;
import com.hnp.backendofflinefirst.entity.AlarmRuleAssetException;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormParameterReading;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import com.hnp.backendofflinefirst.repository.AlarmRuleAssetExceptionRepository;
import com.hnp.backendofflinefirst.repository.FormParameterReadingRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.service.LogSheetFieldDefinitionsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.hnp.backendofflinefirst.entity.LogSheetReadingDecision;
import com.hnp.backendofflinefirst.repository.LogSheetReadingDecisionRepository;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Re-judges the alarms of every asset on one round.
 *
 * <h2>Which rule governs a parameter (V18, V65)</h2>
 *
 * <p>For (asset, parameter): the asset's own {@code ASSET_FIELDS} rule that lists it; otherwise
 * nothing, when the asset follows only its own rules ({@code alarm_asset_settings}); otherwise the
 * {@code FIELDS} rule that lists it; otherwise the single {@code ALL_FIELDS} default rule, when it
 * is active. A listing rule governs <b>active or not</b>: switched off, it silences its parameters
 * rather than handing them on to the next level. Parameters are matched by definition id, which
 * survives flattening into a sub-class, against the round's own resolved definitions (the frozen
 * schema with the asset's band override): a parameter the round never asked about cannot raise an
 * alarm from it.
 *
 * <h2>A recomputation, never an increment</h2>
 *
 * <p>Nothing here adds one to a counter. Each evaluation reads the asset's finished readings and
 * decides what the alarm should look like now — so a round arriving out of order, a duplicated or
 * retried request, or a void and a restore all come out right with no special case.
 *
 * <h2>Only what can change is looked at</h2>
 *
 * <p>A default rule covers every parameter, and a round is 47 assets × 22 parameters (roadmap §20).
 * Asking the history of all of them on every completion would be a thousand queries per round. So
 * a pair (asset, parameter) is evaluated only when something about it can actually change:
 * <ul>
 *   <li><b>it has a live alarm</b> — any change to its readings may grow, escalate, clear or
 *       withdraw it (one query finds all of a round's live alarms);</li>
 *   <li><b>completed or restored, and this round's reading breaches</b> — a reading that does not
 *       breach can only break a run, never make one, wherever in time it lands;</li>
 *   <li><b>voided, and this round's reading was normal</b> — taking a normal reading out of the
 *       middle can join two runs into one long enough. Taking a breach out never raises.</li>
 * </ul>
 * This round's reading is judged from the stored verdict on its own entry, with no query. Breaches
 * are the minority of readings, so a round with nothing wrong costs two queries whatever its size.
 *
 * <h2>The unit is fixed when an alarm is raised</h2>
 *
 * <p>An asset read by two units' rounds would otherwise move between their queues every time the
 * other unit walked it — out of the queue of the supervisor who acknowledged it.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AlarmEvaluationService {

    /** Readings examined to raise: enough to find a run of 20 behind a long stretch of unanswered rounds. */
    static final int RAISE_HISTORY_LIMIT = 200;

    /**
     * Readings examined for a live alarm. An alarm open for years on a daily round exceeds it;
     * then the oldest are not counted, and withdrawal is never concluded from a truncated list.
     */
    static final int LIFETIME_HISTORY_LIMIT = 1000;

    private final LogSheetRepository logSheetRepository;
    private final LogSheetEntryRepository entryRepository;
    private final FormParameterReadingRepository formReadings;
    private final AlarmRuleService ruleService;
    private final AlarmRepository alarmRepository;
    private final AlarmRuleAssetExceptionRepository exceptionRepository;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final AlarmReadingHistory history;
    private final AlarmLifecycle lifecycle;
    private final AlarmWebhookOutbox webhookOutbox;
    private final LogSheetReadingDecisionRepository decisionRepository;

    /** As {@link #evaluateSheet(Long, String)} for a completed round. */
    @Transactional
    public void evaluateSheet(Long logSheetId) {
        evaluateSheet(logSheetId, "COMPLETED");
    }

    /**
     * Re-judges what this round can have changed.
     *
     * @param reason {@code COMPLETED}, {@code RESTORED}, {@code REPLACED} or {@code VOIDED} — decides
     *               which readings of this round can still change an alarm (class comment)
     */
    @Transactional
    public void evaluateSheet(Long logSheetId, String reason) {
        LogSheet sheet = logSheetRepository.findById(logSheetId).orElse(null);
        if (sheet == null) {
            return;
        }
        List<LogSheetEntry> entries = entryRepository.findByLogSheetId(logSheetId);
        Set<Long> assetIds = new LinkedHashSet<>();
        for (LogSheetEntry entry : entries) {
            if (entry.getAssetId() != null) {
                assetIds.add(entry.getAssetId());
            }
        }
        if (assetIds.isEmpty()) {
            return;
        }

        Map<String, Alarm> liveByPair = new HashMap<>();
        for (Alarm alarm : alarmRepository.findLiveForAssets(assetIds)) {
            liveByPair.put(pair(alarm.getAssetId(), alarm.getFieldDefinitionId()), alarm);
        }
        AlarmGovernance governance = AlarmGovernance.of(ruleService.all(), ruleService.ownRulesOnlyAssets(assetIds));
        if (governance.isEmpty() && liveByPair.isEmpty()) {
            return; // no rule and nothing live: nothing this round can change
        }

        boolean voided = "VOIDED".equals(reason);
        Map<Long, LogSheet> sheetCache = new HashMap<>();
        sheetCache.put(sheet.getId(), sheet);
        Map<String, AlarmRuleAssetException> exceptions = exceptionsFor(assetIds);
        Set<String> done = new LinkedHashSet<>();
        long now = System.currentTimeMillis();
        // A normal reading a supervisor replaced or rejected may have been all that kept two breaches
        // apart, so on those assets the reading that stands now does not say whether an alarm is due.
        Set<Long> decided = "REPLACED".equals(reason) ? decisionRepository.findByLogSheetIdOrderByIdDesc(logSheetId)
                .stream().map(LogSheetReadingDecision::getLogSheetEntryId).collect(Collectors.toSet()) : Set.of();

        for (LogSheetEntry entry : entries) {
            if (entry.getAssetId() == null) {
                continue;
            }
            for (FieldDefinition definition : fieldDefinitionsService.resolveForEntry(sheet, entry)) {
                if (definition == null || definition.getId() == null || definition.isDeleted()) {
                    continue;
                }
                String key = pair(entry.getAssetId(), definition.getId());
                if (!done.add(key)) {
                    continue;
                }
                Alarm live = liveByPair.get(key);
                AlarmRule rule = governance.ruleFor(entry.getAssetId(), definition);
                if (live != null) {
                    boolean stricter = !voided && isStricter(rule, live) && takeStricterRule(live, rule,
                            thisRoundsReading(entry, definition.getKey(), sheetCache), exceptions);
                    reconcile(live, logSheetId, null, stricter, now);
                    continue;
                }
                if (rule == null) {
                    continue;
                }
                FieldValidationSeverity reading = thisRoundsReading(entry, definition.getKey(), sheetCache);
                boolean canRaise = decided.contains(entry.getId()) || (voided
                        ? reading != null && !AlarmCondition.breaches(reading, rule.getTriggerSeverity())
                        : AlarmCondition.breaches(reading, rule.getTriggerSeverity()));
                if (canRaise) {
                    raiseIfMet(rule, entry, definition, now, exceptions);
                }
            }
        }
    }

    private FieldValidationSeverity thisRoundsReading(LogSheetEntry entry, String key,
                                                      Map<Long, LogSheet> sheetCache) {
        Object raw = entry.getFormData() == null ? null : entry.getFormData().get(key);
        return AlarmReadingHistory.isAnswered(raw) ? history.severityOf(entry, key, sheetCache) : null;
    }

    private Map<String, AlarmRuleAssetException> exceptionsFor(Set<Long> assetIds) {
        Map<String, AlarmRuleAssetException> out = new HashMap<>();
        if (assetIds == null || assetIds.isEmpty()) {
            return out;
        }
        for (AlarmRuleAssetException exception : exceptionRepository.findByAssetIdIn(assetIds)) {
            out.put(pair(exception.getAssetId(), exception.getFieldDefinitionId()), exception);
        }
        return out;
    }

    private static String pair(Long assetId, Long fieldDefinitionId) {
        return assetId + ":" + fieldDefinitionId;
    }

    private void raiseIfMet(AlarmRule rule, LogSheetEntry entry, FieldDefinition definition, long now,
                            Map<String, AlarmRuleAssetException> exceptions) {
        Long assetId = entry.getAssetId();
        int consecutive = ruleService.consecutiveFor(rule, assetId, definition.getId(), exceptions);
        int clearAfter = ruleService.clearAfterFor(rule, assetId, definition.getId(), exceptions);
        Long watermark = alarmRepository.consumedWatermark(assetId, definition.getId());
        List<Reading> readings = history.readings(assetId, definition.getKey(),
                watermark == null ? Long.MIN_VALUE : watermark, RAISE_HISTORY_LIMIT);

        List<Reading> run = AlarmCondition.leadingBreachRun(
                readings, rule.getTriggerSeverity(), rule.getWindowDays());
        Reading metBy = AlarmCondition.conditionMetBy(run, consecutive);
        if (metBy == null) {
            return;
        }
        Reading newest = run.get(0);
        Reading oldest = run.get(run.size() - 1);

        Alarm alarm = new Alarm();
        alarm.setAssetId(assetId);
        alarm.setFieldDefinitionId(definition.getId());
        alarm.setFieldKey(definition.getKey());
        alarm.setFieldLabel(definition.getLabel());
        alarm.setFieldUnit(definition.getUnit());
        alarm.setAssetName(entry.getAssetName());
        alarm.setOperationalUnitId(newest.unitId());
        pointAtNewest(alarm, newest);
        alarm.setState(AlarmState.OPEN);
        alarm.setSeverity(AlarmCondition.worst(run));
        takeTerms(alarm, rule, consecutive, clearAfter);
        alarm.setOccurrenceCount(run.size());
        alarm.setConditionMetAt(metBy.readAt());
        alarm.setFirstReadingAt(oldest.readAt());
        alarm.setLastReadingAt(newest.readAt());
        alarm.setLastValue(newest.value());
        alarm.setCreatedAt(now);
        alarm.setUpdatedAt(now);
        // Flushed here so a lost race with another evaluator surfaces as the unique-index
        // violation inside THIS transaction, which is then retried from the queue and finds the
        // winner's alarm live.
        alarm = alarmRepository.saveAndFlush(alarm);

        lifecycle.recordReading(alarm, AlarmEventType.RAISED, newest, newest.severity(),
                run.size() + " قرائت پیاپی — " + rule.getName(), now, true);
        webhookOutbox.enqueue(alarm, AlarmWebhookOutbox.EVENT_RAISED, run, now);
        log.info("Alarm {} raised: rule {}, asset {}, field {}, {} x {}", alarm.getId(), rule.getId(),
                assetId, definition.getId(), run.size(), alarm.getSeverity());
    }

    /** Freezes the rule's terms onto the alarm. */
    private static void takeTerms(Alarm alarm, AlarmRule rule, int consecutive, int clearAfter) {
        alarm.setAlarmRuleId(rule.getId());
        alarm.setPriority(rule.getPriority());
        alarm.setTriggerSeverity(rule.getTriggerSeverity());
        alarm.setConsecutiveReadings(consecutive);
        alarm.setClearAfterReadings(clearAfter);
        alarm.setExpectedAction(rule.getExpectedAction());
    }

    private static boolean isStricter(AlarmRule rule, Alarm live) {
        return rule != null && rule.getTriggerSeverity().ordinal() < live.getTriggerSeverity().ordinal();
    }

    /**
     * Moves a live alarm under the stricter rule that governs its parameter now, once that rule
     * would raise an alarm by itself. There is one live alarm per (asset, parameter), so an alarm
     * raised for {@code DANGER} and never closed would otherwise hide every {@code WARNING} the
     * plant has since asked to hear about: the old terms call it normal, and a second alarm cannot
     * be raised beside it.
     *
     * <p>Only towards a stricter trigger. A rule that became looser leaves the live alarm alone.
     */
    private boolean takeStricterRule(Alarm live, AlarmRule rule, FieldValidationSeverity reading,
                                     Map<String, AlarmRuleAssetException> exceptions) {
        if (!AlarmCondition.breaches(reading, rule.getTriggerSeverity())) {
            return false;
        }
        int consecutive = ruleService.consecutiveFor(rule, live.getAssetId(), live.getFieldDefinitionId(), exceptions);
        Long watermark = alarmRepository.consumedWatermark(live.getAssetId(), live.getFieldDefinitionId());
        List<Reading> run = AlarmCondition.leadingBreachRun(
                history.readings(live.getAssetId(), live.getFieldKey(),
                        watermark == null ? Long.MIN_VALUE : watermark, RAISE_HISTORY_LIMIT),
                rule.getTriggerSeverity(), rule.getWindowDays());
        if (AlarmCondition.conditionMetBy(run, consecutive) == null) {
            return false;
        }
        log.info("Alarm {} now follows rule {}: trigger {} instead of {}", live.getId(), rule.getId(),
                rule.getTriggerSeverity(), live.getTriggerSeverity());
        takeTerms(live, rule, consecutive,
                ruleService.clearAfterFor(rule, live.getAssetId(), live.getFieldDefinitionId(), exceptions));
        return true;
    }

    /** @param stricter the alarm has just taken a stricter rule; its history says so on this reading */
    private void reconcile(Alarm alarm, Long triggeringSheetId, Long triggeringSubmissionId, boolean stricter, long now) {
        List<Reading> readings = history.readings(alarm.getAssetId(), alarm.getFieldKey(),
                alarm.getFirstReadingAt() - 1, LIFETIME_HISTORY_LIMIT);
        boolean truncated = readings.size() >= LIFETIME_HISTORY_LIMIT;
        FieldValidationSeverity trigger = alarm.getTriggerSeverity();
        List<Reading> breaching = AlarmCondition.breaching(readings, trigger);

        if (breaching.isEmpty()) {
            if (!truncated) {
                lifecycle.close(alarm, AlarmCloseReason.EVIDENCE_WITHDRAWN, null, null, now);
                alarmRepository.save(alarm);
            }
            return;
        }

        Reading newest = breaching.get(0);
        Reading fromTrigger = readings.stream()
                .filter(r -> (triggeringSheetId != null && Objects.equals(r.logSheetId(), triggeringSheetId))
                        || (triggeringSubmissionId != null && Objects.equals(r.formSubmissionId(), triggeringSubmissionId)))
                .findFirst().orElse(null);
        boolean breachedAgain = fromTrigger != null && AlarmCondition.breaches(fromTrigger.severity(), trigger)
                && breaching.size() > alarm.getOccurrenceCount();
        boolean escalated = false;
        if (breachedAgain) {
            lifecycle.recordReading(alarm, AlarmEventType.OCCURRED, fromTrigger, fromTrigger.severity(),
                    stricter ? "از این قرائت با شرط فعلی قاعده سنجیده می‌شود: هشدار یا بدتر" : null, now, true);
        }

        alarm.setOccurrenceCount(breaching.size());
        alarm.setFirstReadingAt(breaching.get(breaching.size() - 1).readAt());
        alarm.setLastReadingAt(newest.readAt());
        alarm.setLastValue(newest.value());
        pointAtNewest(alarm, newest);

        FieldValidationSeverity worst = AlarmCondition.worst(breaching);
        if (worst.ordinal() > alarm.getSeverity().ordinal()) {
            alarm.setSeverity(worst);
            if (alarm.getState() == AlarmState.ACKNOWLEDGED) {
                // An acknowledgement of a warning is not an acknowledgement of a danger.
                alarm.setState(AlarmState.OPEN);
                alarm.setAcknowledgedAt(null);
                alarm.setAcknowledgedByUserId(null);
                alarm.setAckComment(null);
            }
            lifecycle.recordReading(alarm, AlarmEventType.ESCALATED, newest, worst, null, now, true);
            webhookOutbox.enqueue(alarm, AlarmWebhookOutbox.EVENT_ESCALATED, breaching, now);
            escalated = true;
        } else if (worst.ordinal() < alarm.getSeverity().ordinal()) {
            alarm.setSeverity(worst);
            lifecycle.record(alarm, AlarmEventType.DEESCALATED, null, null, worst, null, null, now);
        }

        List<Reading> normals = AlarmCondition.leadingNormalRun(readings, trigger);
        Reading clearedBy = AlarmCondition.clearedBy(normals, alarm.getClearAfterReadings());
        if (clearedBy != null) {
            if (alarm.getReturnedToNormalAt() == null) {
                alarm.setReturnedToNormalAt(clearedBy.readAt());
                lifecycle.recordReading(alarm, AlarmEventType.RETURNED_TO_NORMAL, clearedBy, clearedBy.severity(),
                        null, now, false);
            }
            if (alarm.getState() == AlarmState.ACKNOWLEDGED) {
                lifecycle.close(alarm, AlarmCloseReason.RETURNED_TO_NORMAL, null, null, now);
            }
        } else if (alarm.getReturnedToNormalAt() != null) {
            alarm.setReturnedToNormalAt(null);
            lifecycle.recordReading(alarm, AlarmEventType.REACTIVATED, newest, newest.severity(), null, now, true);
        }

        // One notice per reading: a rise in severity has already said it. A late round older than
        // the readings that cleared the alarm says nothing about the machine now, so it is
        // recorded and not sent — the same reason such a round would not raise an alarm.
        if (breachedAgain && !escalated && clearedBy == null) {
            webhookOutbox.enqueue(alarm, AlarmWebhookOutbox.EVENT_REPEATED, breaching, now);
        }

        alarm.setUpdatedAt(now);
        alarmRepository.save(alarm);
    }

    /**
     * Re-judges the asset-parameter pairs this filing sampled. Inactive rows still name the
     * pairs, so a void or a reopen can withdraw an alarm, and they are not themselves readings.
     */
    @Transactional
    public void evaluateForm(Long formSubmissionId, String reason) {
        if (formSubmissionId == null) {
            return;
        }
        List<FormParameterReading> samples = formReadings.findByFormSubmissionId(formSubmissionId);
        if (samples.isEmpty()) {
            return;
        }
        Map<String, FormParameterReading> byPair = new HashMap<>();
        for (FormParameterReading sample : samples) {
            byPair.putIfAbsent(pair(sample.getAssetId(), sample.getFieldDefinitionId()), sample);
        }
        Map<String, Alarm> liveByPair = new HashMap<>();
        for (Alarm alarm : alarmRepository.findLiveForAssets(
                byPair.values().stream().map(FormParameterReading::getAssetId).collect(java.util.stream.Collectors.toSet()))) {
            liveByPair.put(pair(alarm.getAssetId(), alarm.getFieldDefinitionId()), alarm);
        }
        Set<Long> sampledAssets = byPair.values().stream().map(FormParameterReading::getAssetId)
                .filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        AlarmGovernance governance = AlarmGovernance.of(ruleService.all(), ruleService.ownRulesOnlyAssets(sampledAssets));
        Map<String, AlarmRuleAssetException> exceptions = exceptionsFor(sampledAssets);
        boolean withdrawn = !"COMPLETED".equals(reason);
        long now = System.currentTimeMillis();
        for (FormParameterReading sample : byPair.values()) {
            Alarm live = liveByPair.get(pair(sample.getAssetId(), sample.getFieldDefinitionId()));
            boolean counts = !withdrawn && sample.isActive();
            AlarmRule rule = governance.ruleFor(sample.getAssetId(), sample.getFieldDefinitionId(), sample.getDataType());
            if (live != null) {
                boolean stricter = counts && isStricter(rule, live)
                        && takeStricterRule(live, rule, severity(sample.getSeverity()), exceptions);
                reconcile(live, null, formSubmissionId, stricter, now);
                continue;
            }
            if (!counts || rule == null) {
                continue;
            }
            FieldValidationSeverity reading = severity(sample.getSeverity());
            if (AlarmCondition.breaches(reading, rule.getTriggerSeverity())) {
                raiseFromSample(rule, sample, now, exceptions);
            }
        }
    }

    private void raiseFromSample(AlarmRule rule, FormParameterReading sample, long now,
                                  Map<String, AlarmRuleAssetException> exceptions) {
        int consecutive = ruleService.consecutiveFor(
                rule, sample.getAssetId(), sample.getFieldDefinitionId(), exceptions);
        int clearAfter = ruleService.clearAfterFor(
                rule, sample.getAssetId(), sample.getFieldDefinitionId(), exceptions);
        Long watermark = alarmRepository.consumedWatermark(sample.getAssetId(), sample.getFieldDefinitionId());
        List<Reading> readings = history.readings(sample.getAssetId(), sample.getFieldKey(),
                watermark == null ? Long.MIN_VALUE : watermark, RAISE_HISTORY_LIMIT);
        List<Reading> run = AlarmCondition.leadingBreachRun(
                readings, rule.getTriggerSeverity(), rule.getWindowDays());
        Reading metBy = AlarmCondition.conditionMetBy(run, consecutive);
        if (metBy == null) {
            return;
        }
        Reading newest = run.get(0);
        Reading oldest = run.get(run.size() - 1);
        Alarm alarm = new Alarm();
        alarm.setAssetId(sample.getAssetId());
        alarm.setFieldDefinitionId(sample.getFieldDefinitionId());
        alarm.setFieldKey(sample.getFieldKey());
        alarm.setFieldLabel(sample.getFieldLabel());
        alarm.setFieldUnit(sample.getFieldUnit());
        alarm.setAssetName(sample.getAssetName());
        alarm.setOperationalUnitId(newest.unitId());
        pointAtNewest(alarm, newest);
        alarm.setState(AlarmState.OPEN);
        alarm.setSeverity(AlarmCondition.worst(run));
        takeTerms(alarm, rule, consecutive, clearAfter);
        alarm.setOccurrenceCount(run.size());
        alarm.setConditionMetAt(metBy.readAt());
        alarm.setFirstReadingAt(oldest.readAt());
        alarm.setLastReadingAt(newest.readAt());
        alarm.setLastValue(newest.value());
        alarm.setCreatedAt(now);
        alarm.setUpdatedAt(now);
        alarm = alarmRepository.saveAndFlush(alarm);
        lifecycle.recordReading(alarm, AlarmEventType.RAISED, newest, newest.severity(),
                run.size() + " قرائت پیاپی — " + rule.getName(), now, true);
        webhookOutbox.enqueue(alarm, AlarmWebhookOutbox.EVENT_RAISED, run, now);
        log.info("Alarm {} raised from form {}: rule {}, asset {}, field {}", alarm.getId(),
                sample.getFormSubmissionId(), rule.getId(), sample.getAssetId(), sample.getFieldDefinitionId());
    }

    private static void pointAtNewest(Alarm alarm, Reading newest) {
        if (newest.formSubmissionId() != null) {
            alarm.setFormSubmissionId(newest.formSubmissionId());
            alarm.setLogSheetId(null);
        } else {
            alarm.setLogSheetId(newest.logSheetId());
            alarm.setFormSubmissionId(null);
        }
        alarm.setLastBreachCause(com.hnp.backendofflinefirst.domain.ReadingBreachCause.stored(newest.breachCause()));
    }

    private static FieldValidationSeverity severity(String stored) {
        if (stored == null || stored.isBlank()) {
            return FieldValidationSeverity.OK;
        }
        try {
            return FieldValidationSeverity.valueOf(stored);
        } catch (IllegalArgumentException ex) {
            return FieldValidationSeverity.OK;
        }
    }
}
