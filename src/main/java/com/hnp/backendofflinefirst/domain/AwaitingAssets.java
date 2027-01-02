package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The answers of a filing that name equipment nobody has recognised: a header field, or a cell of a
 * free line group. A group of an equipment's own parameters cannot hold one; the server refuses its
 * rows until the header names real equipment.
 */
public final class AwaitingAssets {

    /**
     * @param rowId     the row's own id, null for a header field
     * @param dataType  and {@code validation} of the field or column: which equipment may be chosen for it
     */
    public record Place(String fieldKey, String rowId, String columnKey, String label, String rawCode, String rawTag,
                        String dataType, Map<String, Object> validation) {

        /** Names the place in a form post; field and column keys hold no slash. */
        public String path() {
            return rowId == null ? fieldKey : fieldKey + "/" + columnKey + "/" + rowId;
        }

        /** What the operator scanned or typed. */
        public String raw() {
            return rawCode != null ? rawCode : rawTag;
        }
    }

    private AwaitingAssets() {
    }

    public static List<Place> of(Collection<FieldDefinition> fields, Map<String, Object> answers) {
        if (fields == null || answers == null) {
            return List.of();
        }
        List<Place> places = new ArrayList<>();
        for (FieldDefinition field : fields) {
            Object answer = answers.get(field.getKey());
            if (AssetValues.isAssetField(field.getDataType())) {
                add(places, field.getKey(), null, null, label(field.getLabel(), field.getKey()), answer, field.getDataType(), field.getValidation());
            } else if (LineGroups.isLines(field.getDataType()) && answer != null) {
                List<Map<String, Object>> rows = LineGroups.parseRows(answer);
                for (int i = 0; rows != null && i < rows.size(); i++) {
                    for (LineGroups.Column column : LineGroups.columns(field.getValidation())) {
                        FieldDefinition cell = LineGroups.asField(column);
                        if (AssetValues.isAssetField(cell.getDataType())) {
                            add(places, field.getKey(), String.valueOf(rows.get(i).get(LineGroups.ROW_ID)), column.key(),
                                    label(field.getLabel(), field.getKey()) + " · ردیف " + (i + 1) + " · " + label(column.label(), column.key()),
                                    rows.get(i).get(column.key()), cell.getDataType(), cell.getValidation());
                        }
                    }
                }
            }
        }
        return places;
    }

    private static void add(List<Place> places, String field, String row, String column, String label, Object answer,
                            String dataType, Map<String, Object> validation) {
        if (answer instanceof Map<?, ?> map && AssetValues.AWAITING.equals(map.get(AssetValues.KEY_RESOLUTION))) {
            places.add(new Place(field, row, column, label, text(map.get(AssetValues.KEY_RAW_CODE)), text(map.get(AssetValues.KEY_RAW_TAG)),
                    dataType, validation));
        }
    }

    /** The answers with this place filled; neither the map nor a row of it is changed in place. */
    public static Map<String, Object> fill(Map<String, Object> answers, Place place, java.util.function.UnaryOperator<Object> change) {
        Map<String, Object> out = new LinkedHashMap<>(answers);
        if (place.rowId() == null) {
            out.put(place.fieldKey(), change.apply(answers.get(place.fieldKey())));
            return out;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : LineGroups.parseRows(answers.get(place.fieldKey()))) {
            Map<String, Object> copy = new LinkedHashMap<>(row);
            if (Objects.equals(place.rowId(), String.valueOf(row.get(LineGroups.ROW_ID)))) {
                copy.put(place.columnKey(), change.apply(row.get(place.columnKey())));
            }
            rows.add(copy);
        }
        out.put(place.fieldKey(), rows);
        return out;
    }

    private static String label(String label, String key) {
        return label == null || label.isBlank() ? key : label;
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString().trim();
    }
}
