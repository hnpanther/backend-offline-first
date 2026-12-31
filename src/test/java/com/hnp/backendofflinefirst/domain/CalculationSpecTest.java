package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Roadmap §64 D2: the formula's closed shape — what is accepted, what is refused, and why. */
class CalculationSpecTest {

    @Test
    void fieldsAndConstantsRoundTripAndHashStably() {
        CalculationSpec spec = CalculationSpec.parse(Map.of("v", 1, "op", "multiply", "scale", 1,
                "operands", List.of(Map.of("field", "flow"), Map.of("const", "1.50"))));
        assertThat(spec.op()).isEqualTo(CalculationSpec.Op.MULTIPLY);
        assertThat(spec.fieldKeys()).containsExactly("flow");
        assertThat(spec.toMap()).isEqualTo(Map.of("v", 1, "op", "multiply", "scale", 1,
                "operands", List.of(Map.of("field", "flow"), Map.of("const", "1.5"))));
        assertThat(CalculationSpec.parse(spec.toMap()).hash()).isEqualTo(spec.hash()).startsWith("sha256:");
        CalculationSpec otherConstant = CalculationSpec.parse(Map.of("op", "multiply", "scale", 1,
                "operands", List.of(Map.of("field", "flow"), Map.of("const", "2"))));
        assertThat(otherConstant.hash()).as("a changed constant is a changed formula").isNotEqualTo(spec.hash());
    }

    @Test
    void aBareStringIsAFieldAndScaleDefaultsToTwo() {
        CalculationSpec spec = CalculationSpec.parse(Map.of("op", "subtract", "operands", List.of("out", "in")));
        assertThat(spec.fieldKeys()).containsExactly("out", "in");
        assertThat(spec.scale()).isEqualTo(2);
    }

    @Test
    void persianDigitsInAConstantAreRead() {
        CalculationSpec spec = CalculationSpec.parse(Map.of("op", "sum", "scale", 0,
                "operands", List.of("a", Map.of("const", "۱٫۵"))));
        assertThat(spec.operands().get(1).constant()).isEqualByComparingTo("1.5");
    }

    @Test
    void refusesWhatTheServerCouldNotCompute() {
        assertRefused(null, "needs a formula");
        assertRefused(Map.of("op", "power", "operands", List.of("a", "b")), "one of: sum");
        assertRefused(Map.of("op", "sum", "scale", 7, "operands", List.of("a", "b")), "between 0 and 6");
        assertRefused(Map.of("op", "sum", "scale", "x", "operands", List.of("a", "b")), "between 0 and 6");
        assertRefused(Map.of("op", "sum", "operands", List.of("a")), "two to eight");
        assertRefused(Map.of("op", "sum", "operands", List.of("a", "b", "c", "d", "e", "f", "g", "h", "i")), "two to eight");
        assertRefused(Map.of("op", "subtract", "operands", List.of("a", "b", "c")), "exactly two");
        assertRefused(Map.of("op", "divide", "operands", List.of("a")), "exactly two");
        assertRefused(Map.of("op", "sum", "operands", List.of(Map.of("const", "1"), Map.of("const", "2"))),
                "at least one field");
        assertRefused(Map.of("op", "sum", "operands", List.of("a", Map.of("const", "1e3"))), "15 digits");
        assertRefused(Map.of("op", "sum", "operands", List.of("a", Map.of("const", "abc"))), "15 digits");
        assertRefused(Map.of("op", "sum", "operands", List.of("a", Map.of("const", "0.1234567"))), "15 digits");
        assertRefused(Map.of("op", "sum", "operands", List.of("a", Map.of("field", "b", "const", "1"))),
                "field or a constant");
        assertRefused(Map.of("op", "sum", "operands", List.of("a", "  ")), "names a field");
        assertRefused(Map.of("v", 2, "op", "sum", "operands", List.of("a", "b")), "version");
    }

    private static Map<String, Object> grouped(Object expr) {
        return Map.of("v", 2, "op", "grouped", "scale", 2, "expr", expr);
    }

    private static final Map<String, Object> AVERAGE = Map.of("op", "average", "operands", List.of("t1", "t2", "t3"));

    /** Records stored before §85 carry this hash; a re-save must not look like a changed formula. */
    @Test
    void aStoredFormulaKeepsItsHash() throws Exception {
        CalculationSpec spec = CalculationSpec.parse(Map.of("v", 1, "op", "multiply", "scale", 1,
                "operands", List.of(Map.of("field", "flow"), Map.of("const", "1.5"))));
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest("v1|multiply|1|f:flow|c:1.5".getBytes());
        assertThat(spec.hash()).isEqualTo("sha256:" + java.util.HexFormat.of().formatHex(digest));
        // The second form of a formula that needs none is stored in the first.
        CalculationSpec same = CalculationSpec.parse(Map.of("v", 2, "op", "grouped", "scale", 1, "expr",
                Map.of("op", "multiply", "operands", List.of("flow", Map.of("const", "1.5")))));
        assertThat(same.toMap()).isEqualTo(spec.toMap());
        assertThat(same.hash()).isEqualTo(spec.hash());
    }

