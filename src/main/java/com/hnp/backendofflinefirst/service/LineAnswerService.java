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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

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

    public Map<String, Object> stamp(Map<String, Object> formData, Map<String, Object> previous,
                                     List<FieldDefinition> defs) {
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
                    previous == null ? null : previous.get(def.getKey()), formData, defs));
        }
        return out;
    }

    private List<Map<String, Object>> rows(FieldDefinition group, Object raw, Object previousRaw,
                                           Map<String, Object> formData, List<FieldDefinition> defs) {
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
        List<Map<String, Object>> stored = new ArrayList<>();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        for (Map<String, Object> row : incoming) {
            if (row == null) {
                continue;
            }
            Map<String, Object> before = previousRow(prior, row.get(LineGroups.ROW_ID));
            Map<String, Object> stamped = stampRow(group, row, before, catalogue, seen);
            if (stamped != null) {
                stored.add(stamped);
            }
        }
        return List.copyOf(stored);
    }

    private Catalogue catalogue(FieldDefinition group, Map<String, Object> formData,
                                List<FieldDefinition> defs) {
        if (!LineGroups.isAssetParameters(group.getValidation())) {
            return new Catalogue(List.of(), true);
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
            return new Catalogue(List.of(), false);
        }
        var asset = assetFieldQueryService.resolve(
                assetField.getDataType(), assetField.getValidation(), assetAccessService.visibleUnitIds(),
                AssetValues.parse("id:" + assetId));
        if (asset == null || asset.getClassId() == null) {
            throw new IllegalArgumentException("Asset parameters need a resolved asset: " + assetKey);
        }
        return new Catalogue(assetFieldQueryService.parametersOf(asset), true);
    }

    private Map<String, Object> stampRow(FieldDefinition group, Map<String, Object> row,
                                        Map<String, Object> previous, Catalogue catalogue,
                                        java.util.Set<String> seen) {
        Map<String, Object> out = new LinkedHashMap<>();
        String rowId = text(row.get(LineGroups.ROW_ID));
        out.put(LineGroups.ROW_ID, rowId == null ? UUID.randomUUID().toString() : rowId);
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
            if (parameter == null && previous != null && key.equals(text(previous.get(LineGroups.PARAMETER_KEY)))) {
                out.put(LineGroups.PARAMETER_KEY, key);
                copy(out, previous, LineGroups.PARAMETER_LABEL);
                copy(out, previous, LineGroups.PARAMETER_UNIT);
                copy(out, previous, LineGroups.PARAMETER_TYPE);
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
            if (storeReading(out, valueKey, row.get(valueKey), parameter)) {
                kept = true;
            }
        }
        for (Column column : LineGroups.columns(group.getValidation())) {
            Object cell = row.get(column.key());
            if (column.followsParameter() && parameter != null) {
                if (storeReading(out, column.key(), cell, parameter)) {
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
     * Stores one parameter reading. An entry limit is refused. A warning or danger band is not:
     * it is recorded on the row, the same way a log sheet keeps an out-of-range reading.
     */
    private static boolean storeReading(Map<String, Object> out, String key, Object cell, ClassParameter parameter) {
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
        FieldValidationSeverity severity = FieldValidationSupport.evaluateValue(
                field.getDataType(), cell, field.getValidation(), Map.of());
        if (severity != FieldValidationSeverity.OK) {
            out.put(LineGroups.PARAMETER_SEVERITY, severity.name());
        }
        String band = FieldValidationSupport.thresholdSummaryFa(field.getValidation());
        if (band != null && !band.isBlank() && !"—".equals(band)) {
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

    private record Catalogue(List<ClassParameter> parameters, boolean resolved) {
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = String.valueOf(value).trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
