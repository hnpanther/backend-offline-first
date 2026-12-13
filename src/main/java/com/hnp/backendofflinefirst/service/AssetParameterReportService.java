package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.domain.ReadingBreachCause;
import com.hnp.backendofflinefirst.domain.ReadingSource;
import com.hnp.backendofflinefirst.dto.AssetParameterChartPoint;
import com.hnp.backendofflinefirst.dto.AssetParameterChartSeries;
import com.hnp.backendofflinefirst.dto.AssetParameterReadingRow;
import com.hnp.backendofflinefirst.dto.AssetParameterValueRow;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormParameterReading;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormParameterReadingRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.util.DateUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class AssetParameterReportService {

    private final LogSheetEntryRepository logSheetEntryRepository;
    private final LogSheetRepository logSheetRepository;
    private final AssetEntryRepository assetEntryRepository;
    private final AssetAccessService assetAccessService;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final DateUtils dateUtils;
    private final FormParameterReadingRepository formReadingRepository;
    private final FormSubmissionRepository formSubmissionRepository;
    private final FormDefinitionRepository formDefinitionRepository;

    /**
     * Reporting scope, not registry scope — an asset reached through a log sheet the user
     * is responsible for is reportable even if its location belongs to another unit.
     * See {@code AssetAccessService}'s reporting-scope section.
     */
    public Optional<AssetEntry> findAsset(Long assetId) {
        return assetAccessService.findReportable(assetId);
    }

    /**
     * The parameters this asset actually has, and the bands they are actually judged against.
     *
     * <p>Full resolution chain — class, then sub-class, then the asset's own overrides — because
     * this is what draws the threshold lines on the per-asset chart. Reading the class's bands
     * here would put a line on the graph that no reading was ever judged against, which is a
     * worse answer than drawing no line at all.
     *
     * <p>The list itself is today's configuration, including a parameter switched off since,
     * because that is what the dropdown offers. The threshold lines are not: each chart point
     * carries the band frozen on its own sheet. See {@link #buildChartSeries}.
     *
     * <p><strong>A parameter that has been switched off is still here</strong>, marked
     * {@code deleted} so the page can say so. This is the one caller that wants that: a reading
     * taken while the parameter existed is still in {@code form_data}, and without its
     * definition the history prints a bare key with no unit and calls a danger reading
     * {@code OK}, while the chart refuses to draw at all. Covers all three layers — class,
     * sub-class and the asset's own list. See
     * {@code LogSheetFieldDefinitionsService.resolveForReporting}.
     *
     * <p>A disabled parameter nobody ever answered is also listed, and that is accepted rather
     * than filtered: answering "did any reading use this key" costs a jsonb scan per page load,
     * and the case barely arises — a parameter with no readings can be deleted outright, which
     * is exactly what the class page offers when nothing references it.
     */
    public List<FieldDefinition> fieldDefinitionsForAsset(AssetEntry asset) {
        return fieldDefinitionsService.resolveForReporting(asset).stream()
                .sorted(Comparator
                        .comparing((FieldDefinition fd) -> fd.getOrder() != null ? fd.getOrder() : Integer.MAX_VALUE)
                        .thenComparing(FieldDefinition::getKey, Comparator.nullsLast(String::compareTo)))
                .toList();
    }

    /**
     * One page of the asset's readings from the chosen source, newest first.
     *
     * <h2>Where the readings come from (2026-12-13)</h2>
     * <p>{@link ReadingSource#ROUND} is the accepted rounds, read exactly as before. A form
     * filing's readings are its active asset-parameter samples ({@code form_parameter_readings},
     * V40) — what the alarm queue already judges — with the severity stored at submission and
     * the label, unit and value frozen on the sample. A page counts <em>occasions</em>, one per
     * round entry or filing, as the round history always has.
     *
     * <h2>Cost</h2>
     * <p>An asset no accepted filing ever recorded is read by the round path whatever the
     * source — one index probe decides it — so the plant's common case costs exactly what it
     * did. Otherwise one union statement picks the page's occasions and two batched reads fill
     * them (see {@code FormParameterReadingRepository.OCCASIONS}).
     */
    public Page<AssetParameterValueRow> buildValueHistoryPage(Long assetId,
                                                               String fieldKey,
                                                               Long from,
                                                               Long to,
                                                               ReadingSource source,
                                                               Pageable pageable) {
        if (assetId == null) {
            return Page.empty(pageable);
        }
        ReadingSource effective = effectiveSource(assetId, source);
        if (effective == null) {
            return Page.empty(pageable);
        }
        boolean oneParameter = fieldKey != null && !fieldKey.isBlank();
        if (effective != ReadingSource.ROUND) {
            return mergedHistoryPage(assetId, oneParameter ? fieldKey : null, from, to, effective, pageable);
        }
        // A selected parameter pages the rounds that stored it. Paging every round of the asset
        // and dropping the rest in Java leaves a parameter with no value on as many pages as
        // the asset has rounds.
        Page<Object[]> rawPage = oneParameter
                ? logSheetEntryRepository.findSubmittedReadingsForField(
                        assetId, LogSheetStatus.COMPLETED_STATUSES, from, to, fieldKey, pageable)
                : logSheetEntryRepository.findSubmittedReadingRowsByAssetId(
                        assetId, LogSheetStatus.COMPLETED_STATUSES, from, to, pageable);
        Map<String, FieldDefinition> defsByKey = definitionsByKey(assetId);
        List<AssetParameterValueRow> rows = new ArrayList<>();
        for (Object[] raw : rawPage.getContent()) {
            rows.addAll(flattenReading(toReadingRow(raw), defsByKey, fieldKey));
        }
        return new PageImpl<>(rows, pageable, rawPage.getTotalElements());
    }

    /**
     * The source the history actually needs to read: {@code null} when it can hold nothing (only
     * forms asked for, and no filing ever recorded a reading on the asset), {@code ROUND} when
     * no filing did and both were asked for.
     */
    private ReadingSource effectiveSource(Long assetId, ReadingSource source) {
        ReadingSource asked = source == null ? ReadingSource.ROUND : source;
        if (asked == ReadingSource.ROUND) {
            return asked;
        }
        boolean hasForms = formReadingRepository.existsByAssetIdAndActiveTrue(assetId);
        if (hasForms) {
            return asked;
        }
        return asked == ReadingSource.FORM ? null : ReadingSource.ROUND;
    }

    private Page<AssetParameterValueRow> mergedHistoryPage(Long assetId, String fieldKey, Long from, Long to,
                                                            ReadingSource source, Pageable pageable) {
        boolean rounds = source.includesRounds();
        boolean forms = source.includesForms();
        List<Object[]> occasions = formReadingRepository.findHistoryOccasions(
                assetId, rounds, forms, from, to, fieldKey, pageable.getPageSize(), pageable.getOffset());
        long total = occasions.size() < pageable.getPageSize() && pageable.getOffset() == 0
                ? occasions.size()
                : formReadingRepository.countHistoryOccasions(assetId, rounds, forms, from, to, fieldKey);

        List<Long> entryIds = new ArrayList<>();
        List<Long> submissionIds = new ArrayList<>();
        for (Object[] occasion : occasions) {
            Long id = ((Number) occasion[1]).longValue();
            if ("R".equals(String.valueOf(occasion[0]))) {
                entryIds.add(id);
            } else {
                submissionIds.add(id);
            }
        }
        Map<Long, AssetParameterReadingRow> roundsById = new HashMap<>();
        if (!entryIds.isEmpty()) {
            for (Object[] raw : logSheetEntryRepository.findReadingRowsByEntryIds(entryIds)) {
                AssetParameterReadingRow row = toReadingRow(raw);
                roundsById.put(row.entryId(), row);
            }
        }
        Map<Long, List<FormParameterReading>> samplesByFiling = new LinkedHashMap<>();
        Map<Long, FormSubmission> filings = new HashMap<>();
        Map<Long, String> formTitles = new HashMap<>();
        if (!submissionIds.isEmpty()) {
            for (FormParameterReading sample : formReadingRepository.findActiveForAssetAndSubmissions(assetId, submissionIds)) {
                samplesByFiling.computeIfAbsent(sample.getFormSubmissionId(), k -> new ArrayList<>()).add(sample);
            }
            formSubmissionRepository.findAllById(submissionIds).forEach(f -> filings.put(f.getId(), f));
            List<Long> formIds = filings.values().stream().map(FormSubmission::getFormDefinitionId)
                    .filter(java.util.Objects::nonNull).distinct().toList();
            if (!formIds.isEmpty()) {
                formDefinitionRepository.findAllById(formIds).forEach(d -> formTitles.put(d.getId(), d.getTitle()));
            }
        }

        Map<String, FieldDefinition> defsByKey = definitionsByKey(assetId);
        List<AssetParameterValueRow> rows = new ArrayList<>();
        for (Object[] occasion : occasions) {
            Long id = ((Number) occasion[1]).longValue();
            if ("R".equals(String.valueOf(occasion[0]))) {
                AssetParameterReadingRow round = roundsById.get(id);
                if (round != null) {
                    rows.addAll(flattenReading(round, defsByKey, fieldKey));
                }
                continue;
            }
            FormSubmission filing = filings.get(id);
            String title = filing == null ? null : formTitles.get(filing.getFormDefinitionId());
            String reporter = filing == null ? null : filing.getReportedByName();
            for (FormParameterReading sample : samplesByFiling.getOrDefault(id, List.of())) {
                if (fieldKey != null && !fieldKey.equalsIgnoreCase(sample.getFieldKey())) {
                    continue;
                }
                rows.add(formRow(sample, defsByKey, title, reporter));
            }
        }
        return new PageImpl<>(rows, pageable, total);
    }

    /**
     * One form sample as a history row. The label, unit and severity are the sample's own,
     * frozen at submission — the form judged it, this page reports the judgement. Today's
     * definition is consulted only for whether the parameter has since been switched off.
     */
    private AssetParameterValueRow formRow(FormParameterReading sample, Map<String, FieldDefinition> defsByKey,
                                           String formTitle, String reporter) {
        FieldDefinition fd = definitionFor(defsByKey, sample.getFieldKey());
        String label = sample.getFieldLabel() != null ? sample.getFieldLabel()
                : fd != null && fd.getLabel() != null ? fd.getLabel() : sample.getFieldKey();
        String unit = sample.getFieldUnit() != null ? sample.getFieldUnit() : fd != null ? fd.getUnit() : null;
        String value = ParameterSampleHistory.readingText(sample.getValueText(), sample.getNumericValue());
        if (value == null) {
            value = formatValue(sample.getValueText());
        }
        return new AssetParameterValueRow(
                sample.getReadAt(),
                dateUtils.format(sample.getReadAt()),
                fd != null ? fd.getKey() : sample.getFieldKey(),
                label,
                value,
                unit,
                storedSeverity(sample.getSeverity()),
                null,
                formTitle,
                reporter,
                fd != null && fd.isDeleted(),
                sample.getFormSubmissionId());
    }

    private static FieldDefinition definitionFor(Map<String, FieldDefinition> defsByKey, String key) {
        if (key == null) {
            return null;
        }
        FieldDefinition exact = defsByKey.get(key);
        if (exact != null) {
            return exact;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        for (FieldDefinition fd : defsByKey.values()) {
            if (fd.getKey() != null && fd.getKey().toLowerCase(Locale.ROOT).equals(lower)) {
                return fd;
            }
        }
        return null;
    }

    private static FieldValidationSeverity storedSeverity(String stored) {
        if (stored == null) {
            return FieldValidationSeverity.OK;
        }
        try {
            return FieldValidationSeverity.valueOf(stored.trim());
        } catch (IllegalArgumentException ex) {
            return FieldValidationSeverity.OK;
        }
    }

    /**
     * The history table as a file, for the same asset, parameter and window the page is showing.
     * Reporting scope is checked here, not only on the page: a link with another asset id must
     * not become a spreadsheet.
     */
    public List<AssetParameterValueRow> valueHistoryForExport(Long assetId, String fieldKey,
                                                               Long from, Long to, ReadingSource source, int max) {
        if (assetId == null || findAsset(assetId).isEmpty()) {
            throw new AccessDeniedException("Asset is outside reporting scope.");
        }
        int cap = Math.max(1, max);
        return buildValueHistoryPage(assetId, fieldKey, from, to, source, PageRequest.of(0, cap + 1)).getContent();
    }

    /**
     * The trend of one numeric parameter from the chosen source, oldest first. A round's point
     * carries the band its sheet froze; a filing's point continues the band of the round before
     * it (see {@link AssetParameterChartPoint}).
     */
    public Optional<AssetParameterChartSeries> buildChartSeries(Long assetId,
                                                                 String fieldKey,
                                                                 Long from,
                                                                 Long to,
                                                                 ReadingSource source) {
        if (assetId == null || fieldKey == null || fieldKey.isBlank()) {
            return Optional.empty();
        }
        if (findAsset(assetId).isEmpty()) {
            return Optional.empty();
        }
        Map<String, FieldDefinition> defsByKey = definitionsByKey(assetId);
        FieldDefinition field = defsByKey.get(fieldKey);
        if (field == null || !"number".equals(field.getDataType())) {
            return Optional.empty();
        }

        ReadingSource effective = effectiveSource(assetId, source);
        if (effective == null) {
            return Optional.empty();
        }
        List<AssetParameterReadingRow> rows = new ArrayList<>();
        List<AssetParameterReadingRow> roundRows = effective.includesRounds()
                ? loadReadingRowsAsc(assetId, from, to) : List.of();
        for (AssetParameterReadingRow row : roundRows) {
            if (row.formData() == null || !row.formData().containsKey(fieldKey)) {
                continue;
            }
            if (toDouble(row.formData().get(fieldKey)) == null || row.recordedAt() == null) {
                continue;
            }
            rows.add(row);
        }
        List<FormParameterReading> samples = effective.includesForms()
                ? formReadingRepository.findNumericSeries(assetId, fieldKey, from, to) : List.of();
        if (rows.isEmpty() && samples.isEmpty()) {
            return Optional.empty();
        }

        Map<Long, LogSheet> sheets = sheetsOf(rows);
        List<AssetParameterChartPoint> roundPoints = new ArrayList<>();
        for (AssetParameterReadingRow row : rows) {
            Double numeric = toDouble(row.formData().get(fieldKey));
            Band band = bandFor(sheets.get(row.logSheetId()), assetId, row, fieldKey);
            roundPoints.add(new AssetParameterChartPoint(
                    row.recordedAt(), numeric, row.logSheetId(),
                    band.warningMin, band.warningMax, band.dangerMin, band.dangerMax,
                    null, rateBreachOf(row.breachCauses(), fieldKey)));
        }
        List<AssetParameterChartPoint> points = mergeFormPoints(roundPoints, samples);
        return Optional.of(new AssetParameterChartSeries(
                fieldKey,
                field.getLabel() != null ? field.getLabel() : fieldKey,
                field.getUnit(),
                points
        ));
    }

    /**
     * The warning and danger bounds that judged this reading, from the sheet's freeze.
     * No freeze, or a gate that suppressed the parameter, leaves every bound null.
     */
    private Band bandFor(LogSheet sheet, Long assetId, AssetParameterReadingRow row, String fieldKey) {
        if (sheet == null) {
            return Band.NONE;
        }
        FieldDefinition frozen = fieldDefinitionsService.frozenForAsset(sheet, row.classId(), assetId).stream()
                .filter(def -> fieldKey.equals(def.getKey()))
                .findFirst()
                .orElse(null);
        if (frozen == null) {
            return Band.NONE;
        }
        Map<String, Object> thresholds = FieldValidationSupport.thresholdsFor(frozen.getValidation(), row.formData());
        if (thresholds == null) {
            return Band.NONE;
        }
        return new Band(
                FieldValidationSupport.rangeMin(thresholds, FieldValidationSupport.KEY_WARNING),
                FieldValidationSupport.rangeMax(thresholds, FieldValidationSupport.KEY_WARNING),
                FieldValidationSupport.rangeMin(thresholds, FieldValidationSupport.KEY_DANGER),
                FieldValidationSupport.rangeMax(thresholds, FieldValidationSupport.KEY_DANGER));
    }

    private Map<Long, LogSheet> sheetsOf(List<AssetParameterReadingRow> rows) {
        List<Long> ids = rows.stream().map(AssetParameterReadingRow::logSheetId).filter(id -> id != null).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<LogSheet> found = logSheetRepository.findAllById(ids);
        if (found == null) {
            return Map.of();
        }
        Map<Long, LogSheet> byId = new LinkedHashMap<>();
        for (LogSheet sheet : found) {
            if (sheet.getId() != null) {
                byId.put(sheet.getId(), sheet);
            }
        }
        return byId;
    }

    private record Band(Double warningMin, Double warningMax, Double dangerMin, Double dangerMax) {
        static final Band NONE = new Band(null, null, null, null);
    }

    /**
     * Round points and form samples, both oldest first, merged into one time line. At the same
     * instant the round comes first. A form point takes the bounds of the last round point
     * before it, so a threshold line does not break at a filing.
     */
    /**
     * Whether the round's stored cause for this parameter includes a rate jump. The key is
     * matched case-insensitively, as every reader of {@code form_data} does.
     */
    static boolean rateBreachOf(Map<String, String> causes, String fieldKey) {
        if (causes == null || fieldKey == null) {
            return false;
        }
        String cause = causes.get(fieldKey);
        if (cause == null) {
            for (Map.Entry<String, String> e : causes.entrySet()) {
                if (fieldKey.equalsIgnoreCase(e.getKey())) {
                    cause = e.getValue();
                    break;
                }
            }
        }
        return ReadingBreachCause.includesRate(cause);
    }

    static List<AssetParameterChartPoint> mergeFormPoints(List<AssetParameterChartPoint> roundPoints,
                                                         List<FormParameterReading> samples) {
        if (samples.isEmpty()) {
            return roundPoints;
        }
        List<AssetParameterChartPoint> merged = new ArrayList<>(roundPoints.size() + samples.size());
        int r = 0;
        AssetParameterChartPoint lastRound = null;
        for (FormParameterReading sample : samples) {
            if (sample.getReadAt() == null || sample.getNumericValue() == null
                    || !Double.isFinite(sample.getNumericValue())) {
                continue;
            }
            while (r < roundPoints.size() && roundPoints.get(r).timestamp() <= sample.getReadAt()) {
                lastRound = roundPoints.get(r++);
                merged.add(lastRound);
            }
            merged.add(new AssetParameterChartPoint(
                    sample.getReadAt(), sample.getNumericValue(), null,
                    lastRound == null ? null : lastRound.warningMin(),
                    lastRound == null ? null : lastRound.warningMax(),
                    lastRound == null ? null : lastRound.dangerMin(),
                    lastRound == null ? null : lastRound.dangerMax(),
                    sample.getFormSubmissionId(),
                    ReadingBreachCause.includesRate(sample.getBreachCause())));
        }
        while (r < roundPoints.size()) {
            merged.add(roundPoints.get(r++));
        }
        return merged;
    }

    /** How many reading occasions (round entries and filings) the source holds in the window. */
    public long countSubmittedReadings(Long assetId, Long from, Long to, ReadingSource source) {
        if (assetId == null) {
            return 0;
        }
        ReadingSource effective = effectiveSource(assetId, source);
        if (effective == null) {
            return 0;
        }
        if (effective != ReadingSource.ROUND) {
            return formReadingRepository.countHistoryOccasions(assetId, effective.includesRounds(),
                    effective.includesForms(), from, to, null);
        }
        return logSheetEntryRepository.findSubmittedReadingRowsByAssetId(
                assetId, LogSheetStatus.COMPLETED_STATUSES, from, to, Pageable.ofSize(1)).getTotalElements();
    }

    private List<AssetParameterReadingRow> loadReadingRowsAsc(Long assetId, Long from, Long to) {
        return logSheetEntryRepository
                .findSubmittedReadingRowsByAssetIdAsc(assetId, LogSheetStatus.COMPLETED_STATUSES, from, to)
                .stream()
                .map(this::toReadingRow)
                .toList();
    }

    private AssetParameterReadingRow toReadingRow(Object[] row) {
        @SuppressWarnings("unchecked")
        Map<String, Object> formData = row[5] instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        return new AssetParameterReadingRow(
                (Long) row[0],
                (Long) row[1],
                (Long) row[2],
                (String) row[3],
                (String) row[4],
                formData,
                row.length > 6 ? (Long) row[6] : null,
                row.length > 7 ? breachCausesOf(row[7]) : null
        );
    }

    private static Map<String, String> breachCausesOf(Object raw) {
        if (!(raw instanceof Map<?, ?> map) || map.isEmpty()) {
            return null;
        }
        Map<String, String> causes = new LinkedHashMap<>();
        map.forEach((k, v) -> {
            if (k != null && v != null) {
                causes.put(k.toString(), v.toString());
            }
        });
        return causes;
    }

    private Map<String, FieldDefinition> definitionsByKey(Long assetId) {
        return findAsset(assetId)
                .map(this::fieldDefinitionsForAsset)
                .map(defs -> {
                    Map<String, FieldDefinition> map = new LinkedHashMap<>();
                    for (FieldDefinition fd : defs) {
                        if (fd.getKey() != null) {
                            map.put(fd.getKey(), fd);
                        }
                    }
                    return map;
                })
                .orElse(Map.of());
    }

    private List<AssetParameterValueRow> flattenReading(AssetParameterReadingRow reading,
                                                         Map<String, FieldDefinition> defsByKey,
                                                         String fieldKeyFilter) {
        if (reading.formData() == null || reading.formData().isEmpty()) {
            return List.of();
        }
        List<AssetParameterValueRow> rows = new ArrayList<>();
        String timeLabel = dateUtils.format(reading.recordedAt());
        for (Map.Entry<String, Object> entry : reading.formData().entrySet()) {
            if (fieldKeyFilter != null && !fieldKeyFilter.isBlank() && !fieldKeyFilter.equals(entry.getKey())) {
                continue;
            }
            FieldDefinition fd = defsByKey.get(entry.getKey());
            String label = fd != null && fd.getLabel() != null ? fd.getLabel() : entry.getKey();
            String unit = fd != null ? fd.getUnit() : null;
            // Type-aware: a select field's severity comes from which option was chosen, so
            // gating this on "number" hid every option alert from the value history.
            // The reading's whole form_data rides along so a state condition can be judged —
            // otherwise this history would show a suppressed parameter as a breach on the one
            // page whose job is to explain a parameter's past.
            FieldValidationSeverity severity = fd == null ? FieldValidationSeverity.OK
                    : FieldValidationSupport.evaluateValue(
                            fd.getDataType(), entry.getValue(), fd.getValidation(),
                            reading.formData());
            rows.add(new AssetParameterValueRow(
                    reading.recordedAt(),
                    timeLabel,
                    entry.getKey(),
                    label,
                    formatValue(entry.getValue()),
                    unit,
                    severity,
                    reading.logSheetId(),
                    reading.templateName(),
                    reading.operatorName(),
                    fd != null && fd.isDeleted(),
                    null
            ));
        }
        return rows;
    }

    /** The shared rule (AnswerText), so this report and the form-filing export print alike. */
    private static String formatValue(Object value) {
        String text = AnswerText.of(value);
        return text == null ? "—" : text;
    }

    private static Double toDouble(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
