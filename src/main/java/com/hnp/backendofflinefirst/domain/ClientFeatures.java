package com.hnp.backendofflinefirst.domain;

/**
 * What the calling tablet says it can show, on {@code X-Client-Features}.
 *
 * <p>A form that carries a read-only instruction must not be started on a tablet that would skip
 * the text, nor one with a dependent field on a tablet that would ask it of everybody, nor one with a
 * field of units on a tablet that would draw a text box for it (V92; a round has none). Work that already exists on the device is not refused here — the caller only asks
 * when the filing is new.
 */
public final class ClientFeatures {

    public static final String HEADER = "X-Client-Features";
    public static final String LAYOUT_V1 = "layout-v1";
    /** The app asks for the one-time code after the password (V82). */
    public static final String OTP_V1 = "otp-v1";

    /** The app shows the picture before the password (V86). */
    public static final String CAPTCHA_V1 = "captcha-v1";

    /** The app shows, opens and requires a field by the answer of another one (roadmap §84). */
    public static final String CONDITIONAL_V1 = "conditional-v1";

    /** The app has the field type «واحد عملیاتی» (V92); an older one would draw a text box for it. */
    public static final String UNIT_FIELD_V1 = "unit-field-v1";

    /** Everything a form may need, for a caller that is not an app on a tablet. */
    public static final String EVERY_FORM = LAYOUT_V1 + "," + CONDITIONAL_V1 + "," + UNIT_FIELD_V1;

    private ClientFeatures() {
    }

    public static boolean supportsLayout(String header) {
        return names(header, LAYOUT_V1);
    }

    public static boolean supportsSignInCode(String header) {
        return names(header, OTP_V1);
    }

    public static boolean supportsCaptcha(String header) {
        return names(header, CAPTCHA_V1);
    }

    public static boolean supportsConditional(String header) {
        return names(header, CONDITIONAL_V1);
    }

    public static boolean supportsUnitField(String header) {
        return names(header, UNIT_FIELD_V1);
    }

    /** Whether the app can show a form or round with these contents. */
    public static boolean canShow(String header, boolean hasInstruction, boolean hasDependentField) {
        return (!hasInstruction || supportsLayout(header)) && (!hasDependentField || supportsConditional(header));
    }

    private static boolean names(String header, String feature) {
        if (header == null || header.isBlank()) {
            return false;
        }
        for (String part : header.split(",")) {
            if (feature.equals(part.trim())) {
                return true;
            }
        }
        return false;
    }

    /** Only a tablet's new filing is refused; the panel always knows how to show the form. */
    public static void requireForNewFiling(ActionSource source, String header, boolean hasInstruction, boolean hasDependentField,
                                           boolean hasUnitField) {
        if (source == ActionSource.MOBILE && !(canShow(header, hasInstruction, hasDependentField)
                && (!hasUnitField || supportsUnitField(header)))) {
            throw new ClientUpgradeRequiredException("This form needs a newer app.");
        }
    }
}
