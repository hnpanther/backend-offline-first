package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Which fields of a field form raise a maintenance need when a filing is accepted (V58), stored on
 * {@code form_definitions.maintenance_need_mapping}.
 *
 * <p>Two fields are required — the asset and the type of work — and two are optional: a priority
 * and a description. The type may be a select, a multiselect, a reference-list field or plain
 * text; a multi-choice raises one need per choice. Keys are matched case-insensitively, as field
 * keys are unique case-folded.
 *
 * @param assetField       key of an {@code asset} field
 * @param typeField        key of the field naming the kind of work
 * @param priorityField    key of a field whose answer reads as LOW / MEDIUM / HIGH, or null
 * @param descriptionField key of a text field copied onto the need, or null
 * @param destination      whose work the need is (V92)
 * @param unitField        key of the field of units {@link NeedDestination#FORM_UNIT} reads; null otherwise
 * @param photoField       key of a picture field whose files the need's owner sees, or null
 */
public record MaintenanceNeedMapping(String assetField, String typeField, String priorityField,
                                     String descriptionField, NeedDestination destination, String unitField,
                                     String photoField) {

    public static final String KEY_ASSET = "assetField";
    public static final String KEY_TYPE = "typeField";
    public static final String KEY_PRIORITY = "priorityField";
    public static final String KEY_DESCRIPTION = "descriptionField";
    public static final String KEY_DESTINATION = "destination";
    public static final String KEY_UNIT = "unitField";
    public static final String KEY_PHOTO = "photoField";

    public static final Set<String> TYPE_FIELD_TYPES = Set.of(
            "select", "multiselect", LookupValues.TYPE_SINGLE, LookupValues.TYPE_MULTI, "text");
    public static final Set<String> PRIORITY_FIELD_TYPES = Set.of("select", LookupValues.TYPE_SINGLE, "text");
    public static final Set<String> DESCRIPTION_FIELD_TYPES = Set.of("text", "textarea");

    /** Null for a form that raises nothing, or a stored value too broken to name both required keys. */
    public static MaintenanceNeedMapping parse(Map<String, Object> stored) {
        if (stored == null) {
            return null;
        }
        String asset = text(stored.get(KEY_ASSET));
        String type = text(stored.get(KEY_TYPE));
        if (asset == null || type == null) {
            return null;
        }
        return new MaintenanceNeedMapping(asset, type, text(stored.get(KEY_PRIORITY)),
                text(stored.get(KEY_DESCRIPTION)), NeedDestination.parse(stored.get(KEY_DESTINATION)),
                text(stored.get(KEY_UNIT)), text(stored.get(KEY_PHOTO)));
    }

    public Map<String, Object> toStored() {
        Map<String, Object> stored = new LinkedHashMap<>();
        stored.put(KEY_ASSET, assetField);
        stored.put(KEY_TYPE, typeField);
        if (priorityField != null) {
            stored.put(KEY_PRIORITY, priorityField);
        }
        if (descriptionField != null) {
            stored.put(KEY_DESCRIPTION, descriptionField);
        }
        if (destination != NeedDestination.FILING_UNIT) {
            stored.put(KEY_DESTINATION, destination.name());
        }
        if (unitField != null) {
            stored.put(KEY_UNIT, unitField);
        }
        if (photoField != null) {
            stored.put(KEY_PHOTO, photoField);
        }
        return stored;
    }

    /**
     * Builds a mapping from the editor's selects, checked against the form's current fields.
     * Blank asset and type together mean «raises nothing» and return null; one without the other
     * is refused, as is a key that names no field or a field of the wrong type — a mapping that
     * cannot fire would look configured and raise nothing, which is worse than none.
     *
     * @throws IllegalArgumentException with a Persian message the panel shows as is
     */
    public static MaintenanceNeedMapping build(String assetField, String typeField, String priorityField,
                                               String descriptionField, String destinationRaw, String unitField,
                                               String photoField, Collection<FieldDefinition> fields) {
        String asset = text(assetField);
        String type = text(typeField);
        String priority = text(priorityField);
        String description = text(descriptionField);
        NeedDestination destination = NeedDestination.parse(destinationRaw);
        // Left over from another destination, it names nothing.
        String unit = destination == NeedDestination.FORM_UNIT ? text(unitField) : null;
        String photo = text(photoField);
        if (asset == null && type == null) {
            if (priority != null || description != null) {
                throw new IllegalArgumentException("برای ثبت نیاز نگهداری، فیلد تجهیز و فیلد نوع نیاز هر دو لازم است.");
            }
            return null;
        }
        if (asset == null || type == null) {
            throw new IllegalArgumentException("برای ثبت نیاز نگهداری، فیلد تجهیز و فیلد نوع نیاز هر دو لازم است.");
        }
        require(fields, asset, Set.of(AssetValues.TYPE), "تجهیز");
        require(fields, type, TYPE_FIELD_TYPES, "نوع نیاز");
        if (priority != null) {
            require(fields, priority, PRIORITY_FIELD_TYPES, "اولویت");
        }
        if (description != null) {
            require(fields, description, DESCRIPTION_FIELD_TYPES, "شرح");
        }
        if (destination == NeedDestination.FORM_UNIT) {
            if (unit == null) {
                throw new IllegalArgumentException("برای مقصد «واحد انتخاب‌شده در فرم»، فیلد واحد را انتخاب کنید.");
            }
            require(fields, unit, Set.of(UnitValues.TYPE), "واحد");
        }
        if (photo != null) {
            require(fields, photo, Set.of("image"), "تصویر");
        }
        Set<String> distinct = new java.util.HashSet<>();
        for (String key : new String[] {asset, type, priority, description}) {
            if (key != null && !distinct.add(key.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("هر فیلد فقط برای یک نقش نیاز نگهداری انتخاب می‌شود.");
            }
        }
        return new MaintenanceNeedMapping(asset, type, priority, description, destination, unit, photo);
    }

    /** The field a key names in this list, case-insensitively; null when none does. */
    public static FieldDefinition find(Collection<FieldDefinition> fields, String key) {
        if (fields == null || key == null) {
            return null;
        }
        for (FieldDefinition field : fields) {
            if (field != null && field.getKey() != null && field.getKey().equalsIgnoreCase(key)) {
                return field;
            }
        }
        return null;
    }

    private static void require(Collection<FieldDefinition> fields, String key, Set<String> types, String role) {
        FieldDefinition field = find(fields, key);
        if (field == null) {
            throw new IllegalArgumentException("فیلد «" + role + "» در این فرم وجود ندارد: " + key);
        }
        if (!types.contains(field.getDataType())) {
            throw new IllegalArgumentException("نوع فیلد «" + role + "» برای نیاز نگهداری مناسب نیست: " + key);
        }
    }

    private static String text(Object raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.toString().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
