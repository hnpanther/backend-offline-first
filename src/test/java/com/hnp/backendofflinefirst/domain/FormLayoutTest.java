package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.InstructionBlock;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FormLayoutTest {

    @Test
    void aFormWithNoInstructionKeepsTheFieldOrderAndStoresNothing() {
        assertThat(FormLayout.compose(List.of(field("temp", 1)), List.of())).isNull();
        assertThat(FormLayout.compose(List.of(field("temp", 1)), null)).isNull();
        assertThat(FormLayout.stored(List.of(FormLayout.Item.field("temp")))).isNull();
    }

    @Test
    void anInstructionSitsBeforeTheFieldThatSharesItsOrderAndIsNotAnAnswer() {
        InstructionBlock note = block(7L, "ببندید شیر را", 2);
        var layout = FormLayout.compose(List.of(field("temp", 1), field("note", 2)), List.of(note));

        assertThat(layout).extracting(FormLayout.Item::getType)
                .containsExactly("field", "instruction", "field");
        assertThat(layout).extracting(FormLayout.Item::getKey)
                .containsExactly("temp", null, "note");
        assertThat(layout.get(1).getBody()).isEqualTo("ببندید شیر را");
        assertThat(layout.get(1).getKey()).isNull();
        assertThat(FormLayout.instructionBodies(layout)).containsExactly("ببندید شیر را");
    }

    @Test
    void aRetiredInstructionDoesNotChangeThePublishedLayout() {
        InstructionBlock retired = block(3L, "قدیمی", 1);
        retired.setRetired(true);
        assertThat(FormLayout.compose(List.of(field("temp", 1)), List.of(retired))).isNull();
    }

    @Test
    void rowsKeepAFieldTheLayoutForgotAndSkipAKeyThatIsGone() {
        FieldDefinition kept = definition("kept");
        FieldDefinition extra = definition("extra");
        var layout = List.of(
                FormLayout.Item.instruction(1L, "بخوانید"),
                FormLayout.Item.field("missing"),
                FormLayout.Item.field("kept"));

        var rows = FormLayout.rows(List.of(kept, extra), layout);

        assertThat(rows).extracting(FormLayout.FillRow::isInstruction).containsExactly(true, false, false);
        assertThat(rows.get(0).getBody()).isEqualTo("بخوانید");
        assertThat(rows.get(1).getField().getKey()).isEqualTo("kept");
        assertThat(rows.get(2).getField().getKey()).isEqualTo("extra");
    }

    @Test
    void bodyIsTrimmedAndBounded() {
        assertThat(FormLayout.requireBody("  سلام  ")).isEqualTo("سلام");
        assertThatThrownBy(() -> FormLayout.requireBody("  ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FormLayout.requireBody("ن".repeat(FormLayout.MAX_BODY + 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Instruction text is too long.");
    }

    private static FieldDefinitionSnapshot field(String key, int order) {
        FieldDefinitionSnapshot snapshot = new FieldDefinitionSnapshot();
        snapshot.setKey(key);
        snapshot.setOrder(order);
        snapshot.setId((long) order);
        return snapshot;
    }

    private static FieldDefinition definition(String key) {
        FieldDefinition field = new FieldDefinition();
        field.setKey(key);
        field.setLabel(key);
        return field;
    }

    private static InstructionBlock block(long id, String body, int order) {
        InstructionBlock block = new InstructionBlock();
        block.setId(id);
        block.setBody(body);
        block.setSortOrder(order);
        return block;
    }
}
