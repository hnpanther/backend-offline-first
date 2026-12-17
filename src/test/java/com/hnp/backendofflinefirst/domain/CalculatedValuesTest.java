package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Roadmap §64 D3–D4: the server is the only writer of a calculated value. */
class CalculatedValuesTest {

    private static final List<FieldDefinition> DEFS = List.of(
            CalculationSpecTest.def("p_out", "number"),
            CalculationSpecTest.def("p_in", "number"),
            calculated("dp", Map.of("op", "subtract", "scale", 2, "operands", List.of("p_out", "p_in"))),
            calculated("kw", Map.of("op", "multiply", "scale", 1,
                    "operands", List.of(Map.of("field", "p_out"), Map.of("const", "1.5")))));

    @Test
    void aClientValueIsDiscardedAndTheServersStamped() {
        Map<String, Object> in = new HashMap<>(Map.of("p_out", "5.2", "p_in", "4.35",
                "dp", "999", "kw", Map.of("type", "calculated", "value", "1", "state", "OK")));
        Map<String, Object> out = CalculatedValues.stamp(in, DEFS);

        assertThat(out.get("dp")).isEqualTo(stamp("0.85", DEFS.get(2)));
        assertThat(out.get("kw")).isEqualTo(stamp("7.8", DEFS.get(3)));
        assertThat(in.get("dp")).as("the input is not modified").isEqualTo("999");
        assertThat(CalculatedValues.display(out.get("dp"))).isEqualTo("0.85");
        assertThat(CalculatedValues.numberOf(out.get("kw"))).isEqualByComparingTo("7.8");
    }

    @Test
    void untouchedStaysEmptyAndAClientValueAloneIsDropped() {
        assertThat(CalculatedValues.stamp(new HashMap<>(), DEFS)).isEmpty();
        assertThat(CalculatedValues.stamp(new HashMap<>(Map.of("dp", "3")), DEFS))
                .as("no operand answered: nothing to compute, and the invented value is gone").isEmpty();
    }

    @Test
    void aMissingOperandIsUnavailableNeverZero() {
        Map<String, Object> out = CalculatedValues.stamp(new HashMap<>(Map.of("p_out", "5")), DEFS);
        assertThat(out.get("dp")).isEqualTo(unavailable("MISSING_OPERAND", DEFS.get(2)));
        assertThat(CalculatedValues.display(out.get("dp"))).isEqualTo("— (ورودی ناقص)");
        assertThat(CalculatedValues.numberOf(out.get("dp"))).isNull();
        assertThat(out.get("kw")).as("a constant needs no answer").isEqualTo(stamp("7.5", DEFS.get(3)));
    }

    @Test
    void theSameAnswersStampTheSameBytes() {
        Map<String, Object> first = CalculatedValues.stamp(new HashMap<>(Map.of("p_out", "5", "p_in", "1")), DEFS);
        Map<String, Object> again = CalculatedValues.stamp(new HashMap<>(first), DEFS);
        assertThat(again).isEqualTo(first);
    }

    @Test
    void aFormulaFrozenOverATextFieldReadsNothingFromIt() {
        List<FieldDefinition> defs = List.of(CalculationSpecTest.def("a", "number"), CalculationSpecTest.def("t", "text"),
                calculated("c", Map.of("op", "sum", "operands", List.of("a", "t"))));
        Map<String, Object> out = CalculatedValues.stamp(new HashMap<>(Map.of("a", "1", "t", "2")), defs);
        assertThat(out.get("c")).isEqualTo(unavailable("INVALID_OPERAND", defs.get(2)));
    }

    @Test
    void aMalformedFrozenFormulaStampsNothingAndStripsTheKey() {
        FieldDefinition broken = CalculationSpecTest.def("c", "calculated");
        broken.setValidation(Map.of("calculation", Map.of("op", "nope")));
        Map<String, Object> out = CalculatedValues.stamp(new HashMap<>(Map.of("a", "1", "c", "5")),
                List.of(CalculationSpecTest.def("a", "number"), broken));
        assertThat(out).containsOnlyKeys("a");
    }

    @Test
    void severityReadsTheStampedNumberAndNeverAnUnavailableOne() {
        Map<String, Object> bands = FieldValidationSupport.build("calculated", null, null, 1.0, null, 2.0,
                null, null);
        assertThat(FieldValidationSupport.evaluateValue("calculated", stamp("0.85", DEFS.get(2)), bands))
                .isEqualTo(FieldValidationSeverity.OK);
        assertThat(FieldValidationSupport.evaluateValue("calculated", stamp("1.5", DEFS.get(2)), bands))
                .isEqualTo(FieldValidationSeverity.WARNING);
        assertThat(FieldValidationSupport.evaluateValue("calculated", stamp("2.5", DEFS.get(2)), bands))
                .isEqualTo(FieldValidationSeverity.DANGER);
        assertThat(FieldValidationSupport.evaluateValue("calculated",
                unavailable("MISSING_OPERAND", DEFS.get(2)), bands)).isEqualTo(FieldValidationSeverity.OK);
        assertThat(FieldValidationSupport.evaluateValue("calculated", "99", bands))
                .as("a raw client string is never judged").isEqualTo(FieldValidationSeverity.OK);
    }

    @Test
    void theSignatureHashLeavesCalculatedFieldsOut() {
        FieldDefinition sig = CalculationSpecTest.def("sig", "signature");
        List<FieldDefinition> withCalc = new java.util.ArrayList<>(DEFS);
        withCalc.add(sig);
        Map<String, Object> answers = CalculatedValues.stamp(new HashMap<>(Map.of("p_out", "5", "p_in", "1")), DEFS);
        Map<String, Object> withoutCalc = new HashMap<>(answers);
        withoutCalc.remove("dp");
        withoutCalc.remove("kw");
        assertThat(SignatureValues.answersHash(answers, withCalc))
                .isEqualTo(SignatureValues.answersHash(withoutCalc, withCalc));
    }

    private static Map<String, Object> stamp(String value, FieldDefinition def) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "calculated");
        m.put("value", value);
        m.put("state", "OK");
        m.put("formulaHash", CalculationSpec.of(def).hash());
        return m;
    }

    private static Map<String, Object> unavailable(String reason, FieldDefinition def) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "calculated");
        m.put("state", "UNAVAILABLE");
        m.put("reason", reason);
        m.put("formulaHash", CalculationSpec.of(def).hash());
        return m;
    }

    static FieldDefinition calculated(String key, Map<String, Object> formula) {
        FieldDefinition d = CalculationSpecTest.def(key, "calculated");
        d.setValidation(Map.of("calculation", formula));
        return d;
    }

    @Test
    void aValueTheServerDidNotStampIsNeverShownAsTheValue() {
        assertThat(CalculatedValues.display("999")).isEqualTo("—");
        assertThat(CalculatedValues.display(null)).isEmpty();
        assertThat(CalculatedValues.display(Map.of("type", "calculated", "state", "OK", "value", "2.50"))).isEqualTo("2.50");
    }
}
