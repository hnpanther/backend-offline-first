package com.hnp.backendofflinefirst.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * What a form shows about the equipment its filer has just chosen (V92).
 *
 * @param showsState   the field shows alarms, needs, condition and criticality
 * @param showsHistory earlier rounds and filings are shown to this person for this equipment
 * @param elsewhere    the equipment is outside the filer's units: only the parameter and severity of an alarm and the
 *                     type and priority of a need are sent, and no history whatever the field says
 * @param card         the same card a round shows, without the parts that are not shown here
 * @param parameters   the equipment's parameters, to order and name the rows of its history
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FormAssetCardDto(boolean showsState, boolean showsHistory, boolean elsewhere, AssetCardDto card,
                               List<Parameter> parameters) {

    public record Parameter(String key, String label) {
    }
}
