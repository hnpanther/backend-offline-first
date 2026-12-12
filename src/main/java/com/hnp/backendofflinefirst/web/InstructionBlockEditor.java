package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.FormLayout;
import com.hnp.backendofflinefirst.service.InstructionBlockService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import lombok.RequiredArgsConstructor;
import com.hnp.backendofflinefirst.entity.InstructionBlock;
import org.springframework.stereotype.Component;
import org.springframework.ui.Model;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The three posts every instruction editor shares. The controller has already checked that this
 * caller may edit that owner.
 */
@Component
@RequiredArgsConstructor
public class InstructionBlockEditor {

    private final InstructionBlockService blocks;

    /**
     * What the editor needs to place a text where the administrator means it: the fields it can
     * sit before («جای متن» instead of a bare number nobody can relate to a field), the field each
     * existing text now sits before, and a preview of the order the fill form will show.
     *
     * @param anchors   the owner's active fields or questions, in any order
     * @param inherited texts that are shown with these fields but belong to another owner (a
     *                  class's texts on an asset's page); listed in the preview, never edited here
     * @param own       this owner's texts
     */
    public static void putPlacement(Model model, List<FormLayout.Anchor> anchors,
                                    List<InstructionBlock> inherited, List<InstructionBlock> own) {
        List<FormLayout.Anchor> sorted = (anchors == null ? List.<FormLayout.Anchor>of() : anchors).stream()
                .sorted(Comparator.comparingInt(FormLayout.Anchor::order))
                .toList();
        Map<Long, Integer> anchorOf = new HashMap<>();
        if (own != null) {
            for (InstructionBlock block : own) {
                if (block != null && block.getId() != null) {
                    anchorOf.put(block.getId(), FormLayout.anchorOrderFor(sorted, block.getSortOrder()));
                }
            }
        }
        int last = sorted.isEmpty() ? 0 : sorted.get(sorted.size() - 1).order();
        model.addAttribute("instructionAnchors", sorted);
        model.addAttribute("instructionAnchorOf", anchorOf);
        // «After every field»: one past the last field, so a field added later lands after the text.
        model.addAttribute("instructionEndOrder", last == Integer.MAX_VALUE ? last : last + 1);
        model.addAttribute("instructionPreview", FormLayout.preview(sorted, inherited, own));
    }

    public String add(String ownerType, Long ownerId, String body, String order,
                      String redirect, RedirectAttributes ra) {
        try {
            blocks.addOwned(ownerType, ownerId, body, FormLayout.parseOrder(order));
            ra.addFlashAttribute("successMessage", "متن فقط‌خواندنی اضافه شد.");
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(ex.getMessage()));
        }
        return "redirect:" + redirect;
    }

    public String update(String ownerType, Long ownerId, Long blockId, String body, String order,
                         String redirect, RedirectAttributes ra) {
        try {
            blocks.updateOwned(ownerType, ownerId, blockId, body, FormLayout.parseOrder(order));
            ra.addFlashAttribute("successMessage", "متن فقط‌خواندنی ذخیره شد.");
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(ex.getMessage()));
        }
        return "redirect:" + redirect;
    }

    public String retire(String ownerType, Long ownerId, Long blockId, String redirect, RedirectAttributes ra) {
        try {
            blocks.retireOwned(ownerType, ownerId, blockId);
            ra.addFlashAttribute("successMessage", "متن فقط‌خواندنی برداشته شد.");
        } catch (IllegalArgumentException ex) {
            ra.addFlashAttribute("errorMessage", ErrorTranslator.toFa(ex.getMessage()));
        }
        return "redirect:" + redirect;
    }
}
