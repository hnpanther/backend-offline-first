package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.LookupValues;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedEventType;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedMapping;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.domain.NeedUnitRole;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeedEvent;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedEventRepository;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import java.util.Map;
import java.util.Set;

/**
 * Maintenance needs (V58): work an operator reports on an asset through a field form, tracked
 * {@code OPEN → IN_PROGRESS → DONE}, or {@code CANCELLED}.
 *
 * <h2>Raised by the filing, in its transaction</h2>
 * <p>No second offline path: a need is raised when a filing of a form with a mapping is accepted
 * ({@code SUBMITTED} or {@code APPROVED}), from the filing's own frozen fields, one per (filing,
 * type) — the unique index makes an at-least-once resubmission harmless. A filing that names no
 * known asset (a code still awaiting identification) raises nothing.
 *
 * <h2>What a withdrawn filing does</h2>
 * <p>A void, or a reopen that drops a type, closes only the needs nobody has started — as
 * {@code SOURCE_WITHDRAWN}, the one close the system makes. Work already started or finished was
 * real whatever happened to the paper. Restoring the filing re-opens exactly the needs it closed.
 * A need still {@code OPEN} follows the latest version of its filing (asset, priority, text).
 *
 * <h2>Scope</h2>
 * <p>{@link AssetMaintenanceNeed#getUnits()} is the one answer to who reaches a need (V92). An owner sees
 * and moves it; the unit that reported it to another one sees it and moves nothing. The form's mapping says
 * whose work it is ({@link com.hnp.backendofflinefirst.domain.NeedDestination}); a need from an alarm
 * belongs to the alarm's unit. Work a person has started stays where it is.
 */
@Service
@RequiredArgsConstructor
public class MaintenanceNeedService {

    public static final int MAX_NOTE = 1000;
    /** Why the unit that reported a need may not move it or send it out. */
    public static final String NOT_OWNER = "این نیاز را واحد شما گزارش کرده است؛ انجام آن با واحد مسئول است.";
    private static final int MAX_SIMILAR = 20;
    private static final int MAX_DESCRIPTION = 2000;
    private static final int MAX_LABEL = 255;

    /** What a person may do to a need. */
    public enum Action { START, DONE, CANCEL }

    private final AssetMaintenanceNeedRepository needRepository;
    private final AssetMaintenanceNeedEventRepository eventRepository;
    private final FormDefinitionRepository formDefinitionRepository;
    private final FormFieldService formFieldService;
    private final com.hnp.backendofflinefirst.repository.FormSubmissionRepository submissionRepository;
    private final AssetEntryRepository assetEntryRepository;
    private final AssetAccessService assetAccessService;
    private final AssetConditionService conditionService;
    private final com.hnp.backendofflinefirst.service.alarm.AlarmService alarmService;
    private final com.hnp.backendofflinefirst.service.alarm.AlarmLifecycle alarmLifecycle;
    private final AppSettingsService appSettingsService;
    private final com.hnp.backendofflinefirst.repository.LookupListRepository lookupListRepository;
    private final com.hnp.backendofflinefirst.repository.LookupItemRepository lookupItemRepository;

    /** How many types the alarm page offers from the configured list. */
    public static final int MAX_TYPE_OPTIONS = 500;

    /** One type a need raised from an alarm may take. */
    public record NeedTypeOption(String code, String label) {
    }

    /** One need a filing asks for. */
    record Wanted(String code, String label, Long assetId, MaintenanceNeedPriority priority, String description,
                  com.hnp.backendofflinefirst.domain.NeedDestination destination, Long chosenUnitId) {
    }

    // ------------------------------------------------------------------ from a filing

