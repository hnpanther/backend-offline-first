package com.hnp.backendofflinefirst.domain;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A repeating group of answers on an ad-hoc form («زیرقلم»).
 *
 * <p>One form field of type {@code lines} is one group. A form may have several. The columns
 * are ordinary field types stored inside {@code validation.columns}, so a lookup column can
 * be online-only without a second mechanism. {@code ASSET_PARAMETERS} is the one special
 * kind: each row names one parameter of the asset chosen in a header field, and at most one
 * column follows that parameter's own type.
 *
 * <p>The stored value is an ordered list of objects. {@code rowId} is chosen by the client
 * and kept, so a photo and a later edit can name the same row. Class parameters and log-sheet
 * questions are not groups.
 */
public final class LineGroups {

    public static final String TYPE = "lines";
    public static final String KIND_FREE = "FREE";
    public static final String KIND_ASSET_PARAMETERS = "ASSET_PARAMETERS";

    public static final String KEY_KIND = "lineKind";
    public static final String KEY_ASSET_FIELD = "assetFieldKey";
    public static final String KEY_MIN_ROWS = "minRows";
    public static final String KEY_MAX_ROWS = "maxRows";
    public static final String KEY_COLUMNS = "columns";
    public static final String KEY_FOLLOWS = "followsParameter";

    public static final String ROW_ID = "rowId";
    public static final String PARAMETER_KEY = "parameterKey";
    public static final String PARAMETER_LABEL = "parameterLabel";
    public static final String PARAMETER_UNIT = "parameterUnit";
    public static final String PARAMETER_TYPE = "parameterDataType";
    public static final String PARAMETER_SEVERITY = "parameterSeverity";
    /** The band this reading was judged against, in the same words as a log sheet. */
    public static final String PARAMETER_BAND = "parameterBand";
    /** Why the line breached: a {@link com.hnp.backendofflinefirst.domain.ReadingBreachCause} name. */
    public static final String PARAMETER_BREACH_CAUSE = "parameterBreachCause";
    /** The reading, when the group does not name its own column for it. */
    public static final String VALUE = "parameterValue";

