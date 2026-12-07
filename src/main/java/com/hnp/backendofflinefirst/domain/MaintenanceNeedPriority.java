package com.hnp.backendofflinefirst.domain;

import java.util.Locale;
import java.util.Map;

/** How soon a maintenance need should be done (V58). */
public enum MaintenanceNeedPriority {
    LOW("کم"),
    MEDIUM("متوسط"),
    HIGH("زیاد");

    /**
     * The words a form's priority field may hold. A select's option value is whatever the form's
     * author typed, so both the code and the usual Persian words are read; anything else is
     * MEDIUM rather than a refused filing — the operator in the field cannot fix a form's options.
     */
    private static final Map<String, MaintenanceNeedPriority> WORDS = Map.ofEntries(
            Map.entry("low", LOW), Map.entry("کم", LOW), Map.entry("پایین", LOW),
            Map.entry("medium", MEDIUM), Map.entry("متوسط", MEDIUM), Map.entry("عادی", MEDIUM),
            Map.entry("high", HIGH), Map.entry("زیاد", HIGH), Map.entry("بالا", HIGH),
            Map.entry("فوری", HIGH), Map.entry("urgent", HIGH));

    private final String labelFa;

    MaintenanceNeedPriority(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    /** The priority a stored answer names; MEDIUM when it names none. */
    public static MaintenanceNeedPriority fromAnswer(String answer) {
        if (answer == null) {
            return MEDIUM;
        }
        String normalised = PersianSearchNormalizer.normalize(answer).toLowerCase(Locale.ROOT);
        MaintenanceNeedPriority found = WORDS.get(normalised);
        return found == null ? MEDIUM : found;
    }
}
