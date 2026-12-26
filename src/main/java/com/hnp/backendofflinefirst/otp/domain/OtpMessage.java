package com.hnp.backendofflinefirst.otp.domain;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The text a one-time code is sent in: written by an administrator, with three fixed markers. */
public final class OtpMessage {

    public static final int MAX_LENGTH = 500;
    public static final String DEFAULT = "کاربر گرامی {name}\nکد ورود شما: {code}\nاعتبار: {minutes} دقیقه";

    private static final String CODE = "code";
    private static final Pattern MARKER = Pattern.compile("\\{([^{}]*)}");

    private OtpMessage() {
    }

    /** @throws IllegalArgumentException when a code could not be read out of the message */
    public static void validate(String template) {
        if (template == null || template.isBlank()) {
            throw new IllegalArgumentException("The message text is required.");
        }
        if (template.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("The message text must be at most " + MAX_LENGTH + " characters.");
        }
        int codes = 0;
        Matcher markers = MARKER.matcher(template);
        while (markers.find()) {
            switch (markers.group(1)) {
                case CODE -> codes++;
                case "name", "minutes" -> { }
                default -> throw new IllegalArgumentException("Unknown marker in the message text: " + markers.group());
            }
        }
        if (codes != 1) {
            throw new IllegalArgumentException("The message text must contain {code} exactly once.");
        }
    }

    /** One pass over the template, so a marker inside a person's name is not filled in. */
    public static String fill(String template, String name, String otpCode, int minutes) {
        Map<String, String> values = Map.of("name", name, CODE, otpCode, "minutes", Integer.toString(minutes));
        return MARKER.matcher(template).replaceAll(marker ->
                Matcher.quoteReplacement(values.getOrDefault(marker.group(1), marker.group())));
    }
}
