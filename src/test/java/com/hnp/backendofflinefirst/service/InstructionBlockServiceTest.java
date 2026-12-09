package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FormLayout;
import com.hnp.backendofflinefirst.domain.RoundLayout;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.InstructionBlock;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.repository.InstructionBlockRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstructionBlockServiceTest {

    @Mock InstructionBlockRepository blocks;
    @Mock FormDefinitionService forms;
    @InjectMocks InstructionBlockService service;

    @Test
    void theTwentyFirstTextIsRefused() {
        when(blocks.countByOwnerTypeAndOwnerIdAndRetiredFalse(InstructionBlock.OWNER_FORM, 3L))
                .thenReturn((long) FormLayout.MAX_BLOCKS);

        assertThatThrownBy(() -> service.add(3L, "یکی دیگر", 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A form can have at most 20 read-only texts.");
    }

    @Test
    void aBlankTextIsRefusedBeforeItIsStored() {
        assertThatThrownBy(() -> service.add(3L, "   ", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Instruction text is required.");
    }

    @Test
    void retiringHidesTheTextFromTheNextFiling() {
        InstructionBlock block = new InstructionBlock();
        block.setId(8L);
        block.setOwnerType(InstructionBlock.OWNER_FORM);
        block.setOwnerId(3L);
        block.setBody("بخوانید");
        when(blocks.findByIdAndOwnerTypeAndOwnerId(8L, InstructionBlock.OWNER_FORM, 3L))
                .thenReturn(Optional.of(block));

        service.retire(3L, 8L);

        assertThat(block.isRetired()).isTrue();
        verify(blocks).save(block);
    }

    @Test
    void anotherFormsTextCannotBeEdited() {
        when(blocks.findByIdAndOwnerTypeAndOwnerId(8L, InstructionBlock.OWNER_FORM, 3L))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(3L, 8L, "متن", 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Instruction was not found.");
        verify(blocks, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void aRoundKeepsTheClassTextAndAnAssetsOwnTextTogether() {
        when(blocks.findByOwnerTypeAndOwnerIdInAndRetiredFalseOrderBySortOrderAscIdAsc(
                eq(InstructionBlock.OWNER_CLASS), any()))
                .thenReturn(java.util.List.of(note(1L, InstructionBlock.OWNER_CLASS, 4L, "متن کلاس", 1)));
        when(blocks.findByOwnerTypeAndOwnerIdInAndRetiredFalseOrderBySortOrderAscIdAsc(
                eq(InstructionBlock.OWNER_ASSET), any()))
                .thenReturn(java.util.List.of(note(2L, InstructionBlock.OWNER_ASSET, 9L, "متن تجهیز", 2)));

        FieldDefinitionSnapshot field = new FieldDefinitionSnapshot();
        field.setClassId(4L);
        field.setKey("temp");
        field.setOrder(1);
        AssetEntry asset = new AssetEntry();
        asset.setId(9L);
        asset.setClassId(4L);

        RoundLayout layout = service.freezeForRound(null, null, java.util.List.of(), java.util.List.of(field), java.util.List.of(asset));

        assertThat(layout.forAsset(4L, 8L)).filteredOn(FormLayout.Item::instruction)
                .extracting(FormLayout.Item::getBody).containsExactly("متن کلاس");
        assertThat(layout.forAsset(4L, 9L)).filteredOn(FormLayout.Item::instruction)
                .extracting(FormLayout.Item::getBody).containsExactly("متن کلاس", "متن تجهیز");
    }

    @Test
    void anUnansweredCustomSheetShowsItsQuestionTextWithoutRewritingTheFrozenClassText() {
        LogSheet sheet = new LogSheet();
        sheet.setId(5L);
        RoundLayout frozen = new RoundLayout();
        frozen.setClasses(java.util.Map.of("4", java.util.List.of(FormLayout.Item.instruction(1L, "متن کلاس"))));
        sheet.setLayoutSnapshot(frozen);
        when(blocks.findByOwnerTypeAndOwnerIdAndRetiredFalseOrderBySortOrderAscIdAsc(
                InstructionBlock.OWNER_LOG_SHEET, 5L))
                .thenReturn(java.util.List.of(note(3L, InstructionBlock.OWNER_LOG_SHEET, 5L, "پرسش را بخوانید", 1)));
        FieldDefinition question = new FieldDefinition();
        question.setKey("checked");
        question.setOrder(1);

        RoundLayout shown = service.present(sheet, java.util.List.of(question));

        assertThat(shown.getQuestions()).filteredOn(FormLayout.Item::instruction)
                .extracting(FormLayout.Item::getBody).containsExactly("پرسش را بخوانید");
        assertThat(shown.forAsset(4L, 9L)).filteredOn(FormLayout.Item::instruction)
                .extracting(FormLayout.Item::getBody).containsExactly("متن کلاس");
        assertThat(sheet.getLayoutSnapshot().getQuestions()).isNull();
    }

    private static InstructionBlock note(Long id, String ownerType, Long ownerId, String body, int order) {
        InstructionBlock block = new InstructionBlock();
        block.setId(id);
        block.setOwnerType(ownerType);
        block.setOwnerId(ownerId);
        block.setBody(body);
        block.setSortOrder(order);
        return block;
    }
}
