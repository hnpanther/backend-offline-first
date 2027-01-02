package com.hnp.backendofflinefirst.excuse.dto;

import java.util.List;

/** What a tablet sends and receives about excuses (V79). Every field is additive to the contract. */
public final class ExcuseDtos {

    private ExcuseDtos() {
    }

    /** «پایان ناتمام با دلیل», sent inside the submission itself. */
    public record Reason(String reasonCode, String comment) {
    }

    /**
     * «نتوانستم انجام دهم» for one round. {@code deviceAt} is when the operator said it, {@code roundKey}
     * the round's own key (V92), absent from an older tablet.
     */
    public record Request(Long logSheetId, String reasonCode, String comment, Long deviceAt, String clientActionId,
                          String roundKey) {

        public Request(Long logSheetId, String reasonCode, String comment, Long deviceAt, String clientActionId) {
            this(logSheetId, reasonCode, comment, deviceAt, clientActionId, null);
        }
    }

    public record Batch(List<Request> items) {
    }

    /**
     * @param outcome RECORDED, DUPLICATE (this request, or an approved excuse, is already there),
     *                REFUSED (it will not be accepted; {@code error} says why), RETRY_LATER or ERROR
     */
    public record Result(String clientActionId, Long logSheetId, String outcome, String error) {
    }

    /** The round's current excuse, in its bundle. */
    public record Current(String kind, String state, String reasonCode, String reasonLabel, String comment,
                          Long requestedAt, String decisionComment, Long decidedAt) {
    }

    /** One choice of the tablet's list; absent from an older server, which hides the feature. */
    public record ReasonOption(String code, String label, boolean needsComment) {
    }
}