    /** Bring the needs of one filing in line with its current status and answers. */
    @Transactional
    public void syncFromFiling(FormSubmission submission) {
        if (submission == null || submission.getId() == null) {
            return;
        }
        // SUBMITTED or APPROVED — or APPROVED alone for a form that requires approval (V74).
        boolean accepted = com.hnp.backendofflinefirst.domain.FormApprovalPolicy.accepted(submission);
        List<AssetMaintenanceNeed> existing = needRepository.findByFormSubmissionId(submission.getId());
        Map<String, Wanted> wanted = accepted ? wanted(submission) : Map.of();
        if (existing.isEmpty() && wanted.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        Set<Long> touched = new LinkedHashSet<>();
        Map<String, AssetMaintenanceNeed> byCode = new LinkedHashMap<>();
        for (AssetMaintenanceNeed need : existing) {
            byCode.put(need.getNeedTypeCode(), need);
        }
        Map<Long, AssetEntry> assets = assets(wanted.values());
        // One answer for the filing: every need it raises is about the same equipment.
        List<Long> owners = wanted.isEmpty() ? List.of() : owners(wanted.values().iterator().next(), submission);
        for (Wanted want : wanted.values()) {
            AssetEntry asset = assets.get(want.assetId());
            if (asset == null) {
                continue;
            }
            AssetMaintenanceNeed need = byCode.remove(want.code());
            if (need == null) {
                need = new AssetMaintenanceNeed();
                need.setFormSubmissionId(submission.getId());
                need.setFormDefinitionId(submission.getFormDefinitionId());
                need.setNeedTypeCode(want.code());
                need.setState(MaintenanceNeedState.OPEN);
                need.setRaisedByUserId(submission.getReportedByUserId());
                need.setRaisedAt(now);
                need.setCreatedAt(now);
                apply(need, want, asset, owners, submission);
                need.setUpdatedAt(now);
                need = needRepository.save(need);
                event(need, MaintenanceNeedEventType.RAISED, null, null, null, now);
                touched.add(need.getAssetId());
            } else if (need.getState() == MaintenanceNeedState.OPEN) {
                // Both the asset it named and the one it names now: a reopened filing may have
                // corrected which pump the work is on.
                touched.add(need.getAssetId());
                apply(need, want, asset, owners, submission);
                need.setUpdatedAt(now);
                needRepository.save(need);
                touched.add(need.getAssetId());
            } else if (AssetMaintenanceNeed.CLOSE_SOURCE_WITHDRAWN.equals(need.getCloseReason())) {
                apply(need, want, asset, owners, submission);
                need.setState(MaintenanceNeedState.OPEN);
                need.setClosedAt(null);
                need.setClosedByUserId(null);
                need.setCloseReason(null);
                need.setCloseNote(null);
                need.setCloseNoteShared(false);
                need.setUpdatedAt(now);
                needRepository.save(need);
                event(need, MaintenanceNeedEventType.SOURCE_RESTORED, MaintenanceNeedState.CANCELLED, null, null, now);
                touched.add(need.getAssetId());
            }
            // Started, finished or cancelled by a person: the work stands as it is.
        }
        for (AssetMaintenanceNeed left : byCode.values()) {
            if (left.getState() != MaintenanceNeedState.OPEN) {
                continue;
            }
            left.setState(MaintenanceNeedState.CANCELLED);
            left.setCloseReason(AssetMaintenanceNeed.CLOSE_SOURCE_WITHDRAWN);
            left.setClosedAt(now);
            left.setClosedByUserId(null);
            left.setUpdatedAt(now);
            needRepository.save(left);
            event(left, MaintenanceNeedEventType.SOURCE_WITHDRAWN, MaintenanceNeedState.OPEN, null, null, now);
            touched.add(left.getAssetId());
        }
        conditionService.requestRefresh(touched);
    }

    /** The units whose work it is, by the form's setting; the filing's own unit when that names none. */
    private List<Long> owners(Wanted want, FormSubmission submission) {
        List<Long> owners = switch (want.destination()) {
            case FILING_UNIT -> List.of();
            case ASSET_UNIT -> assetEntryRepository.findOwningUnitIds(want.assetId());
            case FORM_UNIT -> want.chosenUnitId() != null ? List.of(want.chosenUnitId())
                    : assetEntryRepository.findOwningUnitIds(want.assetId());
        };
        return !owners.isEmpty() ? owners
                : submission.getReporterUnitId() == null ? List.of() : List.of(submission.getReporterUnitId());
    }

    private void apply(AssetMaintenanceNeed need, Wanted want, AssetEntry asset, List<Long> owners, FormSubmission submission) {
        need.setAssetId(asset.getId());
        need.setAssetCode(asset.getAssetCode());
        need.setAssetName(asset.getAssetNameFa() != null && !asset.getAssetNameFa().isBlank()
                ? asset.getAssetNameFa() : asset.getAssetName());
        need.setNeedTypeLabel(want.label());
        need.setPriority(want.priority());
        need.setDescription(want.description());
        need.assignUnits(owners, submission.getReporterUnitId());
    }

    /** The needs a filing's answers ask for, keyed by type code; empty when the form raises none. */
    Map<String, Wanted> wanted(FormSubmission submission) {
        FormDefinition form = submission.getFormDefinitionId() == null ? null
                : formDefinitionRepository.findById(submission.getFormDefinitionId()).orElse(null);
        MaintenanceNeedMapping mapping = form == null ? null : MaintenanceNeedMapping.parse(form.getMaintenanceNeedMapping());
        if (mapping == null) {
            return Map.of();
        }
        List<FieldDefinition> fields = formFieldService.resolveForSubmission(submission);
        Map<String, Object> answers = submission.getFormData() == null ? Map.of() : submission.getFormData();
        FieldDefinition assetField = MaintenanceNeedMapping.find(fields, mapping.assetField());
        FieldDefinition typeField = MaintenanceNeedMapping.find(fields, mapping.typeField());
        if (assetField == null || typeField == null || !AssetValues.TYPE.equals(assetField.getDataType())) {
            return Map.of(); // the filing was frozen before the mapping's fields existed
        }
        Long assetId = AssetValues.parse(answers.get(assetField.getKey())).assetId();
        if (assetId == null) {
            return Map.of();
        }
        MaintenanceNeedPriority priority = MaintenanceNeedPriority.fromAnswer(
                answerText(fields, mapping.priorityField(), answers));
        String description = limit(answerText(fields, mapping.descriptionField(), answers), MAX_DESCRIPTION);
        FieldDefinition unitField = MaintenanceNeedMapping.find(fields, mapping.unitField());
        Long chosenUnit = unitField == null ? null : com.hnp.backendofflinefirst.domain.UnitValues.idOf(answers.get(unitField.getKey()));
        Map<String, Wanted> wanted = new LinkedHashMap<>();
        for (String[] choice : choices(typeField, answers.get(typeField.getKey()))) {
            String code = limit(choice[0], 120);
            String label = limit(choice[1] == null ? choice[0] : choice[1], MAX_LABEL);
            wanted.putIfAbsent(code, new Wanted(code, label, assetId, priority, description,
                    mapping.destination(), chosenUnit));
        }
        return wanted;
    }

    /** {@code [code, label]} pairs of a type answer: one for a single choice, several for a multi. */
    static List<String[]> choices(FieldDefinition field, Object value) {
        List<String[]> out = new ArrayList<>();
        if (value == null) {
            return out;
        }
        if (LookupValues.isLookupField(field.getDataType())) {
            for (Map<String, Object> element : LookupValues.storedChoices(value)) {
                String code = text(element.get(LookupValues.KEY_CODE));
                if (code != null) {
                    out.add(new String[] {code, text(element.get(LookupValues.KEY_LABEL))});
                }
            }
            return out;
        }
        Collection<?> items = value instanceof Collection<?> many ? many : List.of(value);
        for (Object item : items) {
            String text = text(item);
            if (text != null) {
                out.add(new String[] {text, text});
            }
        }
        return out;
    }

    private static String answerText(List<FieldDefinition> fields, String key, Map<String, Object> answers) {
        if (key == null) {
            return null;
        }
        FieldDefinition field = MaintenanceNeedMapping.find(fields, key);
        if (field == null) {
            return null;
        }
        Object value = answers.get(field.getKey());
        if (LookupValues.isLookupField(field.getDataType())) {
            List<String[]> picked = choices(field, value);
            return picked.isEmpty() ? null : (picked.getFirst()[1] != null ? picked.getFirst()[1] : picked.getFirst()[0]);
        }
        return text(value);
    }

    private Map<Long, AssetEntry> assets(Collection<Wanted> wanted) {
        Set<Long> ids = new LinkedHashSet<>();
        wanted.forEach(want -> ids.add(want.assetId()));
        Map<Long, AssetEntry> found = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            assetEntryRepository.findAllById(ids).forEach(asset -> found.put(asset.getId(), asset));
        }
        return found;
    }

