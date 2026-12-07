package com.hnp.backendofflinefirst.domain;

import java.util.Locale;

/**
 * One value per asset at any moment (V58). The system suggests the first four from what it holds
 * — live alarms and live maintenance needs. {@code CRITICAL} and {@code UNKNOWN} are a person's
 * call only: nothing in the data can say «this machine must stop» or «we cannot tell».
 */
public enum AssetConditionState {
    NORMAL("نرمال", 0),
    MONITORING("تحت پایش", 1),
    WARNING("هشدار", 2),
    DANGER("خطر", 3),
    CRITICAL("بحرانی", 4),
    UNKNOWN("نامشخص", -1);

    private final String labelFa;
    private final int rank;

    AssetConditionState(String labelFa, int rank) {
        this.labelFa = labelFa;
        this.rank = rank;
    }

    public String labelFa() {
        return labelFa;
    }

    /** Worse is larger; UNKNOWN sorts below NORMAL so it never reads as «better than fine». */
    public int rank() {
        return rank;
    }

    public boolean isSuggestable() {
        return this != CRITICAL && this != UNKNOWN;
    }

    public static AssetConditionState parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
