package com.hnp.backendofflinefirst.deviceclock.domain;

/** One stored report with the names its page shows. */
public record ClockReport(long id, ClockIssue issue, ClockSubject subject, long subjectId, String title,
                          boolean keptForReview, String unitName, String userName, Long deviceId, String deviceLabel,
                          long storedAt, Long reportedAt, Long behindMs, Long offsetMs, long receivedAt) {
}
