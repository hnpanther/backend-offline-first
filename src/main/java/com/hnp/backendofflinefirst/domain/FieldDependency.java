package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What a field waits for: «نمایش» / «فعال‌شدن» / «اجباری‌شدن» when up to three conditions on other
 * answers of the same page hold (roadmap §84). Stored as {@code validation.dependsOn}, so it is frozen
 * into every round and form version with the rest of the definition.
 *
 * <p>A field that is shown or enabled by a condition and carries its own «اجباری» is required while it
 * can be answered, and never while it cannot. {@link FieldDependencies} judges it.
 */
public record FieldDependency(Effect effect, Match match, List<AnswerCondition> when) {

    public static final String KEY = "dependsOn";
    public static final int MAX_CONDITIONS = 3;
    /** The statuses a {@code severity} condition may name, with the panel's words for them. */
    public static final Map<String, String> SEVERITIES = severities();

    public enum Effect {
        SHOW("نمایش داده شود"), ENABLE("فعال شود"), REQUIRE("اجباری شود");

        private final String labelFa;

        Effect(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }
    }

    public enum Match {
        ALL("همهٔ شرط‌ها"), ANY("یکی از شرط‌ها");

        private final String labelFa;

        Match(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }
    }

    public FieldDependency {
        when = List.copyOf(when);
    }

    /** False for {@code REQUIRE}, which never takes a field away. */
    public boolean hides() {
        return effect != Effect.REQUIRE;
    }

    /**
     * The stored condition, or null when there is none or it cannot be read. An unreadable one is no
     * condition: the field is then always asked, and no answer is ever removed on a guess.
     */
    public static FieldDependency of(FieldDefinition field) {
        return field == null ? null : of(field.getValidation());
    }

    public static FieldDependency of(Map<String, Object> validation) {
        if (validation == null || !(validation.get(KEY) instanceof Map<?, ?> raw)) {
            return null;
        }
        Effect effect = parse(Effect.class, raw.get("effect"));
        if (effect == null || !(raw.get("when") instanceof Collection<?> rows) || rows.isEmpty()) {
            return null;
        }
        List<AnswerCondition> when = rows.stream().map(AnswerCondition::parse).toList();
        if (when.stream().anyMatch(c -> c == null || c.field().isEmpty() || !known(c.op()))) {
            return null;
        }
        return new FieldDependency(effect, parse(Match.class, raw.get("match")) == Match.ANY ? Match.ANY : Match.ALL, when);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("v", 1);
        out.put("effect", effect.name());
        out.put("match", match.name());
        out.put("when", when.stream().map(AnswerCondition::toMap).toList());
        return out;
    }

    /** «نمایش داده شود وقتی وضعیت یکی از: روشن», each field by its own label. */
    public String sentence(Function<String, String> labelOf) {
        return sentence(labelOf, (field, value) -> value);
    }

    public String sentence(Function<String, String> labelOf, BinaryOperator<String> valueOf) {
        return effect.labelFa() + " وقتی " + reason(labelOf, valueOf);
    }

    /** The conditions alone, for «فقط وقتی …» beside a disabled field. */
    public String reason(Function<String, String> labelOf) {
        return reason(labelOf, (field, value) -> value);
    }

    /** @param valueOf the words for a value of a field: a unit is compared by its id and read by its name */
    public String reason(Function<String, String> labelOf, BinaryOperator<String> valueOf) {
        return when.stream().map(c -> describe(c, labelOf.apply(c.field()), valueOf)).filter(Objects::nonNull)
                .collect(Collectors.joining(match == Match.ALL ? " و " : " یا "));
    }

    private static String describe(AnswerCondition condition, String label, BinaryOperator<String> valueOf) {
        if (!FieldGateOperators.SEVERITY.equals(condition.op())) {
            return condition.describe(label, value -> valueOf.apply(condition.field(), value));
        }
        return (label == null || label.isBlank() ? condition.field() : label) + " در وضعیت "
                + condition.values().stream().map(v -> SEVERITIES.getOrDefault(v, v)).collect(Collectors.joining(" یا "));
    }

    /**
     * Refuses a row left half-written. {@link #of} reads such a row as «no condition», which is right for
     * something already stored and wrong for something being saved: the administrator would see a rule
     * accepted that never applies.
     */
    public FieldDependency requireComplete() {
        for (AnswerCondition condition : when) {
            if (condition.field().isEmpty()) {
                throw new IllegalArgumentException("در شرط وابستگی، فیلد را انتخاب کنید.");
            }
            if (!known(condition.op())) {
                throw new IllegalArgumentException("در شرط وابستگی، نوع مقایسه را انتخاب کنید.");
            }
        }
        return this;
    }

    static boolean known(String op) {
        return FieldGateOperators.SEVERITY.equals(op) || FieldGateOperators.isValid(op);
    }

    public static String nameOf(FieldDefinition field) {
        return field.getLabel() == null || field.getLabel().isBlank() ? field.getKey() : field.getLabel();
    }

    public static <E extends Enum<E>> E parse(Class<E> type, Object raw) {
        try {
            return raw == null ? null : Enum.valueOf(type, String.valueOf(raw).trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Map<String, String> severities() {
        Map<String, String> out = new LinkedHashMap<>();
        out.put(FieldValidationSeverity.WARNING.name(), "هشدار");
        out.put(FieldValidationSeverity.DANGER.name(), "خطر");
        out.put(FieldValidationSeverity.OK.name(), "عادی");
        return java.util.Collections.unmodifiableMap(out);
    }
}
