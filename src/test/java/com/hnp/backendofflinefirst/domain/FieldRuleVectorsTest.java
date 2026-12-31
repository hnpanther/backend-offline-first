package com.hnp.backendofflinefirst.domain;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.service.AttachmentReferences;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue A-05: the shared cases of the rules both the server and the tablet implement, through the
 * server's code. The PWA runs the same file through its own. A tablet that is stricter than the server
 * strands a round the server would accept; one that is looser saves an answer that is refused at sync.
 *
 * <p>When a case has to change, the change is made in both copies of the file and both sides are run.
 */
class FieldRuleVectorsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path OURS = Path.of("src", "test", "resources", "field-rule-vectors.json");

    @TestFactory
    Stream<DynamicTest> whatCountsAsANumber() throws Exception {
        return cases("numbers", 30, c -> {
            Object value = plain(c.get("value"));
            Double expected = c.get("expect").isNull() ? null : c.get("expect").doubleValue();
            assertThat(DecimalText.toDouble(value)).isEqualTo(expected);
        });
    }

    @TestFactory
    Stream<DynamicTest> theVerdictOnAnAnswer() throws Exception {
        return cases("severity", 50, c -> {
            FieldValidationSeverity verdict = FieldValidationSupport.evaluateValue(
                    c.get("dataType").asText(), plain(c.get("value")), map(c.get("validation")), map(c.get("siblings")));
            assertThat(verdict.name().toLowerCase(Locale.ROOT)).isEqualTo(c.get("expect").asText());
        });
    }

    @TestFactory
    Stream<DynamicTest> whatANumberFieldRefuses() throws Exception {
        return cases("entryLimit", 10, c -> assertThat(limitKind(plain(c.get("value")), map(c.get("validation"))))
                .isEqualTo(text(c.get("expect"))));
    }

    @TestFactory
    Stream<DynamicTest> whatADateFieldRefuses() throws Exception {
        return cases("dateTime", 10, c -> assertThat(dateKind(FieldValidationSupport.dateTimeBoundsViolation(
                c.get("epoch").asLong(), map(c.get("validation")), c.get("now").asLong())))
                .isEqualTo(text(c.get("expect"))));
    }

    @TestFactory
    Stream<DynamicTest> whichFieldsAreAskedAndRequired() throws Exception {
        return cases("dependencies", 45, c -> {
            List<FieldDefinition> fields = new ArrayList<>();
            c.get("fields").forEach(f -> {
                FieldDefinition field = new FieldDefinition();
                field.setKey(f.get("key").asText());
                field.setDataType(f.get("dataType").asText());
                field.setRequired(f.get("required").asBoolean());
                field.setValidation(map(f.get("validation")));
                fields.add(field);
            });
            FieldDependencies.State state = FieldDependencies.evaluate(fields, map(c.get("answers")));
            assertThat(fields.stream().filter(f -> !state.isAsked(f)).map(FieldDefinition::getKey).toList())
                    .as("not asked").isEqualTo(texts(c.get("notAsked")));
            assertThat(fields.stream().filter(state::isRequired).map(FieldDefinition::getKey).toList())
                    .as("required").isEqualTo(texts(c.get("required")));
        });
    }

    private static List<String> texts(JsonNode list) {
        List<String> out = new ArrayList<>();
        list.forEach(v -> out.add(v.asText()));
        return out;
    }

    @TestFactory
    Stream<DynamicTest> theFilesAnAnswerNames() throws Exception {
        return cases("fileIds", 8, c -> {
            List<String> expected = new ArrayList<>();
            c.get("expect").forEach(id -> expected.add(id.asText()));
            assertThat(AttachmentReferences.idsOf(plain(c.get("value")))).isEqualTo(expected);
        });
    }

    @Test
    void thePwaCopyIsTheSameFile() throws Exception {
        Path pwa = Path.of("..", "offline-first-pwa", "src", "utils", "field-rule-vectors.json");
        if (!Files.exists(pwa)) {
            return; // a backend-only checkout (CI, a plant build) has no PWA beside it
        }
        assertThat(JSON.readTree(Files.readString(pwa))).isEqualTo(JSON.readTree(Files.readString(OURS)));
    }

    /** As {@code FormDataValidationSupport} decides it: first whether it is a number, then the limit. */
    private static String limitKind(Object value, Map<String, Object> validation) {
        Double number = DecimalText.toDouble(value);
        String refusal = number == null ? "must be a number"
                : FieldValidationSupport.entryLimitViolation(number, validation);
        if (refusal == null) return null;
        if (refusal.equals("must be a number")) return "NUMBER";
        if (refusal.equals("must be a whole number")) return "WHOLE";
        if (refusal.startsWith("must be between ")) return "BETWEEN";
        if (refusal.startsWith("must be at least ")) return "MIN";
        if (refusal.startsWith("must be at most ")) return "MAX";
        return refusal;
    }

    private static String dateKind(String refusal) {
        if (refusal == null) return null;
        if (refusal.startsWith("must fall inside the allowed dates")) return "RANGE";
        if (refusal.endsWith("minutes before now")) return "BEFORE";
        if (refusal.endsWith("minutes after now")) return "AFTER";
        return refusal;
    }

    private interface Check {
        void run(JsonNode vector) throws Exception;
    }

    private static Stream<DynamicTest> cases(String section, int atLeast, Check check) throws Exception {
        JsonNode all;
        try (InputStream in = Files.newInputStream(OURS)) {
            all = JSON.readTree(in).get(section);
        }
        assertThat(all).as("the section must not be empty").hasSizeGreaterThanOrEqualTo(atLeast);
        List<DynamicTest> tests = new ArrayList<>();
        for (JsonNode c : all) {
            String name = c.has("name") ? c.get("name").asText() : c.get("value").toString();
            tests.add(DynamicTest.dynamicTest(name, () -> check.run(c)));
        }
        return tests.stream();
    }

    private static String text(JsonNode node) {
        return node.isNull() ? null : node.asText();
    }

    private static Object plain(JsonNode node) {
        return node == null || node.isNull() ? null : JSON.convertValue(node, Object.class);
    }

    private static Map<String, Object> map(JsonNode node) {
        return node == null || node.isNull() ? null : JSON.convertValue(node, new TypeReference<>() { });
    }
}
