package com.hnp.backendofflinefirst.domain;

/**
 * What an alarm rule covers (V18, V65).
 *
 * <pre>
 * FIELDS        — the parameters it lists, one or many, on every asset of their class. A parameter
 *                 is listed by at most one such rule.
 * ALL_FIELDS    — the default: every parameter that no FIELDS rule lists. At most one exists.
 * ASSET_FIELDS  — V65: parameters of ONE asset. A pair (asset, parameter) is listed by at most one
 *                 such rule, and it governs that pair ahead of the other two.
 * </pre>
 *
 * <p>Which rule governs (asset, parameter) is therefore always one answer: the asset's own rule
 * listing it; otherwise nothing when the asset follows only its own rules; otherwise the FIELDS
 * rule listing it; otherwise the default when it is active. A listing rule governs <b>active or
 * not</b>: switched off, it silences its parameters rather than handing them on.
 */
public enum AlarmRuleScope {
    ALL_FIELDS,
    FIELDS,
    ASSET_FIELDS
}
