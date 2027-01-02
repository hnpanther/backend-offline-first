package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The answer of a form field of type {@code unit} (V92): one operational unit, {@code {type, unitId, code, name}}.
 *
 * <p>The server writes the code and the name, as it does for equipment, so an old filing still says what the unit was
 * called then. Only {@code unitId} is compared, by a condition on the field and by the rule of who may see a filing.
 *
 * <p>{@code validation.unitChoices} says which units are offered: {@link #ALL}, or a list of ids. Their names are
 * not in it: a tablet sends the definition it used back as evidence, and a renamed unit would make that a different one.
 */
public final class UnitValues {

    public static final String TYPE = "unit";
    public static final String KEY_TYPE = "type";
    public static final String KEY_ID = "unitId";
    public static final String KEY_CODE = "code";
    public static final String KEY_NAME = "name";

    public static final String KEY_CHOICES = "unitChoices";
    public static final String ALL = "ALL";
    public static final int MAX_CHOICES = 500;

    private UnitValues() {
    }

    public static boolean isUnitField(String dataType) {
        return TYPE.equals(dataType);
    }

    public static boolean any(Collection<FieldDefinition> fields) {
        return fields != null && fields.stream().anyMatch(f -> f != null && isUnitField(f.getDataType()));
    }

    /** The unit named by a stored answer, a tablet's object, or what a panel page posted; null for none. */
    public static Long idOf(Object value) {
        Object raw = value instanceof Map<?, ?> map ? map.get(KEY_ID) : value;
        if (raw instanceof Number number) {
            return number.longValue() > 0 ? number.longValue() : null;
        }
        String text = raw == null ? "" : String.valueOf(raw).trim();
        return !text.isEmpty() && text.length() <= 18 && text.chars().allMatch(c -> c >= '0' && c <= '9')
                ? Long.valueOf(text) : null;
    }

    public static boolean isStamp(Object value) {
        return value instanceof Map<?, ?> map && TYPE.equals(map.get(KEY_TYPE)) && idOf(map) != null;
    }

    public static Map<String, Object> stamp(long id, String code, String name) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(KEY_TYPE, TYPE);
        out.put(KEY_ID, id);
        out.put(KEY_CODE, code);
        out.put(KEY_NAME, name);
        return out;
    }

    /** «تعمیرات برق · ELEC»; null when the value is not a unit answer. */
    public static String displayOf(Object value) {
        if (!isStamp(value)) {
            return null;
        }
        Map<?, ?> map = (Map<?, ?>) value;
        String name = text(map.get(KEY_NAME));
        String code = text(map.get(KEY_CODE));
        if (name == null) {
            return code != null ? code : String.valueOf(idOf(map));
        }
        return code == null || code.equals(name) ? name : name + " · " + code;
    }

    /** The ids the field offers; null when it offers every unit. */
    public static Set<Long> choices(Map<String, Object> validation) {
        if (validation == null || !(validation.get(KEY_CHOICES) instanceof Collection<?> listed)) {
            return null;
        }
        Set<Long> ids = new LinkedHashSet<>();
        listed.forEach(id -> {
            Long parsed = idOf(id);
            if (parsed != null) {
                ids.add(parsed);
            }
        });
        return ids;
    }

    public static boolean offers(Map<String, Object> validation, Long unitId) {
        Set<Long> ids = choices(validation);
        return unitId != null && (ids == null || ids.contains(unitId));
    }

    /** What the editor posted; any other type keeps nothing of it. */
    public static void applyChoices(Map<String, Object> validation, String dataType, String mode, Collection<Long> unitIds) {
        validation.remove(KEY_CHOICES);
        if (!isUnitField(dataType)) {
            return;
        }
        if (!"LIST".equals(mode)) {
            validation.put(KEY_CHOICES, ALL);
            return;
        }
        List<Long> ids = unitIds == null ? List.of() : unitIds.stream().filter(id -> id != null && id > 0).distinct().sorted().toList();
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one unit for this field.");
        }
        if (ids.size() > MAX_CHOICES) {
            throw new IllegalArgumentException("A unit field may list at most 500 units.");
        }
        validation.put(KEY_CHOICES, ids);
    }

    private static String text(Object value) {
        String text = value == null ? "" : String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }
}
