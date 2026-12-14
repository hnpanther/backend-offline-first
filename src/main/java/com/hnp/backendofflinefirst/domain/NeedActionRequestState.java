package com.hnp.backendofflinefirst.domain;

/**
 * Where one request to another system stands (V71). {@code QUEUED} is the only state the delivery
 * picks up; {@code SENT} and {@code ACCEPTED} still count as «open» for an exclusive action.
 * {@code COMPLETED} is only ever reported by the target (§66 phase 3) and never closes the need.
 */
public enum NeedActionRequestState {
    QUEUED("در صف", "bg-secondary"),
    SENT("ارسال شد", "bg-info text-dark"),
    ACCEPTED("پذیرفته شد", "bg-success"),
    REJECTED("رد شد", "bg-danger"),
    FAILED("ناموفق", "bg-danger"),
    COMPLETED("انجام شد در سامانهٔ مقصد", "bg-primary");

    private final String labelFa;
    private final String badge;

    NeedActionRequestState(String labelFa, String badge) {
        this.labelFa = labelFa;
        this.badge = badge;
    }

    public String labelFa() {
        return labelFa;
    }

    public String badge() {
        return badge;
    }

    /** Blocks a second press of an exclusive action on the same need. */
    public boolean isOpen() {
        return this == QUEUED || this == SENT || this == ACCEPTED;
    }

    /** May be sent again by a person: the target never took it, or refused it and was since fixed. */
    public boolean isResendable() {
        return this == FAILED || this == REJECTED;
    }

    public static NeedActionRequestState parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
