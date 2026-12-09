package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.FormLayout;
import com.hnp.backendofflinefirst.service.InstructionBlockService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The three posts every instruction editor shares. The controller has already checked that this
 * caller may edit that owner.
 */
@Component
@RequiredArgsConstructor
public class InstructionBlockEditor {

    private final InstructionBlockService blocks;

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
