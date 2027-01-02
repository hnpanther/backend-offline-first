package com.hnp.backendofflinefirst.domain;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Where the next page of a list begins: after the row with this instant and id, in the list's own order.
 *
 * <p>A page <em>number</em> counts rows from the start of the window, and a row that changes while its
 * window is being read leaves it: every later row moves up by one and the one that moves across the page
 * boundary is never sent (issue R-86). A position in the order does not shift.
 *
 * @param window the window it was given for; the instant of another window means nothing here
 */
public record IntegrationCursor(String window, long instant, long id) {

    /** Below every id: a list read from its start. */
    public static final long NO_ID = -1;

    public String encode() {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((window + ':' + instant + ':' + id).getBytes(StandardCharsets.US_ASCII));
    }

    /**
     * @param page the {@code page} sent beside it; the two are different ways to say where to go on
     * @return null when none was sent
     */
    static IntegrationCursor parse(String raw, Enum<?> window, Integer page, long from, long to) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (page != null && page > 0) {
            throw new IllegalArgumentException("'after' and 'page' cannot both be used. 'after' already says where to go on.");
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(raw.trim()), StandardCharsets.US_ASCII).split(":", -1);
            IntegrationCursor cursor = new IntegrationCursor(parts[0], Long.parseLong(parts[1]), Long.parseLong(parts[2]));
            if (parts.length == 3 && cursor.id > 0 && cursor.window.equals(window.name())
                    && cursor.instant >= from && cursor.instant < to) {
                return cursor;
            }
        } catch (RuntimeException ignored) {
            // Anything that is not one of ours, in whichever way.
        }
        throw new IllegalArgumentException("'after' is not valid for this request. Send the 'next' of the previous page "
                + "unchanged, with the same 'from', 'to', 'window' and filters.");
    }
}
