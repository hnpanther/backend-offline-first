package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Which fields of one page are asked, and which of them must be answered, given the answers so far
 * (roadmap §84). The server's judgement: the tablet ({@code fieldDependencies.ts}) and the panel's fill
 * page ({@code field-dependencies.js}) apply the same rule while typing, held equal by the shared
 * {@code field-rule-vectors.json}.
 *
 * <ul>
 *   <li>A field that is not asked has no answer. Its answer is removed on every write, never refused:
 *       nobody's work is sent back over something they could not see.</li>
 *   <li>It counts as unanswered for the fields that depend on it, so a chain closes by itself.</li>
 *   <li>A box that is asked and not ticked is «خیر»; a box that is not asked is unanswered.</li>
 *   <li>A condition on a field this page does not have is not applied — one asset may leave a parameter
 *       of its class out, and what depended on it is then simply asked.</li>
 * </ul>
 */
public final class FieldDependencies {

    /** How many dependent fields may stand one after another: A sets off B, B sets off C, C sets off D. */
    public static final int MAX_CHAIN = 3;

    private FieldDependencies() {
    }

    /** The verdict for one page. Without any condition it costs nothing and answers from the definition. */
    public static final class State {

        private static final State NONE = new State(Map.of(), Map.of());

        private final Map<String, Boolean> active;
        private final Map<String, Boolean> required;

        private State(Map<String, Boolean> active, Map<String, Boolean> required) {
            this.active = active;
            this.required = required;
        }

        public boolean isAsked(FieldDefinition field) {
            return field == null || field.getKey() == null || active.getOrDefault(lower(field.getKey()), true);
        }

        public boolean isRequired(FieldDefinition field) {
            return isAsked(field) && (field.isRequired() || required.getOrDefault(lower(field.getKey()), false));
        }
    }

