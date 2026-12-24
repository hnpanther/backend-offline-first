package com.hnp.backendofflinefirst.excuse.domain;

/** Who said it: a tablet, the panel, or an event covering whole units. */
public enum ExcuseSource {
    MOBILE("تبلت"),
    WEB("پنل"),
    EVENT("رویداد");

    private final String label;

    ExcuseSource(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