    // ------------------------------------------------------------------ from an alarm (V67)

    /**
     * Raise a maintenance need from an alarm — a person's decision, never the system's.
     *
     * <ul>
     *   <li>The actor must see the alarm ({@code AlarmService.requireVisible}); the need belongs to
     *       the alarm's unit, so exactly the people who saw the alarm see and move it.</li>
     *   <li>The type comes from the configured reference list when there is one (an active item,
     *       its label stamped), otherwise it is the text typed, as both code and label.</li>
     *   <li>One need per (alarm, type): a second press is refused with the existing need's number,
     *       and the unique index refuses a race.</li>
     *   <li>The priority defaults to the alarm's; the description to the parameter, the last value,
     *       the severity and the expected action.</li>
     *   <li>Nothing is withdrawn or closed automatically: closing the alarm leaves the need, and
     *       finishing the need leaves the alarm.</li>
     * </ul>
     * Any alarm state is accepted: work found necessary after an alarm closed is still work.
     */
    @Transactional
    public AssetMaintenanceNeed raiseFromAlarm(Long alarmId, String typeCode, String typeText, String priority,
                                               String description, Long actorUserId) {
        com.hnp.backendofflinefirst.entity.Alarm alarm = alarmService.requireVisible(alarmId);
        if (alarm.getAssetId() == null) {
            throw new IllegalStateException("این آلارم به تجهیزی وصل نیست.");
        }
        AssetEntry asset = assetEntryRepository.findById(alarm.getAssetId())
                .orElseThrow(() -> new IllegalStateException("تجهیز این آلارم دیگر وجود ندارد."));
        NeedTypeOption type = resolveType(typeCode, typeText);
        needRepository.findByAlarmIdAndNeedTypeCode(alarm.getId(), type.code()).ifPresent(existing -> {
            throw new IllegalStateException("برای این آلارم نیاز نگهداری «" + existing.getNeedTypeLabel()
                    + "» قبلاً ثبت شده است (#" + existing.getId() + ").");
        });
        MaintenanceNeedPriority chosen = parsePriority(priority);
        long now = System.currentTimeMillis();
        AssetMaintenanceNeed need = new AssetMaintenanceNeed();
        need.setAlarmId(alarm.getId());
        need.setAssetId(asset.getId());
        need.setAssetCode(asset.getAssetCode());
        need.setAssetName(asset.getAssetNameFa() != null && !asset.getAssetNameFa().isBlank()
                ? asset.getAssetNameFa() : asset.getAssetName());
        need.setNeedTypeCode(type.code());
        need.setNeedTypeLabel(type.label());
        need.setPriority(chosen != null ? chosen : priorityOf(alarm));
        String text = limit(text(description), MAX_DESCRIPTION);
        need.setDescription(text != null ? text : defaultDescription(alarm));
        need.assignUnits(alarm.getOperationalUnitId() == null ? List.of() : List.of(alarm.getOperationalUnitId()), null);
        need.setState(MaintenanceNeedState.OPEN);
        need.setRaisedByUserId(actorUserId);
        need.setRaisedAt(now);
        need.setCreatedAt(now);
        need.setUpdatedAt(now);
        AssetMaintenanceNeed saved = needRepository.saveAndFlush(need);
        event(saved, MaintenanceNeedEventType.RAISED, null, "از آلارم #" + alarm.getId(), actorUserId, now);
        alarmLifecycle.record(alarm, com.hnp.backendofflinefirst.domain.AlarmEventType.NEED_RAISED, actorUserId,
                null, null, null, "نیاز نگهداری #" + saved.getId() + " — " + saved.getNeedTypeLabel(), now);
        conditionService.requestRefresh(List.of(saved.getAssetId()));
        return saved;
    }

