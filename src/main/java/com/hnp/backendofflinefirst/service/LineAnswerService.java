package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AttachmentKind;
import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.FieldValidationSeverity;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.FormDataValidationSupport;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.domain.LineGroups.Column;
import com.hnp.backendofflinefirst.domain.LookupValues;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.service.AssetFieldQueryService.ClassParameter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Stamps every repeating group in a form answer. Header lookup and asset fields are
 * already stamped; this walks the rows afterwards so an asset-parameter group can read
 * the equipment the header just resolved.
 */
@Service
@RequiredArgsConstructor
public class LineAnswerService {

    private final LookupAnswerService lookupAnswerService;
    private final AssetAnswerService assetAnswerService;
    private final AssetFieldQueryService assetFieldQueryService;
    private final AssetAccessService assetAccessService;
    private final ParameterSampleHistory parameterSampleHistory;

    public Map<String, Object> stamp(Map<String, Object> formData, Map<String, Object> previous,
                                     List<FieldDefinition> defs) {
        return stamp(formData, previous, defs, System.currentTimeMillis(), null);
    }

    public Map<String, Object> stamp(Map<String, Object> formData, Map<String, Object> previous,
                                     List<FieldDefinition> defs, long observedAt, Long submissionId) {
        if (formData == null || formData.isEmpty() || defs == null || defs.isEmpty()) {
            return formData;
        }
        Map<String, Object> out = new LinkedHashMap<>(formData);
        for (FieldDefinition def : defs) {
            if (def == null || !LineGroups.isLines(def.getDataType()) || def.getKey() == null) {
                continue;
            }
            if (!formData.containsKey(def.getKey())) {
                continue;
            }
            out.put(def.getKey(), rows(def, formData.get(def.getKey()),
                    previous == null ? null : previous.get(def.getKey()), formData, defs, observedAt, submissionId));
        }
        return out;
    }

    private List<Map<String, Object>> rows(FieldDefinition group, Object raw, Object previousRaw,
                                           Map<String, Object> formData, List<FieldDefinition> defs, long observedAt, Long submissionId) {
        List<Map<String, Object>> incoming = LineGroups.parseRows(raw);
        if (incoming == null) {
            throw new IllegalArgumentException("Line group value must be a list of rows: " + group.getKey());
        }
        if (incoming.size() > LineGroups.maxRows(group.getValidation())) {
            throw new IllegalArgumentException(
                    "Line group allows at most " + LineGroups.maxRows(group.getValidation()) + " rows: " + group.getKey());
        }
        List<Map<String, Object>> prior = LineGroups.parseRows(previousRaw);
        if (prior == null) {
            prior = List.of();
        }
        Catalogue catalogue = catalogue(group, formData, defs);
        Map<String, Object> siblings = readingSiblings(group, incoming, formData, defs);
        List<Map<String, Object>> stored = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Map<String, Double> previousNumbers = previousNumbers(group, incoming, prior, catalogue, observedAt, submissionId);
        Set<String> rowIds = new LinkedHashSet<>();
        for (Map<String, Object> row : incoming) {
            if (row == null) {
                continue;
            }
            String rowId = text(row.get(LineGroups.ROW_ID));
            if (rowId != null && !rowIds.add(rowId)) {
                throw new IllegalArgumentException("Line row id is repeated: " + rowId);
            }
            Map<String, Object> before = previousRow(prior, row.get(LineGroups.ROW_ID));
            Map<String, Object> stamped = stampRow(group, row, before, catalogue, seen, siblings, previousNumbers);
            if (stamped != null) {
                stored.add(stamped);
            }
        }
        return List.copyOf(stored);
    }

    /**
     * Answers a state gate can see: header fields, every parameter reading in this group,
     * then column cells. A gate on {@code state} therefore sees the row whose parameter is
     * {@code state}, which is how a log-sheet entry already judges «pump on».
     */
    private static Map<String, Object> readingSiblings(FieldDefinition group, List<Map<String, Object>> incoming,
                                                      Map<String, Object> formData, List<FieldDefinition> defs) {
        Map<String, Object> siblings = new LinkedHashMap<>();
        if (formData != null && defs != null) {
            for (FieldDefinition def : defs) {
                if (def == null || def.getKey() == null || LineGroups.isLines(def.getDataType())) {
                    continue;
                }
                if (formData.containsKey(def.getKey())) {
                    siblings.put(def.getKey(), formData.get(def.getKey()));
                }
            }
        }
        String valueKey = LineGroups.valueKey(group.getValidation());
        for (Map<String, Object> row : incoming) {
            if (row == null) {
                continue;
            }
            String parameter = text(row.get(LineGroups.PARAMETER_KEY));
            if (parameter != null && valueKey != null && row.containsKey(valueKey)) {
                siblings.put(parameter, row.get(valueKey));
            }
            for (Column column : LineGroups.columns(group.getValidation())) {
                if (row.containsKey(column.key())) {
                    siblings.put(column.key(), row.get(column.key()));
                }
            }
        }
        return siblings;
    }

