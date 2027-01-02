package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AlarmListFilter;
import com.hnp.backendofflinefirst.domain.AlarmState;
import com.hnp.backendofflinefirst.domain.AssetConditionState;
import com.hnp.backendofflinefirst.domain.AssetCriticality;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AssetCondition;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.service.alarm.AlarmService;
import com.hnp.backendofflinefirst.ui.FaMessages;
import com.hnp.backendofflinefirst.ui.ReadingBreachCauseText;
import com.hnp.backendofflinefirst.util.DateUtils;
import com.hnp.backendofflinefirst.util.ExcelUtils;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Excel files of the operational queues — alarms, maintenance needs and asset conditions — each
 * narrowed by <b>exactly</b> what its page shows and in the page's order, in the reader's scope.
 *
 * <p>The headers are the page's own column titles, in Persian, and states are written as the page
 * writes them: these files are read by people, and nothing imports them back (the master-data
 * exports, which are import templates, keep their English keys).
 *
 * <p>Every file stops at {@code excel.export.max-rows} (at most 200,000), with a first-row note
 * when it was cut; names are read in chunks so a large file never binds more parameters than
 * PostgreSQL accepts in one statement.
 */
@Service
@RequiredArgsConstructor
public class OperationalListExportService {

    /** Well under PostgreSQL's 65,535 bind parameters per statement. */
    private static final int LOOKUP_CHUNK = 1_000;

    private final AlarmService alarmService;
    private final MaintenanceNeedService needService;
    private final AssetConditionService conditionService;
    private final AssetEntryRepository assetEntryRepository;
    private final OperationalUnitRepository operationalUnitRepository;
    private final ReferenceLabelService labels;
    private final ReadingBreachCauseText breachCauses;
    private final AppSettingsService appSettingsService;
    private final DateUtils dateUtils;
    private final com.hnp.backendofflinefirst.repository.OutboundRequestRepository needActionRequestRepository;
    private final com.hnp.backendofflinefirst.ui.FormFilingLabels formFilingLabels;

    @Transactional(readOnly = true)
    public void exportAlarms(AlarmListFilter filter, HttpServletResponse response) throws IOException {
        List<Alarm> alarms = alarmService.findVisible(filter, exportPage()).getContent();
        Map<Long, AssetEntry> assets = assets(alarms.stream().map(Alarm::getAssetId).toList());
        Map<Long, String> units = units(alarms.stream().map(Alarm::getOperationalUnitId).toList());
        Map<Long, String> users = users(alarms.stream()
                .flatMap(alarm -> java.util.stream.Stream.of(alarm.getAcknowledgedByUserId(), alarm.getClosedByUserId()))
                .toList());
        Map<Long, String> formTitles = formFilingLabels.titlesBySubmission(
                alarms.stream().map(Alarm::getFormSubmissionId).toList());
        List<String[]> rows = new ArrayList<>(alarms.size());
        for (Alarm alarm : alarms) {
            AssetEntry asset = alarm.getAssetId() == null ? null : assets.get(alarm.getAssetId());
            rows.add(new String[]{
                    String.valueOf(alarm.getId()),
                    alarm.getSeverity() == null ? "" : severityLabel(alarm.getSeverity().name()),
                    alarm.getPriority() == null ? "" : alarm.getPriority().labelFa(),
                    asset == null ? "" : asset.getAssetCode(),
                    alarm.getAssetName(),
                    asset == null ? "" : AssetCriticality.labelOf(asset.getCriticality()),
                    alarm.getFieldLabel() != null ? alarm.getFieldLabel() : alarm.getFieldKey(),
                    alarm.getLastValue(),
                    alarm.getFieldUnit(),
                    alarm.getLastBreachCause() == null ? "" : breachCauses.labelOf(alarm.getLastBreachCause()),
                    String.valueOf(alarm.getOccurrenceCount()),
                    alarm.getOperationalUnitId() == null ? "" : units.get(alarm.getOperationalUnitId()),
                    dateUtils.format(alarm.getFirstReadingAt()),
                    dateUtils.format(alarm.getLastReadingAt()),
                    alarmStateLabel(alarm.getState()),
                    alarm.getReturnedToNormalAt() == null ? "" : dateUtils.format(alarm.getReturnedToNormalAt()),
                    name(users, alarm.getAcknowledgedByUserId()),
                    alarm.getAckComment(),
                    alarm.getClosedAt() == null ? "" : dateUtils.format(alarm.getClosedAt()),
                    alarm.getCloseReason() == null ? "" : alarm.getCloseReason().labelFa(),
                    alarm.getCloseComment(),
                    // Last, so a sheet built on the 2026-12-08 column positions still reads.
                    readingSource(alarm.getLogSheetId(), alarm.getFormSubmissionId(), formTitles)
            });
        }
        write(response, "alarms-export.xlsx", "alarms", new String[]{
                "شناسه", "شدت", "اولویت", "کد تجهیز", "نام تجهیز", "اهمیت تجهیز", "پارامتر", "آخرین مقدار",
                "واحد اندازه‌گیری", "علت", "تکرار", "واحد عملیاتی", "اولین قرائت", "آخرین قرائت", "وضعیت",
                "بازگشت به حالت عادی", "پیگیری‌کننده", "یادداشت پیگیری", "زمان بستن", "علت بستن", "یادداشت بستن",
                "منبع آخرین قرائت"
        }, rows);
    }

