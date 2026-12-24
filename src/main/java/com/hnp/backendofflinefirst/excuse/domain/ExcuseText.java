package com.hnp.backendofflinefirst.excuse.domain;

/** A reason with its explanation, checked the same way wherever a person types one. */
public record ExcuseText(ExcuseReason reason, String comment) {

    public static final int MAX_COMMENT = 1000;

    /** From the panel: refused when it says nothing. */
    public static ExcuseText typed(String reasonCode, String comment) {
        ExcuseReason reason = ExcuseReason.of(reasonCode)
                .orElseThrow(() -> new IllegalArgumentException("Choose a reason for the excuse."));
        String text = clean(comment);
        if (reason.needsComment() && text == null) {
            throw new IllegalArgumentException("Explain the reason when it is «سایر».");
        }
        return new ExcuseText(reason, text);
    }

    /**
     * From a tablet: never refused. The work it comes with matters more than its wording, so a code
     * this server does not know becomes «سایر» with the code kept in the explanation.
     */
    public static ExcuseText delivered(String reasonCode, String comment) {
        String text = clean(comment);
        return ExcuseReason.of(reasonCode).map(reason -> new ExcuseText(reason, text))
                .orElseGet(() -> new ExcuseText(ExcuseReason.OTHER,
                        clean(reasonCode == null ? text : reasonCode + (text == null ? "" : "؛ " + text))));
    }

    /** One line for the round's history. */
    public String line() {
        return comment == null ? reason.label() : reason.label() + "؛ " + comment;
    }

    public static String clean(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.strip();
        return trimmed.length() > MAX_COMMENT ? trimmed.substring(0, MAX_COMMENT) : trimmed;
    }
}
