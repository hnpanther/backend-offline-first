package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetConditionState;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AssetCondition;
import com.hnp.backendofflinefirst.entity.AssetConditionEvent;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import com.hnp.backendofflinefirst.repository.AssetConditionEventRepository;
import com.hnp.backendofflinefirst.repository.AssetConditionRepository;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * An asset's condition (V58): one value from a closed list, suggested by the system and reviewed
 * by an engineer.
 *
 * <h2>The suggestion</h2>
 * <p>Read only from what the system already holds about the asset, worst first:
 * a live DANGER alarm → {@code DANGER}; a live WARNING alarm → {@code WARNING}; a live maintenance
 * need of HIGH priority → {@code MONITORING}; otherwise {@code NORMAL}. It is recomputed when an
 * alarm or a need of the asset changes — {@link #requestRefresh} — and never when a page opens, so
 * the dashboard costs the same at 235,000 assets as at 2,000.
 *
 * <h2>The review</h2>
 * <p>An engineer may confirm or replace the suggestion, with a note; {@code CRITICAL} and
 * {@code UNKNOWN} exist only as a review. A review stands until it is reviewed again or cleared —
 * a machine declared CRITICAL does not become NORMAL because an alarm closed — but it records the
 * suggestion it was made against, and when the suggestion moves the review is shown as stale.
 */
@Service
@RequiredArgsConstructor
public class AssetConditionService {

    public static final int MAX_NOTE = 1000;
    private static final int MAX_REASON = 500;
    private static final int MAX_PAGE = 100;

    private final AssetConditionRepository conditionRepository;
    private final AssetConditionEventRepository eventRepository;
    private final AlarmRepository alarmRepository;
    private final AssetMaintenanceNeedRepository needRepository;
    private final AssetAccessService assetAccessService;
    private final EntityManager entityManager;

    /** Counts per effective state among the assets the viewer may see, plus the page asked for. */
    public record Dashboard(Map<AssetConditionState, Long> counts, long totalAssets,
                            List<AssetCondition> rows, long rowCount) {
    }

    /** A suggestion and the words that explain it. */
    record Suggestion(AssetConditionState state, String reason) {
    }

    // ------------------------------------------------------------------ refresh

    /**
     * Recompute these assets' suggestion before the current transaction commits — after every
     * write of it has been made — or at once when there is none. Several requests in one
     * transaction refresh each asset once.
     */
    public void requestRefresh(Collection<Long> assetIds) {
        Set<Long> ids = assetIds == null ? Set.of()
                : assetIds.stream().filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        if (ids.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()
                || !TransactionSynchronizationManager.isActualTransactionActive()) {
            refresh(ids);
            return;
        }
        @SuppressWarnings("unchecked")
        Set<Long> pending = (Set<Long>) TransactionSynchronizationManager.getResource(this);
        if (pending == null) {
            Set<Long> fresh = new LinkedHashSet<>();
            TransactionSynchronizationManager.bindResource(this, fresh);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    // The writes that asked for this may still sit in the persistence context.
                    entityManager.flush();
                    refresh(new ArrayList<>(fresh));
                    entityManager.flush();
                }

                @Override
                public void afterCompletion(int status) {
                    TransactionSynchronizationManager.unbindResourceIfPossible(AssetConditionService.this);
                }
            });
            pending = fresh;
        }
        pending.addAll(ids);
    }

    /** Recompute the suggestion of these assets now. Writes a row only when something changed. */
    @Transactional
    public void refresh(Collection<Long> assetIds) {
        List<Long> ids = assetIds == null ? List.of() : assetIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        Map<Long, List<Alarm>> alarms = new LinkedHashMap<>();
        for (Alarm alarm : alarmRepository.findLiveForAssets(ids)) {
            alarms.computeIfAbsent(alarm.getAssetId(), id -> new ArrayList<>()).add(alarm);
        }
        Map<Long, List<AssetMaintenanceNeed>> needs = new LinkedHashMap<>();
        for (AssetMaintenanceNeed need : needRepository.findLiveForAssets(ids)) {
            needs.computeIfAbsent(need.getAssetId(), id -> new ArrayList<>()).add(need);
        }
        Map<Long, AssetCondition> existing = new LinkedHashMap<>();
        conditionRepository.findAllById(ids).forEach(row -> existing.put(row.getAssetId(), row));
        long now = System.currentTimeMillis();
        for (Long assetId : ids) {
            Suggestion suggestion = suggest(alarms.getOrDefault(assetId, List.of()),
                    needs.getOrDefault(assetId, List.of()));
            AssetCondition row = existing.get(assetId);
            if (row == null) {
                if (suggestion.state() == AssetConditionState.NORMAL) {
                    continue; // no row already means NORMAL
                }
                row = new AssetCondition();
                row.setAssetId(assetId);
            } else if (row.getSuggestedState() == suggestion.state()
                    && Objects.equals(row.getSuggestedReason(), suggestion.reason())) {
                continue;
            }
            AssetConditionState before = row.getSuggestedState();
            row.setSuggestedState(suggestion.state());
            row.setSuggestedReason(suggestion.reason());
            row.setSuggestedAt(now);
            row.setEffectiveState(row.getReviewedState() != null ? row.getReviewedState() : suggestion.state());
            row.setUpdatedAt(now);
            conditionRepository.save(row);
            if (before != suggestion.state()) {
                event(assetId, AssetConditionEvent.SUGGESTED, before, suggestion.state(), suggestion.reason(), null, now);
            }
        }
    }

    static Suggestion suggest(List<Alarm> alarms, List<AssetMaintenanceNeed> needs) {
        List<String> danger = new ArrayList<>();
        List<String> warning = new ArrayList<>();
        for (Alarm alarm : alarms) {
            String label = alarm.getFieldLabel() != null ? alarm.getFieldLabel() : alarm.getFieldKey();
            if (alarm.getSeverity() == FieldValidationSeverity.DANGER) {
                danger.add(label);
            } else if (alarm.getSeverity() == FieldValidationSeverity.WARNING) {
                warning.add(label);
            }
        }
        if (!danger.isEmpty()) {
            return new Suggestion(AssetConditionState.DANGER, reason("آلارم خطر باز: ", danger));
        }
        if (!warning.isEmpty()) {
            return new Suggestion(AssetConditionState.WARNING, reason("آلارم هشدار باز: ", warning));
        }
        List<String> urgent = needs.stream()
                .filter(need -> need.getPriority() == MaintenanceNeedPriority.HIGH)
                .map(AssetMaintenanceNeed::getNeedTypeLabel)
                .toList();
        if (!urgent.isEmpty()) {
            return new Suggestion(AssetConditionState.MONITORING, reason("نیاز نگهداری با اولویت زیاد: ", urgent));
        }
        return new Suggestion(AssetConditionState.NORMAL, null);
    }

    private static String reason(String prefix, List<String> labels) {
        String text = prefix + labels.stream().filter(Objects::nonNull).distinct().collect(Collectors.joining("، "));
        return text.length() <= MAX_REASON ? text : text.substring(0, MAX_REASON - 1) + "…";
    }

    // ------------------------------------------------------------------ review

    /**
     * An engineer's decision on one asset the reviewer may see. {@code state == null} clears the
     * review and returns the asset to the suggestion. A note is always required: a condition
     * someone set by hand is a statement they may be asked to defend.
     */
    @Transactional
    public AssetCondition review(Long assetId, AssetConditionState state, String note, Long actorUserId) {
        assetAccessService.requireVisible(assetId);
        String text = trim(note);
        if (text == null) {
            throw new IllegalArgumentException("برای بازبینی وضعیت تجهیز، دلیل را بنویسید.");
        }
        AssetCondition row = conditionRepository.findById(assetId).orElse(null);
        long now = System.currentTimeMillis();
        if (row == null) {
            if (state == null) {
                throw new IllegalStateException("این تجهیز بازبینی‌ای برای پاک کردن ندارد.");
            }
            Suggestion suggestion = suggest(alarmRepository.findLiveForAssets(List.of(assetId)),
                    needRepository.findLiveForAssets(List.of(assetId)));
            row = new AssetCondition();
            row.setAssetId(assetId);
            row.setSuggestedState(suggestion.state());
            row.setSuggestedReason(suggestion.reason());
            row.setSuggestedAt(now);
        }
        AssetConditionState before = row.getEffectiveState();
        if (state == null) {
            if (row.getReviewedState() == null) {
                throw new IllegalStateException("این تجهیز بازبینی‌ای برای پاک کردن ندارد.");
            }
            row.setReviewedState(null);
            row.setReviewNote(null);
            row.setReviewBasis(null);
            row.setReviewedAt(null);
            row.setReviewedByUserId(null);
        } else {
            row.setReviewedState(state);
            row.setReviewNote(text);
            row.setReviewBasis(row.getSuggestedState());
            row.setReviewedAt(now);
            row.setReviewedByUserId(actorUserId);
        }
        row.setEffectiveState(row.getReviewedState() != null ? row.getReviewedState() : row.getSuggestedState());
        row.setUpdatedAt(now);
        AssetCondition saved = conditionRepository.save(row);
        event(assetId, state == null ? AssetConditionEvent.REVIEW_CLEARED : AssetConditionEvent.REVIEWED,
                before, saved.getEffectiveState(), text, actorUserId, now);
        return saved;
    }

    // ------------------------------------------------------------------ reads

    /** The rows of these assets; an asset absent from the map is NORMAL by suggestion. */
    @Transactional(readOnly = true)
    public Map<Long, AssetCondition> conditionsFor(Collection<Long> assetIds) {
        List<Long> ids = assetIds == null ? List.of() : assetIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, AssetCondition> found = new LinkedHashMap<>();
        conditionRepository.findAllById(ids).forEach(row -> found.put(row.getAssetId(), row));
        return found;
    }

    @Transactional(readOnly = true)
    public List<AssetConditionEvent> history(Long assetId, int limit) {
        return eventRepository.findByAssetIdOrderByOccurredAtDescIdDesc(assetId,
                PageRequest.of(0, Math.clamp(limit, 1, MAX_PAGE)));
    }

    /**
     * The dashboard: a count per effective state over the active assets the viewer may see, and
     * one page of the non-NORMAL ones, optionally of a single state. NORMAL is the remainder —
     * every visible active asset minus those whose row says otherwise.
     */
    @Transactional(readOnly = true)
    public Dashboard dashboard(AssetConditionState filter, int page, int size) {
        return dashboard(filter, null, page, size);
    }

    /**
     * As above, and with a search term (2026-12-13) the list becomes every active asset in scope
     * whose code, name, Persian name or tag contains it — <b>NORMAL included</b>, so a sound pump is
     * found and shown as نرمال instead of the page answering «nothing». A NORMAL asset with no row
     * is listed with a transient NORMAL condition that is never saved. The tiles keep counting the
     * whole scope: they say how the plant stands, and the search only narrows the list.
     */
    @Transactional(readOnly = true)
    public Dashboard dashboard(AssetConditionState filter, String query, int page, int size) {
        Set<Long> unitIds = assetAccessService.visibleUnitIds();
        int limit = Math.clamp(size, 1, MAX_PAGE);
        long offset = (long) Math.max(page, 0) * limit;
        Map<AssetConditionState, Long> counts = new EnumMap<>(AssetConditionState.class);
        for (AssetConditionState state : AssetConditionState.values()) {
            counts.put(state, 0L);
        }
        if (unitIds != null && unitIds.isEmpty()) {
            return new Dashboard(counts, 0, List.of(), 0);
        }
        List<Object[]> grouped = unitIds == null ? conditionRepository.countByEffectiveState()
                : conditionRepository.countByEffectiveStateInUnits(unitIds);
        long total = unitIds == null ? conditionRepository.countActiveAssets()
                : conditionRepository.countActiveAssetsInUnits(unitIds);
        long notNormal = 0;
        for (Object[] row : grouped) {
            AssetConditionState state = AssetConditionState.parse(String.valueOf(row[0]));
            long count = ((Number) row[1]).longValue();
            if (state != null && state != AssetConditionState.NORMAL) {
                counts.put(state, count);
                notNormal += count;
            }
        }
        counts.put(AssetConditionState.NORMAL, Math.max(0, total - notNormal));

        String term = query == null ? "" : query.strip();
        if (!term.isEmpty()) {
            return searched(counts, total, unitIds, filter, term, limit, offset);
        }
        List<String> states = listedStates(filter);
        List<AssetCondition> rows = unitIds == null
                ? conditionRepository.pageByState(states, limit, offset)
                : conditionRepository.pageByStateInUnits(unitIds, states, limit, offset);
        long rowCount = unitIds == null ? conditionRepository.countByStates(states)
                : conditionRepository.countByStatesInUnits(unitIds, states);
        return new Dashboard(counts, total, rows, rowCount);
    }

    /** The longest search term used; a longer one is cut, never refused. */
    static final int MAX_SEARCH_LENGTH = 100;
    private static final int SEARCH_LOAD_SLICE = 1_000;

    private Dashboard searched(Map<AssetConditionState, Long> counts, long total, Set<Long> unitIds,
                               AssetConditionState filter, String term, int limit, long offset) {
        String cut = term.length() > MAX_SEARCH_LENGTH ? term.substring(0, MAX_SEARCH_LENGTH) : term;
        String pattern = "%" + com.hnp.backendofflinefirst.repository.LikePatterns.escape(
                cut.toLowerCase(java.util.Locale.ROOT)) + "%";
        boolean allStates = filter == null || filter == AssetConditionState.NORMAL;
        List<String> states = allStates ? List.of(AssetConditionState.CRITICAL.name()) : List.of(filter.name());
        List<Long> ids = unitIds == null
                ? conditionRepository.searchAssetIds(pattern, allStates, states, limit, offset)
                : conditionRepository.searchAssetIdsInUnits(unitIds, pattern, allStates, states, limit, offset);
        long rowCount = unitIds == null
                ? conditionRepository.countSearch(pattern, allStates, states)
                : conditionRepository.countSearchInUnits(unitIds, pattern, allStates, states);
        // In slices: an Excel file may list tens of thousands of assets, and one IN list that long
        // would pass PostgreSQL's limit of 32,767 bind parameters.
        Map<Long, AssetCondition> found = new LinkedHashMap<>();
        for (int from = 0; from < ids.size(); from += SEARCH_LOAD_SLICE) {
            conditionRepository.findAllById(ids.subList(from, Math.min(ids.size(), from + SEARCH_LOAD_SLICE)))
                    .forEach(row -> found.put(row.getAssetId(), row));
        }
        List<AssetCondition> rows = new ArrayList<>(ids.size());
        for (Long id : ids) {
            AssetCondition row = found.get(id);
            rows.add(row != null ? row : normalPlaceholder(id));
        }
        return new Dashboard(counts, total, rows, rowCount);
    }

    /** What the dashboard shows for an asset that has never had a condition row: NORMAL, unsaved. */
    private static AssetCondition normalPlaceholder(Long assetId) {
        AssetCondition row = new AssetCondition();
        row.setAssetId(assetId);
        row.setSuggestedState(AssetConditionState.NORMAL);
        row.setEffectiveState(AssetConditionState.NORMAL);
        return row;
    }

    /**
     * The dashboard's rows for its Excel file: the same states, scope and order as the page,
     * from the first row up to {@code limit}. NORMAL is never listed, here as on the page.
     */
    @Transactional(readOnly = true)
    public List<AssetCondition> exportRows(AssetConditionState filter, int limit) {
        return exportRows(filter, null, limit);
    }

    /** As above, with the page's search term: the file then lists what the searched page lists. */
    @Transactional(readOnly = true)
    public List<AssetCondition> exportRows(AssetConditionState filter, String query, int limit) {
        Set<Long> unitIds = assetAccessService.visibleUnitIds();
        if (unitIds != null && unitIds.isEmpty()) {
            return List.of();
        }
        String term = query == null ? "" : query.strip();
        if (!term.isEmpty()) {
            return searched(new EnumMap<>(AssetConditionState.class), 0, unitIds, filter, term,
                    Math.max(limit, 1), 0).rows();
        }
        List<String> states = listedStates(filter);
        return unitIds == null
                ? conditionRepository.pageByState(states, limit, 0)
                : conditionRepository.pageByStateInUnits(unitIds, states, limit, 0);
    }

    /** Every state but NORMAL, which is the remainder and never listed; or the one chosen. */
    private static List<String> listedStates(AssetConditionState filter) {
        return filter == null || filter == AssetConditionState.NORMAL
                ? java.util.Arrays.stream(AssetConditionState.values())
                        .filter(state -> state != AssetConditionState.NORMAL).map(Enum::name).toList()
                : List.of(filter.name());
    }

    private void event(Long assetId, String type, AssetConditionState before, AssetConditionState after,
                       String note, Long actorUserId, long now) {
        AssetConditionEvent event = new AssetConditionEvent();
        event.setAssetId(assetId);
        event.setEventType(type);
        event.setStateBefore(before);
        event.setStateAfter(after);
        event.setNote(trim(note));
        event.setActorUserId(actorUserId);
        event.setOccurredAt(now);
        eventRepository.save(event);
    }

    static String trim(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= MAX_NOTE ? trimmed : trimmed.substring(0, MAX_NOTE);
    }
}
