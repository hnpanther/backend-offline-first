package com.hnp.backendofflinefirst.dto;

import java.util.List;
import java.util.Map;

/**
 * One row of the asset parameter screen, fully resolved by the controller.
 *
 * <p>The bounds are strings because blank and zero are different answers — blank means "no
 * bound", zero means zero — and because the page emits them straight into `value` attributes.
 * Formatting them here rather than in the template keeps the markup in its final shape at the
 * first paint, which is the rule AGENTS.md #126 exists for.
 *
 * @param differsFromClass true when this asset already overrides the field, so the screen can
 *                         mark it without the reader comparing eight numbers by eye
 */

public record AssetParameterRow(
        String fieldKey,
        String label,
        String unit,
        String dataType,
        String warningMin,
        String warningMax,
        String dangerMin,
        String dangerMax,
        /**
         * What can be entered at all on this asset (roadmap §40), as the two boxes show it —
         * resolved, so an untouched row posts back exactly what is in force, and emptying both
         * is what clears it. Blank, never zero, when there is no bound.
         *
         * <p><b>Not optional for a numeric row.</b> The form is the complete statement of the
         * asset's layer, and blank boxes post as «no limit here»: a row rendered without these
         * values would quietly remove the class's limit from this asset on the next save.
         */
        String entryMin,
        String entryMax,
        /** The class says whole numbers only — the boxes then step by one. Not editable here. */
        boolean integerOnly,
        boolean numeric,
        boolean differsFromClass,
        /**
         * True when this field exists only on the asset — FULL mode's added parameter.
         *
         * <p>It round-trips: the form posts it back so the server knows the row carries its own
         * definition rather than a re-banded copy of the class's. Without it, re-saving an
         * asset would quietly strip the label and unit off every field it had added.
         */
        boolean custom,
        /**
         * True when this asset has already dropped this class field — {@code FULL} only.
         *
         * <p><strong>A removed field must still be rendered, ticked.</strong> The editor used to
         * build its rows from the <em>resolved</em> schema, which by definition no longer
         * contains what the asset removed — so the row vanished, the next save posted a form
         * that never mentioned it, and because the form is the complete statement of the
         * override, every previously removed field <em>came back</em>. Removing a second
         * parameter restored the first.
         *
         * <p>It is also the only way back: without a ticked row there is no control to untick,
         * so a field dropped by mistake could be restored only by resetting the whole asset to
         * «از کلاس» and re-entering every band.
         */
        boolean removed,
        /**
         * True for a {@code select}/{@code multiselect} — the row offers option severities
         * rather than a numeric band.
         *
         * <p>Computed here rather than compared in the template: a Thymeleaf expression testing
         * two string values is exactly the kind of thing that renders nothing and reports
         * nothing when the value is absent (see AGENTS.md on {@code "off"} being falsy).
         */
        boolean choice,
        /** This field's vocabulary as the asset resolves it, in declaration order. */
        List<String> options,
        /**
         * The severity each option carries for <em>this asset</em>, keyed by option text.
         *
         * <p>Values are {@code "ok"}, {@code "warning"} or {@code "danger"}, so one radio group
         * per option can be rendered with the right one already checked — the table has to
         * arrive in its final shape (AGENTS.md #126), and a map the template can index by option
         * is what lets the server do that instead of a script.
         */
        Map<String, String> optionSeverity,
        /**
         * The state condition <em>as this asset resolves it</em> — which sibling the thresholds
         * are gated on, how it is compared, and against what.
         *
         * <p><strong>Resolved, not the asset's own delta, and that is what makes clearing
         * safe.</strong> These three arrive pre-filled from whatever is in force — the class's
         * gate when the asset has not touched it, the asset's when it has — exactly as the band
         * boxes do. The form is the complete statement of the override, so a blank gate means
         * «somebody emptied this» rather than «nobody filled it», and the server stores an
         * explicit «this machine has no condition». Rendering them empty for an inherited gate
         * would silently drop it on the next save of the asset, and the only symptom would be
         * false alarms on one machine.
         *
         * <p>{@code gateOperand} is one string for both shapes: options newline-joined, a number
         * as typed, empty for an operator that takes none.
         */
        String gateField,
        String gateOp,
        String gateOperand,
        /**
         * True for {@code lookup}/{@code lookupmulti} — the row offers a reference-list picker
         * rather than a vocabulary textarea. Computed here for the same reason {@link #choice}
         * is: a template string compare is easy to get wrong and silent when it fails.
         */
        boolean lookup,
        /** The reference list this (custom) lookup draws from, or null. */
        String lookupList,
        /** Whether the picker offers «use this code» when search finds nothing. */
        boolean lookupAcceptsUnlistedCode,
        /**
         * The rate limit in force on this asset, blank when there is none. Resolved, like the
         * bands: emptying the box is what clears it.
         */
        String rateMaxDelta,
        /**
         * The hint in force on this asset. Resolved, like the bands: the box shows the class
         * sentence until this asset replaces it, and emptying the box is what clears it.
         * Null when there is no hint.
         */
        String helpText
) {

    /**
     * The shape this record had before a hint could be set on the asset. Tests that do not
     * care about the hint keep calling it; the box then arrives empty.
     */
    public AssetParameterRow(
            String fieldKey, String label, String unit, String dataType,
            String warningMin, String warningMax, String dangerMin, String dangerMax,
            String entryMin, String entryMax, boolean integerOnly, boolean numeric,
            boolean differsFromClass, boolean custom, boolean removed, boolean choice,
            List<String> options, Map<String, String> optionSeverity,
            String gateField, String gateOp, String gateOperand,
            boolean lookup, String lookupList, boolean lookupAcceptsUnlistedCode,
            String rateMaxDelta) {
        this(fieldKey, label, unit, dataType, warningMin, warningMax, dangerMin, dangerMax,
                entryMin, entryMax, integerOnly, numeric, differsFromClass, custom, removed, choice,
                options, optionSeverity, gateField, gateOp, gateOperand, lookup, lookupList,
                lookupAcceptsUnlistedCode, rateMaxDelta, null);
    }

    /** Whether this row's thresholds are gated at all — the editor opens the block only then. */
    public boolean gated() {
        return gateField != null && !gateField.isBlank();
    }

    /** Whether a gate may be set here: only a type that has a threshold to gate. */
    public boolean gatable() {
        return numeric || choice;
    }

    /**
     * How many of this field's options carry an alert — the number the collapsed row shows.
     *
     * <p>Derived rather than passed: it is the same answer as {@link #optionSeverity}, and two
     * fields that must agree are two fields that can disagree.
     */
    public long markedOptionCount() {
        return optionSeverity == null ? 0
                : optionSeverity.values().stream().filter(v -> !"ok".equals(v)).count();
    }

    /** The warning options, for the hidden input the form posts back. */
    public List<String> warningOptionList() {
        return optionsWith("warning");
    }

    /** The danger options, for the hidden input the form posts back. */
    public List<String> dangerOptionList() {
        return optionsWith("danger");
    }

    /**
     * In the vocabulary's own order, not the map's.
     *
     * <p>{@code optionSeverity} is insertion-ordered today, but the order the operator and the
     * server both care about is the one the class declared, and that is {@link #options}.
     */
    private List<String> optionsWith(String severity) {
        if (options == null || optionSeverity == null) {
            return List.of();
        }
        return options.stream().filter(o -> severity.equals(optionSeverity.get(o))).toList();
    }
}
