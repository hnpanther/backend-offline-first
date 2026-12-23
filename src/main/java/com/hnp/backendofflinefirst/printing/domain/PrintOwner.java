package com.hnp.backendofflinefirst.printing.domain;

/** One owner of print formats. {@code id} is null for {@link PrintOwnerType#CUSTOM_SHEET} and only for it. */
public record PrintOwner(PrintOwnerType type, Long id) {

    public static final PrintOwner CUSTOM_SHEETS = new PrintOwner(PrintOwnerType.CUSTOM_SHEET, null);

    public PrintOwner {
        if (type == null || (type == PrintOwnerType.CUSTOM_SHEET) != (id == null)) {
            throw new IllegalArgumentException("Print format owner is invalid.");
        }
    }

    public static PrintOwner form(Long formId) {
        return new PrintOwner(PrintOwnerType.FORM, formId);
    }

    /** A round's owner: its template, or the shared owner of rounds that have none. */
    public static PrintOwner round(Long templateId) {
        return templateId == null ? CUSTOM_SHEETS : new PrintOwner(PrintOwnerType.TEMPLATE, templateId);
    }
}
