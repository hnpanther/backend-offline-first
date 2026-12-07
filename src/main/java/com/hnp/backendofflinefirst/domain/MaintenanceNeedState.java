package com.hnp.backendofflinefirst.domain;

/**
 * Where a maintenance need stands (V58): {@code OPEN → IN_PROGRESS → DONE}, and {@code CANCELLED}
 * from either live state. The two closed states are final; work found undone is a new need.
 */
public enum MaintenanceNeedState {
    OPEN("باز"),
    IN_PROGRESS("در حال انجام"),
    DONE("انجام شد"),
    CANCELLED("لغو شد");

    private final String labelFa;

    MaintenanceNeedState(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    public boolean isLive() {
        return this == OPEN || this == IN_PROGRESS;
    }

    /** Null for anything that is not a state name, so a bad filter is no filter. */
    public static MaintenanceNeedState parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