    @Transactional(readOnly = true)
    public void exportNeeds(Collection<MaintenanceNeedState> states, Long assetId,
                            HttpServletResponse response) throws IOException {
        exportNeeds(states, assetId, null, null, response);
    }

    @Transactional(readOnly = true)
    public void exportNeeds(Collection<MaintenanceNeedState> states, Long assetId, MaintenanceNeedService.Source source,
                            com.hnp.backendofflinefirst.domain.NeedUnitRole role, HttpServletResponse response) throws IOException {
        List<AssetMaintenanceNeed> needs = needService.findVisible(states, assetId, source, role, exportPage()).getContent();
        Map<Long, String> units = units(needs.stream().flatMap(need -> need.getUnits().keySet().stream()).toList());
        Map<Long, String> users = users(needs.stream().map(AssetMaintenanceNeed::getRaisedByUserId).toList());
        Map<Long, String> formTitles = formFilingLabels.titlesBySubmission(
                needs.stream().map(AssetMaintenanceNeed::getFormSubmissionId).toList());
        // V71: the newest request each need sent to another system, one query for the file.
        Map<Long, com.hnp.backendofflinefirst.entity.OutboundRequest> latestRequest = new java.util.HashMap<>();
        if (!needs.isEmpty()) {
            for (var request : needActionRequestRepository.findLatestByNeedIds(
                    needs.stream().map(AssetMaintenanceNeed::getId).toList())) {
                latestRequest.putIfAbsent(request.getNeedId(), request);
            }
        }
        List<String[]> rows = new ArrayList<>(needs.size());
        for (AssetMaintenanceNeed need : needs) {
            var lr = latestRequest.get(need.getId());
            rows.add(new String[]{
                    String.valueOf(need.getId()),
                    need.getPriority() == null ? "" : need.getPriority().labelFa(),
                    need.getAssetCode(),
                    need.getAssetName(),
                    need.getNeedTypeLabel(),
                    need.getDescription(),
                    need.owners().stream().map(units::get).collect(java.util.stream.Collectors.joining("، ")),
                    name(users, need.getRaisedByUserId()),
                    dateUtils.format(need.getRaisedAt()),
                    need.getState() == null ? "" : need.getState().labelFa(),
                    need.getStartedAt() == null ? "" : dateUtils.format(need.getStartedAt()),
                    need.getClosedAt() == null ? "" : dateUtils.format(need.getClosedAt()),
                    need.getCloseNote(),
                    need.getFormSubmissionId() == null ? "" : String.valueOf(need.getFormSubmissionId()),
                    need.getFormSubmissionId() == null ? "" : formTitles.getOrDefault(need.getFormSubmissionId(), ""),
                    need.getAlarmId() == null ? "" : String.valueOf(need.getAlarmId()),
                    lr == null ? "" : lr.getActionLabel() + " — " + lr.getState().labelFa(),
                    lr == null || lr.getExternalId() == null ? "" : lr.getExternalId(),
                    need.reporterUnitId() == null ? "" : units.get(need.reporterUnitId())
            });
        }
        // New columns go last (V67 «شمارهٔ آلارم», V71 the request to another system), so a sheet
        // built on the earlier column positions still reads.
        write(response, "maintenance-needs-export.xlsx", "needs", new String[]{
                "شناسه", "اولویت", "کد تجهیز", "نام تجهیز", "نوع نیاز", "شرح", "واحد عملیاتی", "ثبت‌کننده",
                "زمان ثبت", "وضعیت", "شروع اقدام", "زمان بستن", "یادداشت بستن", "شمارهٔ فرم", "فرم مبدأ",
                "شمارهٔ آلارم", "آخرین درخواست خارجی", "شمارهٔ خارجی", "واحد گزارش‌دهنده"
        }, rows);
    }

    /** As the page's «منبع» column words it (fragments/reading-source), without the link. */
    static String readingSource(Long logSheetId, Long formSubmissionId, Map<Long, String> formTitles) {
        if (logSheetId != null) {
            return "لاگ‌شیت #" + logSheetId;
        }
        if (formSubmissionId != null) {
            String title = formTitles.get(formSubmissionId);
            return (title != null ? title : "فرم") + " #" + formSubmissionId;
        }
        return "";
    }

    @Transactional(readOnly = true)
    public void exportConditions(AssetConditionState filter, HttpServletResponse response) throws IOException {
        exportConditions(filter, null, response);
    }

