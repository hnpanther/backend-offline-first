package com.hnp.backendofflinefirst.deviceclock.domain;

/**
 * What is known about the clock behind one delivered time.
 *
 * <p>{@code behindMs} and {@code offsetMs} are the tablet's own account. They describe the stored time
 * and never change it.
 *
 * @param storedAt   the time the server stored for the work
 * @param reportedAt the tablet's time, when the server replaced it for lying in the future; else null
 * @param behindMs   how far the tablet was behind its last contact with the server; null when it was not
 * @param offsetMs   the correction the app applied, server minus tablet; null from an older app
 */
public record ClockEvidence(long storedAt, Long reportedAt, Long behindMs, Long offsetMs) {

    /** A difference below this is ordinary drift. The tablet uses the same limit for its own warning. */
    public static final long TOLERANCE_MS = 300_000L;

    /** Far beyond any real clock; keeps a nonsense number printable as a date and as a duration. */
    static final long LIMIT_MS = 100L * 365 * 86_400_000;

    public ClockEvidence {
        reportedAt = reportedAt == null ? null : Math.min(reportedAt, storedAt + LIMIT_MS);
        behindMs = bounded(behindMs);
        offsetMs = bounded(offsetMs);
    }

    /** What was wrong, or null when nothing worth a row was. An unusable time outweighs a corrected one. */
    public ClockIssue issue() {
        if (reportedAt != null) {
            return ClockIssue.FUTURE_REPLACED;
        }
        if (behindMs != null && behindMs >= TOLERANCE_MS) {
            return ClockIssue.BEHIND_SERVER;
        }
        return offsetMs != null && Math.abs(offsetMs) >= TOLERANCE_MS ? ClockIssue.CORRECTED : null;
    }

    private static Long bounded(Long ms) {
        return ms == null ? null : Math.clamp(ms, -LIMIT_MS, LIMIT_MS);
    }
}
