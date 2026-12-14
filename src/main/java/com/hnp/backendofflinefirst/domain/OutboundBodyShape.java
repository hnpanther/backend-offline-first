package com.hnp.backendofflinefirst.domain;

/** The body an action sends (V71): our versioned envelope, or the target's own key names. */
public enum OutboundBodyShape {
    STANDARD("استاندارد"),
    MAPPED("نگاشت‌شده");

    private final String labelFa;

    OutboundBodyShape(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }
}
