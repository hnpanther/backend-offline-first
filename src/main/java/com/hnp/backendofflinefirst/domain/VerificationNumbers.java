package com.hnp.backendofflinefirst.domain;

import java.text.Normalizer;
import java.util.Locale;

/**
 * How a filing's number is written and how it is matched (V74).
 *
 * <p>One function, {@link #key}, is used both when the number is stamped at final submit and when
 * an operator types or scans it, so the two can never disagree. It folds what a person cannot see
 * or does not mean:
 * <ul>
 *   <li>Persian (۰–۹) and Arabic-Indic (٠–٩) digits become ASCII — a tablet keyboard and a
 *       printed permit do not agree on which digits they use;</li>
 *   <li>letters are upper-cased, and the Arabic ي / ك become the Persian ی / ک;</li>
 *   <li>whitespace, zero-width characters and the separators {@code - _ / . :} are removed, so
 *       «HW-1403/0012» and «hw 1403 0012» are one number.</li>
 * </ul>
 * What is left must be 1–64 letters or digits. Anything else is refused rather than stripped:
 * «HW#12» is not quietly the same permit as «HW12».
 */
public final class VerificationNumbers {

    public static final int MAX_LENGTH = 64;

    private VerificationNumbers() {
    }

    /** The matching key, or null when the text holds no acceptable number. */
    public static String key(String raw) {
        if (raw == null) {
            return null;
        }
        String text = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp >= 0x06F0 && cp <= 0x06F9) {
                out.append((char) ('0' + (cp - 0x06F0)));
            } else if (cp >= 0x0660 && cp <= 0x0669) {
                out.append((char) ('0' + (cp - 0x0660)));
            } else if (cp == 0x064A) {
                out.append('ی');
            } else if (cp == 0x0643) {
                out.append('ک');
            } else if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)
                    || cp == 0x200C || cp == 0x200D || cp == 0x200E || cp == 0x200F || cp == 0xFEFF
                    || cp == '-' || cp == '_' || cp == '/' || cp == '.' || cp == ':') {
                // folded away
            } else if (Character.isLetterOrDigit(cp)) {
                out.appendCodePoint(cp);
            } else {
                return null;
            }
        }
        String key = out.toString().toUpperCase(Locale.ROOT);
        return key.isEmpty() || key.length() > MAX_LENGTH ? null : key;
    }

    /**
     * The number as the filer wrote it, trimmed; null when it would not make a key or is longer
     * than the column — never cut, because a cut number is a different number.
     */
    public static String display(String raw) {
        if (key(raw) == null) {
            return null;
        }
        String trimmed = raw.strip();
        return trimmed.length() > MAX_LENGTH ? null : trimmed;
    }
}
