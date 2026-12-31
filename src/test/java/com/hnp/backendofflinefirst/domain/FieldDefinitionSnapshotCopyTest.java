package com.hnp.backendofflinefirst.domain;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot.sameAsCopy;
import static org.assertj.core.api.Assertions.assertThat;

/** Issue R-71: a tablet's copy of the form it was given is that form, however JavaScript spells its numbers. */
class FieldDefinitionSnapshotCopyTest {

    @Test
    void aCopyThatWentThroughATabletIsTheSameForm() {
        var own = field(Map.of("entryRange", Map.of("min", 0.0, "max", 100.0), "options", List.of("a", 1.50)), null, null);
        var copy = field(Map.of("entryRange", Map.of("min", 0, "max", 100), "options", List.of("a", 1.5)), 1, 1);
        assertThat(sameAsCopy(List.of(own), List.of(copy))).isTrue();
        assertThat(own).isNotEqualTo(copy);
    }

    @Test
    void anotherDefinitionIsNot() {
        var limits = Map.<String, Object>of("entryRange", Map.of("min", 0.0, "max", 100.0));
        var own = field(limits, 1, 1);
        assertThat(sameAsCopy(List.of(own), List.of(field(Map.of("entryRange", Map.of("min", 0, "max", 100.5)), 1, 1)))).isFalse();
        assertThat(sameAsCopy(List.of(own), List.of(field(Map.of("entryRange", Map.of("min", 0)), 1, 1)))).isFalse();
        assertThat(sameAsCopy(List.of(own), List.of(field(Map.of("entryRange", Map.of("min", "0", "max", 100)), 1, 1)))).isFalse();
        assertThat(sameAsCopy(List.of(own), List.of(field(null, 1, 1)))).isFalse();
        assertThat(sameAsCopy(List.of(own), List.of(field(limits, 1, 2)))).as("a later version").isFalse();
        assertThat(sameAsCopy(List.of(own), List.of(own, own))).isFalse();
        assertThat(sameAsCopy(List.of(own), null)).isFalse();
        var required = field(limits, 1, 1);
        required.setRequired(true);
        assertThat(sameAsCopy(List.of(own), List.of(required))).isFalse();
    }

    private static FieldDefinitionSnapshot field(Map<String, Object> validation, Integer order, Integer version) {
        var field = new FieldDefinitionSnapshot();
        field.setId(7L);
        field.setKey("amount");
        field.setLabel("مقدار");
        field.setDataType("number");
        field.setValidation(validation == null ? null : new HashMap<>(validation));
        field.setOrder(order);
        field.setVersion(version);
        return field;
    }
}
