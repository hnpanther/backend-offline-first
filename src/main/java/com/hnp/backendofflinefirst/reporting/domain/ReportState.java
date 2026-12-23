package com.hnp.backendofflinefirst.reporting.domain;

/** Only a published report runs for anyone but its authors. */
public enum ReportState {
    DRAFT("پیش‌نویس"), PUBLISHED("منتشرشده"), WITHDRAWN("جمع‌شده");

    private final String labelFa;

    ReportState(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }
}
