package com.hnp.backendofflinefirst.domain;

/**
 * The saved position of a feed belongs to a database that is no longer the one answering: a backup was
 * restored (issue R-66). 409 with {@link #CODE}; the tablet reads the feed again from the start and
 * keeps its unsent work.
 */
public class HistoryResyncException extends RuntimeException {

    /** The stable token the device matches; never reworded. */
    public static final String CODE = "HISTORY_RESYNC";

    public HistoryResyncException() {
        super("The history position is not of this database.");
    }
}
