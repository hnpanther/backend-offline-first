package com.hnp.backendofflinefirst.util;

import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.FieldGateOperators;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.entity.FormField;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Thymeleaf helper for field-definition validation display and edit forms. */
@Component("fieldValidation")
public class FieldValidationViewHelper {

    /** The names of the units a condition may compare (V92); absent where the helper stands alone. */
    private com.hnp.backendofflinefirst.service.UnitAnswerService units;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setUnits(com.hnp.backendofflinefirst.service.UnitAnswerService units) {
        this.units = units;
    }

    /** Roadmap §64: the formula block's eight operand rows, used ones first. */
    public List<Map<String, String>> calcRows(Map<String, Object> validation) {
        return com.hnp.backendofflinefirst.web.CalculatedFieldForm.rows(validation);
    }
    public String calcOp(Map<String, Object> validation) {
        return com.hnp.backendofflinefirst.web.CalculatedFieldForm.op(validation);
    }
    public int calcScale(Map<String, Object> validation) {
        return com.hnp.backendofflinefirst.web.CalculatedFieldForm.scale(validation);
    }
    /** Roadmap §85: the three group blocks, the stored groups first. */
    public List<com.hnp.backendofflinefirst.web.CalculatedFieldForm.GroupView> calcGroups(Map<String, Object> validation) {
        return com.hnp.backendofflinefirst.web.CalculatedFieldForm.groups(validation);
    }
    public Integer calcMinAnswered(Map<String, Object> validation) {
        return com.hnp.backendofflinefirst.web.CalculatedFieldForm.minAnswered(validation);
    }
    public com.hnp.backendofflinefirst.domain.CalculationSpec.Op[] calcOps() {
        return com.hnp.backendofflinefirst.domain.CalculationSpec.Op.values();
    }
    /** A stored calculated value as a reader shows it: the number, or «— (reason)». */
    public String calcDisplay(Object value) {
        return com.hnp.backendofflinefirst.domain.CalculatedValues.display(value);
    }

