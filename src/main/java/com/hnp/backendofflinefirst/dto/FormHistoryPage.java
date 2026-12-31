package com.hnp.backendofflinefirst.dto;

import java.util.List;

/**
 * One page of an author's form history.
 *
 * @param removed    filings deleted since; a tablet drops its copy only when it holds no unsent work
 * @param generation which life of the database these positions belong to; it changes when a backup is
 *                   restored, and a saved position means nothing in another one (issue R-66)
 */
public record FormHistoryPage(long ownerId, long next, long through, boolean hasMore,
                              List<FormSubmissionDto> items, List<Filing> removed, String generation) {

    /** The server's id and the tablet's key. Both, because ids are used again after a restore. */
    public record Filing(long id, String localId) {}
}
