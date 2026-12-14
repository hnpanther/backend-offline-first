package com.hnp.backendofflinefirst.domain;

/** How a target system authenticates this server (V71). The HMAC signature is sent whatever the kind. */
public enum OutboundAuthKind {
    NONE("بدون احراز هویت (فقط امضا)"),
    API_KEY_HEADER("کلید در هدر"),
    BEARER("توکن Bearer"),
    BASIC("نام کاربری و گذرواژه (Basic)");

    private final String labelFa;

    OutboundAuthKind(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    public static OutboundAuthKind parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return NONE;
        }
        try {
            return valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("نوع احراز هویت نامعتبر است.");
        }
    }
}
