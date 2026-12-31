package com.hnp.backendofflinefirst.domain;

/**
 * A sync request with more items than {@code app.sync.batch-max-items}. Thrown before any item is
 * looked at, so the whole request may be sent again in smaller pieces (issue S-49).
 *
 * <p>Still an {@link IllegalArgumentException}: the status stays 400 for a tablet that does not
 * know {@link #CODE}.
 */
public class BatchTooLargeException extends IllegalArgumentException {

    /** The stable token the device matches; never reworded. */
    public static final String CODE = "BATCH_TOO_LARGE";

    private BatchTooLargeException(int items, int max) {
        super("Batch has " + items + " items; maximum allowed is " + max + ".");
    }

    public static void check(int items, int max) {
        if (items > max) {
            throw new BatchTooLargeException(items, max);
        }
    }
}
