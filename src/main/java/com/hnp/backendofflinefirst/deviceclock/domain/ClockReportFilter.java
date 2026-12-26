package com.hnp.backendofflinefirst.deviceclock.domain;

/**
 * What narrows the clock-report list, shared by the page and its Excel file. A null part does not narrow.
 *
 * @param fromAt inclusive, on the time the work reached the server
 * @param toAt   exclusive
 */
public record ClockReportFilter(String text, ClockIssue issue, ClockSubject subject, Long unitId,
                                Long fromAt, Long toAt) {

    /** How many of the page's filters are set, the search box apart. */
    public int activeCount() {
        int count = 0;
        for (Object part : new Object[]{issue, subject, unitId, fromAt, toAt}) {
            count += part == null ? 0 : 1;
        }
        return count;
    }
}
