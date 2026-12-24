package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.PersianSearchNormalizer;

/**
 * Turns what a person typed into the operand every asset search compares with
 * {@code asset_entries.search_text} (V80, issue R-32).
 *
 * <p>The column holds {@code asset_search_norm} of the code, both names and the tag, so the term goes
 * through {@link PersianSearchNormalizer}, the same rule in Java: an Arabic yeh or kaf, a ZWNJ and
 * Persian digits match however either side was typed. {@code %} and {@code _} stay letters.
 */
public final class AssetSearchTerm {

    private AssetSearchTerm() {
    }

    /** The term, normalised and escaped for {@code LIKE … ESCAPE '\'}; empty when nothing was typed. */
    public static String of(String typed) {
        return LikePatterns.escape(PersianSearchNormalizer.normalize(typed));
    }

    /** {@link #of} wrapped in {@code %}, for a statement that takes the whole pattern. */
    public static String containing(String typed) {
        return "%" + of(typed) + "%";
    }
}
