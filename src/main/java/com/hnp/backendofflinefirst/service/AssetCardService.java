package com.hnp.backendofflinefirst.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.domain.AssetCriticality;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.dto.AssetCardDto;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.domain.AssetConditionState;
import com.hnp.backendofflinefirst.entity.AssetCondition;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Builds the asset card (V57) for the assets of one round, in a fixed number of queries
 * whatever the round's size: one for the assets, one for their live alarms, one for their live
 * maintenance needs, one for their conditions (V58), and one bounded index scan per asset for the
 * recent rounds (a single statement). The viewer's units are read only when an alarm or a need is
 * actually live on one of the assets.
 *
 * <p>Alarm visibility follows alarms.md §6: an alarm belongs to the unit whose round raised it.
 * A viewer of that unit — or a plant-wide one — sees it whole. Anyone else filling a round that
 * names the same asset sees the parameter and the severity only, so they read with care without
 * learning another unit's values or actions.
 */
@Service
@RequiredArgsConstructor
public class AssetCardService {

    public static final int DEFAULT_HISTORY_PAGE = 20;
    public static final int MAX_HISTORY_PAGE = 50;

    private static final TypeReference<List<String>> KEY_LIST = new TypeReference<>() { };

    private final AssetEntryRepository assetEntryRepository;
    private final AlarmRepository alarmRepository;
    private final LogSheetEntryRepository logSheetEntryRepository;
    private final ParameterSampleHistory parameterSampleHistory;
    private final AppSettingsService appSettingsService;
    private final AssetAccessService assetAccessService;
    private final AssetConditionService conditionService;
    private final MaintenanceNeedService needService;
    private final ObjectMapper objectMapper;

    /**
     * One card per asset id that still exists. {@code excludeSheetId} is the round being filled,
     * left out of its own history; {@code null} excludes nothing.
     */
    @Transactional(readOnly = true)
    public Map<Long, AssetCardDto> cardsFor(Collection<Long> assetIds, Long excludeSheetId) {
        List<Long> ids = distinct(assetIds);
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<Alarm>> live = liveAlarms(ids);
        Map<Long, List<AssetMaintenanceNeed>> needs = needService.liveForAssets(ids);
        Map<Long, AssetCondition> conditions = conditionService.conditionsFor(ids);
        Set<Long> viewerUnits = live.isEmpty() && needs.isEmpty() ? Set.of() : assetAccessService.visibleUnitIds();
        int perAsset = appSettingsService.getAssetCardRecentRounds();
        int historyMaxRounds = appSettingsService.getAssetCardHistoryMaxRounds();
        Map<Long, List<AssetCardDto.RecentRound>> rounds = perAsset == 0
                ? Map.of()
                : roundsByAsset(ids, Long.MAX_VALUE, Long.MAX_VALUE, excludeSheetId, perAsset);

        long asOf = System.currentTimeMillis();
        Map<Long, AssetCardDto> cards = new LinkedHashMap<>();
        for (AssetEntry asset : assetEntryRepository.findAllById(ids)) {
            List<Alarm> alarms = live.getOrDefault(asset.getId(), List.of());
            cards.put(asset.getId(), new AssetCardDto(
                    AssetCriticality.labelOf(asset.getCriticality()) == null ? null : asset.getCriticality(),
                    blankToNull(asset.getStatus()),
                    levelOf(alarms),
                    alarms.isEmpty() ? null : alarms.stream()
                            .sorted(WORST_FIRST)
                            .map(alarm -> toLive(alarm, viewerUnits))
                            .toList(),
                    perAsset == 0 ? null : rounds.getOrDefault(asset.getId(), List.of()),
                    conditionOf(conditions.get(asset.getId())),
                    conditions.get(asset.getId()) != null && conditions.get(asset.getId()).getReviewedState() != null,
                    toLiveNeeds(needs.get(asset.getId()), viewerUnits),
                    asOf,
                    historyMaxRounds));
        }
        return cards;
    }