    private Catalogue catalogue(FieldDefinition group, Map<String, Object> formData,
                                List<FieldDefinition> defs) {
        if (!LineGroups.isAssetParameters(group.getValidation())) {
            return new Catalogue(null, List.of(), true);
        }
        String assetKey = LineGroups.assetFieldKey(group.getValidation());
        FieldDefinition assetField = defs.stream()
                .filter(def -> def != null && assetKey != null && assetKey.equals(def.getKey()))
                .findFirst().orElse(null);
        if (assetField == null || !AssetValues.isAssetField(assetField.getDataType())) {
            throw new IllegalArgumentException(
                    "Asset-parameter lines need the header asset field: " + assetKey);
        }
        Long assetId = assetId(formData.get(assetKey));
        if (assetId == null) {
            return new Catalogue(null, List.of(), false);
        }
        var asset = assetFieldQueryService.resolve(
                assetField.getDataType(), assetField.getValidation(), assetAccessService.visibleUnitIds(),
                AssetValues.parse("id:" + assetId));
        if (asset == null || asset.getClassId() == null) {
            throw new IllegalArgumentException("Asset parameters need a resolved asset: " + assetKey);
        }
        return new Catalogue(asset.getId(), assetFieldQueryService.parametersOf(asset), true);
    }

    private Map<String, Double> previousNumbers(FieldDefinition group, List<Map<String, Object>> incoming,
                                                 List<Map<String, Object>> prior, Catalogue catalogue,
                                                 long observedAt, Long submissionId) {
        if (parameterSampleHistory == null || catalogue.assetId() == null) return Map.of();
        List<String> columns = LineGroups.columns(group.getValidation()).stream()
                .filter(Column::followsParameter).map(Column::key).toList();
        String implicit = LineGroups.valueKey(group.getValidation());
        if (columns.isEmpty() && implicit != null) columns = List.of(implicit);
        Set<String> changed = new LinkedHashSet<>();
        for (var row : incoming) {
            if (row == null) continue;
            String key = text(row.get(LineGroups.PARAMETER_KEY));
            ClassParameter parameter = key == null ? null : find(catalogue.parameters(), key);
            if (parameter == null || !"number".equals(parameter.dataType())
                    || FieldValidationSupport.rateMaxDelta(parameter.validation()) == null) continue;
            var previous = previousRow(prior, row.get(LineGroups.ROW_ID));
            for (String column : columns) {
                Object value = row.get(column);
                if (FormDataValidationSupport.isAnswered(value) && !unchangedReading(previous, parameter, column, value)) {
                    changed.add(parameter.key());
                }
            }
        }
        return changed.isEmpty() ? Map.of() : parameterSampleHistory.previousNumbers(
                catalogue.assetId(), changed, observedAt, null, submissionId);
    }

