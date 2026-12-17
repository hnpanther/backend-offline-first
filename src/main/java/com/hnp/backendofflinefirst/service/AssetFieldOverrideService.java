package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetFieldResolver;
import com.hnp.backendofflinefirst.domain.FieldDataTypes;
import com.hnp.backendofflinefirst.domain.FieldGateOperators;
import com.hnp.backendofflinefirst.domain.FieldHelpTexts;
import com.hnp.backendofflinefirst.domain.FieldSource;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.dto.AssetParameterRow;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Reads and writes one asset's own parameter layer — {@code field_source} and
 * {@code field_overrides}.
 *
 * <p>Separate from {@link AssetEntryService} on purpose: that one owns identity, placement and
 * status, which the import and the NFC flows also write. This owns a band, and a band is the
 * number an operator's reading is judged against. Everything here validates before it stores,
 * because a malformed override does not fail loudly — it resolves to "no band" and a dangerous
 * reading records as OK.
 *
 * <p>The resolution chain itself is {@link AssetFieldResolver}; this class only decides what is
 * allowed to be written into it. See {@code docs/roadmap.md} §20.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssetFieldOverrideService {

    /**
     * The same rule the class field editor enforces — {@code MasterDataUniquenessValidator}.
     *
     * <p>A key the asset invents ends up in {@code form_data} beside the class's, travels to
     * the device, and comes back in a JSON object. Letting a space or a dot through here would
     * strand the reading in exactly the ways that list was arrived at one bug at a time, and
     * it would do it for one asset, which is the hardest kind to notice. Persian belongs in
     * the label.
     */
    private static final java.util.regex.Pattern VALID_FIELD_KEY =
            java.util.regex.Pattern.compile("^[A-Za-z0-9_-]+$");

    /** Keys a {@code RANGES_ONLY} override may carry. Anything else is rejected, not ignored. */
    private static final Set<String> RANGE_KEYS =
            Set.of(FieldValidationSupport.KEY_WARNING, FieldValidationSupport.KEY_DANGER);

    /** Keys a {@code FULL} override may additionally carry. */
    /**
     * Which options are the alert — a threshold, not structure.
     *
     * <p>Allowed under {@code RANGES_ONLY} alongside the numeric bands, for the same reason:
     * the class owns the <em>vocabulary</em>, the asset may say which of those choices mean
     * trouble on this particular machine. Validated as a list of options rather than as a
     * {@code {min,max}} pair, which is why it is a separate set from {@link #RANGE_KEYS}.
     */
    private static final Set<String> OPTION_SEVERITY_KEYS =
            Set.of(FieldValidationSupport.KEY_WARNING_OPTIONS,
                   FieldValidationSupport.KEY_DANGER_OPTIONS);

    /**
     * <b>When</b> this asset's thresholds apply — a threshold, not structure, so allowed under
     * {@code RANGES_ONLY} beside the bands.
     *
     * <p>This is the key that lets one machine of a fleet say «my current is only meaningful
     * while I am running» without detaching to {@code FULL} and severing its inheritance. It is
     * validated here rather than merely allowed through, because a gate that can never match
     * does not degrade to «unconditional»: it <b>suppresses the parameter entirely</b>, so a
     * danger band an administrator believes they set would judge nothing at all, on one asset,
     * which is the hardest kind of silence to notice.
     */
    private static final String CONDITIONS_KEY = FieldValidationSupport.KEY_CONDITIONS;

    /**
     * What can be entered at all on this machine (roadmap §40) — allowed under
     * {@code RANGES_ONLY} beside the bands although it is not a threshold, because the bound so
     * often belongs to the individual asset: an 8-lamp and a 32-lamp panel of one class. Validated
     * as a band is ({@link #validRange}: finite, min ≤ max), and refused on anything but a number.
     * {@code integerOnly} is not here: whether a quantity is whole does not vary between assets.
     */
    private static final String ENTRY_RANGE_KEY = FieldValidationSupport.KEY_ENTRY_RANGE;

    /**
     * The largest absolute change from the previous accepted sample. A threshold in the same
     * sense as a band: one machine of a class may be allowed a wider jump. Allowed under
     * {@code RANGES_ONLY}. An explicit null means this asset has no such limit.
     */
    private static final String RATE_KEY = FieldValidationSupport.KEY_RATE_OF_CHANGE;

    private static final Set<String> STRUCTURAL_KEYS =
            Set.of("label", "dataType", "unit", "required", "sortOrder", "fieldKey",
                   FieldValidationSupport.KEY_OPTIONS,
                   FieldValidationSupport.KEY_LOOKUP_LIST,
                   FieldValidationSupport.KEY_LOOKUP_ACCEPTS_UNLISTED_CODE,
                   AssetFieldResolver.OVERRIDE_REMOVED);

    private final AssetEntryRepository assetEntryRepository;
    private final LogSheetFieldDefinitionsService fieldDefinitionsService;
    private final LookupListService lookupListService;

    /**
     * What the editor opens with: the asset's class fields, already carrying whatever the asset
     * overrides today.
     *
     * <p>This is the "pre-fill from the class, then let the admin change it" behaviour — the
     * admin never starts from a blank form, because a blank form is how a field silently loses
     * its band.
     */
    @Transactional(readOnly = true)
    public List<FieldDefinition> effectiveFields(AssetEntry asset) {
        if (asset == null || asset.getClassId() == null) {
            return List.of();
        }
        List<FieldDefinition> classFields = fieldDefinitionsService
                .flattenedByClass(List.of(asset.getClassId()))
                .getOrDefault(asset.getClassId(), List.of());
        return AssetFieldResolver.applyAssetOverrides(
                classFields,
                FieldSource.from(asset.getFieldSource()),
                asset.getFieldOverrides(),
                asset.getClassId());
    }

    /** The class's fields as they stand, with no asset layer — what "reset to class" restores. */
    @Transactional(readOnly = true)
    public List<FieldDefinition> classFields(AssetEntry asset) {
        if (asset == null || asset.getClassId() == null) {
            return List.of();
        }
        return fieldDefinitionsService.flattenedByClass(List.of(asset.getClassId()))
                .getOrDefault(asset.getClassId(), List.of());
    }

    /**
     * Stores this asset's layer, after validating it against the class it belongs to.
     *
     * <p><strong>Switching to {@code INHERIT} discards the overrides</strong>, and the database
     * requires it ({@code ck_asset_entries_field_overrides_match_source}). The alternative —
     * keeping them dormant — is worse: a later reader that forgets to check {@code field_source}
     * would apply bands an administrator had explicitly turned off, which is the one failure
     * mode this whole feature exists to prevent. The UI warns before calling this.
     *
     * @throws IllegalArgumentException with a message the web layer shows as-is
     */
    @Transactional
    public AssetEntry save(Long assetId, FieldSource source, Map<String, Object> rawOverrides) {
        AssetEntry asset = assetEntryRepository.findById(assetId)
                .orElseThrow(() -> new IllegalArgumentException("Asset not found: " + assetId));

        FieldSource effective = source == null ? FieldSource.INHERIT : source;
        if (effective.inheritsEverything()) {
            asset.setFieldSource(FieldSource.INHERIT.name());
            asset.setFieldOverrides(null);
            asset.setUpdatedAt(System.currentTimeMillis());
            return assetEntryRepository.save(asset);
        }

        Map<String, Object> sanitised = sanitise(effective, rawOverrides, classFields(asset));
        if (sanitised.isEmpty()) {
            // Nothing survived validation, so the asset changes nothing — store INHERIT rather
            // than a mode with an empty map, which the database would reject anyway.
            asset.setFieldSource(FieldSource.INHERIT.name());
            asset.setFieldOverrides(null);
        } else {
            asset.setFieldSource(effective.name());
            asset.setFieldOverrides(sanitised);
        }
        asset.setUpdatedAt(System.currentTimeMillis());

        AssetEntry saved = assetEntryRepository.save(asset);
        log.info("Asset {} field source set to {} with {} override(s)",
                assetId, saved.getFieldSource(),
                saved.getFieldOverrides() == null ? 0 : saved.getFieldOverrides().size());
        return saved;
    }

    // ---------------------------------------------------------------------------------------

    /**
     * Rejects what must not be stored and drops what would do nothing.
     *
     * <p>Rejecting rather than ignoring matters for the ranges: an administrator who types a
     * minimum above a maximum has made a mistake that silently produces a band nothing can
     * satisfy, so every reading breaches. Dropping rather than rejecting matters for unknown
     * field keys under {@code RANGES_ONLY}: the class owns the list there, and a key it has
     * since removed is a leftover, not an error.
     */
    private Map<String, Object> sanitise(FieldSource source,
                                          Map<String, Object> raw,
                                          List<FieldDefinition> classFields) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, FieldDefinition> byKey = classFields.stream()
                .filter(fd -> fd.getKey() != null)
                .collect(Collectors.toMap(
                        fd -> fd.getKey().toLowerCase(Locale.ROOT), fd -> fd, (a, b) -> a,
                        LinkedHashMap::new));

        // Computed once: it is the same set for every field in this save, and a state gate may
        // point at a parameter that arrives in the same POST.
        Set<String> gateCandidates = gateCandidates(byKey, raw, source);

        Map<String, Object> out = new LinkedHashMap<>();
        Set<String> seenKeys = new java.util.HashSet<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            if (key.isEmpty() || !(entry.getValue() instanceof Map<?, ?> rawValue)) {
                continue;
            }
            FieldDefinition classField = byKey.get(key.toLowerCase(Locale.ROOT));
            if (classField == null && !source.ownsFieldList()) {
                // RANGES_ONLY follows the class's list; a key it no longer has is a leftover.
                continue;
            }
            if (classField == null) {
                // A field this asset adds. Validated as the identifier it is about to become.
                if (!VALID_FIELD_KEY.matcher(key).matches()) {
                    throw new IllegalArgumentException(
                            "Field key '" + key + "' may contain only English letters, digits, - and _ "
                                    + "(no spaces). Persian belongs in the label.");
                }
                if (!seenKeys.add(key.toLowerCase(Locale.ROOT))) {
                    throw new IllegalArgumentException(
                            "Field key '" + key + "' appears twice; keys are unique per asset.");
                }
            }
            Map<String, Object> value = sanitiseOne(source, key, rawValue, classField,
                    gateCandidates);
            if (!value.isEmpty()) {
                out.put(key, value);
            }
        }
        return out;
    }

    /**
     * The keys a state condition on this asset may read.
     *
     * <p>The class's parameters, plus — under {@code FULL} — the ones this asset adds in the same
     * save. A gate may point at a field that exists only on this machine; refusing that would
     * make a detached asset's own «status» unusable as a gate, which is the one case where a
     * per-asset gate is most obviously wanted.
     */
    private static Set<String> gateCandidates(Map<String, FieldDefinition> classFieldsByKey,
                                               Map<String, Object> raw,
                                               FieldSource source) {
        Set<String> out = new java.util.HashSet<>(classFieldsByKey.keySet());
        if (source.ownsFieldList()) {
            for (String key : raw.keySet()) {
                if (key != null) {
                    out.add(key.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        return out;
    }

    private Map<String, Object> sanitiseOne(FieldSource source, String key,
                                             Map<?, ?> raw, FieldDefinition classField,
                                             Set<String> gateCandidates) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : raw.entrySet()) {
            String k = String.valueOf(e.getKey());
            boolean allowed = RANGE_KEYS.contains(k)
                    || OPTION_SEVERITY_KEYS.contains(k)
                    || CONDITIONS_KEY.equals(k)
                    || ENTRY_RANGE_KEY.equals(k)
                    || RATE_KEY.equals(k)
                    || "helpText".equals(k)
                    || (source.ownsFieldList() && STRUCTURAL_KEYS.contains(k));
            if (!allowed) {
                throw new IllegalArgumentException(
                        "Unsupported override key '" + k + "' on field '" + key + "'.");
            }
            if (RANGE_KEYS.contains(k) || ENTRY_RANGE_KEY.equals(k)) {
                // null kept as null: «this machine has no such limit», a decision, not inheritance.
                out.put(k, e.getValue() == null ? null : validRange(key, k, e.getValue()));
            } else if (RATE_KEY.equals(k)) {
                out.put(k, e.getValue());
            } else if (CONDITIONS_KEY.equals(k)) {
                // Carried through as it arrived and validated below, once the field's type is
                // known: whether a condition is even allowed depends on the type, and the type
                // may itself be arriving in this same override.
                out.put(k, e.getValue());
            } else if (OPTION_SEVERITY_KEYS.contains(k)) {
                // null is kept as null on purpose: it is how an asset says "I have no such
                // list", which is a decision and not the same as inheriting the class's.
                out.put(k, e.getValue() == null ? null : normaliseOptions(key, e.getValue()));
            } else if ("helpText".equals(k)) {
                // Null is "this asset has no hint", which is a decision. A blank string is the
                // same decision once it has been trimmed. The class sentence is dropped below
                // when the posted text is exactly that sentence, so saving the page does not
                // freeze a hint the asset never changed.
                out.put(k, e.getValue() == null
                        ? null
                        : FieldHelpTexts.normalise(String.valueOf(e.getValue())));
            } else {
                out.put(k, e.getValue());
            }
        }

        // A field the asset adds must name a type the fill controls can render. The one list
        // is FieldDataTypes, shared with the class editor and mirrored in the PWA's union —
        // an unknown type falls through to a plain text input on the device, silently.
        if (classField == null && out.containsKey("dataType")) {
            String declared = String.valueOf(out.get("dataType"));
            if (!FieldDataTypes.isValid(declared)) {
                throw new IllegalArgumentException(
                        "Field '" + key + "' names an unknown type '" + declared + "'.");
            }
            // A formula reads the fields of its owner, and this editor has no formula control:
            // a calculated parameter is defined on the class, where its operands are (roadmap §64).
            if (com.hnp.backendofflinefirst.domain.CalculationSpec.isCalculated(declared)) {
                throw new IllegalArgumentException("A calculated field belongs to the class, not to one asset.");
            }
            // A lookup parameter needs the list it draws from. The class editor resolves the code
            // through LookupListService; an asset-added one must do the same or the tablet would
            // show a picker with no list (and requiredLookups would never name one).
            if (com.hnp.backendofflinefirst.domain.LookupValues.isLookupField(declared)) {
                Object rawList = out.get(FieldValidationSupport.KEY_LOOKUP_LIST);
                String resolved = lookupListService.listCodeForField(declared,
                        rawList == null ? null : String.valueOf(rawList));
                out.put(FieldValidationSupport.KEY_LOOKUP_LIST, resolved);
                if (!Boolean.TRUE.equals(out.get(FieldValidationSupport.KEY_LOOKUP_ACCEPTS_UNLISTED_CODE))) {
                    out.remove(FieldValidationSupport.KEY_LOOKUP_ACCEPTS_UNLISTED_CODE);
                } else {
                    out.put(FieldValidationSupport.KEY_LOOKUP_ACCEPTS_UNLISTED_CODE, true);
                }
            } else {
                out.remove(FieldValidationSupport.KEY_LOOKUP_LIST);
                out.remove(FieldValidationSupport.KEY_LOOKUP_ACCEPTS_UNLISTED_CODE);
            }
        }

        // A band may only be set on something a band means anything for. Putting one on a text
        // field stores a rule no evaluator will ever read, which reads to an administrator as
        // "this asset is bounded" while nothing bounds it.
        String dataType = out.containsKey("dataType")
                ? String.valueOf(out.get("dataType"))
                : (classField != null ? classField.getDataType() : null);
        boolean hasBand = out.keySet().stream().anyMatch(RANGE_KEYS::contains);
        // A class's calculated field takes a per-asset band like a number (roadmap §64 phase 5).
        if (hasBand && dataType != null && !"number".equals(dataType)
                && !(classField != null && com.hnp.backendofflinefirst.domain.CalculationSpec.isCalculated(dataType))) {
            throw new IllegalArgumentException(
                    "Field '" + key + "' is " + dataType + "; warning and danger ranges apply to numbers only.");
        }
        // The same rule for an entry limit, and one more: on a whole-number field the bounds must
        // be whole themselves, or a limit like 2.2–2.8 leaves nothing that can be entered. The
        // class's own editor refuses the same thing (FieldValidationSupport.putEntryLimit).
        if (out.containsKey(RATE_KEY)) {
            Object rawRate = out.get(RATE_KEY);
            if (rawRate == null) {
                out.put(RATE_KEY, null);
            } else {
                if (dataType != null && !"number".equals(dataType)) {
                    throw new IllegalArgumentException("Field '" + key + "' is " + dataType
                            + "; a rate of change limit applies to numbers only.");
                }
                out.put(RATE_KEY, validRate(key, rawRate));
            }
        }
        if (out.get(ENTRY_RANGE_KEY) instanceof Map<?, ?> entryRange) {
            if (dataType != null && !"number".equals(dataType)) {
                throw new IllegalArgumentException(
                        "Field '" + key + "' is " + dataType + "; an entry range applies to numbers only.");
            }
            boolean wholeOnly = classField != null
                    && "number".equals(classField.getDataType())
                    && FieldValidationSupport.integerOnly(classField.getValidation());
            if (wholeOnly && (!isWhole(entryRange.get(FieldValidationSupport.KEY_MIN))
                    || !isWhole(entryRange.get(FieldValidationSupport.KEY_MAX)))) {
                throw new IllegalArgumentException("The entry range of '" + key
                        + "' must be whole numbers: the field accepts whole numbers only.");
            }
        }

        // And the mirror of it. An option severity on a number is the same mistake in the other
        // direction: a rule stored where no evaluator will read it, which reads to an
        // administrator as "this machine is watched" while nothing watches it.
        boolean hasOptionSeverity = out.keySet().stream().anyMatch(OPTION_SEVERITY_KEYS::contains);
        if (hasOptionSeverity && dataType != null && !isSelectType(dataType)) {
            throw new IllegalArgumentException(
                    "Field '" + key + "' is " + dataType
                            + "; option severities apply to select fields only.");
        }

        // A vocabulary belongs to a field that offers a choice. Stored anywhere else it is a
        // rule nothing reads, and the fill control would ignore it — so the administrator would
        // see their options accepted and never rendered.
        if (out.containsKey(FieldValidationSupport.KEY_OPTIONS)) {
            if (dataType != null && !isSelectType(dataType)) {
                throw new IllegalArgumentException(
                        "Field '" + key + "' is " + dataType + "; options apply to select fields only.");
            }
            List<String> options = normaliseOptions(key, out.get(FieldValidationSupport.KEY_OPTIONS));
            if (options.isEmpty()) {
                out.remove(FieldValidationSupport.KEY_OPTIONS);
            } else {
                out.put(FieldValidationSupport.KEY_OPTIONS, options);
            }
        }

        if (out.containsKey(CONDITIONS_KEY)) {
            Object raw0 = out.get(CONDITIONS_KEY);
            if (raw0 == null) {
                // An explicit null means "this machine has no state condition", which is a
                // decision and not the same as inheriting the class's — exactly how a cleared
                // band and a cleared option severity already behave.
                out.put(CONDITIONS_KEY, null);
            } else {
                out.put(CONDITIONS_KEY,
                        validConditions(key, raw0, dataType, gateCandidates));
            }
        }

        narrowOptionSeverities(out, classField);
        if (classField != null && out.containsKey("helpText")
                && java.util.Objects.equals(out.get("helpText"),
                        FieldHelpTexts.normalise(classField.getHelpText()))) {
            out.remove("helpText");
        }
        return out;
    }

    /**
     * One asset's condition list, refused rather than trimmed.
     *
     * <p>Every failure here produces a field that is <b>suppressed</b>, not a field that is
     * judged loosely — so unlike an unknown scan source there is no safe way to drop the bad
     * part and keep the rest. An administrator who mistypes a gate must be told, on the screen
     * they are standing on.
     *
     * <p>The per-condition thresholds go through the same {@link #validRange} and
     * {@link #normaliseOptions} as the field's own, because «4.5 to 34.8 while running» deserves
     * the min-above-max check just as much as an unconditional band does.
     */
    private List<Map<String, Object>> validConditions(String fieldKey, Object raw,
                                                       String dataType, Set<String> gateCandidates) {
        if (dataType != null && !"number".equals(dataType) && !isSelectType(dataType)) {
            throw new IllegalArgumentException("Field '" + fieldKey + "' is " + dataType
                    + "; state conditions apply to number and select fields only.");
        }
        if (!(raw instanceof Collection<?> items)) {
            throw new IllegalArgumentException(
                    "State conditions on field '" + fieldKey + "' must be a list.");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> condition)) {
                throw new IllegalArgumentException(
                        "Each state condition on field '" + fieldKey + "' must be an object.");
            }
            Map<String, Object> clean = new LinkedHashMap<>();
            clean.put(FieldValidationSupport.KEY_WHEN,
                    validGate(fieldKey, condition.get(FieldValidationSupport.KEY_WHEN), gateCandidates));
            for (String thresholdKey : FieldValidationSupport.THRESHOLD_KEYS) {
                if (!condition.containsKey(thresholdKey)) {
                    continue;
                }
                Object value = condition.get(thresholdKey);
                if (value == null) {
                    continue;
                }
                if (RANGE_KEYS.contains(thresholdKey)) {
                    if (!"number".equals(dataType)) {
                        throw new IllegalArgumentException("Field '" + fieldKey + "' is " + dataType
                                + "; warning and danger ranges apply to numbers only.");
                    }
                    clean.put(thresholdKey, validRange(fieldKey, thresholdKey, value));
                } else {
                    if (dataType != null && !isSelectType(dataType)) {
                        throw new IllegalArgumentException("Field '" + fieldKey + "' is " + dataType
                                + "; option severities apply to select fields only.");
                    }
                    clean.put(thresholdKey, normaliseOptions(fieldKey, value));
                }
            }
            out.add(clean);
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException(
                    "State conditions on field '" + fieldKey + "' must not be an empty list; "
                            + "send null to clear them.");
        }
        return out;
    }

    /** One gate, with the operand its operator requires and a target that can actually be read. */
    private Map<String, Object> validGate(String fieldKey, Object raw, Set<String> gateCandidates) {
        if (!(raw instanceof Map<?, ?> gate)) {
            throw new IllegalArgumentException(
                    "A state condition on field '" + fieldKey + "' needs a 'when' object.");
        }
        String target = text(gate.get(FieldValidationSupport.KEY_GATE_FIELD));
        String op = text(gate.get(FieldValidationSupport.KEY_GATE_OP));
        if (target == null) {
            throw new IllegalArgumentException(
                    "A state condition on field '" + fieldKey + "' must name the parameter it reads.");
        }
        if (!FieldGateOperators.isValid(op)) {
            throw new IllegalArgumentException("Unknown state condition operator '" + op
                    + "' on field '" + fieldKey + "'.");
        }
        if (target.equalsIgnoreCase(fieldKey.trim())) {
            throw new IllegalArgumentException("A state condition on field '" + fieldKey
                    + "' must read another parameter, not the field it is on.");
        }
        if (!gateCandidates.contains(target.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("State condition parameter '" + target
                    + "' is not on this asset.");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(FieldValidationSupport.KEY_GATE_FIELD, target);
        out.put(FieldValidationSupport.KEY_GATE_OP, op);
        if (FieldGateOperators.takesOptions(op)) {
            List<String> values = normaliseOptions(fieldKey,
                    gate.get(FieldValidationSupport.KEY_GATE_VALUES));
            if (values.isEmpty()) {
                throw new IllegalArgumentException("A state condition using '" + op
                        + "' on field '" + fieldKey + "' needs at least one value to compare against.");
            }
            out.put(FieldValidationSupport.KEY_GATE_VALUES, values);
        } else if (FieldGateOperators.takesNumber(op)) {
            Double bound = toDouble(gate.get(FieldValidationSupport.KEY_GATE_VALUE),
                    fieldKey, FieldValidationSupport.KEY_WHEN);
            if (bound == null) {
                throw new IllegalArgumentException("A state condition using '" + op
                        + "' on field '" + fieldKey + "' needs a number to compare against.");
            }
            out.put(FieldValidationSupport.KEY_GATE_VALUE,
                    guardFinite(bound, fieldKey, FieldValidationSupport.KEY_WHEN));
        }
        return out;
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String out = String.valueOf(value).trim();
        return out.isEmpty() ? null : out;
    }

    /**
     * Severities narrowed to the vocabulary they are about, with {@code DANGER} winning a
     * duplicate — the same rule {@code FieldValidationSupport.build} applies on the class side.
     *
     * <p>A severity naming an option that does not exist can never match, so it is not a rule;
     * it is a leftover that reads like one. The asset path can produce them two ways: the admin
     * deletes an option from a parameter the asset owns, or a class field's vocabulary is
     * re-typed under the asset's feet.
     *
     * <p><strong>Where the vocabulary comes from matters.</strong> For a parameter the asset
     * added it is the override's own {@code options}; for a class field the asset merely marked
     * it is the <em>class's</em>, which the override never carries. Reading only the first would
     * narrow every {@code RANGES_ONLY} marking to nothing.
     */
    @SuppressWarnings("unchecked")
    private void narrowOptionSeverities(Map<String, Object> out, FieldDefinition classField) {
        if (out.keySet().stream().noneMatch(OPTION_SEVERITY_KEYS::contains)) {
            return;
        }
        List<String> vocabulary = out.get(FieldValidationSupport.KEY_OPTIONS) instanceof List<?> own
                ? (List<String>) own
                : FieldValidationSupport.optionList(
                        classField == null ? null : classField.getValidation(),
                        FieldValidationSupport.KEY_OPTIONS);

        List<String> dangers = retain(out.get(FieldValidationSupport.KEY_DANGER_OPTIONS), vocabulary);
        List<String> warnings = retain(out.get(FieldValidationSupport.KEY_WARNING_OPTIONS), vocabulary)
                .stream().filter(o -> !dangers.contains(o)).toList();

        if (out.containsKey(FieldValidationSupport.KEY_DANGER_OPTIONS)) {
            out.put(FieldValidationSupport.KEY_DANGER_OPTIONS, dangers);
        }
        if (out.containsKey(FieldValidationSupport.KEY_WARNING_OPTIONS)) {
            out.put(FieldValidationSupport.KEY_WARNING_OPTIONS, warnings);
        }
    }

    private List<String> retain(Object raw, List<String> vocabulary) {
        if (!(raw instanceof Collection<?> collection) || vocabulary.isEmpty()) {
            return List.of();
        }
        return collection.stream()
                .filter(java.util.Objects::nonNull)
                .map(o -> String.valueOf(o).trim())
                .filter(vocabulary::contains)
                .toList();
    }

    /** A bound that is absent, or a whole number. Bounds here are already parsed and finite. */
    private static boolean isWhole(Object bound) {
        if (!(bound instanceof Number number)) {
            return bound == null;
        }
        double value = number.doubleValue();
        return value == Math.rint(value);
    }

    static boolean isSelectType(String dataType) {
        return "select".equals(dataType) || "multiselect".equals(dataType);
    }

    /**
     * An option vocabulary fit to store: non-blank strings, trimmed, duplicates collapsed,
     * the admin's order kept.
     *
     * <p>Values are compared <strong>case-sensitively</strong> everywhere they are read — the
     * submit-time allow-list in {@code FormDataValidationSupport} already does, so normalising
     * case here would make a stored reading fail its own field's validation.
     */
    private List<String> normaliseOptions(String fieldKey, Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof Collection<?> collection)) {
            throw new IllegalArgumentException(
                    "The options of '" + fieldKey + "' must be a list.");
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (Object item : collection) {
            if (item == null) {
                continue;
            }
            String text = String.valueOf(item).trim();
            if (!text.isEmpty()) {
                out.add(text);
            }
        }
        return List.copyOf(out);
    }

    /** One {@code {min, max}} band, with the same min ≤ max rule the class editor enforces. */
    private Map<String, Object> validRange(String fieldKey, String bandKey, Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(
                    "The " + bandKey + " range of '" + fieldKey + "' is malformed.");
        }
        Double min = toDouble(map.get(FieldValidationSupport.KEY_MIN), fieldKey, bandKey);
        Double max = toDouble(map.get(FieldValidationSupport.KEY_MAX), fieldKey, bandKey);
        if (min != null && max != null && min > max) {
            throw new IllegalArgumentException(
                    "The " + bandKey + " minimum of '" + fieldKey + "' (" + min
                            + ") must not be greater than its maximum (" + max + ").");
        }
        if (min == null && max == null) {
            // An empty band is not "unbounded" by accident — the caller sends an explicit null
            // for that. An object with neither bound is a half-filled form.
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (min != null) {
            out.put(FieldValidationSupport.KEY_MIN, min);
        }
        if (max != null) {
            out.put(FieldValidationSupport.KEY_MAX, max);
        }
        return out;
    }

    /** {@code {maxDelta: positive number}}, or an explicit null already handled by the caller. */
    private Map<String, Object> validRate(String fieldKey, Object raw) {
        Object delta = raw instanceof Map<?, ?> map ? map.get("maxDelta") : raw;
        Double value = toDouble(delta, fieldKey, "rate of change");
        if (value == null || value <= 0) {
            throw new IllegalArgumentException("Rate of change limit must be greater than zero.");
        }
        return Map.of("maxDelta", value);
    }

    private Double toDouble(Object value, String fieldKey, String bandKey) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return guardFinite(number.doubleValue(), fieldKey, bandKey);
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return guardFinite(Double.parseDouble(text), fieldKey, bandKey);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "The " + bandKey + " range of '" + fieldKey + "' must be a number, not '" + text + "'.");
        }
    }

    /**
     * NaN and the infinities are rejected rather than stored.
     *
     * <p>They survive JSON, and every comparison against NaN is false — so a band containing one
     * silently never breaches. That is indistinguishable from a correctly configured safe asset.
     */
    private double guardFinite(double value, String fieldKey, String bandKey) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new IllegalArgumentException(
                    "The " + bandKey + " range of '" + fieldKey + "' must be a finite number.");
        }
        return value;
    }

    /**
     * The editor's rows, resolved and formatted — the asset's effective values, with each row
     * flagged when it already differs from what the class alone would say.
     *
     * <p>Built here rather than in the template so the page arrives in its final shape at the
     * first paint (AGENTS.md #126), and so "is this row overridden" is answered by comparing
     * resolved validation maps rather than by a reader comparing eight numbers by eye.
     */
    @Transactional(readOnly = true)
    public List<AssetParameterRow> editorRows(AssetEntry asset) {
        // Resolve the class chain ONCE. effectiveFields() and classFields() each read it, so
        // calling both here would open the page on four queries where two will do — and the
        // two answers must come from the same read anyway, or a class edited between them
        // would make "differs from the class" compare against a class that no longer exists.
        List<FieldDefinition> classFields = classFields(asset);
        FieldSource source = FieldSource.from(asset == null ? null : asset.getFieldSource());
        Map<String, Object> overrides = asset == null ? null : asset.getFieldOverrides();
        Long classId = asset == null ? null : asset.getClassId();
        List<FieldDefinition> effective =
                AssetFieldResolver.applyAssetOverrides(classFields, source, overrides, classId);

        // The same resolution with nothing switched off — what the asset would look like if
        // every box were unticked. This is where a switched-off row gets its values from.
        //
        // Reading the CLASS's row there instead, which is what this did, made disabling a
        // one-way door in the other direction: the box came back ticked but the inputs beside
        // it showed the class's numbers, so unticking it posted those and the asset's own
        // band was replaced by its class's without anybody being told. Resolved from the same
        // stored override, so the numbers in the boxes are the ones that will come back.
        List<FieldDefinition> asIfEnabled = AssetFieldResolver.applyAssetOverrides(
                classFields, source, AssetFieldResolver.withoutRemovals(overrides), classId);
        Map<String, FieldDefinition> asIfEnabledByKey = new LinkedHashMap<>();
        for (FieldDefinition fd : asIfEnabled) {
            if (fd.getKey() != null) {
                asIfEnabledByKey.put(fd.getKey().toLowerCase(Locale.ROOT), fd);
            }
        }

        Map<String, FieldDefinition> classByKey = new LinkedHashMap<>();
        for (FieldDefinition fd : classFields) {
            if (fd.getKey() != null) {
                classByKey.put(fd.getKey().toLowerCase(Locale.ROOT), fd);
            }
        }

        // The rows the asset still has, by key, so the class's own order can be walked below.
        Map<String, FieldDefinition> effectiveByKey = new LinkedHashMap<>();
        for (FieldDefinition fd : effective) {
            if (fd.getKey() != null) {
                effectiveByKey.put(fd.getKey().toLowerCase(Locale.ROOT), fd);
            }
        }

        // ---------------------------------------------------------------------------------
        // Every class field, THEN whatever the asset added — not the resolved list.
        //
        // The resolved list omits what a FULL asset removed, which is exactly what must still
        // be shown (ticked). The form is the complete statement of the override: a field
        // missing from it is a field with no override, so rendering only the survivors made
        // the next save resurrect every earlier removal. See AssetParameterRow#removed.
        // ---------------------------------------------------------------------------------
        List<AssetParameterRow> rows = new ArrayList<>(classFields.size() + asIfEnabled.size());
        for (FieldDefinition classField : classFields) {
            if (classField.getKey() == null) {
                continue;
            }
            String key = classField.getKey().toLowerCase(Locale.ROOT);
            FieldDefinition resolved = effectiveByKey.get(key);
            // Absent from the resolved list means this asset switched it off. What is rendered
            // beside the ticked box is then the asset's own stored configuration, so unticking
            // it restores exactly that; the class's row is the fallback only for an override
            // written before the switch kept anything.
            boolean switchedOff = resolved == null;
            FieldDefinition display = switchedOff
                    ? asIfEnabledByKey.getOrDefault(key, classField)
                    : resolved;
            rows.add(row(display, classField, switchedOff));
        }
        // Parameters this asset added, INCLUDING the ones it has switched off — walked over the
        // switched-on resolution, not the effective one. Over the effective list a disabled
        // addition had no row at all, so the next save of this asset, which is the complete
        // statement of the override, simply dropped it: the parameter and its vocabulary were
        // gone for good and no screen had ever shown it was about to happen.
        for (FieldDefinition fd : asIfEnabled) {
            if (fd.getKey() == null) {
                continue;
            }
            String key = fd.getKey().toLowerCase(Locale.ROOT);
            if (!classByKey.containsKey(key)) {
                rows.add(row(fd, null, !effectiveByKey.containsKey(key)));
            }
        }
        return rows;
    }

    /** One editor row. {@code classField} is null for a parameter only this asset has. */
    private AssetParameterRow row(FieldDefinition fd, FieldDefinition classField, boolean removed) {
        boolean differs = classField == null
                || !java.util.Objects.equals(classField.getValidation(), fd.getValidation())
                || !java.util.Objects.equals(classField.getHelpText(), fd.getHelpText());
        return new AssetParameterRow(
                fd.getKey(),
                fd.getLabel() != null ? fd.getLabel() : fd.getKey(),
                fd.getUnit(),
                fd.getDataType(),
                bound(fd, FieldValidationSupport.KEY_WARNING, true),
                bound(fd, FieldValidationSupport.KEY_WARNING, false),
                bound(fd, FieldValidationSupport.KEY_DANGER, true),
                bound(fd, FieldValidationSupport.KEY_DANGER, false),
                // The limit in force on this asset, from the RESOLVED field like the bands: the
                // box shows what will come back if nobody touches it, and emptying it is what
                // clears it (AssetFieldOverrideForm#putBand).
                bound(fd, FieldValidationSupport.KEY_ENTRY_RANGE, true),
                bound(fd, FieldValidationSupport.KEY_ENTRY_RANGE, false),
                "number".equals(fd.getDataType())
                        && FieldValidationSupport.integerOnly(fd.getValidation()),
                "number".equals(fd.getDataType()),
                // Switched off and still customised are independent now: the row keeps the
                // asset's own bands while it is off, and the «اختصاصی» badge is what says the
                // numbers in those boxes are not the class's. Suppressing it here would show
                // different numbers with nothing to explain them.
                differs,
                classField == null,
                removed,
                isSelectType(fd.getDataType()),
                FieldValidationSupport.optionList(fd.getValidation(), FieldValidationSupport.KEY_OPTIONS),
                optionSeverities(fd.getValidation()),
                // From the RESOLVED field, like every band above it: the gate in force on this
                // asset, whether it came from the class or from the asset itself. See
                // AssetParameterRow#gateField for why pre-filling is what makes clearing safe.
                gatePart(fd.getValidation(), FieldValidationSupport.KEY_GATE_FIELD),
                gatePart(fd.getValidation(), FieldValidationSupport.KEY_GATE_OP),
                gateOperand(fd.getValidation()),
                com.hnp.backendofflinefirst.domain.LookupValues.isLookupField(fd.getDataType()),
                FieldValidationSupport.lookupList(fd.getValidation()),
                FieldValidationSupport.lookupAcceptsUnlistedCode(fd.getValidation()),
                rateText(fd),
                fd.getHelpText());
    }

    /** One scalar out of the first condition's gate, or null when there is no readable gate. */
    private static String gatePart(Map<String, Object> validation, String key) {
        Map<String, Object> gate = firstGate(validation);
        if (gate == null) {
            return null;
        }
        Object value = gate.get(key);
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    /** The operand as its single box shows it: options one per line, or the number as typed. */
    private static String gateOperand(Map<String, Object> validation) {
        Map<String, Object> gate = firstGate(validation);
        if (gate == null) {
            return "";
        }
        List<String> values = FieldValidationSupport.optionList(
                gate, FieldValidationSupport.KEY_GATE_VALUES);
        if (!values.isEmpty()) {
            return String.join(System.lineSeparator(), values);
        }
        Object single = gate.get(FieldValidationSupport.KEY_GATE_VALUE);
        return single == null ? "" : String.valueOf(single).trim();
    }

    /**
     * The first condition's gate, which is the only one this editor can write.
     *
     * <p>Honest rather than lossy, for the same reason the class editor shows the first: the
     * stored shape is a list so a second state can be added without a migration, and showing
     * the first is the one that round-trips until there is a control for two. The page says so
     * where an administrator can see it.
     */
    private static Map<String, Object> firstGate(Map<String, Object> validation) {
        List<Map<String, Object>> conditions = FieldValidationSupport.conditions(validation);
        if (conditions.isEmpty()) {
            return null;
        }
        Map<String, Object> gate = FieldValidationSupport.gateOf(conditions.get(0));
        return gate.isEmpty() ? null : gate;
    }

    /**
     * Each option mapped to the severity this asset gives it.
     *
     * <p>Every option appears, including the ones carrying nothing — the editor renders one
     * radio group per option and needs a value for each, and "absent" would leave a group with
     * nothing checked, which is a form that cannot say "normal".
     */
    private Map<String, String> optionSeverities(Map<String, Object> validation) {
        List<String> options =
                FieldValidationSupport.optionList(validation, FieldValidationSupport.KEY_OPTIONS);
        if (options.isEmpty()) {
            return Map.of();
        }
        List<String> warnings = FieldValidationSupport.optionList(
                validation, FieldValidationSupport.KEY_WARNING_OPTIONS);
        List<String> dangers = FieldValidationSupport.optionList(
                validation, FieldValidationSupport.KEY_DANGER_OPTIONS);
        Map<String, String> out = new LinkedHashMap<>();
        for (String option : options) {
            out.put(option, dangers.contains(option) ? "danger"
                    : warnings.contains(option) ? "warning" : "ok");
        }
        return out;
    }

    /**
     * One bound as the page should print it, or the empty string when there is none.
     *
     * <p>An absent bound must render as an empty input, never as 0 — "no upper limit" and "the
     * upper limit is zero" are opposite instructions to an operator.
     */
    /** The rate box, blank when this asset has no limit. Same printing rule as {@link #bound}. */
    private String rateText(FieldDefinition fd) {
        Double value = FieldValidationSupport.rateMaxDelta(fd.getValidation());
        if (value == null) {
            return "";
        }
        return value == Math.rint(value) && !Double.isInfinite(value)
                ? String.valueOf((long) (double) value)
                : String.valueOf(value);
    }

    private String bound(FieldDefinition fd, String bandKey, boolean min) {
        Double value = min
                ? FieldValidationSupport.rangeMin(fd.getValidation(), bandKey)
                : FieldValidationSupport.rangeMax(fd.getValidation(), bandKey);
        if (value == null) {
            return "";
        }
        return value == Math.rint(value) && !Double.isInfinite(value)
                ? String.valueOf((long) (double) value)
                : String.valueOf(value);
    }
}
