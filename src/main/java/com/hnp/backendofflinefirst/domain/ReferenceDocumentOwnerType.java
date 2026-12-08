package com.hnp.backendofflinefirst.domain;

import java.util.Locale;

/**
 * What a reference document (V60) explains. The owner decides who may read it: there is no
 * access rule on a document of its own ({@code docs/security.md}, «Reference documents»).
 */
public enum ReferenceDocumentOwnerType {
    /** A log-sheet template: «how to walk this round». Shown in the round's header. */
    TEMPLATE("قالب لاگ‌شیت"),
    /** An ad-hoc form: «how to fill this permit». Shown on the filing page. */
    FORM("فرم"),
    /** One asset: its own manual or drawing. Shown on that asset's card. */
    ASSET("تجهیز"),
    /** An asset class: the manual every asset of the class shares. Shown on each asset's card. */
    ASSET_CLASS("کلاس تجهیز");

    private final String labelFa;

    ReferenceDocumentOwnerType(String labelFa) {
        this.labelFa = labelFa;
    }

    public String labelFa() {
        return labelFa;
    }

    /** The owner type named in a request, or an {@link IllegalArgumentException} naming the value. */
    public static ReferenceDocumentOwnerType parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("ownerType is required.");
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown document owner type: " + raw.trim());
        }
    }
}
