package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.dto.AssetParameterChartPoint;
import com.hnp.backendofflinefirst.dto.AssetParameterChartSeries;
import com.hnp.backendofflinefirst.dto.AssetParameterReadingRow;
import com.hnp.backendofflinefirst.dto.AssetParameterValueRow;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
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
import java.util.LinkedHashMap;
import java.util.List;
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

    public Page<AssetParameterValueRow> buildValueHistoryPage(Long assetId,
                                                               String fieldKey,
                                                               Long from,
                                                               Long to,
                                                               Pageable pageable) {
        if (assetId == null) {
            return Page.empty(pageable);
        }
        // A selected parameter pages the rounds that stored it. Paging every round of the asset
        // and dropping the rest in Java leaves a parameter with no value on as many pages as
        // the asset has rounds.
        boolean oneParameter = fieldKey != null && !fieldKey.isBlank();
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
     * The history table as a file, for the same asset, parameter and window the page is showing.
     * Reporting scope is checked here, not only on the page: a link with another asset id must
     * not become a spreadsheet.
     */
    public List<AssetParameterValueRow> valueHistoryForExport(Long assetId, String fieldKey,
                                                               Long from, Long to, int max) {
        if (assetId == null || findAsset(assetId).isEmpty()) {
            throw new AccessDeniedException("Asset is outside reporting scope.");
        }
        int cap = Math.max(1, max);
        return buildValueHistoryPage(assetId, fieldKey, from, to, PageRequest.of(0, cap + 1)).getContent();
    }

    public Optional<AssetParameterChartSeries> buildChartSeries(Long assetId,
                                                                 String fieldKey,
                                                                 Long from,
                                                                 Long to) {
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

        List<AssetParameterReadingRow> rows = new ArrayList<>();
        for (AssetParameterReadingRow row : loadReadingRowsAsc(assetId, from, to)) {
            if (row.formData() == null || !row.formData().containsKey(fieldKey)) {
                continue;
            }
            if (toDouble(row.formData().get(fieldKey)) == null || row.recordedAt() == null) {
                continue;
            }
            rows.add(row);
        }
        if (rows.isEmpty()) {
            return Optional.empty();
        }

        Map<Long, LogSheet> sheets = sheetsOf(rows);
        List<AssetParameterChartPoint> points = new ArrayList<>();
        for (AssetParameterReadingRow row : rows) {
            Double numeric = toDouble(row.formData().get(fieldKey));
            Band band = bandFor(sheets.get(row.logSheetId()), assetId, row, fieldKey);
            points.add(new AssetParameterChartPoint(
                    row.recordedAt(), numeric, row.logSheetId(),
                    band.warningMin, band.warningMax, band.dangerMin, band.dangerMax));
        }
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

    public long countSubmittedReadings(Long assetId, Long from, Long to) {
        if (assetId == null) {
            return 0;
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
                row.length > 6 ? (Long) row[6] : null
        );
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
                    fd != null && fd.isDeleted()
            ));
        }
        return rows;
    }

    private static String formatValue(Object value) {
        if (value == null) {
            return "—";
        }
        // A reference is not a reading to print: «{type=attachment, ids=[…]}» told a reader
        // nothing, and a signature's map would print an internal user id (roadmap §32).
        if (com.hnp.backendofflinefirst.service.AttachmentReferences.looksLikeAttachmentValue(value)) {
            int count = com.hnp.backendofflinefirst.service.AttachmentReferences.idsOf(value).size();
            return com.hnp.backendofflinefirst.domain.SignatureValues.isSignatureValue(value)
                    ? "امضا" : count + " پیوست";
        }
        // A reference-list answer (roadmap §31) reads as its recorded label and code — a map
        // printed raw would show «{code=…, label=…, state=…}».
        String lookup = com.hnp.backendofflinefirst.domain.LookupValues.displayOfValue(value);
        if (lookup != null) {
            return lookup;
        }
        if (value instanceof Iterable<?> iterable) {
            List<String> parts = new ArrayList<>();
            for (Object item : iterable) {
                parts.add(String.valueOf(item));
            }
            return String.join("، ", parts);
        }
        return String.valueOf(value);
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
