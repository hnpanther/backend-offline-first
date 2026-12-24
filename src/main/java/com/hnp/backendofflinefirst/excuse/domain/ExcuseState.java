package com.hnp.backendofflinefirst.excuse.domain;

/** Where an excuse stands. Only {@link #APPROVED} changes the adjusted compliance rate. */
public enum ExcuseState {
    REQUESTED("در انتظار تصمیم"),
    APPROVED("موجه"),
    REJECTED("ناموجه"),
    /** Taken back, or overtaken by what happened to the round (done after all, extended, reopened). */
    WITHDRAWN("پس‌گرفته‌شده");

    private final String label;

    ExcuseState(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
