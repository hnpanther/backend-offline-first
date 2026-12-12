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
    void aNoteNeverMovesAnAssetsOwnParameter() {
        // AGENTS.md #282: the class layout names only class fields. The asset adds «vib» between
        // them; it used to be appended after everything as soon as the class had one note.
        var classLayout = List.of(
                FormLayout.Item.field("temp"),
                FormLayout.Item.instruction(1L, "پیش از فشار"),
                FormLayout.Item.field("pressure"));

        var rows = FormLayout.rows(List.of(definition("temp"), definition("vib"), definition("pressure")), classLayout);

        assertThat(rows).extracting(row -> row.isInstruction() ? row.getBody() : row.getField().getKey())
                .containsExactly("temp", "vib", "پیش از فشار", "pressure");
    }

    @Test
    void aNoteWithNoFieldAfterItClosesTheList() {
        var layout = List.of(FormLayout.Item.field("temp"), FormLayout.Item.instruction(2L, "پایان"));

        var rows = FormLayout.rows(List.of(definition("temp")), layout);

        assertThat(rows).extracting(row -> row.isInstruction() ? row.getBody() : row.getField().getKey())
                .containsExactly("temp", "پایان");
    }

    @Test
    void thePreviewMergesFieldsAndTextsByTheRuleTheFreezeUses() {
        var anchors = List.of(FormLayout.Anchor.of(1, "دما"), FormLayout.Anchor.of(2, "فشار"));
        var inherited = List.of(block(5L, "از کلاس", 2));
        var own = List.of(block(9L, "مال همین تجهیز", 2), block(3L, "آخر", 3));

        var preview = FormLayout.preview(anchors, inherited, own);

        // At one order a text comes before the field, then by id: the class's 5 before the asset's 9.
        assertThat(preview).extracting(FormLayout.PreviewRow::text)
                .containsExactly("دما", "از کلاس", "مال همین تجهیز", "فشار", "آخر");
        assertThat(preview).extracting(FormLayout.PreviewRow::inherited)
                .containsExactly(false, true, false, false, false);
    }

    @Test
    void aTextIsShownBeforeTheFirstFieldAtOrAfterItsOrder() {
        var anchors = List.of(FormLayout.Anchor.of(10, "a"), FormLayout.Anchor.of(20, "b"));

        assertThat(FormLayout.anchorOrderFor(anchors, 5)).isEqualTo(10);
        assertThat(FormLayout.anchorOrderFor(anchors, 10)).isEqualTo(10);
        assertThat(FormLayout.anchorOrderFor(anchors, 11)).isEqualTo(20);
        assertThat(FormLayout.anchorOrderFor(anchors, 21)).isNull();
        assertThat(FormLayout.Anchor.of(null, null).order()).isEqualTo(Integer.MAX_VALUE);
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