    @Test
    void aGroupIsReadWrittenAndNamedOnce() {
        CalculationSpec spec = CalculationSpec.parse(grouped(Map.of("op", "multiply", "operands",
                List.of(Map.of("group", AVERAGE), "k"))));
        assertThat(spec.fieldKeys()).as("what the delete guard asks").containsExactly("t1", "t2", "t3", "k");
        assertThat(spec.toMap()).containsEntry("v", 2).containsEntry("op", "grouped");
        assertThat(spec.sentenceFa("بار", Map.of("k", "ضریب"))).isEqualTo("بار = میانگین(t1، t2، t3) × ضریب");
        CalculationSpec percent = CalculationSpec.parse(grouped(Map.of("op", "multiply", "operands", List.of(
                Map.of("group", Map.of("op", "divide", "operands", List.of("a", "b"))), Map.of("const", "100")))));
        assertThat(percent.sentenceFa(null, Map.of())).isEqualTo("(a ÷ b) × 100");
        CalculationSpec skipping = CalculationSpec.parse(grouped(Map.of("op", "average", "operands",
                List.of("a", "b"), "skipEmpty", true, "minAnswered", "۱")));
        assertThat(skipping.sentenceFa(null, Map.of())).isEqualTo("میانگین(a، b؛ دست‌کم 1 پاسخ)");
        assertThat(skipping.hash()).isNotEqualTo(CalculationSpec.parse(
                Map.of("op", "average", "scale", 2, "operands", List.of("a", "b"))).hash());
    }

    @Test
    void refusesAGroupNobodyCouldCheck() {
        Object group = Map.of("group", AVERAGE);
        assertRefused(grouped(Map.of("op", "sum", "operands", List.of(group, group, group, group))), "three groups");
        assertRefused(grouped(Map.of("op", "sum", "operands", List.of("a",
                Map.of("group", Map.of("op", "sum", "operands", List.of("b", group)))))), "another group");
        assertRefused(Map.of("op", "sum", "operands", List.of("a", group)), "another group");
        assertRefused(grouped(Map.of("op", "sum", "operands", List.of("a",
                Map.of("group", Map.of("op", "sum", "operands", List.of("b")))))), "two to eight");
        assertRefused(grouped(Map.of("op", "sum", "operands", List.of("a", "b"), "skipEmpty", true, "minAnswered", 1)),
                "can leave out");
        for (Object enough : new Object[]{0, 3, "", "x", -1}) {
            assertRefused(grouped(Map.of("op", "average", "operands", List.of("a", "b", Map.of("const", "1")),
                    "skipEmpty", true, "minAnswered", enough)), "answers are enough");
        }
        assertRefused(Map.of("v", 1, "op", "grouped", "expr", AVERAGE), "version");
        assertRefused(Map.of("v", 2, "op", "grouped"), "needs a formula");
    }

    @Test
    void operandsMustBeNumberFieldsOfTheSameOwner() {
        CalculationSpec spec = CalculationSpec.parse(Map.of("op", "subtract", "operands", List.of("out", "in")));
        List<FieldDefinition> owner = List.of(def("out", "number"), def("in", "number"), def("note", "text"));
        spec.validateFor("diff", owner);

        assertThatThrownBy(() -> spec.validateFor("out", owner)).hasMessageContaining("cannot use itself");
        CalculationSpec onText = CalculationSpec.parse(Map.of("op", "sum", "operands", List.of("out", "note")));
        assertThatThrownBy(() -> onText.validateFor("x", owner)).hasMessageContaining("only use number fields: note");
        CalculationSpec missing = CalculationSpec.parse(Map.of("op", "sum", "operands", List.of("out", "gone")));
        assertThatThrownBy(() -> missing.validateFor("x", owner)).hasMessageContaining("not found: gone");
        FieldDefinition disabled = def("in", "number");
        disabled.setDeleted(true);
        assertThatThrownBy(() -> spec.validateFor("diff", List.of(def("out", "number"), disabled)))
                .as("a switched-off field is not an operand").hasMessageContaining("not found: in");
        CalculationSpec onCalculated = CalculationSpec.parse(Map.of("op", "sum", "operands", List.of("out", "other")));
        assertThatThrownBy(() -> onCalculated.validateFor("x", List.of(def("out", "number"), def("other", "calculated"))))
                .as("never another calculated field").hasMessageContaining("only use number fields: other");
    }

    @Test
    void theSentenceNamesTheFields() {
        CalculationSpec spec = CalculationSpec.parse(Map.of("op", "subtract", "operands",
                List.of("out", Map.of("const", "0.5"))));
        assertThat(spec.sentenceFa("اختلاف", Map.of("out", "خروجی"))).isEqualTo("اختلاف = خروجی − 0.5");
        CalculationSpec max = CalculationSpec.parse(Map.of("op", "max", "operands", List.of("a", "b")));
        assertThat(max.sentenceFa(null, Map.of())).isEqualTo("بیشینه(a، b)");
    }

    private static void assertRefused(Object raw, String message) {
        Map<String, Object> wrapped = new LinkedHashMap<>();
        wrapped.put("raw", raw);
        assertThatThrownBy(() -> CalculationSpec.parse(wrapped.get("raw")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
    }

    static FieldDefinition def(String key, String type) {
        FieldDefinition d = new FieldDefinition();
        d.setKey(key);
        d.setLabel(key);
        d.setDataType(type);
        return d;
    }
}
