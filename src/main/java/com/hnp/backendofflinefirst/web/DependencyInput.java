package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.AnswerCondition;
import com.hnp.backendofflinefirst.domain.FieldDependency;
import lombok.Getter;
import lombok.Setter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

/** What the block «وابسته به فیلد دیگر» of a field editor posts; bound by name like {@link CalculationInput}. */
@Getter
@Setter
public class DependencyInput {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Empty for a field that is always asked. */
    private String dependsEffect;
    private String dependsMatch;
    /** The rows of {@code answer-conditions.js}, as a JSON list. */
    private String dependsConditions;

    /** @return null when the field waits for nothing; what the rows say otherwise, complete, but not yet checked against the other fields */
    FieldDependency read() {
        if (dependsEffect == null || dependsEffect.isBlank()) {
            return null;
        }
        FieldDependency.Effect effect = FieldDependency.parse(FieldDependency.Effect.class, dependsEffect);
        FieldDependency.Match match = FieldDependency.parse(FieldDependency.Match.class, dependsMatch);
        List<AnswerCondition> when = rows();
        if (effect == null || when.isEmpty()) {
            throw new IllegalArgumentException("برای فیلد وابسته حداقل یک شرط بنویسید، یا «همیشه پرسیده شود» را انتخاب کنید.");
        }
        return new FieldDependency(effect, match == null ? FieldDependency.Match.ALL : match, when).requireComplete();
    }

    private List<AnswerCondition> rows() {
        try {
            List<?> rows = JSON.readValue(dependsConditions == null || dependsConditions.isBlank() ? "[]" : dependsConditions, List.class);
            return rows.stream().filter(Map.class::isInstance).map(AnswerCondition::parse).toList();
        } catch (JacksonException e) {
            throw new IllegalArgumentException("شرط‌های این فیلد خوانا نیست؛ صفحه را تازه کنید و دوباره بنویسید.");
        }
    }
}
