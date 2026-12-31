package com.hnp.backendofflinefirst.domain;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Roadmap §64 D5: the shared vectors, through the server's arithmetic. The PWA runs the same file
 * through its own; a second arithmetic that disagreed by one digit would show the operator one
 * number on the tablet and store another.
 */
class CalculationArithmeticTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TestFactory
    Stream<DynamicTest> everySharedVector() throws Exception {
        JsonNode root;
        try (InputStream in = getClass().getResourceAsStream("/calculation-vectors.json")) {
            root = JSON.readTree(in);
        }
        List<DynamicTest> tests = new ArrayList<>();
        for (JsonNode c : root.get("cases")) {
            tests.add(DynamicTest.dynamicTest(c.get("name").asText(), () -> {
                List<Object> operands = new ArrayList<>();
                for (JsonNode o : c.get("operands")) {
                    operands.add(o.isNull() ? null : o.isTextual() ? o.asText()
                            : o.isBoolean() ? (Object) o.asBoolean() : o.numberValue());
                }
                CalculationArithmetic.Result result = CalculatedValues.compute(
                        CalculationSpec.Op.parse(c.get("op").asText()), c.get("scale").asInt(), operands);
                if (c.has("expect")) {
                    assertThat(result.value()).isEqualTo(c.get("expect").asText());
                    assertThat(result.reason()).isNull();
                } else {
                    assertThat(result.value()).isNull();
                    assertThat(result.reason()).hasToString(c.get("reason").asText());
                }
            }));
        }
        for (JsonNode c : root.get("formulas")) {
            tests.add(DynamicTest.dynamicTest(c.get("name").asText(), () -> {
                Map<String, Object> answers = JSON.convertValue(c.get("answers"), new TypeReference<>() { });
                CalculationSpec spec = CalculationSpec.parse(JSON.convertValue(c.get("formula"), Object.class));
                assertThat(CalculationSpec.parse(spec.toMap()).toMap()).isEqualTo(spec.toMap());
                List<FieldDefinition> defs = new ArrayList<>(spec.fieldKeys().stream().distinct()
                        .map(key -> CalculationSpecTest.def(key, "number")).toList());
                FieldDefinition result = CalculationSpecTest.def("result", "calculated");
                result.setValidation(Map.of(CalculationSpec.VALIDATION_KEY, spec.toMap()));
                defs.add(result);
                Map<?, ?> stamp = (Map<?, ?>) CalculatedValues.stamp(answers, defs).get("result");
                if (c.has("reason")) {
                    assertThat(stamp.get("reason")).isEqualTo(c.get("reason").asText());
                } else if (c.get("expect").isNull()) {
                    assertThat(stamp).isNull();
                } else {
                    assertThat(stamp.get("value")).isEqualTo(c.get("expect").asText());
                }
            }));
        }
        assertThat(tests).as("the fixture must not be empty").hasSizeGreaterThan(40);
        return tests.stream();
    }

    /**
     * The PWA's copy of the fixture must be this file, byte for byte, when the sibling checkout is
     * present — otherwise the two suites could each pass against a different definition of right.
     */
    @Test
    void thePwaCopyOfTheVectorsIsTheSameFile() throws Exception {
        Path pwa = Path.of("..", "offline-first-pwa", "src", "utils", "calculation-vectors.json");
        if (!Files.exists(pwa)) {
            return; // a backend-only checkout (CI, a plant build) has no PWA beside it
        }
        Path ours = Path.of("src", "test", "resources", "calculation-vectors.json");
        assertThat(JSON.readTree(Files.readString(pwa))).isEqualTo(JSON.readTree(Files.readString(ours)));
    }
}