    /** The condition list with the page's search term, so the file matches the searched page. */
    public void exportConditions(AssetConditionState filter, String query, HttpServletResponse response) throws IOException {
        List<AssetCondition> conditions = conditionService.exportRows(filter, query, exportLimit());
        Map<Long, AssetEntry> assets = assets(conditions.stream().map(AssetCondition::getAssetId).toList());
        Map<Long, String> users = users(conditions.stream().map(AssetCondition::getReviewedByUserId).toList());
        List<String[]> rows = new ArrayList<>(conditions.size());
        for (AssetCondition condition : conditions) {
            AssetEntry asset = assets.get(condition.getAssetId());
            rows.add(new String[]{
                    asset == null ? "#" + condition.getAssetId() : asset.getAssetCode(),
                    asset == null ? "" : asset.getAssetName(),
                    asset == null ? "" : AssetCriticality.labelOf(asset.getCriticality()),
                    stateLabel(condition.getEffectiveState()),
                    stateLabel(condition.getSuggestedState()),
                    condition.getSuggestedReason(),
                    stateLabel(condition.getReviewedState()),
                    condition.getReviewNote(),
                    name(users, condition.getReviewedByUserId()),
                    condition.getReviewedAt() == null ? "" : dateUtils.format(condition.getReviewedAt()),
                    dateUtils.format(condition.getUpdatedAt()),
                    String.valueOf(condition.getAssetId())
            });
        }
        write(response, "asset-conditions-export.xlsx", "conditions", new String[]{
                "کد تجهیز", "نام تجهیز", "اهمیت تجهیز", "وضعیت", "پیشنهاد سامانه", "دلیل پیشنهاد",
                "بازبینی مهندسی", "یادداشت بازبینی", "بازبین", "زمان بازبینی", "آخرین تغییر",
                // Appended (2026-12-13), so a sheet built on the earlier positions still reads.
                "شناسهٔ تجهیز"
        }, rows);
    }

    // ------------------------------------------------------------------ helpers

    static String severityLabel(String severity) {
        return "DANGER".equals(severity) ? "خطر" : "هشدار";
    }

    /** As the queue writes it ({@code alarms.html}). */
    static String alarmStateLabel(AlarmState state) {
        if (state == null) {
            return "";
        }
        return switch (state) {
            case OPEN -> "تعیین تکلیف نشده";
            case ACKNOWLEDGED -> "در حال پیگیری";
            case CLOSED -> "بسته";
        };
    }

    private static String stateLabel(AssetConditionState state) {
        return state == null ? "" : state.labelFa();
    }

    private int exportLimit() {
        return Math.max(1, appSettingsService.getExcelExportMaxRows()) + 1; // +1 tells ExcelUtils it was cut
    }

    private Pageable exportPage() {
        // Unsorted: each queue's query states its own order, the page's order.
        return PageRequest.of(0, exportLimit());
    }

    private Map<Long, AssetEntry> assets(Collection<Long> ids) {
        return chunked(ids, chunk -> assetEntryRepository.findAllById(chunk), AssetEntry::getId);
    }

    private Map<Long, String> units(Collection<Long> ids) {
        Map<Long, OperationalUnit> found = chunked(ids, operationalUnitRepository::findAllById, OperationalUnit::getId);
        Map<Long, String> names = new HashMap<>();
        found.forEach((id, unit) -> names.put(id, unit.getName() != null ? unit.getName() : unit.getCode()));
        return names;
    }

    /** The people a file names are few (the plant's users), so one batch read, never one per row. */
    private Map<Long, String> users(Collection<Long> ids) {
        Set<Long> distinct = new LinkedHashSet<>();
        ids.stream().filter(Objects::nonNull).forEach(distinct::add);
        return labels.userDisplayNamesFor(distinct);
    }

    private static String name(Map<Long, String> names, Long id) {
        return id == null ? "" : names.getOrDefault(id, "کاربر #" + id);
    }

    private static <T> Map<Long, T> chunked(Collection<Long> ids, Function<List<Long>, List<T>> load,
                                            Function<T, Long> idOf) {
        Set<Long> distinct = new LinkedHashSet<>();
        ids.stream().filter(Objects::nonNull).forEach(distinct::add);
        List<Long> all = new ArrayList<>(distinct);
        Map<Long, T> byId = new HashMap<>();
        for (int from = 0; from < all.size(); from += LOOKUP_CHUNK) {
            for (T row : load.apply(all.subList(from, Math.min(all.size(), from + LOOKUP_CHUNK)))) {
                byId.put(idOf.apply(row), row);
            }
        }
        return byId;
    }

    private void write(HttpServletResponse response, String filename, String sheetName,
                       String[] headers, List<String[]> rows) throws IOException {
        int max = appSettingsService.getExcelExportMaxRows();
        ExcelUtils.writeWorkbook(response, filename, sheetName, headers, rows, max, FaMessages.exportTruncated(max));
    }
}