    public static boolean any(Collection<FieldDefinition> fields) {
        if (fields != null) {
            for (FieldDefinition field : fields) {
                if (field != null && field.getValidation() != null && field.getValidation().containsKey(FieldDependency.KEY)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static State evaluate(Collection<FieldDefinition> fields, Map<String, Object> answers) {
        return any(fields) ? new Evaluation(fields, answers).state() : State.NONE;
    }

    /** The answers without those of fields that were not asked; the same map when nothing is removed. */
    public static Map<String, Object> askedOnly(Map<String, Object> answers, Collection<FieldDefinition> fields) {
        if (answers == null || answers.isEmpty() || !any(fields)) {
            return answers;
        }
        State state = evaluate(fields, answers);
        Map<String, Object> out = new LinkedHashMap<>(answers);
        for (FieldDefinition field : fields) {
            if (field != null && !state.isAsked(field)) {
                out.remove(field.getKey());
            }
        }
        return out.size() == answers.size() ? answers : out;
    }

    /** The definitions of the fields that are asked. */
    public static List<FieldDefinition> asked(Collection<FieldDefinition> fields, Map<String, Object> answers) {
        State state = evaluate(fields, answers);
        return fields.stream().filter(state::isAsked).toList();
    }

    private static final class Evaluation {

        private final Map<String, FieldDefinition> byKey = new LinkedHashMap<>();
        private final Map<String, Object> answers = new HashMap<>();
        private final Map<String, Boolean> active = new HashMap<>();

        Evaluation(Collection<FieldDefinition> fields, Map<String, Object> raw) {
            fields.stream().filter(f -> f != null && f.getKey() != null).forEach(f -> byKey.putIfAbsent(lower(f.getKey()), f));
            if (raw != null) {
                raw.forEach((key, value) -> {
                    if (key != null) {
                        answers.putIfAbsent(lower(key), value);
                    }
                });
            }
        }

        State state() {
            Map<String, Boolean> required = new HashMap<>();
            byKey.forEach((key, field) -> {
                active(key);
                FieldDependency dependency = FieldDependency.of(field);
                if (dependency != null && dependency.effect() == FieldDependency.Effect.REQUIRE) {
                    required.put(key, applies(dependency) && holds(dependency));
                }
            });
            return new State(active, required);
        }

        private boolean active(String key) {
            Boolean known = active.get(key);
            if (known != null) {
                return known;
            }
            // Refused in the editor; a circle written some other way is asked rather than followed for ever.
            active.put(key, true);
            FieldDependency dependency = FieldDependency.of(byKey.get(key));
            boolean result = dependency == null || !dependency.hides() || !applies(dependency) || holds(dependency);
            active.put(key, result);
            return result;
        }

        private boolean applies(FieldDependency dependency) {
            return dependency.when().stream().allMatch(c -> byKey.containsKey(lower(c.field())));
        }

        private boolean holds(FieldDependency dependency) {
            return dependency.match() == FieldDependency.Match.ALL
                    ? dependency.when().stream().allMatch(this::holds) : dependency.when().stream().anyMatch(this::holds);
        }

        private boolean holds(AnswerCondition condition) {
            FieldDefinition source = byKey.get(lower(condition.field()));
            Object answer = visible(lower(condition.field()));
            if (FieldGateOperators.SEVERITY.equals(condition.op())) {
                return FormDataValidationSupport.isAnswered(answer) && condition.values().contains(status(source, answer));
            }
            Map<String, Object> one = new HashMap<>();
            one.put(condition.field(), answer == null && FieldGateOperators.takesOptions(condition.op())
                    && "checkbox".equals(source.getDataType()) && active(lower(condition.field())) ? Boolean.FALSE : answer);
            return condition.holds(one);
        }

        /** The answer's own band, with its state conditions. The rate of change is not known while typing. */
        private String status(FieldDefinition source, Object answer) {
            Map<String, Object> gates = new HashMap<>();
            for (Map<String, Object> condition : FieldValidationSupport.conditions(source.getValidation())) {
                Object field = FieldValidationSupport.gateOf(condition).get(FieldValidationSupport.KEY_GATE_FIELD);
                if (field != null) {
                    gates.put(String.valueOf(field), visible(lower(String.valueOf(field))));
                }
            }
            return FieldValidationSupport.evaluateValue(source.getDataType(), answer, source.getValidation(), gates).name();
        }

        private Object visible(String key) {
            return !byKey.containsKey(key) || active(key) ? answers.get(key) : null;
        }
    }

    // ------------------------------------------------------------------ the editor

    /**
     * Refuses a condition the page could not judge: an unknown or a calculated field, the field itself,
     * a comparison the other field cannot answer, a value it does not offer, a circle or a long chain.
     *
     * @param field  the field as it is about to be saved
     * @param others the other fields of the same page that are in use
     */
    public static void requireUsable(FieldDefinition field, Collection<FieldDefinition> others) {
        FieldDependency dependency = FieldDependency.of(field);
        if (dependency == null) {
            return;
        }
        String name = FieldDependency.nameOf(field);
        if (dependency.when().size() > FieldDependency.MAX_CONDITIONS) {
            throw new IllegalArgumentException("وابستگی «" + name + "» حداکثر ۳ شرط دارد.");
        }
        if (dependency.effect() == FieldDependency.Effect.REQUIRE && field.isRequired()) {
            throw new IllegalArgumentException("«" + name + "» همیشه اجباری است؛ تیک «اجباری» را بردارید یا اثر دیگری انتخاب کنید.");
        }
        if (dependency.effect() != FieldDependency.Effect.SHOW && CalculationSpec.isCalculated(field.getDataType())) {
            throw new IllegalArgumentException("«" + name + "» محاسباتی است و فقط می‌تواند با شرط نمایش داده شود.");
        }
        Map<String, FieldDefinition> byKey = new LinkedHashMap<>();
        others.stream().filter(f -> f != null && f.getKey() != null).forEach(f -> byKey.putIfAbsent(lower(f.getKey()), f));
        for (AnswerCondition condition : dependency.when()) {
            if (lower(condition.field()).equals(lower(field.getKey()))) {
                throw new IllegalArgumentException("«" + name + "» نمی‌تواند به خودش وابسته باشد.");
            }
            FieldDefinition source = byKey.get(lower(condition.field()));
            if (source == null) {
                throw new IllegalArgumentException("فیلدی که «" + name + "» به آن وابسته است پیدا نشد: " + condition.field());
            }
            requireAnswerable(condition, source, name);
        }
        byKey.put(lower(field.getKey()), field);
        byKey.keySet().forEach(key -> depth(key, byKey, new ArrayList<>()));
    }

    /**
     * Refuses to change a field so that a condition naming it could no longer be judged.
     *
     * @param changed the field after the edit; null when it is disabled or deleted
     */
    public static void requireStillServes(FieldDefinition before, FieldDefinition changed, Collection<FieldDefinition> dependents) {
        for (FieldDefinition owner : dependents) {
            FieldDependency dependency = FieldDependency.of(owner);
            if (dependency == null || Objects.equals(owner.getKey(), before.getKey())) {
                continue;
            }
            for (AnswerCondition condition : dependency.when()) {
                if (!lower(condition.field()).equals(lower(before.getKey()))) {
                    continue;
                }
                if (changed == null || !lower(before.getKey()).equals(lower(changed.getKey()))) {
                    throw new IllegalArgumentException("«" + FieldDependency.nameOf(before) + "» در شرط «"
                            + FieldDependency.nameOf(owner) + "» به کار رفته است؛ اول آن شرط را بردارید.");
                }
                requireAnswerable(condition, changed, FieldDependency.nameOf(owner));
            }
        }
    }

    private static void requireAnswerable(AnswerCondition condition, FieldDefinition source, String owner) {
        String label = FieldDependency.nameOf(source);
        if (CalculationSpec.isCalculated(source.getDataType())) {
            throw new IllegalArgumentException("«" + label + "» محاسباتی است و «" + owner + "» نمی‌تواند به آن وابسته باشد.");
        }
        FieldChoice choice = FieldChoice.of(source);
        if (!choice.allows(condition.op())) {
            throw new IllegalArgumentException("شرط «" + owner + "» با نوع فیلد «" + label + "» جور نیست.");
        }
        if (FieldGateOperators.SEVERITY.equals(condition.op())) {
            if (condition.values().isEmpty() || !FieldDependency.SEVERITIES.keySet().containsAll(condition.values())) {
                throw new IllegalArgumentException("وضعیت شرط روی «" + label + "» را انتخاب کنید.");
            }
            return;
        }
        condition.requireReadable(label);
        if (FieldGateOperators.takesOptions(condition.op()) && choice.compare() == FieldChoice.Compare.OPTIONS
                && !FieldValidationSupport.allowsCustom(source.getValidation())) {
            List<String> offered = choice.options().stream().map(FieldChoice.Option::value).toList();
            boolean unit = UnitValues.isUnitField(source.getDataType());
            condition.values().stream().filter(v -> unit ? !UnitValues.offers(source.getValidation(), UnitValues.idOf(v)) : !offered.contains(v)).findFirst().ifPresent(gone -> {
                throw new IllegalArgumentException("«" + gone + "» در شرط «" + owner + "» آمده ولی از گزینه‌های «" + label + "» نیست.");
            });
        }
    }

    private static int depth(String key, Map<String, FieldDefinition> byKey, List<String> path) {
        FieldDefinition field = byKey.get(key);
        FieldDependency dependency = FieldDependency.of(field);
        if (dependency == null) {
            return 0;
        }
        if (path.contains(key)) {
            throw new IllegalArgumentException("وابستگی‌ها دور می‌سازند: " + String.join(" ← ",
                    path.stream().map(k -> "«" + FieldDependency.nameOf(byKey.get(k)) + "»").toList()));
        }
        path.add(key);
        int deepest = 0;
        for (AnswerCondition condition : dependency.when()) {
            deepest = Math.max(deepest, depth(lower(condition.field()), byKey, path));
        }
        path.removeLast();
        if (deepest + 1 > MAX_CHAIN) {
            throw new IllegalArgumentException("زنجیرهٔ وابستگی «" + FieldDependency.nameOf(field) + "» بیشتر از ۳ مرحله می‌شود.");
        }
        return deepest + 1;
    }

    private static String lower(String key) {
        return key == null ? "" : key.toLowerCase(Locale.ROOT);
    }
}
