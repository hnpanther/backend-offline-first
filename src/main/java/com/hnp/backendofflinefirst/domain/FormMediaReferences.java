package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.service.AttachmentReferences;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every attachment id a form answer names, header fields and line-group cells alike.
 *
 * <p>A {@code lines} field is not itself an image, so a scan that only looks at the field's
 * own data type never sees the photo inside a row. Final submit then accepts a filing whose
 * pictures never arrived, and an id that belongs to another filing is stored as if it were
 * this one's.
 */
public final class FormMediaReferences {

    /**
     * One id as the answer names it. {@code rowId} and {@code columnKey} are null for a
     * header field. For a line they are the cell the file must have been uploaded to.
     */
    public record Ref(String fieldKey, String rowId, String columnKey, String id, AttachmentKind kind) {
    }

    private FormMediaReferences() {
    }

    public static List<Ref> named(List<FieldDefinition> fields, Map<String, Object> answers) {
        if (fields == null || fields.isEmpty() || answers == null || answers.isEmpty()) {
            return List.of();
        }
        Map<String, Ref> refs = new LinkedHashMap<>();
        for (FieldDefinition field : fields) {
            if (field == null || field.getKey() == null) {
                continue;
            }
            AttachmentKind header = AttachmentKind.forFieldDataType(field.getDataType());
            if (header != null) {
                add(refs, field.getKey(), null, null, header, answers.get(field.getKey()));
            }
            if (!LineGroups.isLines(field.getDataType())) {
                continue;
            }
            List<Map<String, Object>> rows = LineGroups.parseRows(answers.get(field.getKey()));
            if (rows == null) {
                continue;
            }
            String readingKey = LineGroups.valueKey(field.getValidation());
            for (Map<String, Object> row : rows) {
                String rowId = text(row.get(LineGroups.ROW_ID));
                for (LineGroups.Column column : LineGroups.columns(field.getValidation())) {
                    AttachmentKind kind = AttachmentKind.forFieldDataType(column.dataType());
                    if (kind == null) {
                        continue;
                    }
                    add(refs, field.getKey(), rowId, column.key(), kind, row.get(column.key()));
                }
                if (readingKey == null || readingKey.equals(columnKeyAlready(field, readingKey))) {
                    continue;
                }
                AttachmentKind reading = AttachmentKind.forFieldDataType(text(row.get(LineGroups.PARAMETER_TYPE)));
                if (reading != null) {
                    add(refs, field.getKey(), rowId, readingKey, reading, row.get(readingKey));
                }
            }
        }
        return List.copyOf(refs.values());
    }

    /**
     * The reading key when a column already describes that cell, so the parameter type
     * does not name the same file a second time.
     */
    private static String columnKeyAlready(FieldDefinition field, String readingKey) {
        for (LineGroups.Column column : LineGroups.columns(field.getValidation())) {
            if (readingKey.equals(column.key()) && AttachmentKind.forFieldDataType(column.dataType()) != null) {
                return readingKey;
            }
        }
        return null;
    }

    private static void add(Map<String, Ref> refs, String fieldKey, String rowId, String columnKey,
                            AttachmentKind kind, Object value) {
        for (String id : AttachmentReferences.idsOf(value)) {
            refs.putIfAbsent(identity(fieldKey, rowId, columnKey, id),
                    new Ref(fieldKey, rowId, columnKey, id, kind));
        }
    }

    private static String identity(String fieldKey, String rowId, String columnKey, String id) {
        return fieldKey + "\0" + (rowId == null ? "" : rowId) + "\0"
                + (columnKey == null ? "" : columnKey) + "\0" + id;
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = String.valueOf(value).trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
