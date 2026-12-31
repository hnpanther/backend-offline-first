package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** What a supervisor's correction changes: what they typed over, and nothing the page merely sent back. */
class CorrectableFieldsTest {

    private static FieldDefinition field(String key, String type) {
        FieldDefinition field = new FieldDefinition();
        field.setKey(key);
        field.setDataType(type);
        return field;
    }

    private static final List<FieldDefinition> FIELDS = List.of(field("n", "number"), field("t", "text"),
            field("s", "select"), field("m", "multiselect"), field("c", "checkbox"), field("d", "datetime"),
            field("l", "location"), field("photo", "image"), field("sum", "calculated"));

    @Test
    void postingTheFormBackUnchangedChangesNothing() {
        Map<String, Object> standing = new HashMap<>();
        standing.put("n", 12.0);
        standing.put("t", "a\nb");
        standing.put("s", "روشن");
        standing.put("m", List.of("یک", "دو"));
        standing.put("d", 1_798_700_123_456L);
        standing.put("photo", Map.of("type", "attachment", "ids", List.of("x")));
        standing.put("sum", 3);
        Map<String, Object> typed = new HashMap<>();
        typed.put("n", "12.0");
        typed.put("t", "a\r\nb");
        typed.put("s", "روشن");
        typed.put("m", List.of("دو", "یک"));
        typed.put("c", false); // never answered, and an unticked box always posts
        typed.put("d", String.valueOf(1_798_700_123_456L / 60_000 * 60_000));

        assertThat(CorrectableFields.over(standing, typed, FIELDS)).isEqualTo(standing);
    }

    @Test
    void aTypedValueReplacesOnlyItsOwnAndAnEmptiedOneIsRemoved() {
        Map<String, Object> standing = Map.of("n", 12, "t", "متن", "photo", Map.of("ids", List.of("x")));
        Map<String, Object> next = CorrectableFields.over(standing, Map.of("n", "13", "c", true), FIELDS);
        assertThat(next).containsEntry("n", "13").containsEntry("c", true).containsKey("photo").doesNotContainKey("t");
    }

    @Test
    void mediaSignaturesListsAndCalculationsAreNotCorrectedHere() {
        assertThat(CorrectableFields.over(Map.of("sum", 3), Map.of("sum", "9", "photo", "x"), FIELDS))
                .isEqualTo(Map.of("sum", 3));
        assertThat(List.of("image", "audio", "video", "signature", "lookup", "lookupmulti", "calculated"))
                .allSatisfy(type -> assertThat(CorrectableFields.isCorrectable(field("k", type))).isFalse());
    }
}