    public static final int HARD_MAX_ROWS = 40;

    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9_-]+$");
    private static final Set<String> RESERVED = Set.of(
            ROW_ID, PARAMETER_KEY, PARAMETER_LABEL, PARAMETER_UNIT, PARAMETER_TYPE,
            PARAMETER_SEVERITY, PARAMETER_BAND, PARAMETER_BREACH_CAUSE, VALUE);
    private static final Set<String> COLUMN_TYPES = Set.of(
            "text", "textarea", "number", "select", "checkbox",
            "lookup", "lookupmulti", "image", "asset");
    private static final ObjectMapper JSON = new ObjectMapper();

    private LineGroups() {
    }

    public record Column(String key, String label, String dataType, boolean required,
                         boolean followsParameter, Map<String, Object> validation,
                         String helpText) {
    }

    /** The field an asset or lookup search should read: the group itself, or one of its columns. */
    public record SearchTarget(String dataType, Map<String, Object> validation) {
    }

    /**
     * A blank column means the field itself. A column on a line group means that column.
     * Anything else is not a searchable field.
     */
    public static SearchTarget searchTarget(String dataType, Map<String, Object> validation, String columnKey) {
        if (columnKey == null || columnKey.isBlank()) {
            return new SearchTarget(dataType, validation);
        }
        if (!isLines(dataType)) {
            return null;
        }
        Column column = column(validation, columnKey.trim());
        return column == null ? null : new SearchTarget(column.dataType(), column.validation());
    }

    public static boolean isReservedKey(String key) {
        return key != null && RESERVED.contains(key);
    }

    public static boolean isLines(String dataType) {
        return TYPE.equals(dataType);
    }

    public static String kind(Map<String, Object> validation) {
        if (validation == null || validation.get(KEY_KIND) == null) {
            return KIND_FREE;
        }
        String value = String.valueOf(validation.get(KEY_KIND)).trim().toUpperCase(Locale.ROOT);
        return KIND_ASSET_PARAMETERS.equals(value) ? KIND_ASSET_PARAMETERS : KIND_FREE;
    }

    public static boolean isAssetParameters(Map<String, Object> validation) {
        return KIND_ASSET_PARAMETERS.equals(kind(validation));
    }

    public static String assetFieldKey(Map<String, Object> validation) {
        if (validation == null || validation.get(KEY_ASSET_FIELD) == null) {
            return null;
        }
        String value = String.valueOf(validation.get(KEY_ASSET_FIELD)).trim();
        return value.isEmpty() ? null : value;
    }

    public static int minRows(Map<String, Object> validation) {
        int value = integer(validation == null ? null : validation.get(KEY_MIN_ROWS), 0);
        return Math.max(0, Math.min(value, HARD_MAX_ROWS));
    }

    public static int maxRows(Map<String, Object> validation) {
        int value = integer(validation == null ? null : validation.get(KEY_MAX_ROWS), 20);
        return Math.max(1, Math.min(value, HARD_MAX_ROWS));
    }

    @SuppressWarnings("unchecked")
    public static List<Column> columns(Map<String, Object> validation) {
        if (validation == null || !(validation.get(KEY_COLUMNS) instanceof List<?> raw)) {
            return List.of();
        }
        List<Column> columns = new ArrayList<>();
        for (Object item : raw) {
            if (item instanceof Map<?, ?> map) {
                columns.add(column((Map<String, Object>) map));
            }
        }
        return List.copyOf(columns);
    }

    /**
     * Where the parameter's own reading is stored. A group that still names a column with
     * {@code followsParameter} keeps that key. Every other asset-parameter group uses {@link #VALUE}.
     */
    /**
     * The attachment kind of an asset-parameter reading, when this column key is that reading
     * and the stored row names an image, audio or video parameter.
     *
     * <p>The reading is not a column, so the upload path cannot ask the column list. The type
     * was stamped onto the row when the draft was saved.
     */
    public static AttachmentKind readingMediaKind(Map<String, Object> validation, Object rowsValue,
                                                  String rowId, String columnKey) {
        String readingKey = valueKey(validation);
        if (readingKey == null || columnKey == null || !readingKey.equals(columnKey) || rowId == null) {
            return null;
        }
        for (Map<String, Object> row : parseRows(rowsValue)) {
            if (!rowId.equals(String.valueOf(row.get(ROW_ID)))) {
                continue;
            }
            Object type = row.get(PARAMETER_TYPE);
            return type == null ? null : AttachmentKind.forFieldDataType(String.valueOf(type));
        }
        return null;
    }

    public static String valueKey(Map<String, Object> validation) {
        for (Column column : columns(validation)) {
            if (column.followsParameter()) {
                return column.key();
            }
        }
        return isAssetParameters(validation) ? VALUE : null;
    }

    public static Column column(Map<String, Object> validation, String key) {
        if (key == null) {
            return null;
        }
        for (Column column : columns(validation)) {
            if (key.equals(column.key())) {
                return column;
            }
        }
        return null;
    }

    /**
     * The definition stored on the field. Rejects a nested group, a reserved column key,
     * a lookup without a list, and an asset-parameter group that does not name its header asset.
     */
    public static Map<String, Object> definition(String kind, String assetFieldKey, int minRows, int maxRows,
                                                 List<Map<String, Object>> rawColumns) {
        String resolvedKind = KIND_ASSET_PARAMETERS.equals(normalise(kind)) ? KIND_ASSET_PARAMETERS : KIND_FREE;
        if (kind != null && !kind.isBlank()
                && !KIND_FREE.equals(normalise(kind)) && !KIND_ASSET_PARAMETERS.equals(resolvedKind)) {
            throw new IllegalArgumentException("Unknown line group kind: " + kind);
        }
        String assetKey = assetFieldKey == null ? "" : assetFieldKey.trim();
        if (KIND_ASSET_PARAMETERS.equals(resolvedKind)) {
            if (!KEY.matcher(assetKey).matches()) {
                throw new IllegalArgumentException("Asset-parameter lines need the header asset field: " + assetFieldKey);
            }
        } else {
            assetKey = "";
        }
        int min = Math.max(0, Math.min(minRows, HARD_MAX_ROWS));
        int max = Math.max(1, Math.min(maxRows <= 0 ? 20 : maxRows, HARD_MAX_ROWS));
        if (min > max) {
            throw new IllegalArgumentException("Line group minimum is above its maximum.");
        }
        if (rawColumns == null) {
            rawColumns = List.of();
        }
        // An asset-parameter group already has its reading: the parameter the operator picks.
        // A free group has nothing else to store, so it still needs a column.
        if (rawColumns.isEmpty() && !KIND_ASSET_PARAMETERS.equals(resolvedKind)) {
            throw new IllegalArgumentException("A line group needs at least one column.");
        }
        List<Map<String, Object>> stored = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        boolean followed = false;
        for (Map<String, Object> raw : rawColumns) {
            Column column = column(raw);
            if (!COLUMN_TYPES.contains(column.dataType())) {
                throw new IllegalArgumentException("A line column cannot use this type: " + column.dataType());
            }
            if (RESERVED.contains(column.key()) || !KEY.matcher(column.key()).matches()) {
                throw new IllegalArgumentException("Line column key is reserved: " + column.key());
            }
            if (!seen.add(column.key().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Duplicate line column key: " + column.key());
            }
            if (column.followsParameter()) {
                if (!KIND_ASSET_PARAMETERS.equals(resolvedKind)) {
                    throw new IllegalArgumentException("Only an asset-parameter group can follow a parameter.");
                }
                if (followed) {
                    throw new IllegalArgumentException("Only one column can follow the asset parameter.");
                }
                followed = true;
            }
            if (LookupValues.isLookupField(column.dataType())
                    && FieldValidationSupport.lookupList(column.validation()) == null) {
                throw new IllegalArgumentException("Lookup column needs a reference list: " + column.key());
            }
            if ("select".equals(column.dataType())) {
                Object options = column.validation().get(FieldValidationSupport.KEY_OPTIONS);
                if (!(options instanceof List<?> list) || list.isEmpty()) {
                    throw new IllegalArgumentException("Select column needs options: " + column.key());
                }
            }
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("key", column.key());
            one.put("label", column.label());
            one.put("dataType", column.dataType());
            one.put("required", column.required());
            if (column.followsParameter()) {
                one.put(KEY_FOLLOWS, true);
            }
            if (!column.validation().isEmpty()) {
                one.put("validation", column.validation());
            }
            String help = FieldHelpTexts.normalise(column.helpText());
            if (help != null) {
                one.put("helpText", help);
            }
            stored.add(one);
        }
        Map<String, Object> validation = new LinkedHashMap<>();
        validation.put(KEY_KIND, resolvedKind);
        validation.put(KEY_MIN_ROWS, min);
        validation.put(KEY_MAX_ROWS, max);
        if (!assetKey.isEmpty()) {
            validation.put(KEY_ASSET_FIELD, assetKey);
        }
        validation.put(KEY_COLUMNS, stored);
        return validation;
    }

    /**
     * Rows as the client sent them. {@code null} means the value is not a list at all.
     * An empty list is a blank answer.
     */
    public static List<Map<String, Object>> parseRows(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return List.of();
            }
            if (!trimmed.startsWith("[")) {
                return null;
            }
            try {
                Object parsed = JSON.readValue(trimmed, Object.class);
                return parsed instanceof List<?> ? mapsOf(parsed) : null;
            } catch (Exception ex) {
                return null;
            }
        }
        if (value instanceof List<?>) {
            return mapsOf(value);
        }
        return null;
    }

    public static boolean isBlank(Object value) {
        List<Map<String, Object>> rows = parseRows(value);
        if (rows == null) {
            return false;
        }
        for (Map<String, Object> row : rows) {
            if (!rowIsBlank(row)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Structural problems that do not need the asset catalogue: shape, size, column types,
     * and a repeated parameter. Whether the parameter exists on the equipment is decided
     * when the answer is stamped.
     */
    public static List<String> shapeProblems(Map<String, Object> validation, Object value, boolean enforceMinimum) {
        List<Map<String, Object>> rows = parseRows(value);
        if (rows == null) {
            return List.of("Line group value must be a list of rows");
        }
        List<String> problems = new ArrayList<>();
        int max = maxRows(validation);
        long answered = rows.stream().filter(row -> !rowIsBlank(row)).count();
        if (answered > max) {
            problems.add("Line group allows at most " + max + " rows");
        }
        int min = minRows(validation);
        // A required group with no author minimum still needs one answered row on a full submit.
        // A draft passes enforceMinimum false, so an empty required group can be saved unfinished.
        if (enforceMinimum && min == 0) {
            min = 1;
        }
        if (enforceMinimum && answered < min) {
            problems.add("Line group needs at least " + min + " rows");
        }
        Set<String> parameters = new LinkedHashSet<>();
        List<Column> columns = columns(validation);
        int index = 0;
        for (Map<String, Object> row : rows) {
            index++;
            if (rowIsBlank(row)) {
                continue;
            }
            if (isAssetParameters(validation)) {
                String parameter = text(row.get(PARAMETER_KEY));
                if (parameter == null) {
                    problems.add("Row " + index + " needs a parameter");
                } else if (!parameters.add(parameter.toLowerCase(Locale.ROOT))) {
                    problems.add("Asset parameter is repeated: " + parameter);
                } else if (enforceMinimum && !FormDataValidationSupport.isAnswered(row.get(valueKey(validation)))) {
                    problems.add("Row " + index + " needs the parameter value");
                }
            }
            for (Column column : columns) {
                Object cell = row.get(column.key());
                if (column.followsParameter()) {
                    continue;
                }
                boolean cellAnswered = "checkbox".equals(column.dataType())
                        ? cell != null
                        : FormDataValidationSupport.isAnswered(cell);
                if (!cellAnswered) {
                    if (column.required() && enforceMinimum) {
                        problems.add("row " + index + " column '" + column.label() + "' is required");
                    }
                    continue;
                }
                var issues = FormDataValidationSupport.validate(
                        Map.of(column.key(), cell), List.of(asField(column)), System.currentTimeMillis());
                for (var issue : issues) {
                    problems.add("row " + index + " " + issue.message());
                }
            }
        }
        return problems;
    }

    public static com.hnp.backendofflinefirst.entity.FieldDefinition asField(Column column) {
        var field = new com.hnp.backendofflinefirst.entity.FieldDefinition();
        field.setKey(column.key());
        field.setLabel(column.label());
        field.setDataType(column.dataType());
        field.setRequired(column.required());
        field.setValidation(column.validation());
        field.setHelpText(column.helpText());
        return field;
    }

    private static boolean rowIsBlank(Map<String, Object> row) {
        if (row == null || row.isEmpty()) {
            return true;
        }
        if (text(row.get(PARAMETER_KEY)) != null) {
            return false;
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (ROW_ID.equals(entry.getKey()) || PARAMETER_LABEL.equals(entry.getKey())
                    || PARAMETER_UNIT.equals(entry.getKey()) || PARAMETER_TYPE.equals(entry.getKey())
                    || PARAMETER_SEVERITY.equals(entry.getKey())
                    || PARAMETER_BAND.equals(entry.getKey())
                    || PARAMETER_BREACH_CAUSE.equals(entry.getKey())) {
                continue;
            }
            if (FormDataValidationSupport.isAnswered(entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> mapsOf(Object value) {
        if (!(value instanceof List<?> list)) {
            return null;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                return null;
            }
            rows.add((Map<String, Object>) map);
        }
        return rows;
    }

    @SuppressWarnings("unchecked")
    private static Column column(Map<String, Object> raw) {
        String key = text(raw.get("key"));
        String label = text(raw.get("label"));
        String dataType = text(raw.get("dataType"));
        if (key == null || dataType == null) {
            throw new IllegalArgumentException("Line column needs a key and a type.");
        }
        boolean required = Boolean.TRUE.equals(raw.get("required"));
        boolean follows = Boolean.TRUE.equals(raw.get(KEY_FOLLOWS));
        Map<String, Object> validation = new LinkedHashMap<>();
        if (raw.get("validation") instanceof Map<?, ?> nested) {
            Object options = nested.get(FieldValidationSupport.KEY_OPTIONS);
            if (options instanceof List<?> list) {
                List<String> clean = new ArrayList<>();
                for (Object option : list) {
                    String item = text(option);
                    if (item != null && clean.size() < 50) {
                        clean.add(item.length() > 80 ? item.substring(0, 80) : item);
                    }
                }
                if (!clean.isEmpty()) {
                    validation.put(FieldValidationSupport.KEY_OPTIONS, clean);
                }
            }
            Object listCode = nested.get(FieldValidationSupport.KEY_LOOKUP_LIST);
            if (text(listCode) != null) {
                validation.put(FieldValidationSupport.KEY_LOOKUP_LIST, text(listCode));
            }
            FieldCaptureSupport.apply(validation, dataType,
                    text(nested.get(FieldCaptureSupport.KEY_CAPTURE)),
                    text(nested.get(FieldCaptureSupport.KEY_CAPTURE)),
                    text(nested.get(FieldCaptureSupport.KEY_COVERAGE)),
                    Boolean.TRUE.equals(nested.get(FieldCaptureSupport.KEY_INCLUDE_DEFINITIONS)) ? "on" : null,
                    Boolean.TRUE.equals(nested.get(FieldCaptureSupport.KEY_INCLUDE_DEFINITIONS)));
            // A column's JSON is the whole state of its controls, so the key's presence is the marker.
            FieldCaptureSupport.applyOnlineSearchScope(validation, dataType, "on",
                    FieldCaptureSupport.ALL_ACTIVE.equals(text(nested.get(FieldCaptureSupport.KEY_ONLINE_SEARCH_SCOPE))));
        }
        return new Column(key, label == null ? key : label, dataType, required, follows,
                Map.copyOf(validation), text(raw.get("helpText")));
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = String.valueOf(value).trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String normalise(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private static int integer(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
