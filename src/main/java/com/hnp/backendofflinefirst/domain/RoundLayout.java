package com.hnp.backendofflinefirst.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * Where a round shows its read-only texts.
 *
 * <p>{@code questions} sits among the round's own questions. {@code classes} is keyed by class id
 * and sits among that class's parameters. {@code assets} is keyed by asset id and is present only
 * when that asset has a text of its own; it already includes the class texts, so a reader uses
 * one of the two and not both.
 *
 * <p>Null, and a round with no instruction at all, are the same thing.
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class RoundLayout {

    private List<FormLayout.Item> questions;
    private Map<String, List<FormLayout.Item>> classes;
    private Map<String, List<FormLayout.Item>> assets;

    public boolean hasInstruction() {
        if (FormLayout.hasInstruction(questions)) {
            return true;
        }
        if (classes != null) {
            for (List<FormLayout.Item> items : classes.values()) {
                if (FormLayout.hasInstruction(items)) {
                    return true;
                }
            }
        }
        if (assets != null) {
            for (List<FormLayout.Item> items : assets.values()) {
                if (FormLayout.hasInstruction(items)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The layout for one asset. The asset's own copy when it has a text of its own, otherwise
     * the class copy. Null when neither has an instruction.
     */
    public List<FormLayout.Item> forAsset(Long classId, Long assetId) {
        if (assets != null && assetId != null) {
            List<FormLayout.Item> own = assets.get(Long.toString(assetId));
            if (FormLayout.hasInstruction(own)) {
                return own;
            }
        }
        if (classes != null && classId != null) {
            return classes.get(Long.toString(classId));
        }
        return null;
    }
}
