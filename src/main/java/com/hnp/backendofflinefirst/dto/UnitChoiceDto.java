package com.hnp.backendofflinefirst.dto;

/** One unit a form field offers (V92): a name to choose, which gives nobody any access. */
public record UnitChoiceDto(Long id, String code, String name) {

    public String label() {
        return name == null || name.isBlank() ? code : code == null || code.isBlank() || code.equals(name) ? name : name + " · " + code;
    }
}
