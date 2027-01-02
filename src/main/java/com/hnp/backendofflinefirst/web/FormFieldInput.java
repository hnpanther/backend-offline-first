package com.hnp.backendofflinefirst.web;

import com.hnp.backendofflinefirst.domain.FieldCaptureSupport;
import lombok.Getter;
import lombok.Setter;

import java.util.Map;

/** What only a form's field editor posts (V92); bound by name like {@link CalculationInput}. */
@Getter
@Setter
public class FormFieldInput {

    private Boolean showAssetState;
    private Boolean showAssetHistory;
    /** {@code ALL} or {@code LIST}: the units a field of units offers. */
    private String unitChoicesMode;
    private java.util.List<Long> unitChoiceIds;

    /** Writes these settings onto what the shared editor controls produced; null stays null when there is nothing to keep. */
    Map<String, Object> apply(String dataType, Map<String, Object> validation) {
        Map<String, Object> out = validation == null ? new java.util.LinkedHashMap<>() : validation;
        FieldCaptureSupport.applyAssetCard(out, dataType, showAssetState, showAssetHistory);
        com.hnp.backendofflinefirst.domain.UnitValues.applyChoices(out, dataType, unitChoicesMode, unitChoiceIds);
        return out.isEmpty() ? null : out;
    }
}
