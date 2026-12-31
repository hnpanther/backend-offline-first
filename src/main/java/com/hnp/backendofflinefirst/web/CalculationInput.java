package com.hnp.backendofflinefirst.web;

import lombok.Data;

import java.util.List;

/**
 * What the formula block of a field editor posts, bound by the names of its controls. Read by
 * {@link CalculatedFieldForm} only.
 *
 * <p>The rows are parallel lists: every row posts its operand and its constant, used or not. The
 * three groups post their eight rows one after another in the same two lists.
 */
@Data
public class CalculationInput {
    private String calcOp;
    private String calcScale;
    private List<String> calcOperand;
    private List<String> calcConstant;
    /** One operation per group. */
    private List<String> calcGroupOp;
    private List<String> calcGroupOperand;
    private List<String> calcGroupConstant;
    /** The ticked «leave out empty inputs» boxes: {@code top} for the formula itself, {@code g1} to {@code g3}. */
    private List<String> calcSkipEmpty;
    /** How many answers are enough: the formula's own first, then each group's. */
    private List<String> calcMinAnswered;
}
