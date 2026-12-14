package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.domain.OutboundAuthKind;
import com.hnp.backendofflinefirst.entity.OutboundTarget;
import com.hnp.backendofflinefirst.entity.OutboundTargetHeader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The rules for a target system's credential and fixed headers (V71, roadmap §66.10.1), and the
 * headers they become at each attempt — read then, so a rotated token reaches a request queued
 * under the old one, and so no secret ever sits in a request row.
 */
@Component
@RequiredArgsConstructor
public class OutboundCredentialPolicy {

    /** An RFC 7230 token, at most 64 characters. */
    public static final Pattern HEADER_NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,64}");
    public static final int MAX_HEADER_VALUE = 1000;
    public static final int MAX_HEADERS = 5;
    public static final String DEFAULT_KEY_HEADER = "X-API-Key";

    /** What the server owns stays the server's; a credential goes through its own setting. */
    static final Set<String> RESERVED = Set.of("host", "content-length", "content-type", "transfer-encoding",
            "connection", "cookie", "expect", "upgrade", "user-agent", "authorization", "x-event-id",
            "x-event-type", "x-webhook-signature", "x-webhook-timestamp");

    private final OutboundSecretCipher cipher;

    public static void validateHeaderName(String name, String what) {
        if (name == null || !HEADER_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("نام هدر «" + (name == null ? "" : name) + "» (" + what
                    + ") نامعتبر است: فقط حرف لاتین، رقم و نشانه‌های مجاز هدر، حداکثر ۶۴ نویسه.");
        }
        if (RESERVED.contains(name.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("هدر «" + name + "» را خود سامانه می‌فرستد و تنظیم‌کردنی نیست.");
        }
    }

    /** No CR or LF (header injection), printable, at most 1,000 characters. */
    public static void validateHeaderValue(String value, String what) {
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("مقدار «" + what + "» خالی است.");
        }
        if (value.length() > MAX_HEADER_VALUE) {
            throw new IllegalArgumentException("مقدار «" + what + "» حداکثر ۱۰۰۰ نویسه است.");
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\r' || c == '\n' || c < 0x20 || c == 0x7F || c > 0x7E) {
                throw new IllegalArgumentException("مقدار «" + what + "» فقط نویسه‌های چاپی ASCII می‌پذیرد، بی‌شکستن خط.");
            }
        }
    }

    /** The credential and fixed headers to send to this target now, decrypted. */
    public List<Map.Entry<String, String>> headersFor(OutboundTarget target, List<OutboundTargetHeader> fixed) {
        List<Map.Entry<String, String>> out = new ArrayList<>();
        OutboundAuthKind kind = target.getAuthKind() == null ? OutboundAuthKind.NONE : target.getAuthKind();
        switch (kind) {
            case NONE -> { }
            case API_KEY_HEADER -> out.add(entry(target.getAuthHeaderName() == null ? DEFAULT_KEY_HEADER
                    : target.getAuthHeaderName(), cipher.decrypt(target.getAuthSecretEnc())));
            case BEARER -> out.add(entry("Authorization", "Bearer " + cipher.decrypt(target.getAuthSecretEnc())));
            case BASIC -> out.add(entry("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                    (target.getAuthUsername() + ":" + cipher.decrypt(target.getAuthSecretEnc()))
                            .getBytes(StandardCharsets.UTF_8))));
        }
        for (OutboundTargetHeader header : fixed) {
            out.add(entry(header.getName(), header.isSecret() ? cipher.decrypt(header.getValueStored())
                    : header.getValueStored()));
        }
        return out;
    }

    /** The same headers for the preview: names as sent, every secret as {@code ••••}. */
    public static List<Map.Entry<String, String>> maskedHeadersFor(OutboundTarget target, List<OutboundTargetHeader> fixed) {
        List<Map.Entry<String, String>> out = new ArrayList<>();
        OutboundAuthKind kind = target.getAuthKind() == null ? OutboundAuthKind.NONE : target.getAuthKind();
        switch (kind) {
            case NONE -> { }
            case API_KEY_HEADER -> out.add(entry(target.getAuthHeaderName() == null ? DEFAULT_KEY_HEADER
                    : target.getAuthHeaderName(), "••••"));
            case BEARER -> out.add(entry("Authorization", "Bearer ••••"));
            case BASIC -> out.add(entry("Authorization", "Basic •••• (" + target.getAuthUsername() + ")"));
        }
        for (OutboundTargetHeader header : fixed) {
            out.add(entry(header.getName(), header.isSecret() ? "••••" : header.getValueStored()));
        }
        return out;
    }

    private static Map.Entry<String, String> entry(String name, String value) {
        return new AbstractMap.SimpleImmutableEntry<>(name, value);
    }
}
