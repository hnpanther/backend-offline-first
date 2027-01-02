package com.hnp.backendofflinefirst.domain;

/** Whose work a need raised by a form is (V92). Nothing found falls back, so a need always has an owner. */
public enum NeedDestination {
    FILING_UNIT("واحد ثبت‌کننده"),
    /** The units of the equipment's location, or of the nearest location above it that has any. */
    ASSET_UNIT("واحد مسئول تجهیز"),
    /** The answer of one field of units; left empty, the equipment's. */
    FORM_UNIT("واحد انتخاب‌شده در فرم");

    private final String labelFa;

    NeedDestination(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    /** Absent on every mapping from before V92, which is {@link #FILING_UNIT}. */
    static NeedDestination parse(Object raw) {
        for (NeedDestination value : values()) {
            if (raw != null && value.name().equalsIgnoreCase(raw.toString().trim())) {
                return value;
            }
        }
        return FILING_UNIT;
    }
}
