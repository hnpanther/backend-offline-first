package com.hnp.backendofflinefirst.repository;

/**
 * Turns what a user typed into a {@code LIKE} operand that matches it literally.
 *
 * <p>{@code %} and {@code _} typed into a search box are letters, not wildcards. A statement
 * that binds a value escaped here must say {@code ESCAPE '\'} after each {@code LIKE}, so the
 * meaning does not depend on the database's default escape character (security.md F8).
 */
public final class LikePatterns {

    private LikePatterns() {
    }

    /** The term with {@code \}, {@code %} and {@code _} escaped by a backslash; null stays null. */
    public static String escape(String value) {
        if (value == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(value.length() + 4);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == '%' || c == '_') {
                out.append('\\');
            }
            out.append(c);
        }
        return out.toString();
    }
}