    /** The needs raised from one alarm, newest first — for the alarm's page. */
    @Transactional(readOnly = true)
    public List<AssetMaintenanceNeed> forAlarm(Long alarmId) {
        return alarmId == null ? List.of() : needRepository.findByAlarmIdOrderByIdDesc(alarmId);
    }

    /**
     * The types the alarm page offers: the active items of the configured list, in its order, at
     * most {@link #MAX_TYPE_OPTIONS}; empty for free text, or when the list no longer exists.
     */
    @Transactional(readOnly = true)
    public List<NeedTypeOption> needTypeOptions() {
        Long listId = configuredListId();
        if (listId == null) {
            return List.of();
        }
        return lookupItemRepository.findAllByListId(listId).stream()
                .filter(com.hnp.backendofflinefirst.entity.LookupItem::isActive)
                .sorted(java.util.Comparator
                        .comparingInt(com.hnp.backendofflinefirst.entity.LookupItem::getSortOrder)
                        .thenComparing(com.hnp.backendofflinefirst.entity.LookupItem::getLabel,
                                java.util.Comparator.nullsLast(String::compareTo)))
                .limit(MAX_TYPE_OPTIONS)
                .map(item -> new NeedTypeOption(item.getCode(), item.getLabel() == null ? item.getCode() : item.getLabel()))
                .toList();
    }

