package com.hnp.backendofflinefirst.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Digits a person types to finish a sign-in: from a message, or from a picture. */
public final class TypedDigits {

    private static final int MAX_TYPED = 32;

    private TypedDigits() {
    }

    /** Digits of any script count as typed; spaces around or between them do not. */
    public static boolean match(String expected, String typed) {
        StringBuilder digits = new StringBuilder();
        if (typed != null && typed.length() <= MAX_TYPED) {
            typed.codePoints().filter(c -> !Character.isWhitespace(c)).forEach(c -> {
                int digit = Character.digit(c, 10);
                digits.append(digit < 0 ? "x" : Integer.toString(digit));
            });
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                digits.toString().getBytes(StandardCharsets.UTF_8));
    }
}
