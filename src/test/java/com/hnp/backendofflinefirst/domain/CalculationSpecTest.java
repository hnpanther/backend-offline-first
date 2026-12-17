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
