package com.hnp.backendofflinefirst.domain;

/** Which tablets «تبلت‌های بی‌خبر» lists (V80). */
public enum SilentTabletView {
    /** Operational, not in touch for the configured time, with unfinished work. */
    SILENT("بی‌خبر با کار مانده"),
    /** Not operational: marked here, or not «در خدمت» in the tablet register. */
    SET_ASIDE("غیرعملیاتی"),
    ALL("همهٔ تبلت‌ها");

    private final String labelFa;

    SilentTabletView(String labelFa) {
        this.labelFa = labelFa;
    }

    public String getLabelFa() {
        return labelFa;
    }

    /** The view of that name; anything else is {@link #SILENT}, and the page's select then says so. */
    public static SilentTabletView of(String name) {
        for (SilentTabletView view : values()) {
            if (view.name().equals(name)) {
                return view;
            }
        }
        return SILENT;
    }
}
