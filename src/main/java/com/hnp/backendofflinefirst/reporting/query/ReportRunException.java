package com.hnp.backendofflinefirst.reporting.query;

import lombok.Getter;

/**
 * A run that gave no answer. The message is for whoever pressed the button; the database's own words
 * may quote data and are kept apart, for the author and the run log.
 */
@Getter
public class ReportRunException extends RuntimeException {

    public enum Outcome { BUSY, TIMEOUT, FAILED }

    private final Outcome outcome;
    private final String detail;
    /** Where in the author's text, from 0, or -1. */
    private final int position;

    public ReportRunException(Outcome outcome, String message, String detail, int position, Throwable cause) {
        super(message, cause);
        this.outcome = outcome;
        this.detail = detail;
        this.position = position;
    }
}
