package com.hnp.backendofflinefirst.domain;

/**
 * The optional sentence shown beside a field (roadmap §58 B).
 *
 * <p>It tells the operator where to read a gauge. It is not an answer, a threshold, or a
 * completeness rule, so it never lives inside {@code validation}: that map is rebuilt on every
 * save and is what alarms and exports read.
 */
public final class FieldHelpTexts {

    /** Unicode code points, matching {@code VARCHAR(500)}. */
    public static final int MAX_CODE_POINTS = 500;

    private FieldHelpTexts() {
    }

    /**
     * Outer whitespace becomes nothing. A blank value is absent ({@code null}), so a snapshot
     * that never had a hint stays byte-for-byte the same. Internal line breaks and Persian
     * text stay. Longer than {@link #MAX_CODE_POINTS} is refused, not truncated — a cut
     * sentence reads as a finished one.
     */
    public static String normalise(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.codePointCount(0, trimmed.length()) > MAX_CODE_POINTS) {
            throw new IllegalArgumentException("Field help text is too long.");
        }
        return trimmed;
    }
}