    /**
     * The types a filter may offer: the configured list, or — while types are free text — the ones
     * recent needs carry. {@code chosen} codes in neither are kept, so saving a page never drops a
     * filter only because its type is no longer listed.
     */
    @Transactional(readOnly = true)
    public List<NeedTypeOption> needTypeChoices(java.util.Collection<String> chosen) {
        List<NeedTypeOption> options = new java.util.ArrayList<>(needTypeOptions());
        if (!typesFromList()) {
            needRepository.findRecentTypes().forEach(row -> options.add(new NeedTypeOption((String) row[0], (String) row[1])));
        }
        for (String code : chosen) {
            if (options.stream().noneMatch(o -> o.code().equals(code))) {
                options.add(new NeedTypeOption(code, code));
            }
        }
        return options;
    }

    /** Whether need types come from a reference list rather than free text. */
    @Transactional(readOnly = true)
    public boolean typesFromList() {
        return configuredListId() != null;
    }

    /** Checks a list code for the settings page: blank (free text) or an existing list. */
    @Transactional(readOnly = true)
    public void validateNeedTypeList(String code) {
        if (code == null || code.isBlank()) {
            return;
        }
        if (lookupListRepository.findByCodeIgnoreCase(code.trim()).isEmpty()) {
            throw new IllegalArgumentException("فهرست مرجع انتخاب‌شده برای نوع نیاز نگهداری پیدا نشد.");
        }
    }

    private Long configuredListId() {
        String code = appSettingsService.getMaintenanceNeedTypeList();
        if (code == null) {
            return null;
        }
        return lookupListRepository.findByCodeIgnoreCase(code)
                .map(com.hnp.backendofflinefirst.entity.LookupList::getId)
                .orElse(null);
    }

    private NeedTypeOption resolveType(String typeCode, String typeText) {
        Long listId = configuredListId();
        if (listId != null) {
            String code = text(typeCode);
            if (code == null) {
                throw new IllegalArgumentException("نوع نیاز نگهداری را انتخاب کنید.");
            }
            return lookupItemRepository.findByListIdAndCodeIgnoreCase(listId, code)
                    .filter(com.hnp.backendofflinefirst.entity.LookupItem::isActive)
                    .map(item -> new NeedTypeOption(limit(item.getCode(), 120),
                            limit(item.getLabel() == null ? item.getCode() : item.getLabel(), MAX_LABEL)))
                    .orElseThrow(() -> new IllegalArgumentException("نوع نیاز نگهداری انتخاب‌شده در فهرست نیست."));
        }
        String label = text(typeText);
        if (label == null) {
            throw new IllegalArgumentException("نوع نیاز نگهداری را بنویسید.");
        }
        return new NeedTypeOption(limit(label, 120), limit(label, MAX_LABEL));
    }

