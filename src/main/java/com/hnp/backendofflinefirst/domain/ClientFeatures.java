package com.hnp.backendofflinefirst.domain;

/**
 * What the calling tablet says it can show, on {@code X-Client-Features}.
 *
 * <p>A form that carries a read-only instruction must not be started on a tablet that would skip
 * the text. Work that already exists on the device is not refused here — the caller only asks
 * when the filing is new.
 */
public final class ClientFeatures {

    public static final String HEADER = "X-Client-Features";
    public static final String LAYOUT_V1 = "layout-v1";
    /** The app asks for the one-time code after the password (V82). */
    public static final String OTP_V1 = "otp-v1";

    /** The app shows the picture before the password (V86). */
    public static final String CAPTCHA_V1 = "captcha-v1";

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

    public static void requireForNewFiling(ActionSource source, boolean layoutSupported, boolean formHasInstruction) {
        if (source == ActionSource.MOBILE && formHasInstruction && !layoutSupported) {
            throw new ClientUpgradeRequiredException("This form needs a newer app.");
        }
    }
}
