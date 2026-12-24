package com.hnp.backendofflinefirst.domain;

/**
 * How a log sheet entry's form data was captured.
 *
 * <p>Reported by the client and stored as given — the server never witnessed the scan and has
 * never claimed to. It is a record of what the operator did, which is what a plant asks of it
 * ("was this reading taken at the equipment, or typed from somewhere else?"), not a credential.
 *
 * <p>{@code PWA_QR} joined in V11, when a round gained the ability to be identified by a QR code
 * instead of a tag. It is a separate value rather than being folded into {@code PWA_NFC} because
 * the two carry different evidence: a chip read can be checked against a hardware serial, a QR
 * read cannot, and a report that merged them would overstate what half its rows prove.
 */
public enum LogSheetEntrySource {
    WEB,
    PWA_NFC,
    PWA_QR,
    PWA_MANUAL;

    /**
     * How a device says a reading was captured.
     *
     * <p><b>Two fields, in order, because the contract grew one.</b> {@code entrySource} (V11)
     * names the channel; {@code manualEntry}, a boolean, cannot tell a QR scan from a tag scan and
     * is still read when the newer field is absent.
     *
     * <p><b>An unrecognised value falls back rather than failing</b>: this is a label, not a
     * credential, and readings are not refused over a channel this build has not heard of.
     * {@code WEB} falls back too — it is this server's own word for a reading typed into the
     * panel, and a tablet claiming it would name a screen nobody opened.
     */
    public static LogSheetEntrySource reported(String entrySource, Boolean manualEntry) {
        LogSheetEntrySource fallback = Boolean.TRUE.equals(manualEntry) ? PWA_MANUAL : PWA_NFC;
        if (entrySource == null || entrySource.isBlank()) {
            return fallback;
        }
        try {
            LogSheetEntrySource parsed = valueOf(entrySource.trim().toUpperCase(java.util.Locale.ROOT));
            return parsed == WEB ? fallback : parsed;
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    /** Whether this reading was taken by scanning something at the equipment. */
    public boolean isScanned() {
        return this == PWA_NFC || this == PWA_QR;
    }
}