    private static MaintenanceNeedPriority parsePriority(String raw) {
        String value = text(raw);
        if (value == null) {
            return null;
        }
        try {
            return MaintenanceNeedPriority.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("اولویت نامعتبر است.");
        }
    }

    public static MaintenanceNeedPriority priorityOf(com.hnp.backendofflinefirst.entity.Alarm alarm) {
        if (alarm.getPriority() == null) {
            return MaintenanceNeedPriority.MEDIUM;
        }
        return switch (alarm.getPriority()) {
            case HIGH -> MaintenanceNeedPriority.HIGH;
            case MEDIUM -> MaintenanceNeedPriority.MEDIUM;
            case LOW -> MaintenanceNeedPriority.LOW;
        };
    }

    /** «پارامتر: دما — آخرین مقدار: 95 °C — شدت: خطر — اقدام مورد انتظار: …», at most 2000 characters. */
    public static String defaultDescription(com.hnp.backendofflinefirst.entity.Alarm alarm) {
        StringBuilder text = new StringBuilder("از آلارم #").append(alarm.getId());
        String parameter = alarm.getFieldLabel() != null ? alarm.getFieldLabel() : alarm.getFieldKey();
        if (parameter != null) {
            text.append(" — پارامتر: ").append(parameter);
        }
        if (alarm.getLastValue() != null && !alarm.getLastValue().isBlank()) {
            text.append(" — آخرین مقدار: ").append(alarm.getLastValue().trim());
            if (alarm.getFieldUnit() != null && !alarm.getFieldUnit().isBlank()) {
                text.append(' ').append(alarm.getFieldUnit().trim());
            }
        }
        if (alarm.getSeverity() != null) {
            text.append(" — شدت: ").append(alarm.getSeverity() == FieldValidationSeverity.DANGER ? "خطر" : "هشدار");
        }
        if (alarm.getExpectedAction() != null && !alarm.getExpectedAction().isBlank()) {
            text.append(" — اقدام مورد انتظار: ").append(alarm.getExpectedAction().trim());
        }
        return limit(text.toString(), MAX_DESCRIPTION);
    }

    // ------------------------------------------------------------------ a person's decision