    private Map<String, Object> stampRow(FieldDefinition group, Map<String, Object> row,
                                        Map<String, Object> previous, Catalogue catalogue,
                                        Set<String> seen, Map<String, Object> siblings, Map<String, Double> previousNumbers) {
        Map<String, Object> out = new LinkedHashMap<>();
        String rowId = text(row.get(LineGroups.ROW_ID));
        if (rowId == null) {
            if (!rowCarriesAnswer(group, row)) {
                return null;
            }
            throw new IllegalArgumentException("Line row needs an id: " + group.getKey());
        }
        out.put(LineGroups.ROW_ID, rowId);
        ClassParameter parameter = null;
        boolean kept = false;
        if (LineGroups.isAssetParameters(group.getValidation())) {
            String key = text(row.get(LineGroups.PARAMETER_KEY));
            boolean anyCell = groupColumnsAnswered(group, row);
            if (key == null && !anyCell) {
                return null;
            }
            if (key == null) {
                throw new IllegalArgumentException("Row needs a parameter: " + group.getKey());
            }
            if (!catalogue.resolved()) {
                throw new IllegalArgumentException("Asset parameters need a resolved asset: " + group.getKey());
            }
            if (!seen.add(key.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Asset parameter is repeated: " + key);
            }
            parameter = find(catalogue.parameters(), key);
            if (parameter == null && previous != null && key.equalsIgnoreCase(text(previous.get(LineGroups.PARAMETER_KEY)))) {
                if (!keepRetiredReading(group, out, row, previous, key)) {
                    throw new IllegalArgumentException("Asset parameter is no longer on this equipment: " + key);
                }
                kept = true;
            } else if (parameter == null) {
                throw new IllegalArgumentException("Asset parameter is not on this equipment: " + key);
            } else {
                out.put(LineGroups.PARAMETER_KEY, parameter.key());
                out.put(LineGroups.PARAMETER_LABEL, parameter.label() == null ? parameter.key() : parameter.label());
                if (parameter.unit() != null) {
                    out.put(LineGroups.PARAMETER_UNIT, parameter.unit());
                }
                out.put(LineGroups.PARAMETER_TYPE, parameter.dataType());
                kept = true;
            }
        }
        String valueKey = LineGroups.valueKey(group.getValidation());
        boolean implicit = valueKey != null && LineGroups.columns(group.getValidation()).stream()
                .noneMatch(Column::followsParameter);
        if (implicit && parameter != null) {
            if (storeReading(out, valueKey, row.get(valueKey), parameter, previous, siblings, previousNumbers)) {
                kept = true;
            }
        }
        for (Column column : LineGroups.columns(group.getValidation())) {
            Object cell = row.get(column.key());
            if (column.followsParameter() && parameter == null && kept) {
                continue;
            }
            if (column.followsParameter() && parameter != null) {
                if (storeReading(out, column.key(), cell, parameter, previous, siblings, previousNumbers)) {
                    kept = true;
                }
                continue;
            }
            if (LookupValues.isLookupField(column.dataType()) || AssetValues.isAssetField(column.dataType())) {
                Map<String, Object> one = new LinkedHashMap<>();
                if (cell != null) {
                    one.put(column.key(), cell);
                }
                Map<String, Object> before = new LinkedHashMap<>();
                if (previous != null && previous.get(column.key()) != null) {
                    before.put(column.key(), previous.get(column.key()));
                }
                var defs = List.of(LineGroups.asField(column));
                one = lookupAnswerService.stamp(one, before, defs);
                one = assetAnswerService.stamp(one, before, defs);
                cell = one.get(column.key());
            }
            if ("image".equals(column.dataType())) {
                var ids = AttachmentReferences.idsOf(cell);
                cell = ids.isEmpty() ? null : AttachmentReferences.toValue(ids);
            }
            if (FormDataValidationSupport.isAnswered(cell) || (cell instanceof Boolean)) {
                out.put(column.key(), cell);
                kept = true;
            }
        }
        return kept ? out : null;
    }

    private static boolean groupColumnsAnswered(FieldDefinition group, Map<String, Object> row) {
        for (Column column : LineGroups.columns(group.getValidation())) {
            if (FormDataValidationSupport.isAnswered(row.get(column.key()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The parameter has left the class. The reading already stamped stays, including its
     * severity and band. A different value cannot be re-checked, so it is refused rather
     * than dropped or stored unjudged.
     */
    private static boolean keepRetiredReading(FieldDefinition group, Map<String, Object> out,
                                              Map<String, Object> row, Map<String, Object> previous,
                                              String key) {
        out.put(LineGroups.PARAMETER_KEY, key);
        copy(out, previous, LineGroups.PARAMETER_LABEL);
        copy(out, previous, LineGroups.PARAMETER_UNIT);
        copy(out, previous, LineGroups.PARAMETER_TYPE);
        String valueKey = LineGroups.valueKey(group.getValidation());
        if (valueKey == null) {
            return true;
        }
        Object stored = previous.get(valueKey);
        Object incoming = row.get(valueKey);
        if (incoming != null && FormDataValidationSupport.isAnswered(incoming) && !sameReading(stored, incoming)) {
            return false;
        }
        if (stored != null) {
            out.put(valueKey, stored);
        }
        copy(out, previous, LineGroups.PARAMETER_SEVERITY);
        copy(out, previous, LineGroups.PARAMETER_BAND);
        return true;
    }

    private static boolean sameReading(Object left, Object right) {
        if (Objects.equals(left, right)) {
            return true;
        }
        if (left instanceof Number a && right instanceof Number b) {
            return Double.compare(a.doubleValue(), b.doubleValue()) == 0;
        }
        return false;
    }

    private static boolean rowCarriesAnswer(FieldDefinition group, Map<String, Object> row) {
        if (text(row.get(LineGroups.PARAMETER_KEY)) != null) {
            return true;
        }
        return groupColumnsAnswered(group, row);
    }

    private static boolean unchangedReading(Map<String, Object> previous, ClassParameter parameter,
                                           String key, Object cell) {
        if (previous == null || parameter == null || parameter.key() == null) {
            return false;
        }
        String storedKey = text(previous.get(LineGroups.PARAMETER_KEY));
        return storedKey != null
                && storedKey.equalsIgnoreCase(parameter.key())
                && sameReading(previous.get(key), cell);
    }

    /**
     * Stores one parameter reading. An unchanged value keeps the band it was judged with.
     * A changed value is judged against today's effective band, with the other answers of
     * this group as siblings so a state gate can see them. An entry limit is refused.
     * A warning or danger band is recorded, the same way a log sheet keeps an out-of-range reading.
     */
    private boolean storeReading(Map<String, Object> out, String key, Object cell,
                                 ClassParameter parameter, Map<String, Object> previous,
                                 Map<String, Object> siblings, Map<String, Double> previousNumbers) {
        if (AttachmentKind.forFieldDataType(parameter.dataType()) != null) {
            var ids = AttachmentReferences.idsOf(cell);
            if (ids.isEmpty()) {
                return false;
            }
            cell = AttachmentReferences.toValue(ids);
        }
        if (!FormDataValidationSupport.isAnswered(cell)) {
            return false;
        }
        if (unchangedReading(previous, parameter, key, cell)) {
            out.put(key, cell);
            copy(out, previous, LineGroups.PARAMETER_SEVERITY);
            copy(out, previous, LineGroups.PARAMETER_BAND);
            copy(out, previous, LineGroups.PARAMETER_BREACH_CAUSE);
            return true;
        }
        var field = new FieldDefinition();
        field.setKey(key);
        field.setLabel(parameter.label() == null ? parameter.key() : parameter.label());
        field.setDataType(parameter.dataType() == null ? "text" : parameter.dataType());
        field.setValidation(parameter.validation() == null ? Map.of() : parameter.validation());
        var issues = FormDataValidationSupport.validate(
                Map.of(key, cell), List.of(field), System.currentTimeMillis());
        if (!issues.isEmpty()) {
            throw new IllegalArgumentException(issues.get(0).message());
        }
        out.put(key, cell);
        FieldValidationSeverity bandSeverity = FieldValidationSupport.evaluateValue(
                field.getDataType(), cell, field.getValidation(), siblings);
        boolean jumped = parameterSampleHistory != null
                && "number".equals(field.getDataType())
                && FieldValidationSupport.rateMaxDelta(field.getValidation()) != null
                && FieldValidationSupport.exceedsRate(field.getValidation(), cell,
                previousNumbers.get(parameter.key()));
        FieldValidationSeverity severity = jumped ? FieldValidationSeverity.DANGER : bandSeverity;
        com.hnp.backendofflinefirst.domain.ReadingBreachCause cause =
                com.hnp.backendofflinefirst.domain.ReadingBreachCause.of(bandSeverity, jumped);
        if (cause != null) {
            out.put(LineGroups.PARAMETER_BREACH_CAUSE, cause.name());
        }
        if (severity != FieldValidationSeverity.OK) {
            out.put(LineGroups.PARAMETER_SEVERITY, severity.name());
        }
        String band = FieldValidationSupport.thresholdSummaryFa(field.getValidation());
        boolean bandUseful = band != null && !band.isBlank() && !"—".equals(band);
        if (jumped) {
            String phrase = "تغییر نسبت به قرائت قبلی";
            out.put(LineGroups.PARAMETER_BAND, bandUseful ? band + " · " + phrase : phrase);
        } else if (bandUseful) {
            out.put(LineGroups.PARAMETER_BAND, band);
        }
        return true;
    }

    private static ClassParameter find(List<ClassParameter> catalogue, String key) {
        for (ClassParameter parameter : catalogue) {
            if (parameter.key() != null && parameter.key().equalsIgnoreCase(key)) {
                return parameter;
            }
        }
        return null;
    }

    private static Map<String, Object> previousRow(List<Map<String, Object>> rows, Object rowId) {
        String id = text(rowId);
        if (id == null) {
            return null;
        }
        for (Map<String, Object> row : rows) {
            if (id.equals(text(row.get(LineGroups.ROW_ID)))) {
                return row;
            }
        }
        return null;
    }

    private static Long assetId(Object value) {
        var incoming = AssetValues.parse(value);
        if (incoming != null && incoming.assetId() != null) {
            return incoming.assetId();
        }
        if (value instanceof Map<?, ?> map && map.get("assetId") instanceof Number number) {
            return number.longValue();
        }
        return null;
    }

    private static void copy(Map<String, Object> target, Map<String, Object> source, String key) {
        if (source.get(key) != null) {
            target.put(key, source.get(key));
        }
    }

    private record Catalogue(Long assetId, List<ClassParameter> parameters, boolean resolved) {
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = String.valueOf(value).trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