    /**
     * The worst live alarm of each asset: {@code NORMAL}, {@code WARNING} or {@code DANGER}.
     * One query for a page of the asset register. Severity is all a list shows, so no unit check
     * is needed: a restricted card shows the same.
     */
    @Transactional(readOnly = true)
    public Map<Long, String> alarmLevels(Collection<Long> assetIds) {
        List<Long> ids = distinct(assetIds);
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<Alarm>> live = liveAlarms(ids);
        Map<Long, String> levels = new LinkedHashMap<>();
        for (Long id : ids) {
            levels.put(id, levelOf(live.getOrDefault(id, List.of())));
        }
        return levels;
    }

    /**
     * Older accepted rounds of one asset, newest first, for the online «more history». The caller
     * has already checked that the viewer may see this asset through the round being filled.
     */
    @Transactional(readOnly = true)
    public AssetCardDto.HistoryPage history(Long assetId, Long excludeSheetId,
                                            Long beforeAt, Long beforeSheetId, Integer limit) {
        int cap = appSettingsService.getAssetCardHistoryMaxRounds();
        if (assetId == null || cap == 0) {
            return new AssetCardDto.HistoryPage(List.of(), null, cap, null);
        }
        int size = limit == null ? DEFAULT_HISTORY_PAGE : Math.clamp(limit, 1, MAX_HISTORY_PAGE);
        long at = beforeAt == null ? Long.MAX_VALUE : beforeAt;
        long sheet = beforeSheetId == null ? Long.MAX_VALUE : beforeSheetId;
        // The ceiling counts from the newest round, not from the cursor, so the window is read from
        // the top: at most cap + 1 rounds (≤ 101), one bounded index scan. The extra row says
        // whether anything lies beyond the ceiling. A cursor is a client value; slicing the window
        // here means no cursor, however crafted, reaches past it.
        List<AssetCardDto.RecentRound> window = roundsByAsset(List.of(assetId), Long.MAX_VALUE, Long.MAX_VALUE,
                excludeSheetId, cap + 1).getOrDefault(assetId, List.of());
        boolean beyondCap = window.size() > cap;
        List<AssetCardDto.RecentRound> older = (beyondCap ? window.subList(0, cap) : window).stream()
                .filter(round -> round.acceptedAt() < at
                        || (round.acceptedAt() == at && round.logSheetId() < sheet))
                .toList();
        if (older.size() <= size) {
            return new AssetCardDto.HistoryPage(older, null, cap, beyondCap ? Boolean.TRUE : null);
        }
        List<AssetCardDto.RecentRound> page = older.subList(0, size);
        AssetCardDto.RecentRound last = page.get(page.size() - 1);
        return new AssetCardDto.HistoryPage(List.copyOf(page),
                new AssetCardDto.Cursor(last.acceptedAt(), last.logSheetId()), cap, null);
    }

    // ------------------------------------------------------------------ parts

    private static final Comparator<Alarm> WORST_FIRST = Comparator
            .comparing((Alarm alarm) -> alarm.getSeverity() == FieldValidationSeverity.DANGER ? 0 : 1)
            .thenComparing(alarm -> alarm.getConditionMetAt() == null ? Long.MAX_VALUE : alarm.getConditionMetAt())
            .thenComparing(Alarm::getId, Comparator.nullsLast(Comparator.naturalOrder()));

    private Map<Long, List<Alarm>> liveAlarms(List<Long> ids) {
        Map<Long, List<Alarm>> byAsset = new LinkedHashMap<>();
        for (Alarm alarm : alarmRepository.findLiveForAssets(ids)) {
            byAsset.computeIfAbsent(alarm.getAssetId(), id -> new ArrayList<>()).add(alarm);
        }
        return byAsset;
    }

    static String levelOf(List<Alarm> alarms) {
        boolean warning = false;
        for (Alarm alarm : alarms) {
            if (alarm.getSeverity() == FieldValidationSeverity.DANGER) {
                return FieldValidationSeverity.DANGER.name();
            }
            if (alarm.getSeverity() == FieldValidationSeverity.WARNING) {
                warning = true;
            }
        }
        return warning ? FieldValidationSeverity.WARNING.name() : AssetCardDto.NORMAL;
    }

