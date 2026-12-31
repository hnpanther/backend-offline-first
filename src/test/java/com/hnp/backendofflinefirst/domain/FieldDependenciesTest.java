package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What an administrator may write as a dependency, and what a write keeps. The rule itself is in the shared cases. */
class FieldDependenciesTest {

    private final FieldDefinition state = field("state", "وضعیت", "select", Map.of("options", List.of("روشن", "خاموش")));
    private final FieldDefinition temp = field("temp", "دما", "number", Map.of());

    @Test
    void anAnswerNobodyWasAskedIsNotStoredAndNotChecked() {
        FieldDefinition reason = waiting("reason", "علت", "number", when("state", "in", "خاموش"));
        reason.setRequired(true);
        List<FieldDefinition> fields = List.of(state, reason);

        Map<String, Object> left = Map.of("state", "روشن", "reason", "این عدد نیست");
        assertThat(FormDataValidationSupport.validate(left, fields)).isEmpty();
        assertThat(FormDataValidationSupport.validatePartialEntry(left, fields)).isEmpty();
        assertThat(StorableAnswers.of(left, fields)).containsOnlyKeys("state");

        Map<String, Object> asked = Map.of("state", "خاموش");
        assertThat(FormDataValidationSupport.validate(asked, fields)).singleElement()
                .matches(FormDataValidationSupport.ValidationIssue::isMissing);
        assertThat(FormDataValidationSupport.missingRequired(asked, fields)).containsExactly(reason);
    }

    @Test
    void aCalculatedFieldThatIsNotAskedIsNotStamped() {
        FieldDefinition sum = field("sum", "جمع", "calculated", new LinkedHashMap<>(Map.of("calculation", Map.of(
                "v", 1, "op", "sum", "scale", 1, "operands", List.of(Map.of("field", "temp"), Map.of("const", "1"))))));
        sum.getValidation().put("dependsOn", dependsOn("SHOW", when("state", "in", "روشن")));
        List<FieldDefinition> fields = List.of(state, temp, sum);

        assertThat(StorableAnswers.of(Map.of("state", "خاموش", "temp", "5"), fields)).doesNotContainKey("sum");
        assertThat(StorableAnswers.of(Map.of("state", "روشن", "temp", "5"), fields)).containsKey("sum");
    }

    @Test
    void aPageWithoutDependenciesKeepsTheSameMap() {
        Map<String, Object> answers = Map.of("temp", "5");
        assertThat(FieldDependencies.askedOnly(answers, List.of(state, temp))).isSameAs(answers);
    }

    @Test
    void aConditionThePageCouldNotJudgeIsRefusedByName() {
        refused(waiting("x", "علت", "text", when("gone", "answered")), "پیدا نشد", state);
        refused(waiting("x", "علت", "text", when("x", "answered")), "به خودش", state);
        refused(waiting("x", "علت", "text", when("state", "in", "نیمه‌روشن")), "«نیمه‌روشن»", state);
        refused(waiting("x", "علت", "text", when("state", "gt")), "جور نیست", state);
        refused(waiting("x", "علت", "text", when("state", "in")), "مقدار شرط", state);
        refused(waiting("x", "علت", "text", when("temp", "in", "5")), "جور نیست", temp);
        refused(waiting("x", "علت", "text", when("temp", "severity")), "وضعیت شرط", temp);
        refused(waiting("x", "علت", "text", when("sum", "answered")), "محاسباتی", field("sum", "جمع", "calculated", Map.of()));
        refused(waiting("x", "علت", "text", when("ok", "answered")), "جور نیست", field("ok", "سالم", "checkbox", Map.of()));

        FieldDefinition always = waiting("x", "علت", "text", when("state", "in", "روشن"));
        always.getValidation().put("dependsOn", dependsOn("REQUIRE", when("state", "in", "روشن")));
        always.setRequired(true);
        refused(always, "همیشه اجباری", state);

        assertThatCode(() -> FieldDependencies.requireUsable(
                waiting("x", "علت", "text", when("temp", "severity", "DANGER")), List.of(temp))).doesNotThrowAnyException();
    }

    @Test
    void aCircleAndAFourthStepAreRefused() {
        FieldDefinition a = waiting("a", "الف", "text", when("c", "answered"));
        FieldDefinition b = waiting("b", "ب", "text", when("a", "answered"));
        FieldDefinition c = waiting("c", "ج", "text", when("b", "answered"));
        refused(a, "دور", b, c);

        FieldDefinition first = waiting("a", "الف", "text", when("state", "answered"));
        assertThatCode(() -> FieldDependencies.requireUsable(c, List.of(state, first, b))).doesNotThrowAnyException();
        FieldDefinition d = waiting("d", "د", "text", when("c", "answered"));
        refused(d, "۳ مرحله", state, first, b, c);
    }

    @Test
    void aFieldOthersWaitForKeepsWhatTheyAskAbout() {
        FieldDefinition reason = waiting("reason", "علت", "text", when("state", "in", "خاموش"));
        List<FieldDefinition> page = List.of(state, reason);

        assertThatThrownBy(() -> FieldDependencies.requireStillServes(state, null, page)).hasMessageContaining("«علت»");
        assertThatThrownBy(() -> FieldDependencies.requireStillServes(state, field("status", "وضعیت", "select", state.getValidation()), page))
                .hasMessageContaining("«علت»");
        assertThatThrownBy(() -> FieldDependencies.requireStillServes(state,
                field("state", "وضعیت", "select", Map.of("options", List.of("روشن"))), page)).hasMessageContaining("«خاموش»");
        assertThatThrownBy(() -> FieldDependencies.requireStillServes(state, field("state", "وضعیت", "number", Map.of()), page))
                .hasMessageContaining("جور نیست");
        assertThatCode(() -> FieldDependencies.requireStillServes(state,
                field("state", "وضعیت پمپ", "select", Map.of("options", List.of("خاموش", "تعمیر"))), page)).doesNotThrowAnyException();
    }

    @Test
    void theConditionReadsAsASentenceWithTheFieldsOwnNames() {
        FieldDependency stored = FieldDependency.of(waiting("x", "علت", "text",
                when("state", "in", "خاموش"), when("temp", "severity", "DANGER")));
        assertThat(stored.sentence(key -> key.equals("state") ? "وضعیت" : "دما"))
                .isEqualTo("نمایش داده شود وقتی وضعیت یکی از: خاموش و دما در وضعیت خطر");
        assertThat(FieldDependency.of(Map.of("dependsOn", stored.toMap()))).isEqualTo(stored);
    }

    private static void refused(FieldDefinition field, String because, FieldDefinition... others) {
        assertThatThrownBy(() -> FieldDependencies.requireUsable(field, List.of(others)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(because);
    }

    @SafeVarargs
    private static FieldDefinition waiting(String key, String label, String type, Map<String, Object>... when) {
        return field(key, label, type, new LinkedHashMap<>(Map.of("dependsOn", dependsOn("SHOW", when))));
    }

    @SafeVarargs
    private static Map<String, Object> dependsOn(String effect, Map<String, Object>... when) {
        return Map.of("v", 1, "effect", effect, "match", "ALL", "when", List.of(when));
    }

    private static Map<String, Object> when(String field, String op, String... values) {
        return Map.of("field", field, "op", op, "values", List.of(values));
    }

    private static FieldDefinition field(String key, String label, String type, Map<String, Object> validation) {
        FieldDefinition out = new FieldDefinition();
        out.setKey(key);
        out.setLabel(label);
        out.setDataType(type);
        out.setValidation(validation);
        return out;
    }
}
