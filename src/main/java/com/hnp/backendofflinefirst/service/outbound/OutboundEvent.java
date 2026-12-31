package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.domain.OutboundRequestState;

/** What happened to a request, as the history of its record says it (V89). */
public enum OutboundEvent {
    REQUESTED("درخواست شد"),
    RESENT("دوباره در صف قرار گرفت"),
    SENT("ارسال شد"),
    ACCEPTED("پذیرفته شد"),
    REJECTED("رد شد"),
    COMPLETED("انجام شد"),
    FAILED("ناموفق ماند");

    private final String labelFa;

    OutboundEvent(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    /** The event of a request that has just reached this state. */
    static OutboundEvent of(OutboundRequestState state) {
        return switch (state) {
            case SENT -> SENT;
            case ACCEPTED -> ACCEPTED;
            case REJECTED -> REJECTED;
            case COMPLETED -> COMPLETED;
            case FAILED -> FAILED;
            case QUEUED -> throw new AssertionError("a queued request has no event of its own");
        };
    }
}
