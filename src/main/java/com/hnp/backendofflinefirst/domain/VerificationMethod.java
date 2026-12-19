package com.hnp.backendofflinefirst.domain;

import java.util.Locale;

/**
 * How a verifier gave the number (V74). The form's profile lists which ones it accepts.
 *
 * <p>The method is what the tablet <em>says</em> it did. A client could claim {@code NFC} for a
 * typed number, so the list steers the operator's screen and fills the audit; it is not proof that
 * a tag was held to the tablet. What protects a permit is that its number only answers for an
 * approved, in-scope, in-window filing — never the method.
 */
public enum VerificationMethod {

    TYPED("ورود شماره"),
    QR("QR"),
    BARCODE("بارکد"),
    NFC("NFC");

    private final String labelFa;

    VerificationMethod(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    /** Null for a value that is none of these. */
    public static VerificationMethod parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
