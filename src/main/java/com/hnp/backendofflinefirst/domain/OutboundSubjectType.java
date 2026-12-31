package com.hnp.backendofflinefirst.domain;

import java.util.Locale;

/**
 * The kinds of record a button of «ارتباط با سامانه‌های دیگر» can stand on (V71, V89). One engine
 * serves them all; what differs is written once per kind in its {@code ActionSubject}.
 *
 * <p>{@code eventType} is the contract with the receiving system and is never edited: another shape
 * is another version.
 */
public enum OutboundSubjectType {

    MAINTENANCE_NEED("نیاز نگهداری", "need.action.requested.v1", "need",
            "POST:/maintenance-needs/{id}/actions/{actionId}", null),
    FORM_SUBMISSION("فرم ثبت‌شده", "form.action.requested.v1", "form-submission",
            "POST:/form-submissions/{id}/actions/{actionId}", "POST:/api/form-submissions/{id}/actions/{actionId}"),
    LOG_SHEET("لاگ شیت", "round.action.requested.v1", "log-sheet",
            "POST:/log-sheets/{id}/actions/{actionId}", "POST:/api/log-sheets/{id}/actions/{actionId}"),
    LOG_SHEET_ASSET("یک تجهیز از لاگ شیت", "round-asset.action.requested.v1", "log-sheet-entry",
            "POST:/log-sheets/{id}/entries/{entryId}/actions/{actionId}",
            "POST:/api/log-sheets/{id}/assets/{assetId}/actions/{actionId}"),
    ASSET("تجهیز", "asset.action.requested.v1", "asset",
            "POST:/asset-conditions/{assetId}/actions/{actionId}", null);

    private final String labelFa;
    private final String eventType;
    private final String envelopePrefix;
    private final String panelPermission;
    private final String tabletPermission;

    OutboundSubjectType(String labelFa, String eventType, String envelopePrefix, String panelPermission,
                        String tabletPermission) {
        this.labelFa = labelFa;
        this.eventType = eventType;
        this.envelopePrefix = envelopePrefix;
        this.panelPermission = panelPermission;
        this.tabletPermission = tabletPermission;
    }

    public String labelFa() {
        return labelFa;
    }

    /** {@code type} of the standard envelope and the {@code X-Event-Type} header. */
    public String eventType() {
        return eventType;
    }

    /** The envelope's {@code subject} before the record's id. */
    public String envelopePrefix() {
        return envelopePrefix;
    }

    /** What a role needs to press such a button in the panel. */
    public String panelPermission() {
        return panelPermission;
    }

    /** The same on the tablet; null where the tablet has no page for this record. */
    public String tabletPermission() {
        return tabletPermission;
    }

    public boolean mayBeOnTablet() {
        return tabletPermission != null;
    }

    /** Whether the record carries answers of its own a button can be asked about and can send. */
    public boolean hasFields() {
        return this == FORM_SUBMISSION || this == LOG_SHEET || this == LOG_SHEET_ASSET;
    }

    public static OutboundSubjectType parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
