package com.hnp.backendofflinefirst.excuse.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The closed list of reasons (V79). Closed so the report can group by it; the codes are stored and
 * checked by the schema, so a new one needs a migration.
 */
public enum ExcuseReason {
    WEATHER("شرایط جوی"),
    SAFETY_STOP("توقف ایمنی یا مجوز کار"),
    SHUTDOWN("توقف یا تعمیرات اساسی واحد"),
    ACCESS_BLOCKED("مسدود بودن مسیر یا محل"),
    EMERGENCY("شرایط اضطراری"),
    SYSTEM_FAULT("خرابی سامانه یا دستگاه"),
    /** Says nothing by itself, so it needs an explanation. */
    OTHER("سایر");

    private final String label;

    ExcuseReason(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean needsComment() {
        return this == OTHER;
    }

    public static List<ExcuseReason> all() {
        return List.of(values());
    }

    public static Optional<ExcuseReason> of(String code) {
        return Arrays.stream(values()).filter(reason -> reason.name().equals(code)).findFirst();
    }
}
