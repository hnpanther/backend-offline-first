package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.databind.JsonNode;
import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.CalculatedValues;
import com.hnp.backendofflinefirst.domain.DateTimeValues;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.domain.LocationValues;
import com.hnp.backendofflinefirst.domain.LookupValues;
import com.hnp.backendofflinefirst.domain.UnitValues;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.service.AnswerText;
import com.hnp.backendofflinefirst.service.AttachmentReferences;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * The answers a record carries, with the definitions they were given under, and each answer in the
 * shape another system can use: a reference-list answer as its code, an asset as its code, a
 * calculated field as its number, a unit as its code, a date as a time, a line group as rows. A photograph, a voice
 * recording or a signature is named by its file ids only — never its bytes, never who signed.
 *
 * <p>Read by the standard envelope and by a mapped row alike, so the two cannot say one answer in
 * two ways.
 */
public record RecordFields(List<FieldDefinition> definitions, Map<String, Object> answers) {

    public static final RecordFields NONE = new RecordFields(List.of(), Map.of());

    public RecordFields {
        definitions = definitions == null ? List.of() : List.copyOf(definitions);
        answers = answers == null ? Map.of() : answers;
    }

    public FieldDefinition definition(String key) {
        String wanted = key.toLowerCase(Locale.ROOT);
        for (FieldDefinition def : definitions) {
            if (def.getKey() != null && def.getKey().toLowerCase(Locale.ROOT).equals(wanted)) {
                return def;
            }
        }
        return null;
    }

    /** What a person would read, or null for no answer or a field the record does not have. */
    public String text(String key) {
        FieldDefinition def = definition(key);
        Object raw = def == null ? null : answers.get(def.getKey());
        String text = raw == null ? null : AnswerText.of(raw);
        return text == null || text.isBlank() ? null : text;
    }

    /** {@code String}, {@code BigDecimal}, {@code Boolean}, {@code Long} (a time) or a {@code JsonNode}; null for none. */
    public Object value(String key) {
        FieldDefinition def = definition(key);
        Object raw = def == null ? null : answers.get(def.getKey());
        if (raw == null) {
            return null;
        }
        if (DateTimeValues.isDateTimeField(def.getDataType())) {
            return DateTimeValues.parseEpoch(raw);
        }
        if (raw instanceof String text && "number".equals(def.getDataType())) {
            BigDecimal number = OutboundActionDefinition.plainNumber(text);
            return number != null ? number : blankToNull(text);
        }
        Object plain = plain(raw);
        return plain instanceof Map<?, ?> || plain instanceof Collection<?> ? json(plain) : plain;
    }

    private static JsonNode json(Object plain) {
        return OutboundActionDefinition.JSON.valueToTree(plain);
    }

    /** One stored value without our own markers. Data-driven, so a line's cells read the same way. */
    private static Object plain(Object raw) {
        if (raw == null || raw instanceof Boolean) {
            return raw;
        }
        if (raw instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (raw instanceof String text) {
            return blankToNull(text);
        }
        if (AttachmentReferences.looksLikeAttachmentValue(raw)) {
            List<String> ids = AttachmentReferences.idsOf(raw);
            return ids.isEmpty() ? null : ids;
        }
        if (CalculatedValues.isStamp(raw)) {
            return CalculatedValues.numberOf(raw);
        }
        if (raw instanceof Map<?, ?> map) {
            Object type = map.get("type");
            if (UnitValues.TYPE.equals(type)) {
                return Objects.toString(map.get(UnitValues.KEY_CODE), null);
            }
            if (AssetValues.TYPE.equals(type)) {
                Object code = map.get(AssetValues.KEY_CODE) != null ? map.get(AssetValues.KEY_CODE) : map.get(AssetValues.KEY_RAW_CODE);
                return code == null ? null : String.valueOf(code);
            }
            if (DateTimeValues.TYPE_VALUE.equals(type)) {
                Long epoch = DateTimeValues.parseEpoch(raw);
                return epoch == null ? null : DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(epoch));
            }
            if (LocationValues.TYPE_VALUE.equals(type)) {
                Map<String, Object> point = new LinkedHashMap<>();
                point.put(LocationValues.LAT_KEY, map.get(LocationValues.LAT_KEY));
                point.put(LocationValues.LNG_KEY, map.get(LocationValues.LNG_KEY));
                return point;
            }
        }
        List<String> codes = LookupValues.codesOf(raw);
        if (!codes.isEmpty()) {
            return raw instanceof Collection<?> ? codes : codes.getFirst();
        }
        if (raw instanceof Collection<?> many) {
            List<Object> out = new ArrayList<>(many.size());
            many.forEach(item -> out.add(plain(item)));
            return out;
        }
        if (raw instanceof Map<?, ?> row) {
            Map<String, Object> out = new LinkedHashMap<>();
            row.forEach((key, value) -> {
                if (!LineGroups.ROW_ID.equals(key)) {
                    out.put(String.valueOf(key), plain(value));
                }
            });
            return out;
        }
        return String.valueOf(raw);
    }

    private static String blankToNull(String text) {
        return text.isBlank() ? null : text;
    }
}
