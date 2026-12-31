package com.hnp.backendofflinefirst.domain;

/**
 * What a person writes beside an action on a record: why it was cancelled, voided or returned.
 *
 * <p>Text of spaces, tabs, new lines, zero-width characters and no-break spaces alone is no reason: it
 * would satisfy the rule and still leave the history without an answer to «why».
 */
public final class ActionReason {

    private ActionReason() {
    }

    /** The text without its blank edges, or {@code null} when nothing was written. */
    public static String optional(String raw, int maxLength) {
        String text = strip(raw);
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() > maxLength) {
            throw new IllegalArgumentException("Action comment is too long.");
        }
        return text;
    }

    /** @param refusal the sentence an action without a reason is refused with */
    public static String required(String raw, int maxLength, String refusal) {
        String text = optional(raw, maxLength);
        if (text == null) {
            throw new IllegalArgumentException(refusal);
        }
        return text;
    }

    private static String strip(String raw) {
        if (raw == null) {
            return "";
        }
        int start = 0;
        int end = raw.length();
        while (start < end && isBlank(raw.charAt(start))) {
            start++;
        }
        while (end > start && isBlank(raw.charAt(end - 1))) {
            end--;
        }
        return raw.substring(start, end);
    }

    private static boolean isBlank(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c)
                || Character.getType(c) == Character.FORMAT;
    }
}