    static String conditionOf(AssetCondition condition) {
        return condition == null ? AssetConditionState.NORMAL.name() : condition.getEffectiveState().name();
    }

    /** {@code viewerUnits == null} is a plant-wide viewer; null for an asset with no live need. */
    static List<AssetCardDto.LiveNeed> toLiveNeeds(List<AssetMaintenanceNeed> needs, Set<Long> viewerUnits) {
        if (needs == null || needs.isEmpty()) {
            return null;
        }
        List<AssetCardDto.LiveNeed> out = new ArrayList<>(needs.size());
        for (AssetMaintenanceNeed need : needs) {
            boolean visible = viewerUnits == null
                    || (need.getOperationalUnitId() != null && viewerUnits.contains(need.getOperationalUnitId()));
            String priority = need.getPriority() == null ? null : need.getPriority().name();
            out.add(visible
                    ? new AssetCardDto.LiveNeed(need.getNeedTypeLabel(), priority, false, need.getId(),
                            need.getState().name(), need.getRaisedAt(), need.getDescription())
                    : new AssetCardDto.LiveNeed(need.getNeedTypeLabel(), priority, true, null, null, null, null));
        }
        return out;
    }

    /** {@code viewerUnits == null} is a plant-wide viewer. */
    static AssetCardDto.LiveAlarm toLive(Alarm alarm, Set<Long> viewerUnits) {
        boolean visible = viewerUnits == null
                || (alarm.getOperationalUnitId() != null && viewerUnits.contains(alarm.getOperationalUnitId()));
        String severity = alarm.getSeverity() == null ? null : alarm.getSeverity().name();
        if (!visible) {
            return new AssetCardDto.LiveAlarm(alarm.getFieldKey(), alarm.getFieldLabel(), severity, true,
                    null, null, null, null, null);
        }
        return new AssetCardDto.LiveAlarm(alarm.getFieldKey(), alarm.getFieldLabel(), severity, false,
                alarm.getId(), alarm.getState() == null ? null : alarm.getState().name(),
                alarm.getConditionMetAt(), alarm.getLastValue(), blankToNull(alarm.getExpectedAction()));
    }

    private Map<Long, List<AssetCardDto.RecentRound>> roundsByAsset(List<Long> ids, long beforeAt,
                                                                    long beforeSheetId, Long excludeSheetId,
                                                                    int perAsset) {
        Map<Long, List<AssetCardDto.RecentRound>> byAsset = new LinkedHashMap<>();
        for (Object[] row : logSheetEntryRepository.findRecentAcceptedRounds(ids.toArray(Long[]::new),
                beforeAt, beforeSheetId, excludeSheetId == null ? -1L : excludeSheetId, perAsset)) {
            Long assetId = longOf(row[0]);
            Long sheetId = longOf(row[1]);
            Long acceptedAt = longOf(row[2]);
            if (assetId == null || sheetId == null || acceptedAt == null) {
                continue;
            }
            byAsset.computeIfAbsent(assetId, id -> new ArrayList<>()).add(new AssetCardDto.RecentRound(
                    sheetId, acceptedAt,
                    row[4] == null ? null : row[4].toString(),
                    keys(row[5]),
                    parameterSampleHistory.displayValues(row[3] == null ? null : row[3].toString())));
        }
        return byAsset;
    }

    private List<String> keys(Object raw) {
        if (raw == null) {
            return null;
        }
        try {
            List<String> keys = objectMapper.readValue(raw.toString(), KEY_LIST);
            return keys == null || keys.isEmpty() ? null : keys;
        } catch (Exception ex) {
            return null;
        }
    }

    private static List<Long> distinct(Collection<Long> ids) {
        return ids == null ? List.of() : ids.stream().filter(Objects::nonNull).distinct().toList();
    }

    private static Long longOf(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
