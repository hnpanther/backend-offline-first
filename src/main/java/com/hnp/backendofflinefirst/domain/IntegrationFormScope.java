package com.hnp.backendofflinefirst.domain;

import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which form filings one integration API key may read (V68). A dimension of its own beside
 * {@link IntegrationKeyScope}: a key's log-sheet categories and statuses say nothing about forms,
 * and a key's forms say nothing about log sheets.
 *
 * <h2>Three modes, and why the default is the narrowest</h2>
 *
 * <ul>
 *   <li>{@link Mode#NONE} — reads no form. Every key issued before V68 has it, so the upgrade
 *       widened nothing a deployed consumer could reach. The form endpoints answer 403 for it:
 *       whether a key may read forms at all is a fact about the key, not about the plant.</li>
 *   <li>{@link Mode#ALL} — every form, including one defined after the key was issued.</li>
 *   <li>{@link Mode#SELECTED} — only {@link #formIds}. An empty list reads nothing, never
 *       everything; the panel refuses to save it, and a list emptied by deleting its last form
 *       still reads nothing.</li>
 * </ul>
 *
 * <p>A form outside the scope matches nothing and answers 404 by id, the same as one that does not
 * exist — the same rule as a category outside {@link IntegrationKeyScope}, for the same reason:
 * the forms are this plant's data, and a refusal naming them would let a key probe which exist.
 *
 * @param mode    what the key may read
 * @param formIds the forms of a {@link Mode#SELECTED} key; empty for the other two modes
 */
public record IntegrationFormScope(Mode mode, Set<Long> formIds) {

    public enum Mode {
        NONE, ALL, SELECTED;

        /** The stored column value back into a mode; anything unknown reads as {@link #NONE}. */
        public static Mode fromColumn(String raw) {
            if (raw == null) {
                return NONE;
            }
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                // Fail closed: a value the CHECK constraint should have refused reads as «no forms».
                return NONE;
            }
        }
    }

    public static final IntegrationFormScope NONE = new IntegrationFormScope(Mode.NONE, Set.of());
    public static final IntegrationFormScope ALL = new IntegrationFormScope(Mode.ALL, Set.of());

    public IntegrationFormScope {
        Objects.requireNonNull(mode, "mode");
        formIds = mode == Mode.SELECTED && formIds != null
                ? formIds.stream().filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet())
                : Set.of();
    }

    public static IntegrationFormScope selected(Collection<Long> formIds) {
        return new IntegrationFormScope(Mode.SELECTED, formIds == null ? Set.of() : Set.copyOf(formIds));
    }

    /** Whether the key may read any form filing at all. */
    public boolean readsForms() {
        return mode != Mode.NONE;
    }

    /** Whether a filing of {@code formId} is inside this scope. */
    public boolean allows(Long formId) {
        return switch (mode) {
            case NONE -> false;
            case ALL -> true;
            case SELECTED -> formId != null && formIds.contains(formId);
        };
    }

    /**
     * The forms a query may read: {@code null} for every form, otherwise the set — possibly empty,
     * which the caller must answer without a query rather than pass on as «no filter».
     */
    public Set<Long> restriction() {
        return mode == Mode.SELECTED ? formIds : null;
    }
}