    /**
     * Start, finish or cancel a need the actor may see. Finishing and cancelling need a note;
     * a need may be finished without being started first (a five-minute job is still a job).
     */
    @Transactional
    public AssetMaintenanceNeed transition(Long id, Action action, String note, Long actorUserId) {
        if (action == null) {
            throw new IllegalArgumentException("اقدام نامعتبر است.");
        }
        // The filing's row before the need's, the order its own review takes them: the reverse could deadlock.
        // Touching it is what sends the result to the reporter's tablet with the next pull.
        needRepository.findFormSubmissionIdOf(id).ifPresent(submissionRepository::advanceHistory);
        AssetMaintenanceNeed need = needRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new IllegalArgumentException("نیاز نگهداری پیدا نشد."));
        requireOwner(need);
        String text = trim(note);
        MaintenanceNeedState before = need.getState();
        if (!before.isLive()) {
            throw new IllegalStateException("این نیاز نگهداری بسته شده است.");
        }
        long now = System.currentTimeMillis();
        switch (action) {
            case START -> {
                if (before != MaintenanceNeedState.OPEN) {
                    throw new IllegalStateException("کار این نیاز قبلاً شروع شده است.");
                }
                need.setState(MaintenanceNeedState.IN_PROGRESS);
                need.setStartedAt(now);
                need.setStartedByUserId(actorUserId);
            }
            case DONE, CANCEL -> {
                if (text == null) {
                    throw new IllegalArgumentException(action == Action.DONE
                            ? "برای بستن نیاز، کار انجام‌شده را بنویسید."
                            : "برای لغو نیاز، دلیل را بنویسید.");
                }
                need.setState(action == Action.DONE ? MaintenanceNeedState.DONE : MaintenanceNeedState.CANCELLED);
                need.setCloseReason(action == Action.DONE ? "DONE" : "CANCELLED");
                need.setCloseNote(text);
                need.setCloseNoteShared(true);
                need.setClosedAt(now);
                need.setClosedByUserId(actorUserId);
            }
        }
        need.setUpdatedAt(now);
        AssetMaintenanceNeed saved = needRepository.save(need);
        event(saved, switch (action) {
            case START -> MaintenanceNeedEventType.STARTED;
            case DONE -> MaintenanceNeedEventType.DONE;
            case CANCEL -> MaintenanceNeedEventType.CANCELLED;
        }, before, text, actorUserId, now);
        conditionService.requestRefresh(List.of(saved.getAssetId()));
        return saved;
    }

    public static Action parseAction(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Action.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public Page<AssetMaintenanceNeed> findVisible(Collection<MaintenanceNeedState> states, Long assetId,
                                                  Pageable pageable) {
        return findVisible(states, assetId, null, null, pageable);
    }

    /** Where a need came from, for the list's filter (V67). */
    public enum Source { ALARM, FORM }

    /**
     * @param source {@code null} for both sources
     * @param role   what the reader's units are to the need, {@code null} for either; a plant-wide reader has none
     */
    @Transactional(readOnly = true)
    public Page<AssetMaintenanceNeed> findVisible(Collection<MaintenanceNeedState> states, Long assetId,
                                                  Source source, NeedUnitRole role, Pageable pageable) {
        Set<Long> unitIds = assetAccessService.visibleUnitIds();
        if (unitIds != null && unitIds.isEmpty()) {
            return Page.empty(pageable);
        }
        return needRepository.search(unitIds, states == null || states.isEmpty() ? null : states, assetId,
                source == null ? null : source.name(), role, pageable);
    }

    /** Reads the list's {@code source} parameter; anything else is «both». */
    public static Source parseSource(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Source.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** Reads the list's {@code role} parameter; anything else is «either». */
    public static NeedUnitRole parseRole(String raw) {
        for (NeedUnitRole role : NeedUnitRole.values()) {
            if (raw != null && role.name().equalsIgnoreCase(raw.trim())) {
                return role;
            }
        }
        return null;
    }

    @Transactional(readOnly = true)
    public long countVisible(MaintenanceNeedState state) {
        return count(state, null);
    }

    /** The needs that are the reader's own work, for «کارهای مانده». */
    @Transactional(readOnly = true)
    public long countOwned(MaintenanceNeedState state) {
        return count(state, NeedUnitRole.OWNER);
    }

    private long count(MaintenanceNeedState state, NeedUnitRole role) {
        Set<Long> unitIds = assetAccessService.visibleUnitIds();
        if (unitIds != null && unitIds.isEmpty()) {
            return 0L;
        }
        return needRepository.countInScope(unitIds, state, role);
    }

    @Transactional(readOnly = true)
    public AssetMaintenanceNeed requireVisible(Long id) {
        AssetMaintenanceNeed need = needRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("نیاز نگهداری پیدا نشد."));
        requireInScope(need);
        return need;
    }

    /**
     * The need, row-locked, for a write that is not a state change — a request to another system
     * (V71). An owner's, like a state change; the lock orders a press against a transition, so
     * a need cancelled a moment earlier is not sent out.
     */
    @Transactional
    public AssetMaintenanceNeed requireVisibleForUpdate(Long id) {
        AssetMaintenanceNeed need = needRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new IllegalArgumentException("نیاز نگهداری پیدا نشد."));
        requireOwner(need);
        return need;
    }

    /**
     * Writes one line on a need's timeline that does not move the need (V71: a request to another
     * system was made, sent, accepted …). {@code state_before} and {@code state_after} are both the
     * need's current state — nothing that comes back from another system ever changes it.
     */
    @Transactional
    public void recordEvent(AssetMaintenanceNeed need, MaintenanceNeedEventType type, String note, Long actorUserId) {
        event(need, type, need.getState(), limit(note, MAX_NOTE), actorUserId, System.currentTimeMillis());
    }

    @Transactional(readOnly = true)
    public List<AssetMaintenanceNeedEvent> timeline(Long needId) {
        return eventRepository.findByNeedIdOrderByOccurredAtAscIdAsc(needId);
    }

    /**
     * Every need raised from one filing, newest first, whatever its state — for the filing's own
     * page (2026-12-12). The caller has already checked that the filing is visible; a need is
     * derived from the filing's own answers, so it tells that reader nothing the filing does not.
     */
    @Transactional(readOnly = true)
    public List<AssetMaintenanceNeed> forFiling(Long submissionId) {
        if (submissionId == null) {
            return List.of();
        }
        return needRepository.findByFormSubmissionId(submissionId).stream()
                .sorted(java.util.Comparator.comparing(AssetMaintenanceNeed::getId).reversed())
                .toList();
    }

    /** Live needs of these assets, most urgent first; the caller decides what each viewer sees. */
    @Transactional(readOnly = true)
    public Map<Long, List<AssetMaintenanceNeed>> liveForAssets(Collection<Long> assetIds) {
        List<Long> ids = assetIds == null ? List.of() : assetIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, List<AssetMaintenanceNeed>> byAsset = new LinkedHashMap<>();
        if (ids.isEmpty()) {
            return byAsset;
        }
        for (AssetMaintenanceNeed need : needRepository.findLiveForAssets(ids)) {
            byAsset.computeIfAbsent(need.getAssetId(), key -> new ArrayList<>()).add(need);
        }
        return byAsset;
    }

    /**
     * The other live needs of the same equipment this reader may see: whoever takes the work on decides
     * whether two people reported one thing. Nothing is merged by the system.
     */
    @Transactional(readOnly = true)
    public List<AssetMaintenanceNeed> similarOpen(AssetMaintenanceNeed need) {
        // Bounded in the database: one asset may have thousands of them, and only these few are shown.
        return findVisible(List.of(MaintenanceNeedState.OPEN, MaintenanceNeedState.IN_PROGRESS), need.getAssetId(), PageRequest.of(0, MAX_SIMILAR + 1)).stream()
                .filter(other -> !other.getId().equals(need.getId())).limit(MAX_SIMILAR).toList();
    }

    /** Whether the current user's units do the work, rather than having reported it. */
    public boolean isOwned(AssetMaintenanceNeed need) {
        return need.isOwnedBy(assetAccessService.visibleUnitIds());
    }

    private void requireOwner(AssetMaintenanceNeed need) {
        requireInScope(need);
        if (!isOwned(need)) {
            throw new AccessDeniedException(NOT_OWNER);
        }
    }

    private void requireInScope(AssetMaintenanceNeed need) {
        if (!isInScope(need)) {
            throw new AccessDeniedException("این نیاز نگهداری در محدوده واحدهای شما نیست.");
        }
    }

    /** Whether the current user may see this need — the same rule as {@link #requireVisible}. */
    public boolean isInScope(AssetMaintenanceNeed need) {
        return need.isSeenBy(assetAccessService.visibleUnitIds());
    }

    /** Those of these needs the current user may see; the user's units are read once, not once a need. */
    @Transactional(readOnly = true)
    public List<Long> idsInScope(Collection<AssetMaintenanceNeed> needs) {
        Set<Long> unitIds = assetAccessService.visibleUnitIds();
        return needs.stream().filter(need -> need.isSeenBy(unitIds)).map(AssetMaintenanceNeed::getId).toList();
    }

    private void event(AssetMaintenanceNeed need, MaintenanceNeedEventType type, MaintenanceNeedState before,
                       String note, Long actorUserId, long now) {
        AssetMaintenanceNeedEvent event = new AssetMaintenanceNeedEvent();
        event.setNeedId(need.getId());
        event.setEventType(type);
        event.setStateBefore(before);
        event.setStateAfter(need.getState());
        event.setNote(note);
        event.setActorUserId(actorUserId);
        event.setOccurredAt(now);
        eventRepository.save(event);
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.toString().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String limit(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    static String trim(String text) {
        String trimmed = text(text);
        return limit(trimmed, MAX_NOTE);
    }
}
