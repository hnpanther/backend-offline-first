package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which answers of a reading a supervisor may write themself in a finished round (V87), and how what they
 * typed is laid over the reading that stands.
 *
 * <p>A photograph, a voice note and a signature are evidence of somebody at the equipment: they cannot be
 * typed and stay as they are. A reference list is searched on the page of an open round only. All of these
 * need the round to be reopened. A calculated value follows from the others and is computed by the server.
 */
public final class CorrectableFields {

    private static final Set<String> TYPES =
            Set.of("number", "text", "textarea", "select", "multiselect", "checkbox", "datetime", "location");

    private static final long MINUTE = 60_000L;

    private CorrectableFields() {
    }

    public static boolean isCorrectable(FieldDefinition field) {
        return field != null && field.getKey() != null && TYPES.contains(field.getDataType());
    }

    /**
     * @param typed what the page posted; a correctable field it does not name was emptied
     * @return the whole reading: the typed answers, and every other answer as it stood
     */
    public static Map<String, Object> over(Map<String, Object> standing, Map<String, Object> typed,
                                           List<FieldDefinition> fields) {
        Map<String, Object> next = new LinkedHashMap<>(standing == null ? Map.of() : standing);
        for (FieldDefinition field : fields) {
            if (!isCorrectable(field)) {
                continue;
            }
            Object value = typed == null ? null : typed.get(field.getKey());
            Object stored = next.get(field.getKey());
            if (isUntouched(field, value, stored)) {
                continue;
            }
            if (LocationValues.isLocationField(field.getDataType())) {
                value = LocationValues.fromWebPair(value);
            }
            if (value == null) {
                next.remove(field.getKey());
            } else {
                next.put(field.getKey(), value);
            }
        }
        return next;
    }

    /**
     * Whether the page posted back what it was given. A form sends text: the number 12.0 returns as
     * «12.0», a chosen list as one value, a moment without its seconds, and an unticked box as «false» even
     * when nobody ever answered it. None of these is a correction, and storing them would change answers
     * the supervisor never looked at.
     */
    private static boolean isUntouched(FieldDefinition field, Object posted, Object stored) {
        String type = field.getDataType();
        if (LocationValues.isLocationField(type)) {
            LocationValues.Coordinate a = LocationValues.parse(LocationValues.fromWebPair(posted));
            LocationValues.Coordinate b = LocationValues.parse(stored);
            return a == null ? b == null : b != null
                    && Math.abs(a.lat() - b.lat()) < 1e-6 && Math.abs(a.lng() - b.lng()) < 1e-6;
        }
        if (DateTimeValues.isDateTimeField(type)) {
            Long a = DateTimeValues.parseEpoch(posted);
            Long b = DateTimeValues.parseEpoch(stored);
            return a == null ? b == null : b != null && a / MINUTE == b / MINUTE;
        }
        if (!FormDataValidationSupport.isAnswered(stored)) {
            return !FormDataValidationSupport.isAnswered(posted) || Boolean.FALSE.equals(posted);
        }
        return posted != null && (("multiselect".equals(type)
                ? Set.copyOf(asTexts(posted)).equals(Set.copyOf(asTexts(stored)))
                : asText(posted).equals(asText(stored))));
    }

    private static List<String> asTexts(Object value) {
        return value instanceof Collection<?> many ? many.stream().map(CorrectableFields::asText).toList()
                : List.of(asText(value));
    }

    private static String asText(Object value) {
        return String.valueOf(value).replace("\r\n", "\n");
    }
}
