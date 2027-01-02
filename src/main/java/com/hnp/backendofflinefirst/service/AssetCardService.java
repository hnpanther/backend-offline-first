package com.hnp.backendofflinefirst.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.domain.AssetCriticality;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.dto.AssetCardDto;
import com.hnp.backendofflinefirst.dto.AssetStatusMarks;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.domain.AssetConditionState;
import com.hnp.backendofflinefirst.entity.AssetCondition;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormParameterReadingRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormParameterReading;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.domain.ReadingSource;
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
    private final FormParameterReadingRepository formReadingRepository;
    private final FormSubmissionRepository formSubmissionRepository;
    private final FormDefinitionRepository formDefinitionRepository;

    /**
     * One card per asset id that still exists. {@code excludeSheetId} is the round being filled,
     * left out of its own history; {@code null} excludes nothing.
     */
    @Transactional(readOnly = true)
    public Map<Long, AssetCardDto> cardsFor(Collection<Long> assetIds, Long excludeSheetId) {
        return cardsFor(assetIds, excludeSheetId, true);
    }

    /**
     * {@code withHistory} false leaves out past rounds and filings and says «سوابق بیشتر» reaches
     * nothing (V83); alarms, needs, condition and criticality stay, because they are about safety now.
     */
    @Transactional(readOnly = true)
    public Map<Long, AssetCardDto> cardsFor(Collection<Long> assetIds, Long excludeSheetId, boolean withHistory) {
        List<Long> ids = distinct(assetIds);
        return ids.isEmpty() ? Map.of() : cardsOf(assetEntryRepository.findAllById(ids), excludeSheetId, withHistory);
    }

    /** The same for assets the caller has already read, so a round's bundle reads each asset once (R-82). */
    @Transactional(readOnly = true)
    public Map<Long, AssetCardDto> cardsOf(Collection<AssetEntry> assets, Long excludeSheetId, boolean withHistory) {
        List<Long> ids = distinct(assets.stream().map(AssetEntry::getId).toList());
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<Alarm>> live = liveAlarms(ids);
        Map<Long, List<AssetMaintenanceNeed>> needs = needService.liveForAssets(ids);
        Map<Long, AssetCondition> conditions = conditionService.conditionsFor(ids);
        Set<Long> viewerUnits = live.isEmpty() && needs.isEmpty() ? Set.of() : assetAccessService.visibleUnitIds();
        int perAsset = withHistory ? appSettingsService.getAssetCardRecentRounds() : 0;
        int historyMaxRounds = withHistory ? appSettingsService.getAssetCardHistoryMaxRounds() : 0;
        Map<Long, List<AssetCardDto.RecentRound>> rounds = perAsset == 0
                ? Map.of()
                : roundsByAsset(ids, Long.MAX_VALUE, Long.MAX_VALUE, excludeSheetId, perAsset);
        Map<Long, List<AssetCardDto.RecentFiling>> filings = perAsset == 0 ? Map.of() : filingsByAsset(ids, perAsset);

        long asOf = System.currentTimeMillis();
        Map<Long, AssetCardDto> cards = new LinkedHashMap<>();
        for (AssetEntry asset : assets) {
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
                    historyMaxRounds,
                    filings.get(asset.getId())));
        }
        return cards;
    }

    /**
     * The at-a-glance marks of these assets (2026-12-13) — open alarms, live needs, a condition
     * other than NORMAL — for a list of asset rows: the sheet page's assets and the asset register.
     * Three queries whatever the number of assets, and no history: a card's recent rounds are what
     * makes {@link #cardsFor} the expensive call, and a list needs none of them. Every id asked
     * for has an entry, {@link AssetStatusMarks#QUIET} when nothing is live.
     */
    @Transactional(readOnly = true)
    public Map<Long, AssetStatusMarks> marksFor(Collection<Long> assetIds) {
        List<Long> ids = distinct(assetIds);
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<Alarm>> live = liveAlarms(ids);
        Map<Long, List<AssetMaintenanceNeed>> needs = needService.liveForAssets(ids);
        Map<Long, AssetCondition> conditions = conditionService.conditionsFor(ids);
        Map<Long, AssetStatusMarks> marks = new LinkedHashMap<>();
        for (Long id : ids) {
            List<Alarm> alarms = live.getOrDefault(id, List.of());
            AssetCondition condition = conditions.get(id);
            String state = conditionOf(condition);
            marks.put(id, new AssetStatusMarks(
                    levelOf(alarms),
                    alarms.size(),
                    needs.getOrDefault(id, List.of()).size(),
                    state == null || AssetCardDto.NORMAL.equals(state) ? null : state,
                    condition != null && condition.getReviewedState() != null));
        }
        return marks;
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
        return history(assetId, excludeSheetId, beforeAt, beforeSheetId, null, ReadingSource.ROUND, limit);
    }

    /**
     * Older history of one asset from the chosen source (2026-12-13), newest first.
     * {@code ROUND} is exactly the rounds-only history. Otherwise rounds and accepted filings
     * share one order — time descending, at one instant a round before a filing, then the id
     * descending — and one ceiling counted from the newest occasion: the top {@code cap + 1} of
     * each source are read (two bounded index scans), merged, and sliced, so no cursor reaches
     * past the ceiling.
     */
    @Transactional(readOnly = true)
    public AssetCardDto.HistoryPage history(Long assetId, Long excludeSheetId, Long beforeAt, Long beforeSheetId,
                                            Long beforeFilingId, ReadingSource source, Integer limit) {
        ReadingSource wanted = source == null ? ReadingSource.ROUND : source;
        if (wanted != ReadingSource.ROUND) {
            return mixedHistory(assetId, excludeSheetId, beforeAt, beforeSheetId, beforeFilingId, wanted, limit);
        }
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

    /** One round or filing in the mixed history: its time, its rank at one instant, its id. */
    private record Occasion(long at, int rank, long id, AssetCardDto.RecentRound round,
                            AssetCardDto.RecentFiling filing) {

        static final Comparator<Occasion> NEWEST_FIRST = Comparator
                .comparingLong(Occasion::at).reversed()
                .thenComparingInt(Occasion::rank)
                .thenComparing(Comparator.comparingLong(Occasion::id).reversed());

        boolean olderThan(long cursorAt, int cursorRank, long cursorId) {
            return at < cursorAt || (at == cursorAt && (rank > cursorRank || (rank == cursorRank && id < cursorId)));
        }
    }

    private AssetCardDto.HistoryPage mixedHistory(Long assetId, Long excludeSheetId, Long beforeAt,
                                                  Long beforeSheetId, Long beforeFilingId, ReadingSource source,
                                                  Integer limit) {
        int cap = appSettingsService.getAssetCardHistoryMaxRounds();
        if (assetId == null || cap == 0) {
            return new AssetCardDto.HistoryPage(List.of(), null, cap, null, List.of());
        }
        int size = limit == null ? DEFAULT_HISTORY_PAGE : Math.clamp(limit, 1, MAX_HISTORY_PAGE);
        List<Occasion> all = new ArrayList<>();
        if (source.includesRounds()) {
            for (AssetCardDto.RecentRound round : roundsByAsset(List.of(assetId), Long.MAX_VALUE, Long.MAX_VALUE,
                    excludeSheetId, cap + 1).getOrDefault(assetId, List.of())) {
                all.add(new Occasion(round.acceptedAt(), 0, round.logSheetId(), round, null));
            }
        }
        if (source.includesForms()) {
            for (AssetCardDto.RecentFiling filing : filingsByAsset(List.of(assetId), cap + 1)
                    .getOrDefault(assetId, List.of())) {
                all.add(new Occasion(filing.readAt(), 1, filing.formSubmissionId(), null, filing));
            }
        }
        all.sort(Occasion.NEWEST_FIRST);
        boolean beyondCap = all.size() > cap;
        long at = beforeAt == null ? Long.MAX_VALUE : beforeAt;
        int rank = beforeFilingId != null ? 1 : 0;
        long id = beforeFilingId != null ? beforeFilingId : beforeSheetId != null ? beforeSheetId : Long.MAX_VALUE;
        List<Occasion> older = (beyondCap ? all.subList(0, cap) : all).stream()
                .filter(occasion -> occasion.olderThan(at, rank, id))
                .toList();
        boolean more = older.size() > size;
        List<Occasion> page = more ? older.subList(0, size) : older;
        AssetCardDto.Cursor next = null;
        if (more) {
            Occasion last = page.get(page.size() - 1);
            next = last.round() != null
                    ? new AssetCardDto.Cursor(last.at(), last.id(), null)
                    : new AssetCardDto.Cursor(last.at(), null, last.id());
        }
        return new AssetCardDto.HistoryPage(
                page.stream().map(Occasion::round).filter(Objects::nonNull).toList(),
                next, cap, !more && beyondCap ? Boolean.TRUE : null,
                page.stream().map(Occasion::filing).filter(Objects::nonNull).toList());
    }

    /**
     * The newest accepted filings of each asset, at most {@code perAsset} each, newest first.
     * One statement for the filings of every asset (a bounded index scan per asset), and — only
     * when some asset has one — one for their readings and one each for the filings and forms
     * behind the titles.
     */
    Map<Long, List<AssetCardDto.RecentFiling>> filingsByAsset(List<Long> ids, int perAsset) {
        List<Object[]> rows = formReadingRepository.findRecentFilingsForAssets(ids.toArray(Long[]::new), perAsset);
        if (rows.isEmpty()) {
            return Map.of();
        }
        record Pair(long asset, long filing) { }
        Map<Pair, Long> readAt = new LinkedHashMap<>();
        Set<Long> filingIds = new java.util.LinkedHashSet<>();
        Set<Long> assetIds = new java.util.LinkedHashSet<>();
        for (Object[] row : rows) {
            Long asset = longOf(row[0]);
            Long filing = longOf(row[1]);
            Long at = longOf(row[2]);
            if (asset == null || filing == null || at == null) {
                continue;
            }
            readAt.putIfAbsent(new Pair(asset, filing), at);
            filingIds.add(filing);
            assetIds.add(asset);
        }
        Map<Pair, List<FormParameterReading>> samples = new java.util.HashMap<>();
        for (FormParameterReading sample : formReadingRepository.findActiveForAssetsAndSubmissions(assetIds, filingIds)) {
            Pair pair = new Pair(sample.getAssetId(), sample.getFormSubmissionId());
            if (readAt.containsKey(pair)) {
                samples.computeIfAbsent(pair, key -> new ArrayList<>()).add(sample);
            }
        }
        Map<Long, String> titles = filingTitles(filingIds);
        Map<Long, List<AssetCardDto.RecentFiling>> byAsset = new LinkedHashMap<>();
        for (Map.Entry<Pair, Long> entry : readAt.entrySet()) {
            Pair pair = entry.getKey();
            List<FormParameterReading> own = new ArrayList<>(samples.getOrDefault(pair, List.of()));
            own.sort(Comparator.comparing(FormParameterReading::getId, Comparator.nullsLast(Comparator.naturalOrder())));
            Map<String, String> values = new LinkedHashMap<>();
            List<String> breached = new ArrayList<>();
            String worst = null;
            for (FormParameterReading sample : own) {
                String text = ParameterSampleHistory.readingText(sample.getValueText(), sample.getNumericValue());
                if (text != null && sample.getFieldKey() != null) {
                    values.putIfAbsent(sample.getFieldKey(), text);
                }
                String severity = sample.getSeverity();
                if ("DANGER".equals(severity) || "WARNING".equals(severity)) {
                    breached.add(sample.getFieldKey());
                    worst = "DANGER".equals(severity) || "DANGER".equals(worst) ? "DANGER" : "WARNING";
                }
            }
            byAsset.computeIfAbsent(pair.asset(), key -> new ArrayList<>()).add(new AssetCardDto.RecentFiling(
                    pair.filing(), entry.getValue(), titles.get(pair.filing()),
                    worst == null ? FieldValidationSeverity.OK.name() : worst,
                    breached.isEmpty() ? null : breached, values));
        }
        return byAsset;
    }

    private Map<Long, String> filingTitles(Set<Long> filingIds) {
        Map<Long, Long> formOf = new java.util.HashMap<>();
        for (FormSubmission filing : formSubmissionRepository.findAllById(filingIds)) {
            if (filing.getFormDefinitionId() != null) {
                formOf.put(filing.getId(), filing.getFormDefinitionId());
            }
        }
        Map<Long, String> formTitles = new java.util.HashMap<>();
        if (!formOf.isEmpty()) {
            for (FormDefinition form : formDefinitionRepository.findAllById(new java.util.HashSet<>(formOf.values()))) {
                formTitles.put(form.getId(), form.getTitle());
            }
        }
        Map<Long, String> titles = new java.util.HashMap<>();
        formOf.forEach((filing, form) -> {
            String title = formTitles.get(form);
            if (title != null) {
                titles.put(filing, title);
            }
        });
        return titles;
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
