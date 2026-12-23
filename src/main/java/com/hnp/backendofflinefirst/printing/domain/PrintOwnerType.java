package com.hnp.backendofflinefirst.printing.domain;

/** What a print format belongs to. Every log sheet without a template shares one owner. */
public enum PrintOwnerType {
    FORM("فرم میدانی"),
    TEMPLATE("قالب لاگ‌شیت"),
    CUSTOM_SHEET("لاگ‌شیت‌های بدون قالب");

    private final String labelFa;

    PrintOwnerType(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }
}