    /** The formula in symbols with field keys, for a fill page's hint: «Ampere × 1.5». */
    public String calcFormula(Map<String, Object> validation) {
        if (validation == null) return "";
        try {
            return com.hnp.backendofflinefirst.domain.CalculationSpec
                    .parse(validation.get(com.hnp.backendofflinefirst.domain.CalculationSpec.VALIDATION_KEY))
                    .sentenceFa(null, java.util.Map.of());
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    /** «جمع(…)»-style sentence of a calculated field's formula; empty for any other field. */
    public String calcSentence(com.hnp.backendofflinefirst.entity.FieldDefinition field,
                               java.util.Collection<com.hnp.backendofflinefirst.entity.FieldDefinition> siblings) {
        return com.hnp.backendofflinefirst.web.CalculatedFieldForm.sentence(field, siblings);
    }
    /** Roadmap §84: what the block «وابسته به فیلد دیگر» shows for a stored field; effect is empty for none. */
    public record DependencyView(String effect, String match, String conditions) {}

    public DependencyView dependency(Map<String, Object> validation) {
        com.hnp.backendofflinefirst.domain.FieldDependency stored = com.hnp.backendofflinefirst.domain.FieldDependency.of(validation);
        return stored == null ? new DependencyView("", "ALL", "[]")
                : new DependencyView(stored.effect().name(), stored.match().name(), json(stored.toMap().get("when")));
    }

    /** The other fields a condition may ask about, for {@code answer-conditions.js}. */
    public String dependencyFields(java.util.Collection<?> candidates, String ownKey) {
        return json(com.hnp.backendofflinefirst.web.CalculatedFieldGuard.ofAny(candidates).stream()
                .filter(f -> !f.disabled() && f.key() != null && !f.key().equalsIgnoreCase(ownKey)
                        && !com.hnp.backendofflinefirst.domain.CalculationSpec.isCalculated(f.dataType()))
                .map(f -> {
                    var choice = units != null ? units.choice(f.toDefinition())
                            : com.hnp.backendofflinefirst.domain.FieldChoice.of(f.toDefinition());
                    return Map.of("key", choice.key(), "label", choice.label(), "dataType", choice.dataType(), "compare", choice.compare().name(),
                            "options", choice.options(), "severity", choice.allows(FieldGateOperators.SEVERITY));
                }).toList());
    }

    private static final java.util.Set<String> DEPENDENCY_KEYS = java.util.Set.of(
            com.hnp.backendofflinefirst.domain.FieldDependency.KEY, FieldValidationSupport.KEY_WARNING,
            FieldValidationSupport.KEY_DANGER, FieldValidationSupport.KEY_WARNING_OPTIONS,
            FieldValidationSupport.KEY_DANGER_OPTIONS, FieldValidationSupport.KEY_CONDITIONS,
            FieldValidationSupport.KEY_MIN, FieldValidationSupport.KEY_MAX);

    /** The rules {@code field-dependencies.js} applies while a page is filled; null when no field waits for another. */
    public String dependencyRules(java.util.Collection<com.hnp.backendofflinefirst.entity.FieldDefinition> fields) {
        if (!com.hnp.backendofflinefirst.domain.FieldDependencies.any(fields)) {
            return null;
        }
        java.util.function.BinaryOperator<String> names = values(fields);
        return json(fields.stream().filter(f -> f != null && f.getKey() != null).map(f -> {
            Map<String, Object> rule = new LinkedHashMap<>();
            rule.put("key", f.getKey());
            rule.put("label", com.hnp.backendofflinefirst.domain.FieldDependency.nameOf(f));
            rule.put("dataType", f.getDataType());
            rule.put("required", f.isRequired());
            Map<String, Object> validation = new LinkedHashMap<>(f.getValidation() == null ? Map.of() : f.getValidation());
            validation.keySet().retainAll(DEPENDENCY_KEYS);
            rule.put("validation", validation);
            String reason = reason(f.getValidation(), fields, names);
            if (!reason.isEmpty()) {
                rule.put("reason", reason);
            }
            return rule;
        }).toList());
    }

    /** The stored answers of an entry or filing, for the fields such a page does not show. */
    public String dependencyFixed(Map<String, Object> answers) {
        return json(answers == null ? Map.of() : answers);
    }

    /** Whether the field may become required, so the page draws its mark and the script shows it. */
    public boolean mayBeRequired(com.hnp.backendofflinefirst.entity.FieldDefinition field) {
        var waitsFor = com.hnp.backendofflinefirst.domain.FieldDependency.of(field);
        return field.isRequired()
                || (waitsFor != null && waitsFor.effect() == com.hnp.backendofflinefirst.domain.FieldDependency.Effect.REQUIRE);
    }

    public String dependencyOperators() {
        Map<String, String> out = new LinkedHashMap<>(FieldGateOperators.labels());
        out.put(FieldGateOperators.SEVERITY, "در وضعیت");
        return json(out);
    }

    public String dependencySeverities() {
        return json(com.hnp.backendofflinefirst.domain.FieldDependency.SEVERITIES);
    }

    /** «نمایش داده شود وقتی وضعیت یکی از: روشن», or empty for a field that waits for nothing. */
    public String dependencySentence(Map<String, Object> validation, java.util.Collection<?> siblings) {
        var stored = com.hnp.backendofflinefirst.domain.FieldDependency.of(validation);
        return stored == null ? "" : stored.sentence(labels(siblings), values(siblings));
    }

    /** What a fill page says beside a field that is not open yet: «فقط وقتی وضعیت یکی از: روشن». */
    public String dependencyReason(Map<String, Object> validation, java.util.Collection<?> siblings) {
        return reason(validation, siblings, values(siblings));
    }

    private static String reason(Map<String, Object> validation, java.util.Collection<?> siblings,
                                 java.util.function.BinaryOperator<String> names) {
        var stored = com.hnp.backendofflinefirst.domain.FieldDependency.of(validation);
        return stored == null ? "" : "فقط وقتی " + stored.reason(labels(siblings), names);
    }

    /** A unit is compared by its id and read by its name; every other value is its own words. */
    private java.util.function.BinaryOperator<String> values(java.util.Collection<?> siblings) {
        List<com.hnp.backendofflinefirst.entity.FieldDefinition> unitFields = units == null ? List.of()
                : com.hnp.backendofflinefirst.web.CalculatedFieldGuard.ofAny(siblings).stream()
                        .filter(f -> f.key() != null && com.hnp.backendofflinefirst.domain.UnitValues.isUnitField(f.dataType()))
                        .map(com.hnp.backendofflinefirst.web.CalculatedFieldGuard.Field::toDefinition).toList();
        if (unitFields.isEmpty()) {
            return (field, value) -> value;
        }
        Map<String, String> names = new LinkedHashMap<>();
        units.offered(unitFields).forEach(unit -> names.put(String.valueOf(unit.id()), unit.label()));
        return (field, value) -> unitFields.stream().anyMatch(f -> f.getKey().equalsIgnoreCase(field))
                ? names.getOrDefault(value, value) : value;
    }

    private static java.util.function.Function<String, String> labels(java.util.Collection<?> siblings) {
        Map<String, String> byKey = new LinkedHashMap<>();
        com.hnp.backendofflinefirst.web.CalculatedFieldGuard.ofAny(siblings).stream().filter(f -> f.key() != null)
                .forEach(f -> byKey.put(f.key().toLowerCase(java.util.Locale.ROOT),
                        f.label() == null || f.label().isBlank() ? f.key() : f.label()));
        return key -> byKey.getOrDefault(key.toLowerCase(java.util.Locale.ROOT), key);
    }

    private static String json(Object value) {
        return JSON.writeValueAsString(value);
    }

    private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();

    public String lookupParentList(Map<String, Object> validation) {
        return FieldValidationSupport.lookupParentList(validation);
    }
    public boolean lookupFilterByParent(Map<String, Object> validation) {
        return FieldValidationSupport.lookupFilterByParent(validation);
    }
    public FieldValidationSupport.DateTimeBounds dateTimeBounds(Map<String, Object> validation) {
        return FieldValidationSupport.dateTimeBounds(validation);
    }
    public String dateTimeBoundInput(Long epoch) {
        return epoch == null ? "" : java.time.Instant.ofEpochMilli(epoch)
                .atZone(DateUtils.TEHRAN)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
    }


    public Double warningMin(Map<String, Object> validation) {
        return FieldValidationSupport.rangeMin(validation, FieldValidationSupport.KEY_WARNING);
    }

    public Double warningMax(Map<String, Object> validation) {
        return FieldValidationSupport.rangeMax(validation, FieldValidationSupport.KEY_WARNING);
    }

    public Double rateMaxDelta(Map<String, Object> validation) {
        return FieldValidationSupport.rateMaxDelta(validation);
    }

    public Double dangerMin(Map<String, Object> validation) {
        return FieldValidationSupport.rangeMin(validation, FieldValidationSupport.KEY_DANGER);
    }

    public Double dangerMax(Map<String, Object> validation) {
        return FieldValidationSupport.rangeMax(validation, FieldValidationSupport.KEY_DANGER);
    }

    public String summary(Map<String, Object> validation) {
        return FieldValidationSupport.summaryFa(validation);
    }

    // ===========================================================================================
    // Entry limit — what a number may be AT ALL (roadmap §40). Not a threshold: refused, never judged.
    // ===========================================================================================

    /** The entry range's lower bound for an editor's box and a fill input's data attribute, or null. */
    public String entryMin(Map<String, Object> validation) {
        Double min = FieldValidationSupport.entryRange(validation).min();
        return min == null ? null : FieldValidationSupport.formatLimit(min);
    }

    /** The entry range's upper bound, or null. */
    public String entryMax(Map<String, Object> validation) {
        Double max = FieldValidationSupport.entryRange(validation).max();
        return max == null ? null : FieldValidationSupport.formatLimit(max);
    }

    /** Whether a lookup field's picker offers «use this code» (roadmap §31). */
    public boolean lookupAcceptsUnlistedCode(Map<String, Object> validation) {
        return FieldValidationSupport.lookupAcceptsUnlistedCode(validation);
    }

    /** The reference list a lookup field draws from, or null (roadmap §31 Phase 2). */
    public String lookupList(Map<String, Object> validation) {
        return FieldValidationSupport.lookupList(validation);
    }

    /**
     * A lookup answer's chosen items, for the fill page's chips — each a map with at least a
     * {@code code}. A value not in the stored shape (a bare code, from a client or a hand edit)
     * still yields a chip carrying that code, so saving the asset posts it back rather than
     * dropping an answer this page cannot fully read.
     */
    public List<Map<String, Object>> lookupChoices(Object current) {
        if (current == null) {
            return List.of();
        }
        java.util.Collection<?> items = current instanceof java.util.Collection<?> many ? many : List.of(current);
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (Object item : items) {
            if (item instanceof Map<?, ?> map && map.get("code") != null) {
                Map<String, Object> copy = new java.util.LinkedHashMap<>();
                map.forEach((k, v) -> copy.put(String.valueOf(k), v));
                out.add(copy);
            } else if (item instanceof CharSequence || item instanceof Number) {
                String code = String.valueOf(item).strip();
                if (!code.isEmpty()) {
                    Map<String, Object> bare = new java.util.LinkedHashMap<>();
                    bare.put("code", code);
                    bare.put("label", code);
                    out.add(bare);
                }
            }
        }
        return out;
    }

    /** «علی رضایی · 1234 · غیرفعال» — one chosen item as a single string. The chip itself draws the code in parentheses. */
    public String lookupChoiceText(Map<String, Object> choice) {
        return com.hnp.backendofflinefirst.domain.LookupValues.displayOf(choice);
    }

    /** Whether only whole numbers may be entered. */
    public boolean integerOnly(Map<String, Object> validation) {
        return FieldValidationSupport.integerOnly(validation);
    }

    /**
     * «0–32، فقط عدد صحیح» — shown to the operator beside the bands before anything is typed, and
     * to the administrator in the field list — or null when the field has no limit.
     */
    public String entryLimitText(Map<String, Object> validation) {
        return FieldValidationSupport.entryLimitSummaryFa(validation);
    }

    // ===========================================================================================
    // State condition — WHEN the thresholds above apply
    // ===========================================================================================

    /** Whether this field's thresholds are gated on another answer. */
    public boolean hasGate(Map<String, Object> validation) {
        return gate(validation) != null;
    }

    /**
     * The gate in words — «status یکی از: روشن» — or null.
     *
     * <p>Shown to the <b>operator</b> beside the band chips as well as to the administrator. A
     * band printed without its condition is read as the rule, so an operator standing at a
     * stopped pump would see «خطر: ≥ 4.5» against a reading of 0 and either re-read the meter or
     * type something that is not what the instrument says.
     */
    public String gateSummary(Map<String, Object> validation) {
        return FieldValidationSupport.gateSummaryFa(gate(validation));
    }

    /** The gated field's key, for the editor's dropdown. */
    public String gateField(Map<String, Object> validation) {
        Map<String, Object> gate = gate(validation);
        return gate == null ? null : asText(gate.get(FieldValidationSupport.KEY_GATE_FIELD));
    }

    /** The operator, for the editor's dropdown. */
    public String gateOp(Map<String, Object> validation) {
        Map<String, Object> gate = gate(validation);
        return gate == null ? null : asText(gate.get(FieldValidationSupport.KEY_GATE_OP));
    }

    /**
     * The operand as its one input shows it: options newline-joined, a number as typed, empty for
     * an operator that takes none.
     *
     * <p>One input for both shapes because the editor has one box. Newline-joined like every
     * other option list in this project, so a comma inside an option is impossible either way.
     */
    public String gateOperandText(Map<String, Object> validation) {
        Map<String, Object> gate = gate(validation);
        if (gate == null) {
            return "";
        }
        List<String> values = FieldValidationSupport.optionList(
                gate, FieldValidationSupport.KEY_GATE_VALUES);
        if (!values.isEmpty()) {
            return String.join(System.lineSeparator(), values);
        }
        String single = asText(gate.get(FieldValidationSupport.KEY_GATE_VALUE));
        return single == null ? "" : single;
    }

    /** Every operator with its Persian label, for the editor's dropdown. */
    public Map<String, String> gateOperators() {
        return FieldGateOperators.labels();
    }

    /**
     * The first condition's gate, which is the only one today's editor can write.
     *
     * <p>Reading only the first is honest rather than lossy: the stored shape is a list so a
     * second state can be added without a migration, and until the editor can show two, showing
     * the first is the one that round-trips. {@code field-definitions.html} says so where an
     * administrator can see it.
     */
    private Map<String, Object> gate(Map<String, Object> validation) {
        List<Map<String, Object>> conditions = FieldValidationSupport.conditions(validation);
        if (conditions.isEmpty()) {
            return null;
        }
        Map<String, Object> gate = FieldValidationSupport.gateOf(conditions.get(0));
        return gate.isEmpty() ? null : gate;
    }

    /** How many conditions are stored — the editor warns when it is showing only the first. */
    public int conditionCount(Map<String, Object> validation) {
        return FieldValidationSupport.conditions(validation).size();
    }

    private static String asText(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    /**
     * Bounds of the warning range for display, or null when none is configured.
     * Used by the web fill page to show operators the acceptable band <em>before</em> they type —
     * matching what the PWA already renders under each numeric field.
     */
    public String warningText(Map<String, Object> validation) {
        return FieldValidationSupport.formatRange(FieldValidationSupport.warningRange(validation));
    }

    /** Bounds of the danger range for display, or null when none is configured. */
    public String dangerText(Map<String, Object> validation) {
        return FieldValidationSupport.formatRange(FieldValidationSupport.dangerRange(validation));
    }

    // ===========================================================================================
    // Option severities — which CHOICES are the alert
    // ===========================================================================================

    /** The field's vocabulary, in the order it was declared; empty when it has none. */
    /** Which readers may fill this field, for the editor's checkboxes. */
    public List<String> scanSources(Map<String, Object> validation) {
        return FieldValidationSupport.scanSources(validation);
    }

    /** Whether this field is scanned at all — the editor shows its block only then. */
    public boolean isScannable(Map<String, Object> validation) {
        return !FieldValidationSupport.scanSources(validation).isEmpty();
    }

    /** Whether typing is still allowed. True for every field that says nothing about it. */
    public boolean scanAllowsManual(Map<String, Object> validation) {
        return FieldValidationSupport.scanAllowsManual(validation);
    }

    public List<String> options(Map<String, Object> validation) {
        return FieldValidationSupport.optionList(validation, FieldValidationSupport.KEY_OPTIONS);
    }

    /** Roadmap §32: what a signature field vouches for — {@code NONE}, {@code FORM} or {@code ROUND}. */
    public String signatureScope(Map<String, Object> validation) {
        return FieldValidationSupport.signatureScope(validation).name();
    }

    /** Roadmap §31: whether this choice field accepts a typed answer outside its options. */
    public boolean allowsCustom(Map<String, Object> validation) {
        return FieldValidationSupport.allowsCustom(validation);
    }

    /**
     * The stored answers of a free-entry choice field that are <b>not</b> among its options — so
     * the fill page can render them as selected options of their own.
     *
     * <p><b>This is a data-loss guard, not decoration.</b> A {@code <select>} can only post a
     * value it has an {@code <option>} for. Without these, a supervisor opening an asset whose
     * operator typed «گیر کردن شیر برقی» would see nothing selected, press save, and post the
     * field without it — erasing the operator's answer with no warning on either side.
     *
     * <p>Only when free entry is allowed: on any other field the server already refused such a
     * value against the same frozen definition, so there is nothing to carry.
     */
    public List<String> customValues(Map<String, Object> validation, Object current) {
        if (current == null || !FieldValidationSupport.allowsCustom(validation)) {
            return List.of();
        }
        java.util.Set<String> known = new java.util.HashSet<>(options(validation));
        java.util.Collection<?> items = current instanceof java.util.Collection<?> c ? c : List.of(current);
        List<String> out = new java.util.ArrayList<>();
        for (Object item : items) {
            if (item == null) continue;
            String text = String.valueOf(item).trim();
            if (!text.isEmpty() && !known.contains(text) && !out.contains(text)) {
                out.add(text);
            }
        }
        return out;
    }

    /**
     * The severity one option carries: {@code "danger"}, {@code "warning"} or {@code "ok"}.
     *
     * <p>A single string rather than two booleans so the edit form can render one radio group
     * per option with the right one already checked. That matters more than it looks: the
     * severity table has to arrive in its final shape at the <strong>first paint</strong>
     * (AGENTS.md #126) — a table assembled by script at {@code DOMContentLoaded} shows an
     * administrator every option as "normal" for a frame, which is the one reading that is
     * never true of a field somebody bothered to configure.
     */
    public String optionSeverity(Map<String, Object> validation, String option) {
        if (option == null) {
            return "ok";
        }
        String trimmed = option.trim();
        if (FieldValidationSupport.optionList(validation, FieldValidationSupport.KEY_DANGER_OPTIONS)
                .contains(trimmed)) {
            return "danger";
        }
        if (FieldValidationSupport.optionList(validation, FieldValidationSupport.KEY_WARNING_OPTIONS)
                .contains(trimmed)) {
            return "warning";
        }
        return "ok";
    }

    /** Which options are a warning when chosen. */
    public List<String> warningOptions(Map<String, Object> validation) {
        return FieldValidationSupport.optionList(
                validation, FieldValidationSupport.KEY_WARNING_OPTIONS);
    }

    /** Which options are a danger when chosen. */
    public List<String> dangerOptions(Map<String, Object> validation) {
        return FieldValidationSupport.optionList(
                validation, FieldValidationSupport.KEY_DANGER_OPTIONS);
    }

    /** The vocabulary as the textarea shows it — one option per line. */
    public String optionsText(Map<String, Object> validation) {
        return String.join(System.lineSeparator(), options(validation));
    }

    /**
     * How a form question reaches the tablet. Only a lookup or an asset field chooses this.
     * Other types are not a capture decision, and the list shows a dash for them.
     */
    public String captureModeLabel(String dataType, Map<String, Object> validation) {
        if (dataType == null) {
            return null;
        }
        String type = dataType.trim().toLowerCase(java.util.Locale.ROOT);
        boolean lookup = "lookup".equals(type) || "lookupmulti".equals(type);
        boolean asset = "asset".equals(type);
        if (!lookup && !asset) {
            return null;
        }
        if (lookup) {
            return lookupOnlineOnly(validation) ? "فقط آنلاین" : "آنلاین و آفلاین";
        }
        return assetOffline(validation) ? "آنلاین و آفلاین" : "فقط آنلاین";
    }

    public boolean lookupOnlineOnly(Map<String, Object> validation) {
        return validation != null && "ONLINE".equals(String.valueOf(validation.get("capture")));
    }

    public boolean assetOffline(Map<String, Object> validation) {
        return validation != null && "OFFLINE".equals(String.valueOf(validation.get("capture")));
    }

    public String assetCoverage(Map<String, Object> validation) {
        Object value = validation == null ? null : validation.get("assetCoverage");
        return value == null ? "HIERARCHY" : String.valueOf(value);
    }

    /** The editor's «search every asset while online» checkbox; asset fields only. */
    public boolean showsAssetState(Map<String, Object> validation) {
        return com.hnp.backendofflinefirst.domain.FieldCaptureSupport.showsAssetState("asset", validation);
    }

    public boolean showsAssetHistory(Map<String, Object> validation) {
        return com.hnp.backendofflinefirst.domain.FieldCaptureSupport.showsAssetHistory("asset", validation);
    }

    public boolean assetSearchesAllActiveOnline(Map<String, Object> validation) {
        return com.hnp.backendofflinefirst.domain.FieldCaptureSupport
                .searchesAllActiveOnline(com.hnp.backendofflinefirst.domain.AssetValues.TYPE, validation);
    }

    public boolean assetIncludeDefinitions(Map<String, Object> validation) {
        return validation != null && Boolean.TRUE.equals(validation.get("assetIncludeDefinitions"));
    }

    public String lineKind(Map<String, Object> validation) {
        return LineGroups.kind(validation);
    }

    public String lineAssetFieldKey(Map<String, Object> validation) {
        String key = LineGroups.assetFieldKey(validation);
        return key == null ? "" : key;
    }

    public int lineMinRows(Map<String, Object> validation) {
        return LineGroups.minRows(validation);
    }

    public int lineMaxRows(Map<String, Object> validation) {
        return LineGroups.maxRows(validation);
    }

    /** Columns the line-group editor restores. An empty array when the field is not a group. */
    public String lineColumnsJson(Map<String, Object> validation) {
        List<Map<String, Object>> columns = new ArrayList<>();
        for (LineGroups.Column column : LineGroups.columns(validation)) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("key", column.key());
            one.put("label", column.label());
            one.put("dataType", column.dataType());
            one.put("required", column.required());
            one.put("followsParameter", column.followsParameter());
            one.put("validation", column.validation() == null ? Map.of() : column.validation());
            if (column.helpText() != null) {
                one.put("helpText", column.helpText());
            }
            columns.add(one);
        }
        return writeJson(columns);
    }

    /** Rows already stored, so the fill page can draw them before the operator edits. */
    public String lineRowsJson(Object current) {
        List<Map<String, Object>> rows = LineGroups.parseRows(current);
        return writeJson(rows == null ? List.of() : rows);
    }

    /** Asset fields on this form, so an asset-parameter group can name its header. */
    public String assetFieldOptionsJson(Object fields) {
        List<Map<String, String>> options = new ArrayList<>();
        if (fields instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof FormField field && !field.isDeleted()
                        && AssetValues.isAssetField(field.getDataType()) && field.getKey() != null) {
                    options.add(Map.of("key", field.getKey(),
                            "label", field.getLabel() == null ? field.getKey() : field.getLabel()));
                }
            }
        }
        return writeJson(options);
    }

    /**
     * JSON for a {@code <script type="application/json">} block written with {@code th:utext}.
     * Plain Jackson leaves {@code <}, {@code >} and {@code &} as they are, so a line-group cell
     * holding {@code </script>} would end the block early: the rest of the stored rows would be
     * parsed as page markup, and the editor would read a cut-off array and show the group empty.
     * Outside a string JSON never contains these three characters, so writing them as JSON
     * unicode escapes (backslash, u, four hex digits) changes nothing {@code JSON.parse} reads.
     */
    static String writeJson(Object value) {
        String json;
        try {
            json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(value);
        } catch (java.io.IOException ex) {
            return "[]";
        }
        return json.replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026");
    }
}
