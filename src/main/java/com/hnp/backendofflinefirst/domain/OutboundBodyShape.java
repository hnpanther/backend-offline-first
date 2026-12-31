package com.hnp.backendofflinefirst.domain;

/**
 * The body an action sends: our versioned envelope (V71), the target's own key names (V71), or
 * both at the top level of one object (V72) — the envelope exactly as STANDARD sends it, with the
 * mapped keys beside it. A mapped key may not start with one of the envelope's own top-level keys,
 * so a target that reads the envelope reads exactly what a STANDARD button would have sent.
 */
public enum OutboundBodyShape {
    STANDARD("استاندارد"),
    MAPPED("کلیدهای دلخواه"),
    BOTH("استاندارد + کلیدهای دلخواه");

    private final String labelFa;

    OutboundBodyShape(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    /** Whether the standard envelope is at the top level. */
    public boolean hasEnvelope() {
        return this != MAPPED;
    }

    /** Whether the action carries mapping rows. */
    public boolean hasMapping() {
        return this != STANDARD;
    }

    /** The posted form value; anything unknown is STANDARD, the shape that needs nothing else. */
    public static OutboundBodyShape fromForm(String value) {
        if (value != null) {
            for (OutboundBodyShape shape : values()) {
                if (shape.name().equals(value)) {
                    return shape;
                }
            }
        }
        return STANDARD;
    }
}
